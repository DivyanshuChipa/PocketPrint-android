package com.real.pocketprint.printer

import android.graphics.Bitmap
import android.graphics.Color
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Pure-Kotlin Kyocera KPSL ("LSPK") + ITU-T T.82 (JBIG1) 600 DPI 1-bit monochrome encoder
 * for Kyocera TASKalfa 1800 (VID 0x0482, PID 0x0606, Interface 0, Bulk OUT 0x01).
 *
 * Protocol findings documented in KYOCERA_KPSL_FINDINGS.md (verified against rect.prn
 * and rastertokpsl_A3 disassembly @ 0x4248b0 / 0x426300):
 * - Magic: "LSPK" (4C 53 50 4B)
 * - Framing: \x1b$0[tag:1B][wordCount:u32le]"@@@@"[payload: wordCount * 4 bytes]
 * - Raster: 4900 x 6400 (25 bands x 256 rows, 1 bit/px, 0 = white, 1 = black)
 * - JBIG1: standard ITU-T T.82 QM-coder (reusing XqxRasterEncoder internal tables),
 *   TPBON = OFF, LRLTWO = OFF (3-line template mask 0x37a), per-band st[]/mps[] reset,
 *   standard 0xFF -> 0xFF 0x00 stuffing, ending with 0xFF 0x02 (SDNORM), padded to 32B.
 */
object KyoceraKpslEncoder {
    const val PAGE_WIDTH_PX = 4900
    const val PAGE_HEIGHT_PX = 6400
    private const val BAND_LINES = 256
    private const val ROW_BYTES = (PAGE_WIDTH_PX + 7) / 8
    // Page size parameter in 0P packet (0.1 mm units; capture uses Letter 2159 x 2794)
    private const val PAGE_WIDTH_TENTH_MM = 2159
    private const val PAGE_HEIGHT_TENTH_MM = 2794
    private const val BAND_PARAM_HEIGHT = 1248 // 0x04E0 observed in rect.prn / taskalfa_1800.prn

    private val MAGIC = byteArrayOf(0x4C, 0x53, 0x50, 0x4B) // "LSPK"
    private val MARKER = byteArrayOf(0x40, 0x40, 0x40, 0x40) // "@@@@"

    fun newDocument(copies: Int = 1, jobName: String = "PocketPrint"): DocumentBuilder =
        DocumentBuilder(copies.coerceIn(1, 99), jobName)

    /** Single-page convenience wrapper matching XqxRasterEncoder / PantumPlEncoder / QpdlRasterEncoder. */
    fun encodeFullPage(bitmap: Bitmap, copies: Int = 1, jobName: String = "PocketPrint"): ByteArray =
        newDocument(copies, jobName).apply { addPage(bitmap) }.finish()

