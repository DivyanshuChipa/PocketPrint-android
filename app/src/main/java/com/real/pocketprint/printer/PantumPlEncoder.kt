package com.real.pocketprint.printer

import android.graphics.Bitmap
import android.graphics.Color
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets

/**
 * Pure-Kotlin Pantum PL + ITU-T T.82 (JBIG1) 600 DPI 1-bit monochrome encoder
 * for Pantum P2200-series laser printers (VID 0x232B, PID 0xA42E).
 *
 * Protocol findings documented in PANTUM_PL_FINDINGS.md (verified against pantuma4prn.prn):
 * - PJL wrapper: @PJL ENTER LANGUAGE=PL ... @PJL EOJ
 * - Binary packets: [0x0B][totalLen:u8][cmd:u8][payload:totalLen-4][checksum:u8]
 *   with two's complement checksum (sum(packet) & 0xFF == 0).
 * - Raster: 4736 x 6784 (1 bit/px, NO horizontal doubling), 13 x 512 + 1 x 128 bands.
 * - CRITICAL: Each 0x1A band is an INDEPENDENT JBIG1 stripe — QM state[], mps[],
 *   prev1[], prevLntp=1, and the arithmetic coder reset on every band.
 */
object PantumPlEncoder {
    const val A4_WIDTH_PX = 4736
    const val A4_HEIGHT_PX = 6784
    private const val A4_SHEET_WIDTH_PX = 4960
    private const val A4_SHEET_HEIGHT_PX = 7015
    private const val BAND_LINES = 512
    private const val ROW_BYTES = (A4_WIDTH_PX + 7) / 8

    private val PJL_HEADER = (
        "\u001B%-12345X@PJL\r\n" +
            "@PJL LANGUAGEVERSION=1.0\r\n" +
            "@PJL JOBOWNER=\"PocketPrint\"\r\n" +
            "@PJL ENTER LANGUAGE=PL\r\n"
        ).toByteArray(StandardCharsets.US_ASCII)

    private val PJL_TRAILER =
        "\u001B%-12345X@PJL\r\n@PJL EOJ\r\n\u001B%-12345X\r\n"
            .toByteArray(StandardCharsets.US_ASCII)

    private val EMPTY_BAND_DATA = byteArrayOf(0xFF.toByte(), 0x02)

    private val HOST_BLOCK_PAYLOAD = byteArrayOf(
        0x00, 0x1E, 0x24, 0x26, 0x2F, 0x50, 0x06,
        0x20, 0x20, 0x20, 0x28, 0x2C,
        0x20, 0x20, 0x20, 0x20, 0x20, 0x20, 0x20, 0x20,
        0x20, 0x20, 0x20, 0x20, 0x20, 0x20, 0x20, 0x20,
        0x20, 0x20, 0x0A, 0x00,
    )

    fun newDocument(): DocumentBuilder = DocumentBuilder()

    /** Single-page convenience wrapper matching XqxRasterEncoder. */
    fun encodeFullPage(bitmap: Bitmap): ByteArray =
        newDocument().apply { addPage(bitmap) }.finish()

    /** Builds one Pantum PL document incrementally, retaining one source bitmap at a time. */
    class DocumentBuilder internal constructor() {
        private val out = ByteArrayOutputStream(256 * 1024)
        private var pageCount = 0
        private var finished = false

        init {
            out.write(PJL_HEADER)
            writePacket(out, cmd = 0x11, payload = byteArrayOf(0x00, 0x06, 0x00, 0x00, 0x00), padBefore = 2)
            writePacket(out, cmd = 0x15, payload = byteArrayOf(0x02), padBefore = 2)
            writePacket(out, cmd = 0x1F, payload = byteArrayOf(0x00), padBefore = 0)
            writePacket(out, cmd = 0x1E, payload = HOST_BLOCK_PAYLOAD, padBefore = 2)
        }

