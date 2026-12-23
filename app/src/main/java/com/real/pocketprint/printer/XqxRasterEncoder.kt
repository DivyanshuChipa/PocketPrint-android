package com.real.pocketprint.printer

import android.graphics.Bitmap
import android.graphics.Color
import java.io.ByteArrayOutputStream

/**
 * Pure-Kotlin Zenographics XQX + ITU-T T.82 (JBIG1) 600 DPI 1-bit monochrome encoder
 * for HP LaserJet M1005 MFP (VID 0x03F0, PID 0x3B17).
 */
object XqxRasterEncoder {
    // App-side page canvas at the logical 600 dpi width used by the preview renderer.
    const val A4_WIDTH_PX = 4736
    const val A4_HEIGHT_PX = 6700
    // The captured M1005 profile stores two raster bits per logical video pixel.
    private const val A4_RASTER_WIDTH_PX = 9472
    private const val A4_RASTER_HEIGHT_PX = 6824
    private const val STRIPE_LINES = 128
    // foo2xqx caps each XQX JBIG record at 64 KiB; larger records can confuse the M1005.
    private const val MAX_JBIG_RECORD_BYTES = 65_536

    fun newDocument(copies: Int = 1): DocumentBuilder = DocumentBuilder(copies)

    /** Preserves the single-page API while using the same document framing as multi-page jobs. */
    fun encodeFullPage(bitmap: Bitmap, copies: Int = 1): ByteArray =
        newDocument(copies).apply { addPage(bitmap) }.finish()

    /** Builds one XQX document incrementally, retaining encoded bytes but only one source bitmap at a time. */
    class DocumentBuilder internal constructor(private val copies: Int) {
        private val out = ByteArrayOutputStream()
        private var pageCount = 0
        private var finished = false

        init {
            // Magic: ",XQX"
            out.write(byteArrayOf(0x2C, 0x58, 0x51, 0x58))

            // START_DOC (type = 1, 6 items), once for the entire document.
            out.write(XqxRasterEncoder.be32(1))
            out.write(XqxRasterEncoder.be32(6))
            XqxRasterEncoder.writeXqxItem(out, 0x80000000.toInt(), 0x48)
            XqxRasterEncoder.writeXqxItem(out, 0x10000001, 0)
            XqxRasterEncoder.writeXqxItem(out, 0x10000002, 0)
            XqxRasterEncoder.writeXqxItem(out, 0x10000005, 1)
            XqxRasterEncoder.writeXqxItem(out, 0x10000003, 1)
            XqxRasterEncoder.writeXqxItem(out, 0x80000001.toInt(), 0xDEADBEEF.toInt())
        }

