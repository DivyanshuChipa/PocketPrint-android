package com.real.pocketprint.printer

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.Paint
import android.graphics.Rect
import java.io.ByteArrayOutputStream
import java.util.Arrays
import kotlin.math.roundToInt

enum class PrintQuality { DRAFT, STANDARD, STANDARD_VIVID, PHOTO }

/**
 * Advanced encoder for multi-band full-page raster rendering at 360 DPI (Standard/Photo) and 180 DPI vertical / 360 DPI horizontal (Draft).
 */
object Escp2RasterEncoder {
    const val TEMPLATE_ASSET = "simple_test.prn"
    const val TEST_BITMAP_WIDTH = 2880 // 8 inches printable width at 360 DPI
    const val PHOTO_BITMAP_WIDTH = 1440 // 4 inches at 360 DPI
    const val PHOTO_BITMAP_HEIGHT = 2160 // 6 inches at 360 DPI
    const val A5_BITMAP_WIDTH = 2004 // ~141.4 mm printable width on 148 mm A5, divisible by 4 for clean 501-byte rows
    const val A5_BITMAP_HEIGHT = 2880 // ~203.2 mm printable height on 210 mm A5, exact multiple of 120 band height
    // 2004 × 2880 is chosen because it maintains the calibrated printable-border ratio matching A4's 2880 × 4128, provides byte-aligned width, and has a band-multiple height (not yet hardware-verified on physical A5 paper).
    const val TEST_BITMAP_HEIGHT = 60  // 60 lines per pass matching nozzle rows
    private const val TEMPLATE_RASTER_OFFSET = 65_904

    // ESC ( U 360 DPI resolution setup + ESC U 1
    private val RESOLUTION_STANDARD = byteArrayOf(
        0x1B, 0x28, 0x55, 0x05, 0x00, 0x04, 0x04, 0x04, 0xA0.toByte(), 0x05,
        0x1B, 0x55, 0x01
    )

    // ESC ( U 180 DPI draft setup: pageUnit=8, vertUnit=8, horizUnit=4, base=1440 + ESC U 1
    private val RESOLUTION_DRAFT = byteArrayOf(
        0x1B, 0x28, 0x55, 0x05, 0x00, 0x08, 0x08, 0x04, 0xA0.toByte(), 0x05,
        0x1B, 0x55, 0x01
    )

    private fun le32(value: Int): ByteArray = byteArrayOf(
        (value and 0xFF).toByte(),
        ((value ushr 8) and 0xFF).toByte(),
        ((value ushr 16) and 0xFF).toByte(),
        ((value ushr 24) and 0xFF).toByte(),
    )

    private fun buildPaperSetupCommands(width: Int, isDraft: Boolean): ByteArray {
        val (paperW360, paperH360) = when (width) {
            A5_BITMAP_WIDTH -> 2104 to 2976    // 148.0 x 210.0 mm
            PHOTO_BITMAP_WIDTH -> 1440 to 2160 // 4.0 x 6.0 in
            else -> 2976 to 4196               // A4: 210.0 x 296.1 mm
        }
        val scale = if (isDraft) 2 else 1
        val w = paperW360 / scale
        val h = paperH360 / scale
        val topMargin = 0x2B                 // Exact calibrated 1.9 cm baseline (same as TOP_MARGIN_COMMAND)
        val bottomMargin = h + (198 / scale)

        val out = ByteArrayOutputStream(34)
        out.write(byteArrayOf(0x1B, 0x28, 0x43, 0x04, 0x00))
        out.write(le32(h))
        out.write(byteArrayOf(0x1B, 0x28, 0x63, 0x08, 0x00))
        out.write(le32(topMargin))
        out.write(le32(bottomMargin))
        out.write(byteArrayOf(0x1B, 0x28, 0x53, 0x08, 0x00))
        out.write(le32(w))
        out.write(le32(h))
        return out.toByteArray()
    }

    private fun horizontalResetFor(width: Int): ByteArray {
        val xOffset = when (width) {
            A5_BITMAP_WIDTH -> 448
            PHOTO_BITMAP_WIDTH -> 768
            else -> 0
        }
        return byteArrayOf(
            0x0D.toByte(),
            0x1B, 0x28, 0x24, 0x04, 0x00,
            (xOffset and 0xFF).toByte(),
            ((xOffset ushr 8) and 0xFF).toByte(),
            0x00, 0x00
        )
    }

