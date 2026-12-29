package com.real.pocketprint.ui.print

import android.net.Uri
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.pdf.PdfRenderer
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.Image
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Print
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.real.pocketprint.printer.WifiPrinterDetails
import com.real.pocketprint.printer.PrinterDiscoveryUiState
import com.real.pocketprint.printer.PrintQuality
import com.real.pocketprint.printer.PaperProfiles

data class PrintSource(
    val name: String,
    val uri: Uri? = null,
    val isPhoto: Boolean = false,
    val defaultPaperSize: String? = null,
    val defaultLandscape: Boolean = false,
)

enum class PageRangeMode(val label: String) {
    ALL("All"),
    ODD("Odd"),
    EVEN("Even"),
    CUSTOM("Custom"),
}

/**
 * Parses a 1-based page range string (e.g. "2", "1,3", "2-4") into sorted 0-based page indices.
 * Returns null if the input is empty, malformed, or out of [1..totalPages].
 */
fun resolveSelectedPages(mode: PageRangeMode, customInput: String, totalPages: Int): List<Int>? {
    if (totalPages <= 0) return emptyList()
    return when (mode) {
        PageRangeMode.ALL -> (0 until totalPages).toList()
        PageRangeMode.ODD -> (0 until totalPages).filter { it % 2 == 0 }.takeIf { it.isNotEmpty() }
        PageRangeMode.EVEN -> (0 until totalPages).filter { it % 2 == 1 }.takeIf { it.isNotEmpty() }
        PageRangeMode.CUSTOM -> {
            val trimmed = customInput.trim()
            if (trimmed.isEmpty()) return null
            val pages = linkedSetOf<Int>()
            for (part in trimmed.split(',')) {
                val token = part.trim()
                if (token.isEmpty()) return null
                if ('-' in token) {
                    val bounds = token.split('-')
                    if (bounds.size != 2) return null
                    val start = bounds[0].trim().toIntOrNull() ?: return null
                    val end = bounds[1].trim().toIntOrNull() ?: return null
                    if (start < 1 || end > totalPages || start > end) return null
                    for (p in start..end) pages.add(p - 1)
                } else {
                    val page = token.toIntOrNull() ?: return null
                    if (page !in 1..totalPages) return null
                    pages.add(page - 1)
                }
            }
            pages.sorted().takeIf { it.isNotEmpty() }
        }
    }
}