        fun addPage(bitmap: Bitmap) {
            check(!finished) { "Cannot add a page after the XQX document is finished." }

            val scaled = if (bitmap.width != XqxRasterEncoder.A4_WIDTH_PX || bitmap.height != XqxRasterEncoder.A4_HEIGHT_PX) {
                Bitmap.createScaledBitmap(bitmap, XqxRasterEncoder.A4_WIDTH_PX, XqxRasterEncoder.A4_HEIGHT_PX, true)
            } else {
                bitmap
            }

            val packedPbm = try {
                XqxRasterEncoder.bitmapTo1BitDithered(scaled)
            } finally {
                if (scaled !== bitmap) scaled.recycle()
            }

            val jbigPayload = XqxRasterEncoder.encodeJbig1(
                packedPbm,
                XqxRasterEncoder.A4_RASTER_WIDTH_PX,
                XqxRasterEncoder.A4_RASTER_HEIGHT_PX,
                XqxRasterEncoder.STRIPE_LINES,
            )

            // START_PAGE (type = 3, 14 items), once for this page.
            out.write(XqxRasterEncoder.be32(3))
            out.write(XqxRasterEncoder.be32(14))
            XqxRasterEncoder.writeXqxItem(out, 0x80000000.toInt(), 0xA8)
            XqxRasterEncoder.writeXqxItem(out, 0x20000005, 1)
            XqxRasterEncoder.writeXqxItem(out, 0x20000000, 1)
            XqxRasterEncoder.writeXqxItem(out, 0x20000001, 9) // DMPAPER_A4
            XqxRasterEncoder.writeXqxItem(out, 0x20000007, copies.coerceIn(1, 99))
            XqxRasterEncoder.writeXqxItem(out, 0x2000000D, XqxRasterEncoder.A4_RASTER_WIDTH_PX)
            XqxRasterEncoder.writeXqxItem(out, 0x2000000E, XqxRasterEncoder.A4_RASTER_HEIGHT_PX)
            XqxRasterEncoder.writeXqxItem(out, 0x20000008, 600) // X DPI
            XqxRasterEncoder.writeXqxItem(out, 0x20000009, 600) // Y DPI
            XqxRasterEncoder.writeXqxItem(out, 0x20000006, 7)
            XqxRasterEncoder.writeXqxItem(out, 0x2000000F, XqxRasterEncoder.A4_WIDTH_PX)
            XqxRasterEncoder.writeXqxItem(out, 0x20000010, XqxRasterEncoder.A4_RASTER_HEIGHT_PX)
            XqxRasterEncoder.writeXqxItem(out, 0x2000000A, 2)
            XqxRasterEncoder.writeXqxItem(out, 0x80000001.toInt(), 0xDEADBEEF.toInt())

            val bih = XqxRasterEncoder.createBih(
                XqxRasterEncoder.A4_RASTER_WIDTH_PX,
                XqxRasterEncoder.A4_RASTER_HEIGHT_PX,
            )
            var payloadOffset = 0
            var firstRecord = true
            while (payloadOffset < jbigPayload.size) {
                val recordLength = minOf(XqxRasterEncoder.MAX_JBIG_RECORD_BYTES, jbigPayload.size - payloadOffset)
                val lastRecord = payloadOffset + recordLength == jbigPayload.size
                XqxRasterEncoder.writeJbigPlaneHeader(out, firstRecord, lastRecord, bih)

                // JBIG_BID (type = 7, raw length + this record's payload).
                out.write(XqxRasterEncoder.be32(7))
                out.write(XqxRasterEncoder.be32(recordLength))
                out.write(jbigPayload, payloadOffset, recordLength)

                // END_JBIG / END_PLANE (type = 6) closes each bounded record.
                out.write(XqxRasterEncoder.be32(6))
                out.write(XqxRasterEncoder.be32(0))
                payloadOffset += recordLength
                firstRecord = false
            }

            // END_PAGE (type = 4), once for this page.
            out.write(XqxRasterEncoder.be32(4))
            out.write(XqxRasterEncoder.be32(0))
            pageCount++
        }

        fun finish(): ByteArray {
            check(!finished) { "XQX document has already been finished." }
            check(pageCount > 0) { "Cannot finish an XQX document without pages." }
            out.write(XqxRasterEncoder.be32(2)) // END_DOC, once after all pages.
            out.write(XqxRasterEncoder.be32(0))
            finished = true
            return out.toByteArray()
        }
    }

    private fun writeXqxItem(out: ByteArrayOutputStream, tag: Int, value: Int) {
        out.write(be32(tag))
        out.write(be32(4))
        out.write(be32(value))
    }

    private fun createBih(width: Int, height: Int): ByteArray = ByteArrayOutputStream(20).apply {
        write(byteArrayOf(0x00, 0x00, 0x01, 0x00)) // dl=0, d=0, p=1, reserved=0
        write(be32(width))
        write(be32(height))
        write(be32(STRIPE_LINES))
        write(byteArrayOf(0x10, 0x00, 0x03, 0x5C)) // mx=16, my=0, order=3, options=0x5C (LRLTWO|TPBON)
    }.toByteArray()