    private val inkChannelsStandard = listOf(
        InkChannel(0x00, 0, 0),    // Black (K, offset 0)
        InkChannel(0x02, 1, 0),    // Cyan (C, offset 0)
        InkChannel(0x01, 2, -120), // Magenta (M, -120)
        InkChannel(0x04, 3, -240), // Yellow (Y, -240)
    )

    private val inkChannelsDraft = listOf(
        InkChannel(0x00, 0, 0),   // Black (K, offset 0)
        InkChannel(0x02, 1, 0),   // Cyan (C, offset 0)
        InkChannel(0x01, 2, -60), // Magenta (M, -60)
        InkChannel(0x04, 3, -120),// Yellow (Y, -120)
    )

    private val VERTICAL_ADVANCE_PASS1 = byteArrayOf(0x1B, 0x28, 0x76, 0x04, 0x00, 0x03, 0x00, 0x00, 0x00) // dy = 3
    private val VERTICAL_ADVANCE_PASS2 = byteArrayOf(0x1B, 0x28, 0x76, 0x04, 0x00, 0x75, 0x00, 0x00, 0x00) // dy = 117
    private val VERTICAL_ADVANCE_DRAFT = byteArrayOf(0x1B, 0x28, 0x76, 0x04, 0x00, 0x3C, 0x00, 0x00, 0x00) // dy = 60

    fun createColorBarTestBitmap(): Bitmap {
        val bitmap = Bitmap.createBitmap(TEST_BITMAP_WIDTH, TEST_BITMAP_HEIGHT * 4, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)
        val colors = listOf(Color.BLACK, Color.CYAN, Color.MAGENTA, Color.YELLOW)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        val barWidth = 450
        val gap = 120
        val totalWidth = colors.size * barWidth + (colors.size - 1) * gap
        val left = (TEST_BITMAP_WIDTH - totalWidth) / 2
        colors.forEachIndexed { index, color ->
            paint.color = color
            val x = left + index * (barWidth + gap)
            canvas.drawRect(Rect(x, 20, x + barWidth, bitmap.height - 20), paint)
        }
        return bitmap
    }