data class PrintOptions(
    val copies: Int,
    val isColor: Boolean,
    val paperSize: String,
    val quality: PrintQuality = PrintQuality.STANDARD,
    val isLandscape: Boolean = false,
    val crispBw: Boolean = false,
    val pageRangeMode: PageRangeMode = PageRangeMode.ALL,
    val customPageRange: String = "",
    val marginTopMm: Float = 0f,
    val marginBottomMm: Float = 0f,
    val marginLeftMm: Float = 0f,
    val marginRightMm: Float = 0f,
) {
    fun hasValidUsbContentArea(): Boolean {
        val margins = listOf(marginTopMm, marginBottomMm, marginLeftMm, marginRightMm)
        if (margins.any { !it.isFinite() || it !in 0f..50f }) return false

        val profile = PaperProfiles.fromLabel(paperSize)
        val widthPx = profile.rasterWidthPx.toFloat()
        val outputHeightPx = if (quality == PrintQuality.DRAFT) {
            profile.draftRasterHeightPx.toFloat()
        } else {
            profile.standardRasterHeightPx.toFloat()
        }
        val virtualHeightPx = if (quality == PrintQuality.DRAFT) outputHeightPx * 2f else outputHeightPx
        val pxPerMm = 360f / 25.4f
        val minimumContentPx = 20f * pxPerMm
        return widthPx - (marginLeftMm + marginRightMm) * pxPerMm >= minimumContentPx &&
            virtualHeightPx - (marginTopMm + marginBottomMm) * pxPerMm >= minimumContentPx
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun PrintPreviewScreen(
    source: PrintSource,
    selectedWifiPrinter: WifiPrinterDetails?,
    selectedTransport: String,
    developerModeEnabled: Boolean,
    printJobViewModel: PrintJobViewModel,
    usbPrintState: PrinterDiscoveryUiState,
    onPrintUsb: (PrintSource, PrintOptions) -> Unit,
    onCancelUsbPrint: () -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    var copies by rememberSaveable(source.name) { mutableIntStateOf(1) }
    var colorMode by rememberSaveable(source.name) { mutableStateOf(true) }
    var paperSize by rememberSaveable(source.name) {
        mutableStateOf(source.defaultPaperSize ?: if (source.isPhoto) "A6" else "A4")
    }
    var marginPreset by rememberSaveable(source.name) { mutableStateOf("None") }
    var marginTopMm by rememberSaveable(source.name) { mutableStateOf(0f) }
    var marginBottomMm by rememberSaveable(source.name) { mutableStateOf(0f) }
    var marginLeftMm by rememberSaveable(source.name) { mutableStateOf(0f) }
    var marginRightMm by rememberSaveable(source.name) { mutableStateOf(0f) }
    var quality by rememberSaveable(source.name) { mutableStateOf(PrintQuality.STANDARD) }
    var isLandscape by rememberSaveable(source.name) { mutableStateOf(source.defaultLandscape) }
    var crispBw by rememberSaveable(source.name) { mutableStateOf(false) }
    var previewPageIndex by rememberSaveable(source.name) { mutableIntStateOf(0) }
    var pdfPageCount by rememberSaveable(source.name) { mutableIntStateOf(0) }
    var pageRangeMode by rememberSaveable(source.name) { mutableStateOf(PageRangeMode.ALL) }
    var customPageRange by rememberSaveable(source.name) { mutableStateOf("") }
    var showProgress by rememberSaveable(source.name) { mutableStateOf(false) }
    var showUsbProgress by rememberSaveable(source.name) { mutableStateOf(false) }
    val isHpM1005 = selectedTransport == "USB OTG" &&
        usbPrintState.usbDevices.any { it.vendorId == "0x03F0" && it.productId == "0x3B17" }
    val isHpM438 = selectedTransport == "USB OTG" &&
        usbPrintState.usbDevices.any { it.vendorId == "0x03F0" && it.productId == "0x0F71" }
    val isPantumP2200 = selectedTransport == "USB OTG" &&
        usbPrintState.usbDevices.any { it.vendorId == "0x232B" && it.productId == "0xA42E" }
    val isHp1188 = selectedTransport == "USB OTG" &&
        usbPrintState.usbDevices.any { it.vendorId == "0x03F0" && it.productId == "0x079E" }
    val isKyocera1800 = selectedTransport == "USB OTG" &&
        usbPrintState.usbDevices.any { it.vendorId == "0x0482" && it.productId == "0x0606" }
    val effectivePaperSize = if (isHpM1005 || isPantumP2200 || isHp1188 || isKyocera1800) "A4" else paperSize
    val effectiveColorMode = if (isHpM1005 || isHpM438 || isPantumP2200 || isHp1188 || isKyocera1800 || crispBw) false else colorMode
    val previewColorFilter = when {
        crispBw -> {
            val c = 1.65f
            val b = -45f
            val r = 0.299f * c
            val g = 0.587f * c
            val bl = 0.114f * c
            val contrastBw = ColorMatrix(
                floatArrayOf(
                    r, g, bl, 0f, b,
                    r, g, bl, 0f, b,
                    r, g, bl, 0f, b,
                    0f, 0f, 0f, 1f, 0f,
                ),
            )
            ColorFilter.colorMatrix(contrastBw)
        }
        !effectiveColorMode -> ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) })
        else -> null
    }
    val isPdfSource = !source.isPhoto && source.uri != null
    val saveScope = rememberCoroutineScope()
    val savePdfLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/pdf"),
    ) { destinationUri ->
        val sourceUri = source.uri ?: return@rememberLauncherForActivityResult
        if (destinationUri == null) return@rememberLauncherForActivityResult
        saveScope.launch {
            val saved = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(sourceUri)?.use { input ->
                        context.contentResolver.openOutputStream(destinationUri)?.use { output ->
                            input.copyTo(output)
                        } ?: error("Output stream unavailable")
                    } ?: error("Input stream unavailable")
                }.isSuccess
            }
            Toast.makeText(
                context,
                if (saved) "PDF saved!" else "Could not save PDF.",
                Toast.LENGTH_SHORT,
            ).show()
        }
    }
    val resolvedPdfPages = if (isPdfSource && pdfPageCount > 0) {
        resolveSelectedPages(pageRangeMode, customPageRange, pdfPageCount)
    } else {
        null
    }
    val isPageRangeValid = !isPdfSource || pdfPageCount == 0 || resolvedPdfPages != null
    val printOptions = PrintOptions(
        copies = copies,
        isColor = effectiveColorMode,
        paperSize = effectivePaperSize,
        quality = if (isHpM1005 || isHpM438 || isPantumP2200 || isHp1188 || isKyocera1800) PrintQuality.STANDARD else quality,
        isLandscape = isLandscape,
        crispBw = crispBw,
        pageRangeMode = pageRangeMode,
        customPageRange = customPageRange,
        marginTopMm = marginTopMm,
        marginBottomMm = marginBottomMm,
        marginLeftMm = marginLeftMm,
        marginRightMm = marginRightMm,
    )

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Print Preview")
                        if (isHpM1005) {
                            Text(
                                "HP LaserJet M1005 · Monochrome 600 DPI",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        } else if (isHpM438) {
                            Text(
                                "HP LaserJet MFP M437-M443 · Monochrome 600 DPI",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        } else if (isPantumP2200) {
                            Text(
                                "Pantum P2200 · Monochrome 600 DPI",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        } else if (isHp1188) {
                            Text(
                                "HP Laser MFP 1188a · Monochrome 600 DPI",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        } else if (isKyocera1800) {
                            Text(
                                "Kyocera TASKalfa 1800 · Monochrome 600 DPI",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Rounded.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    if (isPdfSource && source.uri != null) {
                        IconButton(
                            onClick = {
                                val fileName = if (source.name.endsWith(".pdf", ignoreCase = true)) {
                                    source.name
                                } else {
                                    "${source.name}.pdf"
                                }
                                savePdfLauncher.launch(fileName)
                            },
                        ) {
                            Icon(Icons.Rounded.Download, contentDescription = "Save PDF")
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
        bottomBar = {
            Surface(
                tonalElevation = 3.dp,
                color = MaterialTheme.colorScheme.surface,
                // deko ider Print Now button ko nav bar ke upar utha diya hai 🖨️✨
                modifier = Modifier.navigationBarsPadding(),
            ) {
                Button(
                    enabled = isPageRangeValid && ((selectedTransport == "Wi-Fi IPP" && selectedWifiPrinter != null) ||
                        (selectedTransport == "USB OTG" && printOptions.hasValidUsbContentArea())),
                    onClick = {
                        if (selectedTransport == "Wi-Fi IPP" && selectedWifiPrinter != null) {
                            printJobViewModel.startPrint(source, selectedWifiPrinter, copies, paperSize, colorMode)
                            showProgress = true
                        } else if (selectedTransport == "USB OTG") {
                            showUsbProgress = true
                            onPrintUsb(source, printOptions)
                        }
                    },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp).height(52.dp),
                    shape = RoundedCornerShape(999.dp),
                ) {
                    Icon(Icons.Rounded.Print, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        when {
                            selectedTransport == "USB OTG" -> "Print Now (USB)"
                            selectedWifiPrinter == null -> "Select a Wi-Fi printer first"
                            else -> "Print Now"
                        },
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(
                    if (source.isPhoto) Icons.Rounded.Image else Icons.Rounded.PictureAsPdf,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(24.dp),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(source.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        "$paperSize • 1 page",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            val transportDetails = when {
                selectedTransport == "USB OTG" && !developerModeEnabled -> null
                selectedTransport == "USB OTG" && isHpM1005 ->
                    "HP LaserJet M1005 · XQX/JBIG1 · Monochrome 600 DPI"
                selectedTransport == "USB OTG" && isHpM438 ->
                    "HP LaserJet MFP M437-M443 · PCL-XL · Monochrome 600 DPI"
                selectedTransport == "USB OTG" && isPantumP2200 ->
                    "Pantum P2200-series · PL/JBIG1 · Monochrome 600 DPI"
                selectedTransport == "USB OTG" && isHp1188 ->
                    "HP Laser MFP 1188a · QPDL/LZW12 · Monochrome 600 DPI"
                selectedTransport == "USB OTG" && isKyocera1800 ->
                    "Kyocera TASKalfa 1800 · KPSL/JBIG1 · Monochrome 600 DPI"
                selectedTransport == "USB OTG" ->
                    "Direct USB selected · multi-band ESC/P2 with Floyd–Steinberg dithering"
                selectedTransport == "Wi-Fi IPP" -> selectedWifiPrinter?.let { "Wi-Fi printer · ${it.serviceName}" }
                    ?: "No Wi-Fi printer selected. Go Home, choose Wi-Fi, and tap a discovered printer."
                else -> "Bluetooth printing is not available yet."
            }
            if (transportDetails != null) {
                Text(
                    transportDetails,
                    style = MaterialTheme.typography.bodySmall,
                    color = if ((selectedTransport == "Wi-Fi IPP" && selectedWifiPrinter != null) || selectedTransport == "USB OTG") MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                )
            }

            Box(
                modifier = Modifier.fillMaxWidth().height(300.dp),
                contentAlignment = Alignment.Center,
            ) {
                val paperProfile = PaperProfiles.fromLabel(effectivePaperSize)
                val pageWidthMm = if (isLandscape) paperProfile.paperHeightMm else paperProfile.paperWidthMm
                val pageHeightMm = if (isLandscape) paperProfile.paperWidthMm else paperProfile.paperHeightMm
                val aspectRatio = pageWidthMm / pageHeightMm
                Surface(
                    modifier = (if (isLandscape) {
                        Modifier.fillMaxWidth(0.92f)
                    } else {
                        Modifier.fillMaxHeight(0.98f)
                    })
                        .heightIn(max = 290.dp)
                        .aspectRatio(aspectRatio),
                    shape = RoundedCornerShape(3.dp),
                    color = Color.White,
                    contentColor = Color(0xFF1A1B23),
                    shadowElevation = 5.dp,
                    border = BorderStroke(1.dp, Color(0xFFE0E1F4)),
                ) {
                    BoxWithConstraints(Modifier.fillMaxSize()) {
                        val leftInset = maxWidth * (marginLeftMm / pageWidthMm)
                        val rightInset = maxWidth * (marginRightMm / pageWidthMm)
                        val topInset = maxHeight * (marginTopMm / pageHeightMm)
                        val bottomInset = maxHeight * (marginBottomMm / pageHeightMm)
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(
                                    start = leftInset,
                                    top = topInset,
                                    end = rightInset,
                                    bottom = bottomInset,
                                )
                                .border(BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f))),
                        ) {
                            if (source.isPhoto) {
                                PhotoPlaceholder(source, colorFilter = previewColorFilter)
                            } else if (source.uri != null) {
                                PdfPreviewContent(
                                    source = source,
                                    pageIndex = previewPageIndex,
                                    colorFilter = previewColorFilter,
                                    onPageCountLoaded = { count ->
                                        pdfPageCount = count
                                        if (count > 0 && previewPageIndex >= count) {
                                            previewPageIndex = count - 1
                                        }
                                    },
                                )
                            } else {
                                InvoicePlaceholder()
                            }
                        }
                    }
                }
            }

            if (!source.isPhoto && source.uri != null && pdfPageCount > 0) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(
                        onClick = { if (previewPageIndex > 0) previewPageIndex-- },
                        enabled = previewPageIndex > 0,
                    ) {
                        Text("< Prev")
                    }
                    Text(
                        text = "Page ${previewPageIndex + 1} of $pdfPageCount",
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.padding(horizontal = 12.dp),
                    )
                    TextButton(
                        onClick = { if (previewPageIndex < pdfPageCount - 1) previewPageIndex++ },
                        enabled = previewPageIndex < pdfPageCount - 1,
                    ) {
                        Text("Next >")
                    }
                }
            }

            CopiesControl(copies = copies, onCopiesChange = { copies = it.coerceIn(1, 99) })
            if (isPdfSource && pdfPageCount > 0) {
                PageRangeControl(
                    selectedMode = pageRangeMode,
                    customRange = customPageRange,
                    totalPages = pdfPageCount,
                    resolvedPages = resolvedPdfPages,
                    onModeSelected = { pageRangeMode = it },
                    onCustomRangeChange = { customPageRange = it },
                )
            }
            if (isHpM1005) {
                Text(
                    "HP LaserJet M1005 · Monochrome 600 DPI · A4",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else if (isHpM438) {
                Text(
                    "HP LaserJet MFP M437-M443 · PCL-XL 600 DPI · Monochrome",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                PaperSizeControl(selected = paperSize, onSelected = { paperSize = it })
            } else if (isPantumP2200) {
                Text(
                    "Pantum P2200-series · PL/JBIG1 600 DPI · Monochrome · A4",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else if (isHp1188) {
                Text(
                    "HP Laser MFP 1188a · QPDL/LZW12 600 DPI · Monochrome · A4",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else if (isKyocera1800) {
                Text(
                    "Kyocera TASKalfa 1800 · KPSL/JBIG1 600 DPI · Monochrome",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                ColorModeControl(colorMode = colorMode, onColorModeChange = { colorMode = it })
                QualityControl(selected = quality, onSelected = { quality = it })
                PaperSizeControl(selected = paperSize, onSelected = { paperSize = it })
            }
            XeroxCrispBwControl(enabled = crispBw, onToggle = { crispBw = !crispBw })
            OrientationControl(isLandscape = isLandscape, onSelected = { isLandscape = it })
            if (!isHpM1005 && !isHpM438 && !isPantumP2200 && !isHp1188 && !isKyocera1800 && !PaperProfiles.fromLabel(effectivePaperSize).hardwareValidated) {
                Text(
                    "A6 USB alignment is an initial profile; verify with a test print.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            MarginsControl(
                selectedPreset = marginPreset,
                topMm = marginTopMm,
                bottomMm = marginBottomMm,
                leftMm = marginLeftMm,
                rightMm = marginRightMm,
                selectedTransport = selectedTransport,
                hasValidContentArea = printOptions.hasValidUsbContentArea(),
                onPresetSelected = { preset ->
                    marginPreset = preset
                    val presetMm = when (preset) {
                        "Narrow" -> 6f
                        "Normal" -> 12f
                        else -> 0f
                    }
                    marginTopMm = presetMm
                    marginBottomMm = presetMm
                    marginLeftMm = presetMm
                    marginRightMm = presetMm
                },
                onCustomSelected = { marginPreset = "Custom" },
                onMarginChange = { side, value ->
                    marginPreset = "Custom"
                    when (side) {
                        "Top" -> marginTopMm = value
                        "Bottom" -> marginBottomMm = value
                        "Left" -> marginLeftMm = value
                        "Right" -> marginRightMm = value
                    }
                },
                onReset = {
                    marginPreset = "None"
                    marginTopMm = 0f
                    marginBottomMm = 0f
                    marginLeftMm = 0f
                    marginRightMm = 0f
                },
            )
            Spacer(Modifier.height(4.dp))
        }
    }

    if (showProgress) {
        PrintingProgressSheet(
            printJobViewModel = printJobViewModel,
            onDismiss = { showProgress = false },
            onCancel = {
                printJobViewModel.cancelPrint()
            },
        )
    }

    if (showUsbProgress) {
        UsbPrintingProgressSheet(
            state = usbPrintState,
            onDismiss = { if (!usbPrintState.usbTransferInProgress) showUsbProgress = false },
            onCancel = onCancelUsbPrint,
        )
    }
}

@Composable
private fun InvoicePlaceholder() {
    Column(
        modifier = Modifier.fillMaxSize().padding(22.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("NORTHWIND", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            Text("INVOICE", style = MaterialTheme.typography.labelSmall, color = Color(0xFF747686))
        }
        Text("Invoice", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Text("#INV-2048  •  Dec 02", style = MaterialTheme.typography.bodySmall, color = Color(0xFF747686))
        Spacer(Modifier.height(4.dp))
        Text("Billed to  Kestrel Co.", style = MaterialTheme.typography.bodySmall)
        listOf("UI Audit" to "\$920.00", "Prototype" to "\$440.00", "Print Spec" to "\$120.00").forEach { (label, amount) ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(label, style = MaterialTheme.typography.bodySmall)
                Text(amount, style = MaterialTheme.typography.bodySmall)
            }
        }
        Spacer(Modifier.weight(1f))
        Surface(Modifier.fillMaxWidth().height(1.dp), color = Color(0xFFE0E1F4)) {}
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Total Due", style = MaterialTheme.typography.titleSmall)
            Text("\$1,480", style = MaterialTheme.typography.titleSmall)
        }
    }
}

@Composable
private fun PdfPreviewContent(
    source: PrintSource,
    pageIndex: Int,
    colorFilter: ColorFilter? = null,
    onPageCountLoaded: (Int) -> Unit,
) {
    val context = LocalContext.current
    val bitmap by produceState<Bitmap?>(initialValue = null, source.uri, pageIndex) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                source.uri?.let { uri ->
                    context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                        PdfRenderer(pfd).use { renderer ->
                            onPageCountLoaded(renderer.pageCount)
                            if (renderer.pageCount <= 0) return@let null
                            val safeIndex = pageIndex.coerceIn(0, renderer.pageCount - 1)
                            renderer.openPage(safeIndex).use { page ->
                                val targetWidth = 900
                                val targetHeight = ((page.height.toFloat() / page.width.coerceAtLeast(1)) * targetWidth)
                                    .toInt()
                                    .coerceAtLeast(1)
                                val rendered = Bitmap.createBitmap(targetWidth, targetHeight, Bitmap.Config.ARGB_8888)
                                Canvas(rendered).drawColor(android.graphics.Color.WHITE)
                                page.render(rendered, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                rendered
                            }
                        }
                    }
                }
            }.getOrNull()
        }
    }

    if (bitmap != null) {
        Image(
            bitmap = bitmap!!.asImageBitmap(),
            contentDescription = "${source.name} page ${pageIndex + 1}",
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.Fit,
            colorFilter = colorFilter,
        )
    } else {
        SelectedDocumentPlaceholder(source.name)
    }
}

@Composable
private fun SelectedDocumentPlaceholder(name: String) {
    Column(
        modifier = Modifier.fillMaxSize().padding(22.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(Icons.Rounded.PictureAsPdf, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(42.dp))
        Spacer(Modifier.height(12.dp))
        Text(name, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(8.dp))
        Text("Document rendering ready for ESC/P2 USB streaming.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun PhotoPlaceholder(
    source: PrintSource,
    colorFilter: ColorFilter? = null,
) {
    val context = LocalContext.current
    val bitmap by produceState<android.graphics.Bitmap?>(initialValue = null, source.uri) {
        value = withContext(Dispatchers.IO) {
            source.uri?.let { uri ->
                context.contentResolver.openInputStream(uri)?.use { input ->
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeStream(input, null, bounds)
                    var sampleSize = 1
                    while (bounds.outWidth / sampleSize > 1200 || bounds.outHeight / sampleSize > 1200) {
                        sampleSize *= 2
                    }
                    val options = BitmapFactory.Options().apply { inSampleSize = sampleSize }
                    context.contentResolver.openInputStream(uri)?.use { imageStream ->
                        BitmapFactory.decodeStream(imageStream, null, options)
                    }
                }
            }
        }
    }

    if (bitmap != null) {
        Image(
            bitmap = bitmap!!.asImageBitmap(),
            contentDescription = source.name,
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.Fit,
            colorFilter = colorFilter,
        )
    } else {
        Column(
            modifier = Modifier.fillMaxSize().background(Color(0xFFE9EDFA)).padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Icon(Icons.Rounded.Image, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(44.dp))
            Spacer(Modifier.height(12.dp))
            Text(source.name, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun XeroxCrispBwControl(enabled: Boolean, onToggle: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text("Xerox Crisp B&W", style = MaterialTheme.typography.titleSmall)
            Text(
                "High-contrast black & white for sharp text",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        FilterChip(
            selected = enabled,
            onClick = onToggle,
            label = { Text(if (enabled) "On" else "Off") },
            leadingIcon = if (enabled) {
                { Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(16.dp)) }
            } else {
                null
            },
        )
    }
}

@Composable
private fun CopiesControl(copies: Int, onCopiesChange: (Int) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column {
            Text("Copies", style = MaterialTheme.typography.titleSmall)
            Text("Standard collation", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            IconButton(onClick = { onCopiesChange(copies - 1) }, enabled = copies > 1) {
                Icon(Icons.Rounded.Remove, contentDescription = "Decrease copies")
            }
            Text(copies.toString(), style = MaterialTheme.typography.titleMedium)
            IconButton(onClick = { onCopiesChange(copies + 1) }, enabled = copies < 99) {
                Icon(Icons.Rounded.Add, contentDescription = "Increase copies")
            }
        }
    }
}

@Composable
private fun ColorModeControl(colorMode: Boolean, onColorModeChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text("Color Mode", style = MaterialTheme.typography.titleSmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = colorMode, onClick = { onColorModeChange(true) }, label = { Text("Color") })
            FilterChip(selected = !colorMode, onClick = { onColorModeChange(false) }, label = { Text("B&W") })
        }
    }
}

@Composable
private fun PaperSizeControl(selected: String, onSelected: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Paper Size", style = MaterialTheme.typography.titleSmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PaperProfiles.all.forEach { profile ->
                val size = profile.label
                FilterChip(
                    selected = selected == size,
                    onClick = { onSelected(size) },
                    label = { Text(size) },
                    leadingIcon = if (selected == size) {
                        { Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(18.dp)) }
                    } else null,
                )
            }
        }
    }
}

@Composable
private fun PageRangeControl(
    selectedMode: PageRangeMode,
    customRange: String,
    totalPages: Int,
    resolvedPages: List<Int>?,
    onModeSelected: (PageRangeMode) -> Unit,
    onCustomRangeChange: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Page Range", style = MaterialTheme.typography.titleSmall)
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            PageRangeMode.values().forEach { mode ->
                FilterChip(
                    selected = selectedMode == mode,
                    onClick = { onModeSelected(mode) },
                    label = { Text(mode.label) },
                    leadingIcon = if (selectedMode == mode) {
                        { Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(18.dp)) }
                    } else null,
                )
            }
        }
        if (selectedMode == PageRangeMode.CUSTOM) {
            OutlinedTextField(
                value = customRange,
                onValueChange = onCustomRangeChange,
                label = { Text("Pages (e.g. 2, 1,3, 2-4)") },
                singleLine = true,
                isError = resolvedPages == null,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (resolvedPages != null) {
            val summary = if (resolvedPages.size <= 6) {
                resolvedPages.joinToString(", ") { "${it + 1}" }
            } else {
                "${resolvedPages.first() + 1}..${resolvedPages.last() + 1}"
            }
            Text(
                text = "Printing: Page${if (resolvedPages.size == 1) "" else "s"} $summary (${resolvedPages.size} ${if (resolvedPages.size == 1) "page" else "pages"})",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            Text(
                text = if (selectedMode == PageRangeMode.EVEN && totalPages < 2) {
                    "No even pages in this 1-page PDF."
                } else {
                    "Enter valid pages between 1 and $totalPages (e.g. 2, 1,3, or 2-4)."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}

@Composable
private fun OrientationControl(isLandscape: Boolean, onSelected: (Boolean) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Orientation", style = MaterialTheme.typography.titleSmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(false to "Portrait", true to "Landscape").forEach { (landscape, label) ->
                FilterChip(
                    selected = isLandscape == landscape,
                    onClick = { onSelected(landscape) },
                    label = { Text(label) },
                    leadingIcon = if (isLandscape == landscape) {
                        { Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(18.dp)) }
                    } else null,
                )
            }
        }
    }
}

@Composable
private fun MarginsControl(
    selectedPreset: String,
    topMm: Float,
    bottomMm: Float,
    leftMm: Float,
    rightMm: Float,
    selectedTransport: String,
    hasValidContentArea: Boolean,
    onPresetSelected: (String) -> Unit,
    onCustomSelected: () -> Unit,
    onMarginChange: (String, Float) -> Unit,
    onReset: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text("Margins", style = MaterialTheme.typography.titleSmall)
            TextButton(onClick = onReset) { Text("Reset") }
        }
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            listOf("None", "Narrow", "Normal").forEach { preset ->
                val value = when (preset) {
                    "Narrow" -> "6 mm"
                    "Normal" -> "12 mm"
                    else -> "0 mm"
                }
                FilterChip(
                    selected = selectedPreset == preset,
                    onClick = { onPresetSelected(preset) },
                    label = { Text("$preset · $value") },
                    leadingIcon = if (selectedPreset == preset) {
                        { Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(18.dp)) }
                    } else null,
                )
            }
            FilterChip(
                selected = selectedPreset == "Custom",
                onClick = onCustomSelected,
                label = { Text("Custom") },
                leadingIcon = if (selectedPreset == "Custom") {
                    { Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(18.dp)) }
                } else null,
            )
        }
        if (selectedPreset == "Custom") {
            MarginStepper("Top", topMm, onMarginChange)
            MarginStepper("Bottom", bottomMm, onMarginChange)
            MarginStepper("Left", leftMm, onMarginChange)
            MarginStepper("Right", rightMm, onMarginChange)
        }
        if (selectedTransport == "USB OTG" && !hasValidContentArea) {
            Text(
                "Margins must leave at least 20 mm of printable content in both directions.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        Text(
            when (selectedTransport) {
                "USB OTG" -> "USB printing applies these extra content margins; printer calibration stays unchanged."
                "Wi-Fi IPP" -> "Preview guide only · Wi-Fi printing uses separate IPP settings."
                else -> "Preview guide only · Bluetooth printing is not available yet."
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun MarginStepper(
    label: String,
    valueMm: Float,
    onMarginChange: (String, Float) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { onMarginChange(label, (valueMm - 1f).coerceAtLeast(0f)) }, enabled = valueMm > 0f) {
                Icon(Icons.Rounded.Remove, contentDescription = "Decrease $label margin")
            }
            Text("${valueMm.toInt()} mm", style = MaterialTheme.typography.labelLarge)
            IconButton(onClick = { onMarginChange(label, (valueMm + 1f).coerceAtMost(40f)) }, enabled = valueMm < 40f) {
                Icon(Icons.Rounded.Add, contentDescription = "Increase $label margin")
            }
        }
    }
}

@Composable
private fun QualityControl(selected: PrintQuality, onSelected: (PrintQuality) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Print Quality", style = MaterialTheme.typography.titleSmall)
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            PrintQuality.values().forEach { quality ->
                val label = when (quality) {
                    PrintQuality.DRAFT -> "Draft"
                    PrintQuality.STANDARD -> "Standard"
                    PrintQuality.STANDARD_VIVID -> "Standard Vivid"
                    PrintQuality.PHOTO -> "Photo High"
                    PrintQuality.PHOTO_ULTRA -> "Photo Ultra"
                }
                FilterChip(
                    selected = selected == quality,
                    onClick = { onSelected(quality) },
                    label = { Text(label) },
                    leadingIcon = if (selected == quality) {
                        { Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(18.dp)) }
                    } else null,
                )
            }
        }
        Text(
            "Standard Vivid is an experimental 1.25× saturation boost. Draft and Photo High still use Standard settings.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
