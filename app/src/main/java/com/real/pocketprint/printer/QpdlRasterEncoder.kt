package com.real.pocketprint.printer

import android.graphics.Bitmap
import android.graphics.Color
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets

/**
 * Pure-Kotlin Samsung QPDL (SPL) 600 DPI 1-bit monochrome encoder
 * for HP Laser MFP 1188a / 1136–1139 series (VID 0x03F0, PID 0x079E, Interface 1, Bulk OUT 0x02).
 *
 * Protocol findings documented in HP_1188_QPDL_FINDINGS.md (verified against hp 1188prn.prn):
 * - PJL wrapper: @PJL ENTER LANGUAGE = QPDL ... \x1b%-12345X
 * - Raster: 4864 x 6912 (54 bands x 128 rows, 608 bytes/row, 77,824 bytes/band).
 * - CRITICAL polarity: 0xFF = white (bit 1), 0x00 = black (bit 0) — inverse of JBIG1.
 * - Compression comp = 0x12: 12-bit MSB-first LZW (dict 0..255, nextCode 256, freeze at 4096)
 *   with magic EF CD AB 29, u32le stream length, and u32be checksum = sum(payload[:-4]).
 */
object QpdlRasterEncoder {
    const val A4_WIDTH_PX = 4864
    const val A4_HEIGHT_PX = 6912
    private const val BAND_LINES = 128
    private const val ROW_BYTES = (A4_WIDTH_PX + 7) / 8
    private const val MAX_LZW_CODES = 4096

    private val PJL_TRAILER = "\u001B%-12345X".toByteArray(StandardCharsets.US_ASCII)

    fun newDocument(copies: Int = 1): DocumentBuilder = DocumentBuilder(copies.coerceIn(1, 99))

    /** Single-page convenience wrapper matching XqxRasterEncoder / PantumPlEncoder. */
    fun encodeFullPage(bitmap: Bitmap, copies: Int = 1): ByteArray =
        newDocument(copies).apply { addPage(bitmap) }.finish()

    /** Builds one QPDL document incrementally, retaining one source bitmap at a time. */
    class DocumentBuilder internal constructor(private val copies: Int) {
        private val pages = ArrayList<ByteArray>()
        private var finished = false

        fun addPage(bitmap: Bitmap) {
            check(!finished) { "Cannot add a page after the QPDL document is finished." }
            val scaled = if (bitmap.width != A4_WIDTH_PX || bitmap.height != A4_HEIGHT_PX) {
                Bitmap.createScaledBitmap(bitmap, A4_WIDTH_PX, A4_HEIGHT_PX, true)
            } else {
                bitmap
            }
            val packed = try {
                bitmapTo1BitInvertedDithered(scaled)
            } finally {
                if (scaled !== bitmap) scaled.recycle()
            }
            pages.add(encodePageBands(packed))
        }

        fun finish(): ByteArray {
            check(!finished) { "QPDL document has already been finished." }
            check(pages.isNotEmpty()) { "Cannot finish a QPDL document without pages." }
            finished = true

            val out = ByteArrayOutputStream(pages.sumOf { it.size } + 512)
            val pjlHeader = (
                "\u001B%-12345X@PJL SET COPIES=$copies\r\n" +
                    "@PJL SET COLORMODE=MONO\r\n" +
                    "@PJL SET RESOLUTION=600\r\n" +
                    "@PJL SET IMAGEQUALITY=0\r\n" +
                    "@PJL SET DUPLEX=OFF\r\n" +
                    "@PJL SET PAPERTYPE=OFF\r\n" +
                    "@PJL SET BANNERSHEET=OFF\r\n" +
                    "@PJL SET TIMESTAMP=OFF\r\n" +
                    "@PJL SET ECONOMODE=OFF\r\n" +
                    "@PJL SET ALTITUDE=NORMAL\r\n" +
                    "@PJL SET XIGNOREFF=OFF\r\n" +
                    "@PJL SET EDGEENHANCE=NORMAL\r\n" +
                    "@PJL ENTER LANGUAGE = QPDL\r\n"
                ).toByteArray(StandardCharsets.US_ASCII)
            out.write(pjlHeader)

            pages.forEachIndexed { pageIndex, pageBands ->
                val isLastPage = pageIndex == pages.lastIndex
                // 0x00 Begin Page (17 bytes): 600 DPI, A4 (0x09B0 x 0x0DB3 in 300-DPI units)
                val beginPage = byteArrayOf(
                    0x00, 0x06,
                    ((copies ushr 8) and 0xFF).toByte(), (copies and 0xFF).toByte(),
                    0x02, 0x09, 0xB0.toByte(), 0x0D, 0xB3.toByte(),
                    0x01, 0x00, 0x00, 0x00, 0x00, 0x03, 0x01, 0x06,
                )
                out.write(beginPage)
                out.write(pageBands)

                // 0x14 End-of-Page sub-records (exact hp 1188prn.prn structure)
                if (isLastPage) {
                    out.write(byteArrayOf(0x14, 0x10, 0x18, 0x08, -1, -1, -1, -1, -1, -1, -1, -1))
                    out.write(byteArrayOf(0x14, 0x11, 0x16, 0x03, -1, -1, -1))
                } else {
                    out.write(byteArrayOf(0x14, 0x10, 0x18, 0x08, 0x01, 0x65, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00))
                    out.write(byteArrayOf(0x14, 0x11, 0x16, 0x03, 0x01, 0x00, 0x01))
                }
                out.write(byteArrayOf(0x14, 0x12, 0x12, 0x02, 0x00, 0x00))

                // 0x01 End Page
                out.write(byteArrayOf(0x01, 0x00, 0x01))
            }

            // 0x09 End Doc + PJL trailer
            out.write(0x09)
            out.write(PJL_TRAILER)
            return out.toByteArray()
        }
    }

