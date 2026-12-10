package com.real.pocketprint.ui.print

import android.net.Uri
import android.graphics.BitmapFactory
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
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Print
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.real.pocketprint.printer.WifiPrinterDetails
import com.real.pocketprint.printer.PrinterDiscoveryUiState
import com.real.pocketprint.printer.PrintQuality
import com.real.pocketprint.printer.PaperProfiles

data class PrintSource(
    val name: String,
    val uri: Uri? = null,
    val isPhoto: Boolean = false,
)

data class PrintOptions(
    val copies: Int,
    val isColor: Boolean,
    val paperSize: String,
    val quality: PrintQuality = PrintQuality.STANDARD,
    val isLandscape: Boolean = false,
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
    printJobViewModel: PrintJobViewModel,
    usbPrintState: PrinterDiscoveryUiState,
    onPrintUsb: (PrintSource, PrintOptions) -> Unit,
    onCancelUsbPrint: () -> Unit,
    onBack: () -> Unit,
) {
    var copies by rememberSaveable(source.name) { mutableIntStateOf(1) }
    var colorMode by rememberSaveable(source.name) { mutableStateOf(true) }
    var paperSize by rememberSaveable(source.name) {
        mutableStateOf(if (source.isPhoto) "A6" else "A4")
    }
    var marginPreset by rememberSaveable(source.name) { mutableStateOf("None") }
    var marginTopMm by rememberSaveable(source.name) { mutableStateOf(0f) }
    var marginBottomMm by rememberSaveable(source.name) { mutableStateOf(0f) }
    var marginLeftMm by rememberSaveable(source.name) { mutableStateOf(0f) }
    var marginRightMm by rememberSaveable(source.name) { mutableStateOf(0f) }
    var quality by rememberSaveable(source.name) { mutableStateOf(PrintQuality.STANDARD) }
    var isLandscape by rememberSaveable(source.name) { mutableStateOf(false) }
    var showProgress by rememberSaveable(source.name) { mutableStateOf(false) }
    var showUsbProgress by rememberSaveable(source.name) { mutableStateOf(false) }
    val printOptions = PrintOptions(
        copies = copies,
        isColor = colorMode,
        paperSize = paperSize,
        quality = quality,
        isLandscape = isLandscape,
        marginTopMm = marginTopMm,
        marginBottomMm = marginBottomMm,
        marginLeftMm = marginLeftMm,
        marginRightMm = marginRightMm,
    )

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("Print Preview") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Rounded.ArrowBack, contentDescription = "Back")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
        bottomBar = {
            Surface(tonalElevation = 3.dp, color = MaterialTheme.colorScheme.surface) {
                Button(
                    enabled = (selectedTransport == "Wi-Fi IPP" && selectedWifiPrinter != null) ||
                        (selectedTransport == "USB OTG" && printOptions.hasValidUsbContentArea()),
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

            Text(
                when (selectedTransport) {
                    "USB OTG" -> "Direct USB selected · multi-band Escp2RasterEncoder with Floyd-Steinberg dithering ready."
                    "Wi-Fi IPP" -> selectedWifiPrinter?.let { "Wi-Fi printer · ${it.serviceName}" }
                        ?: "No Wi-Fi printer selected. Go Home, choose Wi-Fi, and tap a discovered printer."
                    else -> "Bluetooth printing is not available yet."
                },
                style = MaterialTheme.typography.bodySmall,
                color = if ((selectedTransport == "Wi-Fi IPP" && selectedWifiPrinter != null) || selectedTransport == "USB OTG") MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
            )

            Box(
                modifier = Modifier.fillMaxWidth().height(300.dp),
                contentAlignment = Alignment.Center,
            ) {
                val paperProfile = PaperProfiles.fromLabel(paperSize)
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
                                PhotoPlaceholder(source)
                            } else if (source.uri != null) {
                                SelectedDocumentPlaceholder(source.name)
                            } else {
                                InvoicePlaceholder()
                            }
                        }
                    }
                }
            }

            CopiesControl(copies = copies, onCopiesChange = { copies = it.coerceIn(1, 99) })
            ColorModeControl(colorMode = colorMode, onColorModeChange = { colorMode = it })
            QualityControl(selected = quality, onSelected = { quality = it })
            PaperSizeControl(selected = paperSize, onSelected = { paperSize = it })
            OrientationControl(isLandscape = isLandscape, onSelected = { isLandscape = it })
            if (!PaperProfiles.fromLabel(paperSize).hardwareValidated) {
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
private fun PhotoPlaceholder(source: PrintSource) {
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