    /** Builds one Kyocera KPSL ("LSPK") document incrementally, retaining one source bitmap at a time. */
    class DocumentBuilder internal constructor(
        private val copies: Int,
        private val jobName: String,
    ) {
        private val out = ByteArrayOutputStream(256 * 1024)
        private val pages = ArrayList<ByteArray>()
        private var finished = false

        init {
            out.write(MAGIC)
            writePacket(out, 'J', buildStartJobPayload("pocketprint"))
            writePacket(out, 'D', buildDocNamePayload(jobName))
            writePacket(out, 'C', ByteArray(4).also { putLe32(it, 0, copies) })
            writePacket(out, 'S', ByteArray(24).also { it[0] = 0x01 })
            // 0G: 600 x 600 DPI LE16 + duplex/flags observed in rect.prn
            val geometry = byteArrayOf(
                0x58, 0x02, 0x58, 0x02, // 600 x 600 DPI
                0x01, 0x00, 0x02, 0x00,
                0x20, 0x00, 0x00, 0x01,
                0x00, 0x00, 0x00, 0x00,
            )
            writePacket(out, 'G', geometry)
        }

        fun addPage(bitmap: Bitmap) {
            check(!finished) { "Cannot add a page after the Kyocera KPSL document is finished." }
            val scaled = if (bitmap.width != PAGE_WIDTH_PX || bitmap.height != PAGE_HEIGHT_PX) {
                Bitmap.createScaledBitmap(bitmap, PAGE_WIDTH_PX, PAGE_HEIGHT_PX, true)
            } else {
                bitmap
            }
            val packed = try {
                bitmapTo1BitDithered(scaled)
            } finally {
                if (scaled !== bitmap) scaled.recycle()
            }
            pages.add(encodePageBands(packed))
        }

        fun finish(): ByteArray {
            check(!finished) { "Kyocera KPSL document has already been finished." }
            check(pages.isNotEmpty()) { "Cannot finish a Kyocera KPSL document without pages." }
            finished = true

            pages.forEachIndexed { pageIndex, pageBands ->
                val isLastPage = pageIndex == pages.lastIndex
                val pageHdr = ByteArray(12).apply {
                    putLe16(this, 4, PAGE_WIDTH_TENTH_MM)
                    putLe16(this, 6, PAGE_HEIGHT_TENTH_MM)
                }
                writePacket(out, 'P', pageHdr)
                out.write(pageBands)

                val endPage = ByteArray(4).also {
                    putLe32(it, 0, if (isLastPage) 1 else 0)
                }
                writePacket(out, 'F', endPage)
            }

            writePacket(out, 'E', ByteArray(0))
            writePacket(out, 'T', ByteArray(0))
            return out.toByteArray()
        }
    }

    private fun buildStartJobPayload(user: String): ByteArray {
        val payload = ByteArray(148) // 37 * 4
        payload[0] = '0'.code.toByte()
        payload[1] = '3'.code.toByte()
        payload[2] = '0'.code.toByte()
        payload[3] = '1'.code.toByte()
        val userBytes = user.take(15).toByteArray(StandardCharsets.UTF_16LE)
        userBytes.copyInto(payload, destinationOffset = 4)
        val ts = SimpleDateFormat("yyyyMMddHHmmss", Locale.US).format(Date())
        ts.toByteArray(StandardCharsets.US_ASCII).copyInto(payload, destinationOffset = 48)
        return payload
    }

    private fun buildDocNamePayload(name: String): ByteArray {
        val payload = ByteArray(64) // 16 * 4
        val nameBytes = name.take(31).toByteArray(StandardCharsets.UTF_16LE)
        nameBytes.copyInto(payload, destinationOffset = 0)
        return payload
    }

    private fun encodePageBands(packed: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(128 * 1024)
        var bandIndex = 0
        var yStart = 0
        while (yStart < PAGE_HEIGHT_PX) {
            val bandHeight = minOf(BAND_LINES, PAGE_HEIGHT_PX - yStart)
            val jbig = encodeBandJbig1(packed, PAGE_WIDTH_PX, yStart, bandHeight)
            val paddedLen = ((jbig.size + 31) / 32) * 32

            val body = ByteArray(52 + paddedLen)
            putLe32(body, 0, 0x00010000)
            putLe32(body, 4, PAGE_WIDTH_PX)
            putLe32(body, 8, BAND_PARAM_HEIGHT)
            putLe32(body, 12, bandHeight)
            putLe32(body, 16, bandHeight)
            putLe32(body, 20, bandHeight)
            putLe32(body, 24, 0)
            putLe32(body, 28, jbig.size)
            putLe32(body, 32, paddedLen)
            putLe32(body, 36, 0)
            putLe32(body, 40, yStart)
            putLe32(body, 44, 0)
            putLe32(body, 48, 1)
            jbig.copyInto(body, destinationOffset = 52)

            writePacket(out, 'B', body)
            yStart += bandHeight
            bandIndex++
        }
        return out.toByteArray()
    }

    private fun writePacket(out: ByteArrayOutputStream, tag: Char, payload: ByteArray) {
        require(payload.size % 4 == 0) { "KPSL payload for 0$tag must be 4-byte aligned: ${payload.size}" }
        out.write(0x1B)
        out.write(0x24) // '$'
        out.write(0x30) // '0'
        out.write(tag.code)
        val wordCount = payload.size ushr 2
        out.write(wordCount and 0xFF)
        out.write((wordCount ushr 8) and 0xFF)
        out.write((wordCount ushr 16) and 0xFF)
        out.write((wordCount ushr 24) and 0xFF)
        out.write(MARKER)
        out.write(payload)
    }

