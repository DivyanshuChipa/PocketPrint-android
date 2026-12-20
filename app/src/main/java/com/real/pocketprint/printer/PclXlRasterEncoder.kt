package com.real.pocketprint.printer

import android.graphics.Bitmap
import android.graphics.Color
import java.io.ByteArrayOutputStream

/**
 * Pure-Kotlin HP PCL-XL (PCL6) 600 DPI monochrome encoder prepared for
 * HP LaserJet MFP M438nda (pending USB PID confirmation for auto-dispatch).
 */
object PclXlRasterEncoder {
    enum class PclMediaSize(val xlCode: Int, val widthPx600: Int, val heightPx600: Int) {
        A4(0x02, 4960, 7016),
        A3(0x05, 7016, 9920),
        A5(0x10, 3496, 4960),
        LETTER(0x00, 5100, 6600),
        LEGAL(0x01, 5100, 8400),
    }

    private const val STRIP_HEIGHT = 256

    fun encodeFullPage(
        bitmap: Bitmap,
        mediaSize: PclMediaSize = PclMediaSize.A4,
        copies: Int = 1,
    ): ByteArray {
        val targetW = mediaSize.widthPx600
        val targetH = mediaSize.heightPx600
        val scaled = if (bitmap.width != targetW || bitmap.height != targetH) {
            Bitmap.createScaledBitmap(bitmap, targetW, targetH, true)
        } else {
            bitmap
        }

        val out = ByteArrayOutputStream(128 * 1024)
        try {
            val safeCopies = copies.coerceIn(1, 99)
            val pjl = buildString {
                append("\u001B%-12345X@PJL COMMENT PocketPrint PCL XL\r\n")
                append("@PJL SET COPIES=").append(safeCopies).append("\r\n")
                append("@PJL SET COLORMODE=MONO\r\n")
                append("@PJL SET RESOLUTION=600\r\n")
                append("@PJL SET ECONOMODE=OFF\r\n")
                append("@PJL ENTER LANGUAGE = PCLXL\r\n")
            }
            out.write(pjl.toByteArray(Charsets.US_ASCII))
            out.write(") HP-PCL XL;2;0;Comment PocketPrint\n".toByteArray(Charsets.US_ASCII))

            // BeginSession (0x41)
            attrUint16XY(out, 0x89, 600, 600) // UnitsPerMeasure
            attrUbyte(out, 0x86, 0)           // Measure = eInch
            attrUbyte(out, 0x8F, 2)           // ErrorReport = eBackChAndErrPage
            out.write(0x41)

            // OpenDataSource (0x48)
            attrUbyte(out, 0x88, 0)           // SourceType = eDefaultDataSource
            attrUbyte(out, 0x82, 1)           // DataOrg = eBinaryLowByteFirst
            out.write(0x48)

            // BeginPage (0x43)
            attrUbyte(out, 0x28, 0)           // Orientation = ePortraitOrientation
            attrUbyte(out, 0x25, mediaSize.xlCode)
            attrUbyte(out, 0x26, 1)           // MediaSource = eAutoSelect
            out.write(0x43)

            // SetColorSpace (0x6A): eGray = 1
            attrUbyte(out, 0x03, 1)
            out.write(0x6A)

            // SetCursor (0x6B): (0, 0)
            attrUint16XY(out, 0x4C, 0, 0)
            out.write(0x6B)

            // BeginImage (0xB0): 8-bit grayscale, 1:1 600 DPI
            attrUbyte(out, 0x64, 0)           // ColorMapping = eDirectPixel
            attrUbyte(out, 0x62, 2)           // ColorDepth = e8Bit
            attrUint16(out, 0x6C, targetW)    // SourceWidth
            attrUint16(out, 0x6B, targetH)    // SourceHeight
            attrUint16XY(out, 0x67, targetW, targetH) // DestinationSize
            out.write(0xB0)

            val rowPixels = IntArray(targetW)
            val grayRow = ByteArray(targetW)
            val stripRle = ByteArrayOutputStream(targetW * 32)
            var y = 0
            while (y < targetH) {
                val blockHeight = minOf(STRIP_HEIGHT, targetH - y)
                stripRle.reset()
                for (dy in 0 until blockHeight) {
                    scaled.getPixels(rowPixels, 0, targetW, 0, y + dy, targetW, 1)
                    for (x in 0 until targetW) {
                        val px = rowPixels[x]
                        val lum = (0.299f * Color.red(px) + 0.587f * Color.green(px) + 0.114f * Color.blue(px))
                            .toInt()
                            .coerceIn(0, 255)
                        grayRow[x] = lum.toByte()
                    }
                    encodePackBitsRow(grayRow, stripRle)
                }
                val blockBytes = stripRle.toByteArray()

                // ReadImage (0xB1) with eRLECompression (1)
                attrUint16(out, 0x6D, y)             // StartLine
                attrUint16(out, 0x63, blockHeight)   // BlockHeight
                attrUbyte(out, 0x65, 1)              // CompressMode = eRLECompression
                out.write(0xB1)
                out.write(0xFA)                      // dataLength (uint32)
                writeLe32(out, blockBytes.size)
                out.write(blockBytes)

                y += blockHeight
            }

            // EndImage (0xB2), EndPage (0x44), CloseDataSource (0x49), EndSession (0x42)
            out.write(0xB2)
            attrUint16(out, 0x31, safeCopies) // PageCopies
            out.write(0x44)
            out.write(0x49)
            out.write(0x42)
            out.write("\u001B%-12345X".toByteArray(Charsets.US_ASCII))
        } finally {
            if (scaled !== bitmap) scaled.recycle()
        }
        return out.toByteArray()
    }

    private fun encodePackBitsRow(row: ByteArray, out: ByteArrayOutputStream) {
        var i = 0
        val n = row.size
        while (i < n) {
            if (i + 1 < n && row[i] == row[i + 1]) {
                var run = 2
                while (i + run < n && run < 128 && row[i + run] == row[i]) {
                    run++
                }
                out.write((257 - run) and 0xFF)
                out.write(row[i].toInt() and 0xFF)
                i += run
            } else {
                val start = i
                i++
                while (i < n && i - start < 128) {
                    if (i + 1 < n && row[i] == row[i + 1]) break
                    i++
                }
                val count = i - start
                out.write(count - 1)
                out.write(row, start, count)
            }
        }
    }

    private fun attrUbyte(out: ByteArrayOutputStream, attr: Int, value: Int) {
        out.write(0xC0)
        out.write(value and 0xFF)
        out.write(0xF8)
        out.write(attr and 0xFF)
    }

    private fun attrUint16(out: ByteArrayOutputStream, attr: Int, value: Int) {
        out.write(0xC1)
        writeLe16(out, value)
        out.write(0xF8)
        out.write(attr and 0xFF)
    }

    private fun attrUint16XY(out: ByteArrayOutputStream, attr: Int, x: Int, y: Int) {
        out.write(0xD1)
        writeLe16(out, x)
        writeLe16(out, y)
        out.write(0xF8)
        out.write(attr and 0xFF)
    }

    private fun writeLe16(out: ByteArrayOutputStream, v: Int) {
        out.write(v and 0xFF)
        out.write((v ushr 8) and 0xFF)
    }

    private fun writeLe32(out: ByteArrayOutputStream, v: Int) {
        out.write(v and 0xFF)
        out.write((v ushr 8) and 0xFF)
        out.write((v ushr 16) and 0xFF)
        out.write((v ushr 24) and 0xFF)
    }
}