    /** Encodes a full-page Bitmap into multi-band staggered nozzle offset ESC/P2 raster bytes using the captured template. */
    fun encodeFullPage(
        bitmap: Bitmap,
        capturedTemplate: ByteArray,
        isColor: Boolean = true,
        quality: PrintQuality = PrintQuality.STANDARD,
    ): ByteArray {
        val width = bitmap.width
        val originalHeight = bitmap.height

        // DRAFT PATH (180 DPI vertical, single pass 60 rows, dy = 60, halved offsets K=0, C=0, M=-60, Y=-120, x = 0, start at y = 0)
        if (quality == PrintQuality.DRAFT) {
            require(width == TEST_BITMAP_WIDTH || width == PHOTO_BITMAP_WIDTH || width == A5_BITMAP_WIDTH)
            {
                "Draft width must match A4 ($TEST_BITMAP_WIDTH), A5 ($A5_BITMAP_WIDTH), or 4x6 ($PHOTO_BITMAP_WIDTH)."
            }
            require(capturedTemplate.size > TEMPLATE_RASTER_OFFSET + 54) { "The captured Epson job template is incomplete." }

            val footerStart = findLastSequence(capturedTemplate, byteArrayOf(0x0D, 0x0C, 0x1B, 0x40))
            require(footerStart >= TEMPLATE_RASTER_OFFSET) { "The captured job template has no recognized page/job footer." }
            val footer = capturedTemplate.copyOfRange(footerStart + 1, capturedTemplate.size)

            val rowBytes = (width * BITS_PER_PIXEL + 7) / 8
            require(rowBytes <= 0x7FFF) { "Raster row is too wide for this ESC i command." }

            val paddedHeight = originalHeight + 120
            val paddedPixels = IntArray(width * paddedHeight)
            Arrays.fill(paddedPixels, Color.WHITE)
            bitmap.getPixels(paddedPixels, 0, width, 0, 0, width, originalHeight)

            val hReset = horizontalResetFor(width)
            val output = ByteArrayOutputStream()
            output.write(capturedTemplate, 0, TEMPLATE_RASTER_OFFSET)
            output.write(RESOLUTION_DRAFT)
            output.write(buildPaperSetupCommands(width, isDraft = true))
            output.write(hReset)

            val activeChannels = if (isColor) inkChannelsDraft else inkChannelsDraft.take(1)

            for (y in 0 until originalHeight + 120 step 60) {
                var writtenCount = 0
                activeChannels.forEach { channel ->
                    val channelBaseY = y + channel.offsetDelta
                    val bandRows = 60
                    val bandPixels = IntArray(width * bandRows)
                    for (r in 0 until bandRows) {
                        val srcRow = channelBaseY + r
                        if (srcRow in 0 until originalHeight) {
                            System.arraycopy(paddedPixels, srcRow * width, bandPixels, r * width, width)
                        } else {
                            Arrays.fill(bandPixels, r * width, (r + 1) * width, Color.WHITE)
                        }
                    }

                    val raster = packChannelWithDithering(bandPixels, width, bandRows, rowBytes, channel.component, monochrome = !isColor)
                    if (!isAllWhite(raster)) {
                        if (writtenCount > 0) {
                            output.write(hReset)
                        }
                        output.write(0x1B)
                        output.write(0x69)
                        output.write(channel.commandColor)
                        output.write(COMPRESSION_RLE)
                        output.write(BITS_PER_PIXEL)
                        output.write(rowBytes and 0xFF)
                        output.write((rowBytes ushr 8) and 0xFF)
                        output.write(bandRows and 0xFF)
                        output.write((bandRows ushr 8) and 0xFF)
                        output.write(encodeRle(raster))
                        output.write(CARRIAGE_RETURN)
                        writtenCount++
                    }
                }
                if (y + 60 < originalHeight + 120) {
                    output.write(VERTICAL_ADVANCE_DRAFT)
                    output.write(hReset)
                }
            }
            output.write(footer)
            return output.toByteArray()
        }

        // STANDARD / STANDARD_VIVID / PHOTO paths (360x360 DPI, 2-pass weave, M=-120, Y=-240, start at y = 0)
        require(width == TEST_BITMAP_WIDTH || width == PHOTO_BITMAP_WIDTH || width == A5_BITMAP_WIDTH)
        {
            "Width must be $TEST_BITMAP_WIDTH pixels (A4), $A5_BITMAP_WIDTH pixels (A5), or $PHOTO_BITMAP_WIDTH pixels (4×6) at 360 DPI."
        }
        require(capturedTemplate.size > TEMPLATE_RASTER_OFFSET + 54) { "The captured Epson job template is incomplete." }

        val footerStart = findLastSequence(capturedTemplate, byteArrayOf(0x0D, 0x0C, 0x1B, 0x40))
        require(footerStart >= TEMPLATE_RASTER_OFFSET) { "The captured job template has no recognized page/job footer." }
        val footer = capturedTemplate.copyOfRange(footerStart + 1, capturedTemplate.size)

        val rowBytes = (width * BITS_PER_PIXEL + 7) / 8
        require(rowBytes <= 0x7FFF) { "Raster row is too wide for this ESC i command." }

        val paddedHeight = originalHeight + 240
        val paddedPixels = IntArray(width * paddedHeight)
        Arrays.fill(paddedPixels, Color.WHITE)
        bitmap.getPixels(paddedPixels, 0, width, 0, 0, width, originalHeight)
        if (isColor && quality == PrintQuality.STANDARD_VIVID) {
            val saturation = ColorMatrix().apply { setSaturation(1.25f) }.getArray()
            for (index in 0 until width * originalHeight) {
                val px = paddedPixels[index]
                if (Color.red(px) >= 250 && Color.green(px) >= 250 && Color.blue(px) >= 250) {
                    paddedPixels[index] = Color.WHITE
                } else {
                    paddedPixels[index] = applyColorMatrix(px, saturation)
                }
            }
        }

        val hReset = horizontalResetFor(width)
        val output = ByteArrayOutputStream()
        output.write(capturedTemplate, 0, TEMPLATE_RASTER_OFFSET)
        output.write(RESOLUTION_STANDARD)
        output.write(buildPaperSetupCommands(width, isDraft = false))
        output.write(hReset)

        for (y in 0 until originalHeight + 240 step 120) {
            // --- PASS 1: Even rows (0, 2, 4, ... 58) ---
            var pass1WrittenCount = 0
            (if (isColor) inkChannelsStandard else inkChannelsStandard.take(1)).forEach { channel ->
                val channelBaseY = y + channel.offsetDelta
                val pass1Rows = 60
                val pass1Pixels = IntArray(width * pass1Rows)
                for (r in 0 until pass1Rows) {
                    val srcRow = channelBaseY + (r * 2)
                    if (srcRow in 0 until originalHeight) {
                        System.arraycopy(paddedPixels, srcRow * width, pass1Pixels, r * width, width)
                    } else {
                        Arrays.fill(pass1Pixels, r * width, (r + 1) * width, Color.WHITE)
                    }
                }

                val raster = packChannelWithDithering(pass1Pixels, width, pass1Rows, rowBytes, channel.component, monochrome = !isColor)
                if (!isAllWhite(raster)) {
                    if (pass1WrittenCount > 0) {
                        output.write(hReset)
                    }
                    output.write(0x1B)
                    output.write(0x69)
                    output.write(channel.commandColor)
                    output.write(COMPRESSION_RLE)
                    output.write(BITS_PER_PIXEL)
                    output.write(rowBytes and 0xFF)
                    output.write((rowBytes ushr 8) and 0xFF)
                    output.write(pass1Rows and 0xFF)
                    output.write((pass1Rows ushr 8) and 0xFF)
                    output.write(encodeRle(raster))
                    output.write(CARRIAGE_RETURN)
                    pass1WrittenCount++
                }
            }
            output.write(VERTICAL_ADVANCE_PASS1)
            output.write(hReset)

            // --- PASS 2: Odd rows (1, 3, 5, ... 59) ---
            var pass2WrittenCount = 0
            (if (isColor) inkChannelsStandard else inkChannelsStandard.take(1)).forEach { channel ->
                val channelBaseY = y + channel.offsetDelta
                val pass2Rows = 60
                val pass2Pixels = IntArray(width * pass2Rows)
                for (r in 0 until pass2Rows) {
                    val srcRow = channelBaseY + (r * 2) + 1
                    if (srcRow in 0 until originalHeight) {
                        System.arraycopy(paddedPixels, srcRow * width, pass2Pixels, r * width, width)
                    } else {
                        Arrays.fill(pass2Pixels, r * width, (r + 1) * width, Color.WHITE)
                    }
                }

                val raster = packChannelWithDithering(pass2Pixels, width, pass2Rows, rowBytes, channel.component, monochrome = !isColor)
                if (!isAllWhite(raster)) {
                    if (pass2WrittenCount > 0) {
                        output.write(hReset)
                    }
                    output.write(0x1B)
                    output.write(0x69)
                    output.write(channel.commandColor)
                    output.write(COMPRESSION_RLE)
                    output.write(BITS_PER_PIXEL)
                    output.write(rowBytes and 0xFF)
                    output.write((rowBytes ushr 8) and 0xFF)
                    output.write(pass2Rows and 0xFF)
                    output.write((pass2Rows ushr 8) and 0xFF)
                    output.write(encodeRle(raster))
                    output.write(CARRIAGE_RETURN)
                    pass2WrittenCount++
                }
            }

            if (y + 120 < originalHeight + 240) {
                output.write(VERTICAL_ADVANCE_PASS2)
                output.write(hReset)
            }
        }

        output.write(footer)
        return output.toByteArray()
    }

