package com.real.pocketprint.ui.home

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.DocumentScanner
import androidx.compose.material.icons.rounded.Badge
import androidx.compose.material.icons.rounded.CreditCard
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.List
import androidx.compose.material.icons.rounded.OfflineBolt
import androidx.compose.material.icons.rounded.Print
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.real.pocketprint.printer.PrinterDiscoveryUiState
import com.real.pocketprint.printer.UsbDeviceDetails
import com.real.pocketprint.printer.WifiPrinterDetails

private val SurfaceLow = Color(0xFFF3F2FE)
private val SurfaceLowest = Color.White
private val PrimarySoft = Color(0xFFDCE1FF)
private val OnPrimarySoft = Color(0xFF001551)
private val SuccessContainer = Color(0xFFD6F5DC)
private val OnSuccessContainer = Color(0xFF0B4619)

private data class HomeAction(
    val title: String,
    val subtitle: String,
    val icon: ImageVector,
    val accent: Color,
    val lightContainer: Color,
    val lightContent: Color,
    val darkContent: Color,
    val onClick: () -> Unit,
)

@Composable
fun HomeScreen(
    modifier: Modifier = Modifier,
    onPrinterSettingsClick: () -> Unit = {},
    onPrintDocumentClick: () -> Unit = {},
    onPrintPhotoClick: () -> Unit = {},
    onCameraScanClick: () -> Unit = {},
    onPrintQueueClick: () -> Unit = {},
    onPassportPrintClick: () -> Unit = {},
    onIdCardPrintClick: () -> Unit = {},
    printerDiscoveryState: PrinterDiscoveryUiState = PrinterDiscoveryUiState(),
    onScanWifiPrintersClick: () -> Unit = {},
    selectedWifiPrinter: WifiPrinterDetails? = null,
    onWifiPrinterClick: (WifiPrinterDetails) -> Unit = {},
    onRetryUsbPermission: (Int) -> Unit = {},
    selectedTransport: String = "USB OTG",
    onTransportSelected: (String) -> Unit = {},
    onSendUsbTestCapture: (Int) -> Unit = {},
    onSendHpM1005TestCapture: (Int) -> Unit = {},
    onSendUsbGeneratedTestPage: (Int) -> Unit = {},
    onCancelUsbTestCapture: () -> Unit = {},
    developerModeEnabled: Boolean = false,
) {
    var showUsbCaptureConfirmation by remember { mutableStateOf(false) }
    var usbCaptureDeviceToConfirm by remember { mutableStateOf<Int?>(null) }
    var showGeneratedUsbConfirmation by remember { mutableStateOf(false) }
    var generatedUsbDeviceToConfirm by remember { mutableStateOf<Int?>(null) }
    var showLogsDialog by remember { mutableStateOf(false) }
    val queueSubtitle = when {
        printerDiscoveryState.usbTransferInProgress -> "Printing…"
        printerDiscoveryState.printHistory.isNotEmpty() -> "${printerDiscoveryState.printHistory.size} recent ${if (printerDiscoveryState.printHistory.size == 1) "job" else "jobs"}"
        else -> "No active jobs"
    }
    val actions = listOf(
        HomeAction(
            title = "Print Document",
            subtitle = "PDF, DOCX, TXT",
            icon = Icons.Rounded.Description,
            accent = Color(0xFF8B5CF6),
            lightContainer = Color(0xFFEDE9FE),
            lightContent = Color(0xFF5B21B6),
            darkContent = Color(0xFFC4B5FD),
            onClick = onPrintDocumentClick,
        ),
        HomeAction(
            title = "Print Photo",
            subtitle = "JPG, PNG, HEIC",
            icon = Icons.Rounded.Image,
            accent = Color(0xFFEC4899),
            lightContainer = Color(0xFFFCE7F3),
            lightContent = Color(0xFF9D174D),
            darkContent = Color(0xFFF9A8D4),
            onClick = onPrintPhotoClick,
        ),
        HomeAction(
            title = "Camera Scan",
            subtitle = "Auto-crop & PDF",
            icon = Icons.Rounded.DocumentScanner,
            accent = Color(0xFF06B6D4),
            lightContainer = Color(0xFFCFFAFE),
            lightContent = Color(0xFF155E75),
            darkContent = Color(0xFF67E8F9),
            onClick = onCameraScanClick,
        ),
        HomeAction(
            title = "Print Queue",
            subtitle = queueSubtitle,
            icon = Icons.Rounded.Print,
            accent = Color(0xFF10B981),
            lightContainer = Color(0xFFD1FAE5),
            lightContent = Color(0xFF065F46),
            darkContent = Color(0xFF6EE7B7),
            onClick = onPrintQueueClick,
        ),
        HomeAction(
            title = "Passport Print",
            subtitle = "4×6 / A6 photo grid",
            icon = Icons.Rounded.Badge,
            accent = Color(0xFFF59E0B),
            lightContainer = Color(0xFFFEF3C7),
            lightContent = Color(0xFF92400E),
            darkContent = Color(0xFFFCD34D),
            onClick = onPassportPrintClick,
        ),
        HomeAction(
            title = "ID Card Print",
            subtitle = "Front + back layout",
            icon = Icons.Rounded.CreditCard,
            accent = Color(0xFF6366F1),
            lightContainer = Color(0xFFE0E7FF),
            lightContent = Color(0xFF3730A3),
            darkContent = Color(0xFFA5B4FC),
            onClick = onIdCardPrintClick,
        ),
    )

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            HomeHeader(
                developerModeEnabled = developerModeEnabled,
                onPrinterSettingsClick = onPrinterSettingsClick,
                onShowLogsClick = { showLogsDialog = true },
            )
        }
        item {
            PrinterStatusCard(
                state = printerDiscoveryState,
                developerModeEnabled = developerModeEnabled,
                selectedTransport = selectedTransport,
                onTransportSelected = onTransportSelected,
                onScanWifiPrintersClick = onScanWifiPrintersClick,
                selectedWifiPrinter = selectedWifiPrinter,
                onWifiPrinterClick = onWifiPrinterClick,
                onRetryUsbPermission = onRetryUsbPermission,
                onSendUsbTestCapture = onSendUsbTestCapture,
                onSendHpM1005TestCapture = onSendHpM1005TestCapture,
                onSendUsbGeneratedTestPage = onSendUsbGeneratedTestPage,
                onCancelUsbTestCapture = onCancelUsbTestCapture,
                onRequestSendCapture = { deviceId ->
                    usbCaptureDeviceToConfirm = deviceId
                    showUsbCaptureConfirmation = true
                },
                onRequestGeneratedTest = { deviceId ->
                    generatedUsbDeviceToConfirm = deviceId
                    showGeneratedUsbConfirmation = true
                },
            )
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SectionHeading(title = "Quick Actions")
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    ActionCard(actions[0], Modifier.weight(1f))
                    ActionCard(actions[1], Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    ActionCard(actions[2], Modifier.weight(1f))
                    ActionCard(actions[3], Modifier.weight(1f))
                }
            }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SectionHeading(title = "Photo & ID Tools")
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    ActionCard(actions[4], Modifier.weight(1f))
                    ActionCard(actions[5], Modifier.weight(1f))
                }
            }
        }
        item {
            OfflineNote()
        }
    }

    if (showUsbCaptureConfirmation) {
        AlertDialog(
            onDismissRequest = { showUsbCaptureConfirmation = false },
            title = { Text("Send captured Epson test page?") },
            text = {
                Text("This sends the 6.77 MB one-page capture from the Epson driver to the connected EPSON L3210 Series over USB. Keep the printer connected. The app can report bytes sent, but only the printer can confirm physical output.")
            },
            confirmButton = {
                TextButton(onClick = {
                    showUsbCaptureConfirmation = false
                    usbCaptureDeviceToConfirm?.let(onSendUsbTestCapture)
                    usbCaptureDeviceToConfirm = null
                }) { Text("Send test page") }
            },
            dismissButton = {
                TextButton(onClick = { showUsbCaptureConfirmation = false }) { Text("Cancel") }
            },
        )
    }
    if (showGeneratedUsbConfirmation) {
        AlertDialog(
            onDismissRequest = { showGeneratedUsbConfirmation = false },
            title = { Text("Try generated USB color bars?") },
            text = {
                Text("This experimental test creates one 60-row CMYK color-bar raster band using the captured Epson job envelope. It may print a small test mark. The original captured-page replay remains available as fallback.")
            },
            confirmButton = {
                TextButton(onClick = {
                    showGeneratedUsbConfirmation = false
                    generatedUsbDeviceToConfirm?.let(onSendUsbGeneratedTestPage)
                    generatedUsbDeviceToConfirm = null
                }) { Text("Send generated test") }
            },
            dismissButton = {
                TextButton(onClick = { showGeneratedUsbConfirmation = false }) { Text("Cancel") }
            },
        )
    }

    if (showLogsDialog) {
        val logs by com.real.pocketprint.util.AppLogger.logsFlow.collectAsState()
        val clipboardManager = androidx.compose.ui.platform.LocalClipboardManager.current
        AlertDialog(
            onDismissRequest = { showLogsDialog = false },
            title = { Text("Debug Logs") },
            text = {
                Surface(
                    modifier = Modifier.fillMaxWidth().height(300.dp),
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceVariant,
                ) {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize().padding(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        items(logs) { logEntry ->
                            Text(
                                text = logEntry,
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    clipboardManager.setText(androidx.compose.ui.text.AnnotatedString(logs.joinToString("\n")))
                }) { Text("Copy") }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { com.real.pocketprint.util.AppLogger.clear() }) { Text("Clear") }
                    TextButton(onClick = { showLogsDialog = false }) { Text("Close") }
                }
            },
        )
    }
}

