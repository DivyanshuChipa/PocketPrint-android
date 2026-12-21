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

enum class PrintQuality { DRAFT, STANDARD, STANDARD_VIVID, PHOTO, PHOTO_ULTRA }

/**
 * Advanced encoder for multi-band full-page raster rendering at 360 DPI (Standard/Photo) and 180 DPI vertical / 360 DPI horizontal (Draft).
 */
object Escp2RasterEncoder {
    const val TEMPLATE_ASSET = "simple_test.prn"
    const val TEST_BITMAP_WIDTH = PaperProfiles.A4_RASTER_WIDTH
    const val A5_BITMAP_WIDTH = PaperProfiles.A5_RASTER_WIDTH
    const val A5_BITMAP_HEIGHT = PaperProfiles.A5_STANDARD_HEIGHT
    const val A6_BITMAP_WIDTH = PaperProfiles.A6_RASTER_WIDTH
    const val A6_BITMAP_HEIGHT = PaperProfiles.A6_STANDARD_HEIGHT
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

    // ESC ( U 720x720 DPI photo ultra setup: pageUnit=2, vertUnit=2, horizUnit=2, base=1440 + ESC U 1
    private val RESOLUTION_PHOTO_ULTRA = byteArrayOf(
        0x1B, 0x28, 0x55, 0x05, 0x00, 0x02, 0x02, 0x02, 0xA0.toByte(), 0x05,
        0x1B, 0x55, 0x01
    )

    private fun le32(value: Int): ByteArray = byteArrayOf(
        (value and 0xFF).toByte(),
        ((value ushr 8) and 0xFF).toByte(),
        ((value ushr 16) and 0xFF).toByte(),
        ((value ushr 24) and 0xFF).toByte(),
    )

    private fun prepareTemplateHeader(capturedTemplate: ByteArray, width: Int): ByteArray {
        val header = capturedTemplate.copyOfRange(0, TEMPLATE_RASTER_OFFSET)
        val sig = byteArrayOf(0x1B, 0x28, 0x76, 0x04, 0x00)
        val pos = findLastSequence(header, sig)
        if (pos >= 0 && pos + 9 <= header.size) {
            val currentDy = (header[pos + 5].toInt() and 0xFF) or
                ((header[pos + 6].toInt() and 0xFF) shl 8) or
                ((header[pos + 7].toInt() and 0xFF) shl 16) or
                ((header[pos + 8].toInt() and 0xFF) shl 24)
            // A4: shift up ~1.9 cm (390 -> 120) to reduce the measured 3.0 cm top gap to ~1.1 cm.
            // A5/A6: keep the existing hardware-validated -198 offset.
            val reduction = if (width == TEST_BITMAP_WIDTH) 270 else 198
            val newDy = (currentDy - reduction).coerceAtLeast(24)
            val patched = le32(newDy)
            System.arraycopy(patched, 0, header, pos + 5, 4)
        }
        return header
    }

