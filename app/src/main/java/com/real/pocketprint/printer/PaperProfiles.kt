package com.real.pocketprint.printer

/**
 * Paper-specific geometry used by preview, USB raster rendering, and ESC/P2 page setup.
 * Raster dimensions describe the app's printable canvas, not the full sheet dimensions.
 */
data class PaperProfile(
    val label: String,
    val paperWidthMm: Float,
    val paperHeightMm: Float,
    val rasterWidthPx: Int,
    val standardRasterHeightPx: Int,
    val draftRasterHeightPx: Int,
    val pageWidthAt360Dpi: Int,
    val pageHeightAt360Dpi: Int,
    /** Horizontal ESC($ position in this app's configured ESC(U) horizontal units. */
    val horizontalResetUnits: Int,
    val topMarginUnits: Int,
    val bottomMarginExtraAt360Dpi: Int = 198,
    val hardwareValidated: Boolean,
)

object PaperProfiles {
    const val A4_RASTER_WIDTH = 2880
    const val A4_STANDARD_HEIGHT = 4128
    const val A4_DRAFT_HEIGHT = 2064
    const val A5_RASTER_WIDTH = 2004
    const val A5_STANDARD_HEIGHT = 2880
    const val A5_DRAFT_HEIGHT = 1440
    const val A6_RASTER_WIDTH = 1420
    const val A6_STANDARD_HEIGHT = 2030
    const val A6_DRAFT_HEIGHT = 1015

    val A4 = PaperProfile(
        label = "A4",
        paperWidthMm = 210f,
        paperHeightMm = 297f,
        rasterWidthPx = A4_RASTER_WIDTH,
        standardRasterHeightPx = A4_STANDARD_HEIGHT,
        draftRasterHeightPx = A4_DRAFT_HEIGHT,
        pageWidthAt360Dpi = 2976,
        pageHeightAt360Dpi = 4196,
        horizontalResetUnits = 0,
        topMarginUnits = 0x2B,
        hardwareValidated = true,
    )

    val A5 = PaperProfile(
        label = "A5",
        paperWidthMm = 148f,
        paperHeightMm = 210f,
        rasterWidthPx = A5_RASTER_WIDTH,
        standardRasterHeightPx = A5_STANDARD_HEIGHT,
        draftRasterHeightPx = A5_DRAFT_HEIGHT,
        pageWidthAt360Dpi = 2098,
        pageHeightAt360Dpi = 2976,
        horizontalResetUnits = 448,
        topMarginUnits = -358, // 0xFFFFFE9A from Windows a5_std.prn
        hardwareValidated = true,
    )

    val A6 = PaperProfile(
        label = "A6",
        paperWidthMm = 105f,
        paperHeightMm = 148f,
        rasterWidthPx = A6_RASTER_WIDTH,
        standardRasterHeightPx = A6_STANDARD_HEIGHT,
        draftRasterHeightPx = A6_DRAFT_HEIGHT,
        pageWidthAt360Dpi = 1488,
        pageHeightAt360Dpi = 2098,
        horizontalResetUnits = 744,
        topMarginUnits = -358, // 0xFFFFFE9A from Windows a6_std.prn
        hardwareValidated = true,
    )

    val all: List<PaperProfile> = listOf(A4, A5, A6)

    fun fromLabel(label: String): PaperProfile = all.firstOrNull { it.label == label } ?: A4

    fun fromRasterWidth(width: Int): PaperProfile = all.firstOrNull { it.rasterWidthPx == width }
        ?: error("Unsupported paper raster width: $width")
}