@Composable
private fun HomeHeader(
    developerModeEnabled: Boolean,
    onPrinterSettingsClick: () -> Unit,
    onShowLogsClick: () -> Unit,
) {
    val context = LocalContext.current
    val appIconBitmap = remember(context.packageName) {
        runCatching {
            val drawable = context.packageManager.getApplicationIcon(context.packageName)
            val size = 128
            val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            drawable.setBounds(0, 0, size, size)
            drawable.draw(canvas)
            bitmap.asImageBitmap()
        }.getOrNull()
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (appIconBitmap != null) {
                Image(
                    bitmap = appIconBitmap,
                    contentDescription = "Pocket Print",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(10.dp)),
                )
            } else {
                Surface(
                    modifier = Modifier.size(40.dp),
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text("P", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    }
                }
            }
            Spacer(Modifier.width(12.dp))
            Column {
                Text(
                    "Pocket Print",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = if (isSystemInDarkTheme()) Color(0xFF60A5FA) else Color(0xFF1D4ED8),
                )
                Text(
                    "USB OTG · Wi-Fi IPP",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (developerModeEnabled) {
                Surface(
                    onClick = onShowLogsClick,
                    modifier = Modifier.size(40.dp),
                    shape = CircleShape,
                    color = surfaceLowColor(),
                    contentColor = MaterialTheme.colorScheme.onSurface,
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.List, contentDescription = "Debug logs")
                    }
                }
            }
            Surface(
                onClick = onPrinterSettingsClick,
                modifier = Modifier.size(40.dp),
                shape = CircleShape,
                color = surfaceLowColor(),
                contentColor = MaterialTheme.colorScheme.onSurface,
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.Tune, contentDescription = "Printer settings")
                }
            }
        }
    }
}