    private fun buildPaperSetupCommands(width: Int, isDraft: Boolean, isPhotoUltra: Boolean = false): ByteArray {
        val profile = PaperProfiles.fromRasterWidth(width)
        val paperW360 = profile.pageWidthAt360Dpi
        val paperH360 = profile.pageHeightAt360Dpi
        val w = if (isDraft) paperW360 / 2 else if (isPhotoUltra) paperW360 * 2 else paperW360
        val h = if (isDraft) paperH360 / 2 else if (isPhotoUltra) paperH360 * 2 else paperH360
        val topMargin = if (isDraft) profile.topMarginUnits / 2 else if (isPhotoUltra) profile.topMarginUnits * 2 else profile.topMarginUnits
        val bottomMargin = h + (if (isDraft) profile.bottomMarginExtraAt360Dpi / 2 else if (isPhotoUltra) profile.bottomMarginExtraAt360Dpi * 2 else profile.bottomMarginExtraAt360Dpi)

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

    private fun horizontalResetFor(width: Int, multiplier: Float = 1f): ByteArray {
        val xOffset = (PaperProfiles.fromRasterWidth(width).horizontalResetUnits * multiplier).toInt()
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

    private val inkChannelsPhotoUltra = listOf(
        InkChannel(0x02, 1, 0),    // Cyan (C, offset 0)
        InkChannel(0x01, 2, -230), // Magenta (M, -230 at 720 DPI from a6_glossy.prn)
        InkChannel(0x04, 3, -459), // Yellow (Y, -459 at 720 DPI from a6_glossy.prn)
    )

    private val VERTICAL_ADVANCE_PASS1 = byteArrayOf(0x1B, 0x28, 0x76, 0x04, 0x00, 0x03, 0x00, 0x00, 0x00) // dy = 3
    private val VERTICAL_ADVANCE_PASS2 = byteArrayOf(0x1B, 0x28, 0x76, 0x04, 0x00, 0x75, 0x00, 0x00, 0x00) // dy = 117
    private val VERTICAL_ADVANCE_DRAFT = byteArrayOf(0x1B, 0x28, 0x76, 0x04, 0x00, 0x3C, 0x00, 0x00, 0x00) // dy = 60
    private val VERTICAL_ADVANCE_PHOTO_26 = byteArrayOf(0x1B, 0x28, 0x76, 0x04, 0x00, 0x1A, 0x00, 0x00, 0x00) // dy = 26
    private val VERTICAL_ADVANCE_PHOTO_25 = byteArrayOf(0x1B, 0x28, 0x76, 0x04, 0x00, 0x19, 0x00, 0x00, 0x00) // dy = 25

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

        // DRAFT PATH (180 DPI vertical, single pass 60 rows, dy = 60, halved offsets; horizontal reset is profile-specific).
        if (quality == PrintQuality.DRAFT) {
            require(width in supportedRasterWidths)
            {
                "Draft width must match a supported A4, A5, or A6 paper profile."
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
            output.write(prepareTemplateHeader(capturedTemplate, width))
            output.write(RESOLUTION_DRAFT)
            output.write(buildPaperSetupCommands(width, isDraft = true))
            output.write(hReset)

            val activeChannels = if (isColor) inkChannelsDraft else inkChannelsDraft.take(1)

            for (y in 0 until originalHeight step 60) {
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

        if (quality == PrintQuality.PHOTO_ULTRA) {
            require(width in supportedRasterWidths) {
                "Bitmap width must match a supported A4, A5, or A6 paper profile at 360 DPI."
            }
            require(capturedTemplate.size > TEMPLATE_RASTER_OFFSET + 54) { "The captured Epson job template is incomplete." }
            val footerStart = findLastSequence(capturedTemplate, byteArrayOf(0x0D, 0x0C, 0x1B, 0x40))
            require(footerStart >= TEMPLATE_RASTER_OFFSET) { "The captured job template has no recognized page/job footer." }
            val footer = capturedTemplate.copyOfRange(footerStart + 1, capturedTemplate.size)

            val photoWidth = width
            val photoHeight = originalHeight * 2
            val scaledBitmap = Bitmap.createScaledBitmap(bitmap, photoWidth, photoHeight, true)
            val rowBytes = (photoWidth * BITS_PER_PIXEL + 7) / 8
            require(rowBytes <= 0x7FFF) { "Raster row is too wide for this ESC i command." }

            val paddedHeight = photoHeight + 480
            val paddedPixels = IntArray(photoWidth * paddedHeight)
            Arrays.fill(paddedPixels, Color.WHITE)
            scaledBitmap.getPixels(paddedPixels, 0, photoWidth, 0, 0, photoWidth, photoHeight)
            if (scaledBitmap !== bitmap) scaledBitmap.recycle()

            val hReset = horizontalResetFor(width, multiplier = 2.04f) //ider thoda her fer ker sakte ho mm acuracy lane keliye kis ai  horizontal mai baby
            val output = ByteArrayOutputStream()
            output.write(prepareTemplateHeader(capturedTemplate, width))
            output.write(RESOLUTION_PHOTO_ULTRA)
            output.write(buildPaperSetupCommands(width, isDraft = false, isPhotoUltra = true))
            output.write(byteArrayOf(0x1B, 0x28, 0x6D, 0x01, 0x00, 0x52)) // ESC ( m: Photo Glossy Media
            output.write(byteArrayOf(0x1B, 0x28, 0x65, 0x02, 0x00, 0x00, 0x12)) // ESC ( e: Photo Droplets
            output.write(hReset)

            val activeChannels = if (isColor) inkChannelsPhotoUltra else inkChannelsStandard.take(1)
            val bandRows = 59
            var y = 0
            var stepToggle = false
            while (y < photoHeight + 460) {
                var writtenCount = 0
                activeChannels.forEach { channel ->
                    val channelBaseY = y + channel.offsetDelta
                    val bandPixels = IntArray(photoWidth * bandRows)
                    for (r in 0 until bandRows) {
                        val srcRow = channelBaseY + (r * 4) // 1/180 in nozzle pitch = 4 rows at 720 DPI
                        if (srcRow in 0 until photoHeight) {
                            System.arraycopy(paddedPixels, srcRow * photoWidth, bandPixels, r * photoWidth, photoWidth)
                        } else {
                            Arrays.fill(bandPixels, r * photoWidth, (r + 1) * photoWidth, Color.WHITE)
                        }
                    }

                    val raster = packChannelWithDithering(
                        bandPixels,
                        photoWidth,
                        bandRows,
                        rowBytes,
                        channel.component,
                        monochrome = !isColor,
                        usePureCmy = isColor,
                        densityScale = 0.55f,
                    )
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
                val step = if (stepToggle) 25 else 26
                if (y + step < photoHeight + 480) {
                    output.write(if (stepToggle) VERTICAL_ADVANCE_PHOTO_25 else VERTICAL_ADVANCE_PHOTO_26)
                    output.write(hReset)
                }
                y += step
                stepToggle = !stepToggle
            }
            output.write(footer)
            return output.toByteArray()
        }

        // STANDARD / STANDARD_VIVID / PHOTO paths (360x360 DPI, 2-pass weave, M=-120, Y=-240; horizontal reset is profile-specific).
        require(width in supportedRasterWidths)
        {
            "Bitmap width must match a supported A4, A5, or A6 paper profile at 360 DPI."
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
        if (isColor && (quality == PrintQuality.STANDARD_VIVID || quality == PrintQuality.PHOTO)) {
            val boost = if (quality == PrintQuality.STANDARD_VIVID) 1.25f else 1.15f
            val saturation = ColorMatrix().apply { setSaturation(boost) }.getArray()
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
        output.write(prepareTemplateHeader(capturedTemplate, width))
        output.write(RESOLUTION_STANDARD)
        output.write(buildPaperSetupCommands(width, isDraft = false))
        if (quality == PrintQuality.PHOTO) {
            output.write(byteArrayOf(0x1B, 0x28, 0x6D, 0x01, 0x00, 0x52)) // ESC ( m: Photo Glossy Media
            output.write(byteArrayOf(0x1B, 0x28, 0x65, 0x02, 0x00, 0x00, 0x12)) // ESC ( e: Fine Photo Droplets
        }
        output.write(hReset)

        for (y in 0 until originalHeight step 120) {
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
        usePureCmy: Boolean = false,
        densityScale: Float = 1f,
    ): ByteArray {
        val buffer = FloatArray(width * height)
        for (i in pixels.indices) {
            val color = pixels[i]
            buffer[i] = when {
                monochrome -> {
                    val luminance = 0.299f * Color.red(color) + 0.587f * Color.green(color) + 0.114f * Color.blue(color)
                    ((255f - luminance) * densityScale).coerceIn(0f, 255f)
                }
                usePureCmy -> {
                    val raw = when (component) {
                        1 -> 255 - Color.red(color)
                        2 -> 255 - Color.green(color)
                        3 -> 255 - Color.blue(color)
                        else -> 0
                    }
                    (raw * densityScale).coerceIn(0f, 255f)
                }
                else -> (cmykCoverage(color, component) * densityScale).coerceIn(0f, 255f)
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

    private val supportedRasterWidths = PaperProfiles.all.map { it.rasterWidthPx }.toSet()

    private const val BITS_PER_PIXEL = 2
    private const val PIXELS_PER_BYTE = 4
    private const val COMPRESSION_RLE = 1
    private const val CARRIAGE_RETURN = 0x0D
    private const val MIN_REPEAT = 3
    private const val MAX_REPEAT = 128
    private const val MAX_LITERAL = 128
}