    private fun putLe16(dst: ByteArray, off: Int, value: Int) {
        dst[off] = (value and 0xFF).toByte()
        dst[off + 1] = ((value ushr 8) and 0xFF).toByte()
    }

    private fun putLe32(dst: ByteArray, off: Int, value: Int) {
        dst[off] = (value and 0xFF).toByte()
        dst[off + 1] = ((value ushr 8) and 0xFF).toByte()
        dst[off + 2] = ((value ushr 16) and 0xFF).toByte()
        dst[off + 3] = ((value ushr 24) and 0xFF).toByte()
    }

    /** Floyd–Steinberg 1-bit dithering (0 = white, 1 = black). */
    private fun bitmapTo1BitDithered(bitmap: Bitmap): ByteArray {
        val w = bitmap.width
        val h = bitmap.height
        val pixels = IntArray(w)
        var errCurr = FloatArray(w)
        var errNext = FloatArray(w)
        val packed = ByteArray(ROW_BYTES * PAGE_HEIGHT_PX)

        for (y in 0 until h) {
            bitmap.getPixels(pixels, 0, w, 0, y, w, 1)
            errNext.fill(0f)
            val rowOffset = y * ROW_BYTES
            for (x in 0 until w) {
                val px = pixels[x]
                val lum = 0.299f * Color.red(px) + 0.587f * Color.green(px) + 0.114f * Color.blue(px)
                val darkness = if (lum >= 225f) {
                    0f
                } else {
                    (255f - lum + errCurr[x]).coerceIn(0f, 255f)
                }
                val isBlack = darkness >= 127.5f
                val quantError = if (lum >= 225f) 0f else darkness - if (isBlack) 255f else 0f
                if (isBlack) {
                    val byteIndex = rowOffset + (x ushr 3)
                    packed[byteIndex] = (packed[byteIndex].toInt() or (0x80 ushr (x and 7))).toByte()
                }
                if (x + 1 < w) errCurr[x + 1] += quantError * 7f / 16f
                if (y + 1 < h) {
                    if (x > 0) errNext[x - 1] += quantError * 3f / 16f
                    errNext[x] += quantError * 5f / 16f
                    if (x + 1 < w) errNext[x + 1] += quantError * 1f / 16f
                }
            }
            val tmp = errCurr
            errCurr = errNext
            errNext = tmp
        }
        return packed
    }