        fun addPage(bitmap: Bitmap) {
            check(!finished) { "Cannot add a page after the Pantum PL document is finished." }
            pageCount++

            val scaled = if (bitmap.width != A4_WIDTH_PX || bitmap.height != A4_HEIGHT_PX) {
                Bitmap.createScaledBitmap(bitmap, A4_WIDTH_PX, A4_HEIGHT_PX, true)
            } else {
                bitmap
            }
            val packed = try {
                bitmapTo1BitDithered(scaled)
            } finally {
                if (scaled !== bitmap) scaled.recycle()
            }

            // 0x12 Page header (byte 12 = 1-based page number; 0x3C, 0x3C = 600 DPI)
            val pageHeader = byteArrayOf(
                0x01, 0x00, 0x3C, 0x3C, 0x00, 0x00, 0x01,
                0x00, 0x00, 0x00, 0x00, 0x00, (pageCount and 0xFF).toByte(), 0x00,
            )
            writePacket(out, cmd = 0x12, payload = pageHeader, padBefore = 2)

            // 0x13 Page geometry LE16: sheet 4960x7015, printable 4736x6784
            val geom = ByteArray(8)
            putLe16(geom, 0, A4_SHEET_WIDTH_PX)
            putLe16(geom, 2, A4_SHEET_HEIGHT_PX)
            putLe16(geom, 4, A4_WIDTH_PX)
            putLe16(geom, 6, A4_HEIGHT_PX)
            writePacket(out, cmd = 0x13, payload = geom, padBefore = 2)

            // 0x19 Page option
            writePacket(out, cmd = 0x19, payload = byteArrayOf(0x00, 0x00, 0x00), padBefore = 2)

            // 0x0C Raster area LE16: 4736x6784
            val rasterArea = ByteArray(14)
            rasterArea[0] = 0x00
            rasterArea[1] = 0x20
            putLe16(rasterArea, 2, A4_WIDTH_PX)
            putLe16(rasterArea, 4, A4_HEIGHT_PX)
            writePacket(out, cmd = 0x0C, payload = rasterArea, padBefore = 2)

            // 0x1A Independent JBIG1 bands (13 x 512 + 1 x 128 = 6784)
            var yStart = 0
            var bandIndex = 0
            while (yStart < A4_HEIGHT_PX) {
                val bandHeight = minOf(BAND_LINES, A4_HEIGHT_PX - yStart)
                val compData = if (isBandBlank(packed, yStart, bandHeight)) {
                    EMPTY_BAND_DATA
                } else {
                    encodeIndependentBand(packed, A4_WIDTH_PX, yStart, bandHeight)
                }

                val payload = ByteArray(44)
                payload[2] = 0x01
                putLe32(payload, 4, A4_WIDTH_PX)
                putLe32(payload, 8, bandHeight)
                putLe32(payload, 12, bandHeight)
                payload[18] = 0x03 // order = ILEAVE | SMID
                payload[19] = 0x58 // options = LRLTWO | TPDON | TPBON
                putLe32(payload, 20, compData.size)
                putLe32(payload, 24, compData.size)
                // Y-offset in 256-px units (0x00, 0x02, ..., 0x18, 0x1A -> 0, 512, ..., 6656)
                payload[33] = ((bandIndex * 2) and 0xFF).toByte()
                payload[36] = 0x03

                writePacket(out, cmd = 0x1A, payload = payload, padBefore = 0)
                out.write(compData)

                yStart += bandHeight
                bandIndex++
            }

            // End page + eject
            writePacket(out, cmd = 0x1D, payload = byteArrayOf(0x00, 0x00), padBefore = 0)
            writePacket(out, cmd = 0x18, payload = ByteArray(0), padBefore = 2)
        }

        fun finish(): ByteArray {
            check(!finished) { "Pantum PL document has already been finished." }
            check(pageCount > 0) { "Cannot finish a Pantum PL document without pages." }
            writePacket(out, cmd = 0x17, payload = ByteArray(0), padBefore = 0)
            out.write(PJL_TRAILER)
            finished = true
            return out.toByteArray()
        }
    }