    private fun writeJbigPlaneHeader(
        out: ByteArrayOutputStream,
        firstRecord: Boolean,
        lastRecord: Boolean,
        bih: ByteArray,
    ) {
        // Match the Windows M1005 capture: middle data records have 3 items;
        // only the final continuation record carries the 0x40000003 marker.
        out.write(be32(5))
        val itemCount = if (firstRecord || lastRecord) 4 else 3
        val headerLength = when {
            firstRecord -> 0x40
            lastRecord -> 0x30
            else -> 0x24
        }
        out.write(be32(itemCount))
        writeXqxItem(out, 0x80000000.toInt(), headerLength)
        if (firstRecord) {
            out.write(be32(0x40000002))
            out.write(be32(bih.size))
            out.write(bih)
            writeXqxItem(out, 0x40000000, 0)
        } else {
            if (lastRecord) writeXqxItem(out, 0x40000003, 1)
            writeXqxItem(out, 0x40000000, 0)
        }
        writeXqxItem(out, 0x80000001.toInt(), 0xDEADBEEF.toInt())
    }

    private fun be32(value: Int): ByteArray = byteArrayOf(
        ((value ushr 24) and 0xFF).toByte(),
        ((value ushr 16) and 0xFF).toByte(),
        ((value ushr 8) and 0xFF).toByte(),
        (value and 0xFF).toByte(),
    )