@Composable
private fun PrinterStatusCard(
    state: PrinterDiscoveryUiState,
    developerModeEnabled: Boolean,
    selectedTransport: String,
    onTransportSelected: (String) -> Unit,
    onScanWifiPrintersClick: () -> Unit,
    selectedWifiPrinter: WifiPrinterDetails?,
    onWifiPrinterClick: (WifiPrinterDetails) -> Unit,
    onRetryUsbPermission: (Int) -> Unit,
    onSendUsbTestCapture: (Int) -> Unit,
    onSendHpM1005TestCapture: (Int) -> Unit,
    onSendUsbGeneratedTestPage: (Int) -> Unit,
    onCancelUsbTestCapture: () -> Unit,
    onRequestSendCapture: (Int) -> Unit,
    onRequestGeneratedTest: (Int) -> Unit,
) {
    val hasPrinter = when (selectedTransport) {
        "USB OTG" -> state.usbDevices.any { it.hasPrinterClass }
        "Wi-Fi IPP" -> state.wifiPrinters.isNotEmpty()
        else -> false
    }
    val hasUsbDevice = state.usbDevices.isNotEmpty()
    val badgeColor = if (hasPrinter) successContainerColor() else MaterialTheme.colorScheme.surfaceVariant
    val badgeTextColor = if (hasPrinter) onSuccessContainerColor() else MaterialTheme.colorScheme.onSurfaceVariant
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = surfaceLowestColor()),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    modifier = Modifier.size(44.dp),
                    shape = MaterialTheme.shapes.small,
                    color = primarySoftColor(),
                    contentColor = onPrimarySoftColor(),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.Usb, contentDescription = "USB connection", modifier = Modifier.size(25.dp))
                    }
                }
                Surface(
                    shape = CircleShape,
                    color = badgeColor,
                    contentColor = badgeTextColor,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Box(Modifier.size(7.dp).background(badgeTextColor, CircleShape))
                        Text(
                            when (selectedTransport) {
                                "USB OTG" -> when {
                                    hasPrinter -> "USB printer found"
                                    hasUsbDevice -> "USB device found"
                                    else -> "No USB printer"
                                }
                                "Wi-Fi IPP" -> if (hasPrinter) "Wi-Fi service found" else "No Wi-Fi service"
                                else -> "Not available"
                            },
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            Text("Connection type", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                FilterChip(
                    selected = selectedTransport == "USB OTG",
                    onClick = { onTransportSelected("USB OTG") },
                    label = { Text("USB OTG") },
                )
                FilterChip(
                    selected = selectedTransport == "Wi-Fi IPP",
                    onClick = { onTransportSelected("Wi-Fi IPP") },
                    label = { Text("Wi-Fi") },
                )
                FilterChip(
                    selected = false,
                    onClick = {},
                    enabled = false,
                    label = { Text("Bluetooth · later") },
                )
            }
            when (selectedTransport) {
                "USB OTG" -> {
                    if (developerModeEnabled) {
                        Text("USB OTG diagnostics", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else {
                        Spacer(Modifier.height(6.dp))
                    }
                    if (state.usbDevices.isEmpty()) {
                        Text("No USB device detected", style = MaterialTheme.typography.bodyMedium)
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            state.usbDevices.forEach { device ->
                                UsbDeviceSummary(
                                    device = device,
                                    developerModeEnabled = developerModeEnabled,
                                    onRetryUsbPermission = onRetryUsbPermission,
                                    transferState = state,
                                    onRequestSendCapture = onRequestSendCapture,
                                    onSendHpM1005TestCapture = onSendHpM1005TestCapture,
                                    onCancelUsbTestCapture = onCancelUsbTestCapture,
                                    onRequestGeneratedTest = onRequestGeneratedTest,
                                )
                            }
                        }
                    }
                    state.usbTransferStatus?.let { status ->
                        Text(status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (state.usbTransferInProgress && state.usbTransferTotalBytes > 0) {
                            LinearProgressIndicator(
                                progress = { (state.usbTransferSentBytes.toFloat() / state.usbTransferTotalBytes).coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Text(
                                "${state.usbTransferSentBytes / 1024} / ${state.usbTransferTotalBytes / 1024} KB sent",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                "Wi-Fi IPP" -> {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Wi-Fi IPP", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(if (state.isScanningWifi) "Searching…" else "${state.wifiPrinters.size} found", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (state.wifiPrinters.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 8.dp)) {
                            state.wifiPrinters.forEach { printer ->
                                Surface(
                                    onClick = { onWifiPrinterClick(printer) },
                                    shape = MaterialTheme.shapes.small,
                                    color = if (selectedWifiPrinter?.serviceName == printer.serviceName) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface,
                                ) {
                                    Column(Modifier.fillMaxWidth().padding(8.dp)) {
                                        Text(printer.serviceName, style = MaterialTheme.typography.bodyMedium)
                                        Text(
                                            "${printer.hostAddress ?: "Address unavailable"}:${printer.port}" +
                                                (printer.resourcePath?.let { " · /${it.trimStart('/')}" } ?: " · queue path not advertised"),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        }
                    }
                    if (state.errorMessage != null) {
                        Text(state.errorMessage, modifier = Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                    OutlinedButton(onClick = onScanWifiPrintersClick, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                        Text(when {
                            state.isScanningWifi -> "Refresh Wi-Fi printers"
                            state.wifiPermissionRequired -> "Allow Wi-Fi printer discovery"
                            else -> "Scan Wi-Fi printers"
                        })
                    }
                }
                else -> Text(
                    "Bluetooth printing will be available after a supported printer type and protocol are verified.",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(top = 10.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun UsbDeviceSummary(
    device: UsbDeviceDetails,
    developerModeEnabled: Boolean,
    onRetryUsbPermission: (Int) -> Unit,
    transferState: PrinterDiscoveryUiState,
    onRequestSendCapture: (Int) -> Unit,
    onSendHpM1005TestCapture: (Int) -> Unit,
    onCancelUsbTestCapture: () -> Unit,
    onRequestGeneratedTest: (Int) -> Unit,
) {
    val hasBulkOutPrinterEndpoint = device.interfaces.any { iface ->
        iface.interfaceClass == 0x07 && iface.interfaceProtocol == 0x02 &&
            iface.endpoints.any { endpoint -> endpoint.transferType == 2 && endpoint.direction == 0 }
    }
    val supportsBundledCapture = device.vendorId == "0x04B8" && device.productId == "0x1188"
    val isHpM1005 = device.vendorId == "0x03F0" && device.productId == "0x3B17"
    val transferringThisDevice = transferState.usbTransferInProgress && transferState.usbTransferDeviceId == device.deviceId
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(
            device.productName?.takeIf { it.isNotBlank() } ?: "USB device",
            style = MaterialTheme.typography.titleMedium,
        )
        if (device.hasPrinterClass && !device.hasUsbPermission) {
            TextButton(onClick = { onRetryUsbPermission(device.deviceId) }, contentPadding = PaddingValues(0.dp)) {
                Text(if (device.permissionDenied) "Request USB permission again" else "Show USB permission prompt")
            }
        }
        Text(
            when {
                !device.hasPrinterClass -> "USB device · printer class not declared"
                device.permissionDenied -> "USB permission denied"
                device.hasUsbPermission -> "Ready to print over USB"
                else -> "Waiting for USB permission…"
            },
            style = MaterialTheme.typography.labelSmall,
            color = if (device.permissionDenied) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
        )
        if (developerModeEnabled) {
            Text(
                if (device.hasPrinterClass) "Printer-class USB device" else "USB device · printer class not declared",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                "${device.manufacturerName?.takeIf { it.isNotBlank() } ?: "Manufacturer unavailable"} · VID ${device.vendorId} · PID ${device.productId} · Device ${device.deviceClass.hexByte()}/${device.deviceSubClass.hexByte()}/${device.deviceProtocol.hexByte()}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            device.interfaces.forEach { usbInterface ->
                Text(
                    "Interface ${usbInterface.interfaceNumber} · class ${usbInterface.interfaceClass.hexByte()} · subclass ${usbInterface.interfaceSubClass.hexByte()} · protocol ${usbInterface.interfaceProtocol.hexByte()}${if (usbInterface.isIppOverUsb) " · IPP-over-USB candidate" else ""}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                usbInterface.endpoints.forEach { endpoint ->
                    val transfer = when (endpoint.transferType) {
                        2 -> "bulk"
                        3 -> "interrupt"
                        1 -> "isochronous"
                        else -> "control"
                    }
                    val direction = if (endpoint.direction == 128) "IN" else "OUT"
                    Text(
                        "Endpoint 0x${endpoint.address.toString(16).uppercase().padStart(2, '0')} · $transfer $direction · max packet ${endpoint.maxPacketSize}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                usbInterface.claimCheck?.let { result ->
                    Text(result, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (supportsBundledCapture && hasBulkOutPrinterEndpoint && device.hasUsbPermission) {
                if (transferringThisDevice) {
                    Button(onClick = onCancelUsbTestCapture, modifier = Modifier.fillMaxWidth()) {
                        Text("Cancel USB transfer")
                    }
                } else {
                    OutlinedButton(
                        onClick = { onRequestSendCapture(device.deviceId) },
                        enabled = !transferState.usbTransferInProgress,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Send captured USB test page")
                    }
                    OutlinedButton(
                        onClick = { onRequestGeneratedTest(device.deviceId) },
                        enabled = !transferState.usbTransferInProgress,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Try generated color-bar test")
                    }
                }
            } else if (isHpM1005 && hasBulkOutPrinterEndpoint && device.hasUsbPermission) {
                if (transferringThisDevice) {
                    Button(onClick = onCancelUsbTestCapture, modifier = Modifier.fillMaxWidth()) {
                        Text("Cancel USB transfer")
                    }
                } else {
                    OutlinedButton(
                        onClick = { onSendHpM1005TestCapture(device.deviceId) },
                        enabled = !transferState.usbTransferInProgress,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Send HP M1005 test capture")
                    }
                }
            }
        }
    }
}

private fun Int.hexByte(): String = "0x${toString(16).uppercase().padStart(2, '0')}"

@Composable
private fun SectionHeading(title: String) {
    Text(
        title,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun ActionCard(action: HomeAction, modifier: Modifier = Modifier) {
    val dark = isSystemInDarkTheme()
    val borderColor = if (dark) action.accent.copy(alpha = 0.36f) else action.accent.copy(alpha = 0.22f)
    val iconContainer = if (dark) action.accent.copy(alpha = 0.18f) else action.lightContainer
    val iconTint = if (dark) action.darkContent else action.lightContent

    Card(
        onClick = action.onClick,
        modifier = modifier.height(128.dp),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = surfaceLowColor()),
        border = BorderStroke(1.dp, borderColor),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .then(
                    if (dark) {
                        Modifier.background(
                            Brush.radialGradient(
                                colors = listOf(
                                    action.accent.copy(alpha = 0.16f),
                                    Color.Transparent,
                                ),
                            ),
                        )
                    } else {
                        Modifier
                    },
                ),
        ) {
            Column(
                modifier = Modifier.fillMaxSize().padding(14.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Surface(
                    modifier = Modifier.size(48.dp),
                    shape = MaterialTheme.shapes.small,
                    color = iconContainer,
                    contentColor = iconTint,
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(action.icon, contentDescription = null, modifier = Modifier.size(25.dp))
                    }
                }
                Spacer(Modifier.height(10.dp))
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        action.title,
                        style = MaterialTheme.typography.titleSmall,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        action.subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun OfflineNote() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Icon(
            Icons.Rounded.OfflineBolt,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(16.dp),
        )
        Spacer(Modifier.width(6.dp))
        Text(
            "Native printing for shops & homes",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun surfaceLowColor(): Color =
    if (isSystemInDarkTheme()) Color(0xFF262C3E) else SurfaceLow

@Composable
private fun surfaceLowestColor(): Color =
    if (isSystemInDarkTheme()) Color(0xFF1F2433) else SurfaceLowest

@Composable
private fun primarySoftColor(): Color =
    if (isSystemInDarkTheme()) Color(0xFF35437B) else PrimarySoft

@Composable
private fun onPrimarySoftColor(): Color =
    if (isSystemInDarkTheme()) Color(0xFFDCE1FF) else OnPrimarySoft

@Composable
private fun successContainerColor(): Color =
    if (isSystemInDarkTheme()) Color(0xFF0B4619) else SuccessContainer

@Composable
private fun onSuccessContainerColor(): Color =
    if (isSystemInDarkTheme()) Color(0xFFD6F5DC) else OnSuccessContainer