    private fun encodePageBands(packed: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(160 * 1024)
        var bandNum = 0
        var yStart = 0
        while (yStart < A4_HEIGHT_PX) {
            val bandHeight = minOf(BAND_LINES, A4_HEIGHT_PX - yStart)
            val byteStart = yStart * ROW_BYTES
            val byteLen = bandHeight * ROW_BYTES
            val lzw = encodeLzw12(packed, byteStart, byteLen)
            val payloadLen = 8 + lzw.size + 4

            // 0x0C Band Header (11 bytes)
            out.write(0x0C)
            out.write(bandNum and 0xFF)
            writeBe16(out, A4_WIDTH_PX)
            writeBe16(out, bandHeight)
            out.write(0x12) // 12-bit MSB-first LZW
            writeBe32(out, payloadLen)

            // Payload: magic EF CD AB 29 + sublen u32le + LZW stream + checksum u32be
            val header = byteArrayOf(
                0xEF.toByte(), 0xCD.toByte(), 0xAB.toByte(), 0x29,
                (lzw.size and 0xFF).toByte(),
                ((lzw.size ushr 8) and 0xFF).toByte(),
                ((lzw.size ushr 16) and 0xFF).toByte(),
                ((lzw.size ushr 24) and 0xFF).toByte(),
            )
            var sum = 0L
            for (b in header) sum += (b.toInt() and 0xFF)
            for (b in lzw) sum += (b.toInt() and 0xFF)

            out.write(header)
            out.write(lzw)
            writeBe32(out, (sum and 0xFFFFFFFFL).toInt())

            yStart += bandHeight
            bandNum++
        }
        return out.toByteArray()
    }

    /**
     * Standard 12-bit MSB-first LZW encoder (dict 0..255, nextCode = 256, freeze at 4096).
     * Uses a flat open-addressed/array trie (next[code * 256 + byte]) — zero allocations per byte!
     */
    internal fun encodeLzw12(src: ByteArray, offset: Int, length: Int): ByteArray {
        val codes = IntArray(length + 1)
        var codeCount = 0

        // Fast array-based trie: table[parent * 256 + byte] = childCode (0 means empty).
        // Since codes 0..255 are single bytes, childCode is always >= 256.
        val table = IntArray(MAX_LZW_CODES * 256)
        var nextCode = 256

        if (length > 0) {
            var prefix = src[offset].toInt() and 0xFF
            for (i in 1 until length) {
                val b = src[offset + i].toInt() and 0xFF
                val idx = (prefix shl 8) or b
                val child = table[idx]
                if (child != 0) {
                    prefix = child
                } else {
                    codes[codeCount++] = prefix
                    if (nextCode < MAX_LZW_CODES) {
                        table[idx] = nextCode++
                    }
                    prefix = b
                }
            }
            codes[codeCount++] = prefix
        }

        // Pad odd code count with trailing 0x000 so stream length is always a multiple of 3 bytes
        // (matches all 8 comp=0x12 bands in hp 1188prn.prn and hp 118.prn).
        if ((codeCount and 1) != 0) {
            codes[codeCount++] = 0
        }

        // Pack 12-bit codes MSB-first into exact 3-byte pairs.
        val outLen = (codeCount * 3) / 2
        val out = ByteArray(outLen)
        var outPos = 0
        var i = 0
        while (i < codeCount) {
            val c0 = codes[i]
            out[outPos++] = (c0 ushr 4).toByte()
            if (i + 1 < codeCount) {
                val c1 = codes[i + 1]
                out[outPos++] = (((c0 and 0x0F) shl 4) or (c1 ushr 8)).toByte()
                out[outPos++] = (c1 and 0xFF).toByte()
            } else {
                out[outPos++] = ((c0 and 0x0F) shl 4).toByte()
            }
            i += 2
        }
        return out
    }

    /**
     * Floyd–Steinberg 1-bit dithering with QPDL polarity:
     * 0xFF (bit 1) = white, 0x00 (bit 0) = black.
     */
    private fun bitmapTo1BitInvertedDithered(bitmap: Bitmap): ByteArray {
        val w = bitmap.width
        val h = bitmap.height
        val pixels = IntArray(w)
        var errCurr = FloatArray(w)
        var errNext = FloatArray(w)
        val packed = ByteArray(ROW_BYTES * A4_HEIGHT_PX) { 0xFF.toByte() }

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
                    packed[byteIndex] = (packed[byteIndex].toInt() and (0x80 ushr (x and 7)).inv()).toByte()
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

    private fun writeBe16(out: ByteArrayOutputStream, value: Int) {
        out.write((value ushr 8) and 0xFF)
        out.write(value and 0xFF)
    }

    private fun writeBe32(out: ByteArrayOutputStream, value: Int) {
        out.write((value ushr 24) and 0xFF)
        out.write((value ushr 16) and 0xFF)
        out.write((value ushr 8) and 0xFF)
        out.write(value and 0xFF)
    }
}