    /** Builds a single-band test job using the fixed captured job envelope (backwards compatible). */
    fun encodeSingleBand(bitmap: Bitmap, capturedTemplate: ByteArray): ByteArray {
        return encodeFullPage(bitmap, capturedTemplate, true, PrintQuality.STANDARD)
    }

    private fun isAllWhite(raster: ByteArray): Boolean {
        for (b in raster) {
            if (b.toInt() != 0) return false
        }
        return true
    }

    private fun applyColorMatrix(color: Int, matrix: FloatArray): Int {
        val red = Color.red(color).toFloat()
        val green = Color.green(color).toFloat()
        val blue = Color.blue(color).toFloat()
        val alpha = Color.alpha(color).toFloat()

        fun channel(row: Int): Int = (
            matrix[row] * red + matrix[row + 1] * green + matrix[row + 2] * blue +
                matrix[row + 3] * alpha + matrix[row + 4]
            ).roundToInt().coerceIn(0, 255)

        return Color.argb(alpha.roundToInt().coerceIn(0, 255), channel(0), channel(5), channel(10))
    }

    private fun packChannelWithDithering(
        pixels: IntArray,
        width: Int,
        height: Int,
        rowBytes: Int,
        component: Int,
        monochrome: Boolean,
    ): ByteArray {
        val buffer = FloatArray(width * height)
        for (i in pixels.indices) {
            val color = pixels[i]
            buffer[i] = if (monochrome) {
                val luminance = 0.299f * Color.red(color) + 0.587f * Color.green(color) + 0.114f * Color.blue(color)
                (255f - luminance).coerceIn(0f, 255f)
            } else {
                cmykCoverage(color, component).toFloat()
            }
        }

        val output = ByteArray(rowBytes * height)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val idx = y * width + x
                val oldVal = buffer[idx].coerceIn(0f, 255f)
                val level = when {
                    oldVal < 42.5f -> 0
                    oldVal < 127.5f -> 1
                    oldVal < 212.5f -> 2
                    else -> 3
                }
                val newVal = level * 85f
                val error = oldVal - newVal

                val byteIndex = y * rowBytes + x / PIXELS_PER_BYTE
                val shift = 6 - (x % PIXELS_PER_BYTE) * BITS_PER_PIXEL
                output[byteIndex] = (output[byteIndex].toInt() or (level shl shift)).toByte()

                if (x + 1 < width) {
                    buffer[idx + 1] += error * 7f / 16f
                }
                if (y + 1 < height) {
                    if (x > 0) {
                        buffer[(y + 1) * width + (x - 1)] += error * 3f / 16f
                    }
                    buffer[(y + 1) * width + x] += error * 5f / 16f
                    if (x + 1 < width) {
                        buffer[(y + 1) * width + (x + 1)] += error * 1f / 16f
                    }
                }
            }
        }
        return output
    }

    private fun cmykCoverage(color: Int, component: Int): Int {
        val red = Color.red(color)
        val green = Color.green(color)
        val blue = Color.blue(color)
        val black = 255 - maxOf(red, green, blue)
        if (component == 0) return black
        if (black == 255) return 0
        val denominator = 255 - black
        val cyan = (255 - red - black) * 255 / denominator
        val magenta = (255 - green - black) * 255 / denominator
        val yellow = (255 - blue - black) * 255 / denominator
        return when (component) {
            1 -> cyan.coerceIn(0, 255)
            2 -> magenta.coerceIn(0, 255)
            3 -> yellow.coerceIn(0, 255)
            else -> 0
        }
    }

    private fun encodeRle(input: ByteArray): ByteArray {
        val output = ByteArrayOutputStream(input.size)
        var index = 0
        while (index < input.size) {
            var runLength = repeatedLength(input, index)
            if (runLength >= MIN_REPEAT) {
                runLength = runLength.coerceAtMost(MAX_REPEAT)
                output.write(257 - runLength)
                output.write(input[index].toInt() and 0xFF)
                index += runLength
                continue
            }

            val literalStart = index
            index++
            while (index < input.size && index - literalStart < MAX_LITERAL) {
                if (repeatedLength(input, index) >= MIN_REPEAT) break
                index++
            }
            val literalLength = index - literalStart
            output.write(literalLength - 1)
            output.write(input, literalStart, literalLength)
        }
        return output.toByteArray()
    }

    private fun repeatedLength(input: ByteArray, start: Int): Int {
        var end = start + 1
        while (end < input.size && input[end] == input[start] && end - start < MAX_REPEAT) end++
        return end - start
    }

    private fun findLastSequence(input: ByteArray, sequence: ByteArray): Int {
        for (start in input.size - sequence.size downTo 0) {
            var matches = true
            for (index in sequence.indices) {
                if (input[start + index] != sequence[index]) {
                    matches = false
                    break
                }
            }
            if (matches) return start
        }
        return -1
    }

    private data class InkChannel(val commandColor: Int, val component: Int, val offsetDelta: Int)

    private const val BITS_PER_PIXEL = 2
    private const val PIXELS_PER_BYTE = 4
    private const val COMPRESSION_RLE = 1
    private const val CARRIAGE_RETURN = 0x0D
    private const val MIN_REPEAT = 3
    private const val MAX_REPEAT = 128
    private const val MAX_LITERAL = 128
}