    /**
     * Independent ITU-T T.82 (JBIG1) 3-line template encoder (mask 0x37a, TPBON = OFF, LRLTWO = OFF)
     * matching Kyocera rastertokpsl_A3 @ 0x4248b0 / 0x426300.
     * Reuses the hardware-verified QM tables from XqxRasterEncoder.
     */
    private fun encodeBandJbig1(packed: ByteArray, width: Int, yStart: Int, bandHeight: Int): ByteArray {
        val qmLsz = XqxRasterEncoder.QM_LSZ
        val qmNlps = XqxRasterEncoder.QM_NLPS
        val qmNmps = XqxRasterEncoder.QM_NMPS
        val qmSwitch = XqxRasterEncoder.QM_SWITCH

        val rowBytes = (width + 7) / 8
        val state = IntArray(1024)
        val mps = IntArray(1024)
        val stripeBuf = ByteArrayOutputStream(8192)

        var a = 0x10000L
        var c = 0L
        var ct = 11
        var buffer = -1
        var sc = 0

        fun emitByte(b: Int) {
            val v = b and 0xFF
            stripeBuf.write(v)
            if (v == 0xFF) {
                stripeBuf.write(0x00)
            }
        }

        fun byteOut() {
            val temp = (c ushr 19).toInt()
            c = c and 0x7FFFFL
            if (temp > 0xFF) {
                if (buffer >= 0) emitByte(buffer + 1)
                while (sc > 0) {
                    stripeBuf.write(0x00)
                    sc--
                }
                buffer = temp and 0xFF
            } else if (temp == 0xFF) {
                sc++
            } else {
                if (buffer >= 0) emitByte(buffer)
                while (sc > 0) {
                    emitByte(0xFF)
                    sc--
                }
                buffer = temp
            }
        }

        fun encodeBit(cx: Int, bit: Int) {
            val st = state[cx]
            val lsz = qmLsz[st]
            a -= lsz
            if (bit == mps[cx]) {
                if (a < 0x8000L) {
                    if (a < lsz) {
                        c += a
                        a = lsz.toLong()
                    }
                    state[cx] = qmNmps[st]
                    do {
                        a = a shl 1
                        c = c shl 1
                        ct--
                        if (ct == 0) {
                            byteOut()
                            ct = 8
                        }
                    } while (a < 0x8000L)
                }
            } else {
                if (a >= lsz) {
                    c += a
                    a = lsz.toLong()
                }
                if (qmSwitch[st] != 0) mps[cx] = mps[cx] xor 1
                state[cx] = qmNlps[st]
                do {
                    a = a shl 1
                    c = c shl 1
                    ct--
                    if (ct == 0) {
                        byteOut()
                        ct = 8
                    }
                } while (a < 0x8000L)
            }
        }

        val pad = 4
        val padW = width + pad * 2
        var prev2 = IntArray(padW)
        var prev1 = IntArray(padW)
        var curr = IntArray(padW)

        for (y in yStart until yStart + bandHeight) {
            curr.fill(0)
            val rowOffset = y * rowBytes
            for (bIdx in 0 until rowBytes) {
                val byteVal = packed[rowOffset + bIdx].toInt() and 0xFF
                if (byteVal != 0) {
                    val baseX = (bIdx shl 3) + pad
                    for (bit in 0 until 8) {
                        val px = (bIdx shl 3) + bit
                        if (px < width) {
                            curr[baseX + bit] = (byteVal ushr (7 - bit)) and 1
                        }
                    }
                }
            }

            // 3-line template mask 0x37a (TPBON = OFF, LRLTWO = OFF)
            var cx = 0
            for (x in pad until width + pad) {
                cx = ((cx shl 1) and 0x37a) or (prev2[x + 1] shl 7) or (prev1[x + 2] shl 2) or curr[x - 1]
                encodeBit(cx, curr[x])
            }

            val tmp = prev2
            prev2 = prev1
            prev1 = curr
            curr = tmp
        }

        // Standard JBIG1 flush (matches jbig.c & rastertokpsl_A3 @ 0x426300)
        val t = (c + a - 1L) and 0xFFFF0000L
        c = if (t < c) t + 0x8000L else t
        c = (c shl ct) and 0xFFFFFFFFL
        if ((c and 0xF8000000L) != 0L) {
            if (buffer >= 0) emitByte(buffer + 1)
            if ((c and 0x7FFF800L) != 0L) {
                while (sc > 0) {
                    stripeBuf.write(0x00)
                    sc--
                }
            }
        } else {
            if (buffer >= 0) emitByte(buffer)
            while (sc > 0) {
                emitByte(0xFF)
                sc--
            }
        }
        if ((c and 0x7FFF800L) != 0L) {
            emitByte(((c ushr 19) and 0xFFL).toInt())
            if ((c and 0x7F800L) != 0L) {
                emitByte(((c ushr 11) and 0xFFL).toInt())
            }
        }

        val raw = stripeBuf.toByteArray()
        var end = raw.size
        while (end > 0 && raw[end - 1].toInt() == 0) {
            end--
        }
        val out = ByteArrayOutputStream(end + 3)
        out.write(raw, 0, end)
        if (end > 0 && (raw[end - 1].toInt() and 0xFF) == 0xFF) {
            out.write(0x00)
        }
        out.write(0xFF)
        out.write(0x02) // SDNORM
        return out.toByteArray()
    }
}