    private fun writePacket(out: ByteArrayOutputStream, cmd: Int, payload: ByteArray, padBefore: Int) {
        repeat(padBefore) { out.write(0x00) }
        val totalLen = payload.size + 4
        require(totalLen <= 0xFF) { "Pantum PL packet length exceeds u8: $totalLen" }
        var sum = 0x0B + totalLen + (cmd and 0xFF)
        for (b in payload) {
            sum += (b.toInt() and 0xFF)
        }
        val checksum = (-sum) and 0xFF
        out.write(0x0B)
        out.write(totalLen)
        out.write(cmd and 0xFF)
        out.write(payload)
        out.write(checksum)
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

    private fun isBandBlank(packed: ByteArray, yStart: Int, bandHeight: Int): Boolean {
        val start = yStart * ROW_BYTES
        val end = (yStart + bandHeight) * ROW_BYTES
        for (i in start until end) {
            if (packed[i].toInt() != 0) return false
        }
        return true
    }

    /** Floyd–Steinberg 1-bit dithering (1 bit/px, 0 = white, 1 = black). */
    private fun bitmapTo1BitDithered(bitmap: Bitmap): ByteArray {
        val w = bitmap.width
        val h = bitmap.height
        val pixels = IntArray(w)
        var errCurr = FloatArray(w)
        var errNext = FloatArray(w)
        val packed = ByteArray(ROW_BYTES * A4_HEIGHT_PX)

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
     * Independent ITU-T T.82 (JBIG1) LRLTWO + TPBON encoder for one Pantum 0x1A band.
     * Reuses the hardware-verified QM tables from XqxRasterEncoder and resets all
     * probability/template/TPBON state for every band.
     */
    private fun encodeIndependentBand(packed: ByteArray, width: Int, yStart: Int, bandHeight: Int): ByteArray {
        val qmLsz = XqxRasterEncoder.QM_LSZ
        val qmNlps = XqxRasterEncoder.QM_NLPS
        val qmNmps = XqxRasterEncoder.QM_NMPS
        val qmSwitch = XqxRasterEncoder.QM_SWITCH

        val rowBytes = (width + 7) / 8
        val state = IntArray(1024)
        val mps = IntArray(1024)
        val stripeBuf = ByteArrayOutputStream(16384)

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

        val padW = width + 8
        var prev1 = IntArray(padW)
        var curr = IntArray(padW)
        var prevLntp = 1

        for (y in yStart until yStart + bandHeight) {
            curr.fill(0)
            val rowOffset = y * rowBytes
            var identicalToPrev = true
            for (bIdx in 0 until rowBytes) {
                val byteVal = packed[rowOffset + bIdx].toInt() and 0xFF
                val baseX = (bIdx shl 3) + 4
                if (byteVal != 0) {
                    for (bit in 0 until 8) {
                        val px = (bIdx shl 3) + bit
                        if (px < width) {
                            val v = (byteVal ushr (7 - bit)) and 1
                            curr[baseX + bit] = v
                            if (v != prev1[baseX + bit]) identicalToPrev = false
                        }
                    }
                } else {
                    for (bit in 0 until 8) {
                        if ((bIdx shl 3) + bit < width && prev1[baseX + bit] != 0) {
                            identicalToPrev = false
                            break
                        }
                    }
                }
            }

            // TPBON (ITU-T T.82)
            val lntp = if (identicalToPrev) 0 else 1
            val slntp = if (lntp == prevLntp) 1 else 0
            encodeBit(0x195, slntp)
            prevLntp = lntp

            if (lntp != 0) {
                for (x in 4 until width + 4) {
                    val cx =
                        (prev1[x - 3] shl 9) or
                            (prev1[x - 2] shl 8) or
                            (prev1[x - 1] shl 7) or
                            (prev1[x] shl 6) or
                            (prev1[x + 1] shl 5) or
                            (prev1[x + 2] shl 4) or
                            (curr[x - 4] shl 3) or
                            (curr[x - 3] shl 2) or
                            (curr[x - 2] shl 1) or
                            curr[x - 1]
                    encodeBit(cx, curr[x])
                }
            }

            val tmp = prev1
            prev1 = curr
            curr = tmp
        }

        // Flush arithmetic coder (matches jbig.c arith_encode_flush + jbg_buf_remove_zeros)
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