    private fun bitmapTo1BitDithered(bitmap: Bitmap): ByteArray {
        val w = bitmap.width
        val h = bitmap.height
        val rasterWidth = A4_RASTER_WIDTH_PX
        val rasterHeight = A4_RASTER_HEIGHT_PX
        val rowBytes = (rasterWidth + 7) / 8
        val verticalOffset = ((rasterHeight - h) / 2).coerceAtLeast(0)
        val pixels = IntArray(w)
        var errCurr = FloatArray(w)
        var errNext = FloatArray(w)
        val packed = ByteArray(rowBytes * rasterHeight)

        for (y in 0 until h) {
            bitmap.getPixels(pixels, 0, w, 0, y, w, 1)
            errNext.fill(0f)
            val rowOffset = (y + verticalOffset) * rowBytes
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
                    // XQX VIDEO_BPP=2: duplicate each logical pixel across two raster bits.
                    val rasterX = x * 2
                    setPackedBit(packed, rowOffset, rasterX)
                    setPackedBit(packed, rowOffset, rasterX + 1)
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

    private fun setPackedBit(packed: ByteArray, rowOffset: Int, x: Int) {
        val byteIndex = rowOffset + (x ushr 3)
        packed[byteIndex] = (packed[byteIndex].toInt() or (0x80 ushr (x and 7))).toByte()
    }

    /**
     * Pure-Kotlin JBIG1 encoder for the captured LRLTWO + TPBON profile.
     * It uses a two-line template and keeps typical-prediction state across stripes.
     */
    private fun encodeJbig1(packed: ByteArray, width: Int, height: Int, l0: Int): ByteArray {
        val rowBytes = (width + 7) / 8
        val out = ByteArrayOutputStream(packed.size / 4 + 1024)
        val state = IntArray(1024)
        val mps = IntArray(1024)

        var a = 0x10000L
        var c = 0L
        var ct = 11
        var buffer = -1
        var sc = 0

        fun emitByte(b: Int, target: ByteArrayOutputStream) {
            val v = b and 0xFF
            target.write(v)
            if (v == 0xFF) {
                target.write(0x00)
            }
        }

        fun byteOut(target: ByteArrayOutputStream) {
            val temp = (c ushr 19).toInt()
            c = c and 0x7FFFFL
            if (temp > 0xFF) {
                if (buffer >= 0) emitByte(buffer + 1, target)
                while (sc > 0) {
                    target.write(0x00)
                    sc--
                }
                buffer = temp and 0xFF
            } else if (temp == 0xFF) {
                sc++
            } else {
                if (buffer >= 0) emitByte(buffer, target)
                while (sc > 0) {
                    emitByte(0xFF, target)
                    sc--
                }
                buffer = temp
            }
        }

        val stripeBuf = ByteArrayOutputStream(8192)

        fun encodeBit(cx: Int, bit: Int) {
            val st = state[cx]
            val lsz = QM_LSZ[st]
            a -= lsz
            if (bit == mps[cx]) {
                if (a < 0x8000L) {
                    if (a < lsz) {
                        c += a
                        a = lsz.toLong()
                    }
                    state[cx] = QM_NMPS[st]
                    do {
                        a = a shl 1
                        c = c shl 1
                        ct--
                        if (ct == 0) {
                            byteOut(stripeBuf)
                            ct = 8
                        }
                    } while (a < 0x8000L)
                }
            } else {
                if (a >= lsz) {
                    c += a
                    a = lsz.toLong()
                }
                if (QM_SWITCH[st] != 0) mps[cx] = mps[cx] xor 1
                state[cx] = QM_NLPS[st]
                do {
                    a = a shl 1
                    c = c shl 1
                    ct--
                    if (ct == 0) {
                        byteOut(stripeBuf)
                        ct = 8
                    }
                } while (a < 0x8000L)
            }
        }

        fun flushStripe() {
            val t = (c + a - 1L) and 0xFFFF0000L
            c = if (t < c) t + 0x8000L else t
            c = (c shl ct) and 0xFFFFFFFFL
            if ((c and 0xF8000000L) != 0L) {
                if (buffer >= 0) emitByte(buffer + 1, stripeBuf)
                if ((c and 0x7FFF800L) != 0L) {
                    while (sc > 0) {
                        stripeBuf.write(0x00)
                        sc--
                    }
                }
            } else {
                if (buffer >= 0) emitByte(buffer, stripeBuf)
                while (sc > 0) {
                    emitByte(0xFF, stripeBuf)
                    sc--
                }
            }
            if ((c and 0x7FFF800L) != 0L) {
                emitByte(((c ushr 19) and 0xFFL).toInt(), stripeBuf)
                if ((c and 0x7F800L) != 0L) {
                    emitByte(((c ushr 11) and 0xFFL).toInt(), stripeBuf)
                }
            }
            val raw = stripeBuf.toByteArray()
            var end = raw.size
            while (end > 0 && raw[end - 1].toInt() == 0) {
                end--
            }
            out.write(raw, 0, end)
            if (end > 0 && (raw[end - 1].toInt() and 0xFF) == 0xFF) {
                out.write(0x00)
            }
            out.write(0xFF)
            out.write(0x02) // SDNORM
            stripeBuf.reset()

            a = 0x10000L
            c = 0L
            ct = 11
            buffer = -1
            sc = 0
        }

        val padW = width + 8
        var prev1 = IntArray(padW)
        var curr = IntArray(padW)
        var prevLntp = 1

        for (y in 0 until height) {
            curr.fill(0)
            val rowOffset = y * rowBytes
            var identicalToPrev = true
            for (bIdx in 0 until rowBytes) {
                val byteVal = packed[rowOffset + bIdx].toInt() and 0xFF
                if (byteVal != 0) {
                    val baseX = (bIdx shl 3) + 4
                    for (bit in 0 until 8) {
                        val px = (bIdx shl 3) + bit
                        if (px < width) {
                            val v = (byteVal ushr (7 - bit)) and 1
                            curr[baseX + bit] = v
                            if (v != prev1[baseX + bit]) identicalToPrev = false
                        }
                    }
                } else {
                    val baseX = (bIdx shl 3) + 4
                    for (bit in 0 until 8) {
                        if ((bIdx shl 3) + bit < width && prev1[baseX + bit] != 0) {
                            identicalToPrev = false
                            break
                        }
                    }
                }
            }

            // TPBON (ITU-T T.82): prevLntp starts at 1; lntp=0 if identical, 1 if different; slntp = !(lntp ^ prevLntp)
            val lntp = if (identicalToPrev) 0 else 1
            val slntp = if (lntp == prevLntp) 1 else 0
            encodeBit(0x195, slntp)
            prevLntp = lntp

            if (lntp != 0) {
                for (x in 4 until width + 4) {
                    // Exact jbig.c LRLTWO 10-bit context: 6 pixels from prev1[x-3..x+2] + 4 pixels from curr[x-4..x-1]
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

            if ((y + 1) % l0 == 0 || y == height - 1) {
                flushStripe()
            }
        }

        return out.toByteArray()
    }

    internal val QM_LSZ = intArrayOf(
        0x5A1D, 0x2586, 0x1114, 0x080B, 0x03D8, 0x01DA, 0x00E5, 0x006F, 0x0036, 0x001A, 0x000D, 0x0006, 0x0003,
        0x0001, 0x5A7F, 0x3F25, 0x2CF2, 0x207C, 0x17B9, 0x1182, 0x0CEF, 0x09A1, 0x072F, 0x055C, 0x0406, 0x0303,
        0x0240, 0x01B1, 0x0144, 0x00F5, 0x00B7, 0x008A, 0x0068, 0x004E, 0x003B, 0x002C, 0x5AE1, 0x484C, 0x3A0D,
        0x2EF1, 0x261F, 0x1F33, 0x19A8, 0x1518, 0x1177, 0x0E74, 0x0BFB, 0x09F8, 0x0861, 0x0706, 0x05CD, 0x04DE,
        0x040F, 0x0363, 0x02D4, 0x025C, 0x01F8, 0x01A4, 0x0160, 0x0125, 0x00F6, 0x00CB, 0x00AB, 0x008F, 0x5B12,
        0x4D04, 0x412C, 0x37D8, 0x2FE8, 0x293C, 0x2379, 0x1EDF, 0x1AA9, 0x174E, 0x1424, 0x119C, 0x0F6B, 0x0D51,
        0x0BB6, 0x0A40, 0x5832, 0x4D1C, 0x438E, 0x3BDD, 0x34EE, 0x2EAE, 0x299A, 0x2516, 0x5570, 0x4CA9, 0x44D9,
        0x3E22, 0x3824, 0x32B4, 0x2E17, 0x56A8, 0x4F46, 0x47E5, 0x41CF, 0x3C3D, 0x375E, 0x5231, 0x4C0F, 0x4639,
        0x415E, 0x5627, 0x50E7, 0x4B85, 0x5597, 0x504F, 0x5A10, 0x5522, 0x59EB,
    )

    internal val QM_NLPS = intArrayOf(
        1, 14, 16, 18, 20, 23, 25, 28, 30, 33, 35, 9, 10, 12,
        15, 36, 38, 39, 40, 42, 43, 45, 46, 48, 49, 51, 52, 54,
        56, 57, 59, 60, 62, 63, 32, 33, 37, 64, 65, 67, 68, 69,
        70, 72, 73, 74, 75, 77, 78, 79, 48, 50, 50, 51, 52, 53,
        54, 55, 56, 57, 58, 59, 61, 61, 65, 80, 81, 82, 83, 84,
        86, 87, 87, 72, 72, 74, 74, 75, 77, 77, 80, 88, 89, 90,
        91, 92, 93, 86, 88, 95, 96, 97, 99, 99, 93, 95, 101, 102,
        103, 104, 99, 105, 106, 107, 103, 105, 108, 109, 110, 111, 110, 112, 112,
    )

    internal val QM_NMPS = intArrayOf(
        1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 13,
        15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28,
        29, 30, 31, 32, 33, 34, 35, 9, 37, 38, 39, 40, 41, 42,
        43, 44, 45, 46, 47, 48, 49, 50, 51, 52, 53, 54, 55, 56,
        57, 58, 59, 60, 61, 62, 63, 32, 65, 66, 67, 68, 69, 70,
        71, 72, 73, 74, 75, 76, 77, 78, 79, 48, 81, 82, 83, 84,
        85, 86, 87, 71, 89, 90, 91, 92, 93, 94, 86, 96, 97, 98,
        99, 100, 93, 102, 103, 104, 99, 106, 107, 103, 109, 107, 111, 109, 111,
    )

    internal val QM_SWITCH = intArrayOf(
        1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
        1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
        0, 0, 0, 0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0,
        0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
        0, 0, 0, 0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0,
        0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1, 0, 0, 0,
        0, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0, 1, 0, 0,
        0, 0, 0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 1,
    )
}
