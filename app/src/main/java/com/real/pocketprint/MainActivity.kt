package com.real.pocketprint

import android.content.ContentResolver
import android.net.Uri
import android.os.Bundle
import android.os.Build
import android.provider.OpenableColumns
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.RectF
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.lifecycleScope
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.real.pocketprint.ui.home.HomeScreen
import com.real.pocketprint.ui.print.PrintJobViewModel
import com.real.pocketprint.ui.print.PrintPreviewScreen
import com.real.pocketprint.ui.print.PrintSource
import com.real.pocketprint.ui.print.PrintOptions
import com.real.pocketprint.printer.PrinterDiscoveryViewModel
import com.real.pocketprint.printer.Escp2RasterEncoder
import com.real.pocketprint.printer.PrintQuality
import com.real.pocketprint.printer.WifiPrinterDetails
import com.real.pocketprint.ui.theme.PocketPrintTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    private val printerDiscoveryViewModel: PrinterDiscoveryViewModel by viewModels()
    private var usbPrintJob: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            PocketPrintTheme {
                val navController = rememberNavController()
                val discoveryViewModel = printerDiscoveryViewModel
                val discoveryState by discoveryViewModel.uiState.collectAsState()
                var selectedSource by remember { mutableStateOf<PrintSource?>(null) }
                var selectedWifiPrinter by remember { mutableStateOf<WifiPrinterDetails?>(null) }
                var selectedTransport by rememberSaveable { mutableStateOf("USB OTG") }
                var showWifiPermissionRationale by remember { mutableStateOf(false) }

                val localNetworkPermissionLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.RequestPermission(),
                ) { granted -> discoveryViewModel.setWifiPermissionResult(granted) }

                val showPrintPreview: (PrintSource) -> Unit = { source ->
                    selectedSource = source
                    navController.navigate("preview") { launchSingleTop = true }
                }

                val documentPicker = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.OpenDocument(),
                ) { uri ->
                    uri?.let {
                        showPrintPreview(PrintSource(name = contentResolver.displayName(it), uri = it))
                    }
                }
                val photoPicker = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.GetContent(),
                ) { uri ->
                    uri?.let {
                        showPrintPreview(PrintSource(name = contentResolver.displayName(it), uri = it, isPhoto = true))
                    }
                }

                NavHost(
                    navController = navController,
                    startDestination = "home",
                    modifier = Modifier.fillMaxSize(),
                ) {
                    composable("home") {
                        HomeScreen(
                            onPrintDocumentClick = {
                                documentPicker.launch(
                                    arrayOf("application/pdf"),
                                )
                            },
                            onPrintPhotoClick = { photoPicker.launch("image/*") },
                            onBrowseFilesClick = {
                                documentPicker.launch(arrayOf("application/pdf"))
                            },
                            onRecentFileClick = { fileName ->
                                showPrintPreview(
                                    PrintSource(
                                        name = fileName,
                                        isPhoto = fileName.endsWith(".png", ignoreCase = true) ||
                                            fileName.endsWith(".jpg", ignoreCase = true) ||
                                            fileName.endsWith(".jpeg", ignoreCase = true),
                                    ),
                                )
                            },
                            printerDiscoveryState = discoveryState,
                            selectedWifiPrinter = selectedWifiPrinter,
                            onWifiPrinterClick = { selectedWifiPrinter = it },
                            onRetryUsbPermission = discoveryViewModel::retryUsbPermission,
                            selectedTransport = selectedTransport,
                            onTransportSelected = { selectedTransport = it },
                            onSendUsbTestCapture = discoveryViewModel::sendUsbTestCapture,
                            onSendUsbGeneratedTestPage = discoveryViewModel::sendUsbGeneratedTestPage,
                            onCancelUsbTestCapture = discoveryViewModel::cancelUsbTestCapture,
                            onScanWifiPrintersClick = {
                                if (Build.VERSION.SDK_INT >= 37 &&
                                    checkSelfPermission(PrinterDiscoveryViewModel.ACCESS_LOCAL_NETWORK_PERMISSION) != android.content.pm.PackageManager.PERMISSION_GRANTED
                                ) {
                                    showWifiPermissionRationale = true
                                } else {
                                    discoveryViewModel.startWifiDiscovery()
                                }
                            },
                        )
                    }
                    composable("preview") {
                        val source = selectedSource
                        if (source != null) {
                            val printJobViewModel: PrintJobViewModel = viewModel()
                            PrintPreviewScreen(
                                source = source,
                                selectedWifiPrinter = selectedWifiPrinter,
                                selectedTransport = selectedTransport,
                                printJobViewModel = printJobViewModel,
                                usbPrintState = discoveryState,
                                onCancelUsbPrint = {
                                    usbPrintJob?.cancel()
                                    discoveryViewModel.cancelUsbTestCapture()
                                },
                                onPrintUsb = { printSource, options ->
                                    val deviceId = discoveryState.usbDevices.firstOrNull()?.deviceId
                                    if (deviceId != null) {
                                        discoveryViewModel.beginUsbPrint("Preparing ${options.copies} ${if (options.copies == 1) "copy" else "copies"}…")
                                        usbPrintJob?.cancel()
                                        usbPrintJob = lifecycleScope.launch(Dispatchers.IO) {
                                            var renderer: android.graphics.pdf.PdfRenderer? = null
                                            var pfd: android.os.ParcelFileDescriptor? = null
                                            try {
                                                val isPdf = printSource.uri != null && !printSource.isPhoto
                                                if (isPdf) {
                                                    pfd = contentResolver.openFileDescriptor(printSource.uri!!, "r")
                                                        ?: error("Could not open the selected PDF.")
                                                    renderer = android.graphics.pdf.PdfRenderer(pfd!!)
                                                }
                                                val pageCount = renderer?.pageCount ?: 1
                                                val copies = options.copies.coerceIn(1, 99)
                                                val targetWidth = if (options.paperSize == "4×6") {
                                                    Escp2RasterEncoder.PHOTO_BITMAP_WIDTH
                                                } else {
                                                    Escp2RasterEncoder.TEST_BITMAP_WIDTH
                                                }
                                                val targetHeight = when (options.quality) {
                                                    PrintQuality.DRAFT -> if (options.paperSize == "4×6") Escp2RasterEncoder.PHOTO_BITMAP_HEIGHT / 2 else 2064
                                                    else -> if (options.paperSize == "4×6") Escp2RasterEncoder.PHOTO_BITMAP_HEIGHT else 4128
                                                }
                                                val template = assets.open(Escp2RasterEncoder.TEMPLATE_ASSET).use { it.readBytes() }

                                                for (copyIndex in 0 until copies) {
                                                    for (pageIndex in 0 until pageCount) {
                                                        kotlinx.coroutines.currentCoroutineContext().ensureActive()
                                                        discoveryViewModel.updateUsbPrintProgress(
                                                            "Printing page ${pageIndex + 1}/$pageCount · copy ${copyIndex + 1}/$copies",
                                                        )
                                                        val bitmap = when {
                                                            renderer != null -> {
                                                                val page = renderer!!.openPage(pageIndex)
                                                                try {
                                                                    val output = Bitmap.createBitmap(targetWidth, targetHeight, Bitmap.Config.ARGB_8888)
                                                                    Canvas(output).apply { drawColor(android.graphics.Color.WHITE) }
                                                                    val fullHeight = if (options.quality == PrintQuality.DRAFT) targetHeight * 2f else targetHeight.toFloat()
                                                                    val scaleX = minOf(targetWidth.toFloat() / page.width, fullHeight / page.height)
                                                                    val scaleY = if (options.quality == PrintQuality.DRAFT) scaleX * 0.5f else scaleX
                                                                    val drawWidth = page.width * scaleX
                                                                    val drawHeight = page.height * scaleY
                                                                    val left = (targetWidth - drawWidth) / 2f
                                                                    val top = (targetHeight - drawHeight) / 2f
                                                                    val matrix = Matrix().apply { setScale(scaleX, scaleY); postTranslate(left, top) }
                                                                    val clip = Rect(left.toInt().coerceAtLeast(0), top.toInt().coerceAtLeast(0), (left + drawWidth).toInt().coerceAtMost(targetWidth), (top + drawHeight).toInt().coerceAtMost(targetHeight))
                                                                    page.render(output, clip, matrix, android.graphics.pdf.PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                                                                    output
                                                                } finally { page.close() }
                                                            }
                                                            printSource.uri != null -> {
                                                                val original = contentResolver.openInputStream(printSource.uri).use { stream ->
                                                                    stream?.let { android.graphics.BitmapFactory.decodeStream(it) }
                                                                } ?: error("The selected image could not be decoded.")
                                                                try {
                                                                    val output = Bitmap.createBitmap(targetWidth, targetHeight, Bitmap.Config.ARGB_8888)
                                                                    val canvas = Canvas(output).apply { drawColor(android.graphics.Color.WHITE) }
                                                                    val fullHeight = if (options.quality == PrintQuality.DRAFT) targetHeight * 2f else targetHeight.toFloat()
                                                                    val scaleX = minOf(targetWidth.toFloat() / original.width, fullHeight / original.height)
                                                                    val scaleY = if (options.quality == PrintQuality.DRAFT) scaleX * 0.5f else scaleX
                                                                    val drawWidth = original.width * scaleX
                                                                    val drawHeight = original.height * scaleY
                                                                    val left = (targetWidth - drawWidth) / 2f
                                                                    val top = (targetHeight - drawHeight) / 2f
                                                                    canvas.drawBitmap(original, null, RectF(left, top, left + drawWidth, top + drawHeight), null)
                                                                    output
                                                                } finally { original.recycle() }
                                                            }
                                                            else -> {
                                                                val bars = Escp2RasterEncoder.createColorBarTestBitmap()
                                                                try {
                                                                    val output = Bitmap.createBitmap(targetWidth, targetHeight, Bitmap.Config.ARGB_8888)
                                                                    val canvas = Canvas(output).apply { drawColor(android.graphics.Color.WHITE) }
                                                                    val fullHeight = if (options.quality == PrintQuality.DRAFT) targetHeight * 2f else targetHeight.toFloat()
                                                                    val scaleX = minOf(targetWidth.toFloat() / bars.width, fullHeight / bars.height)
                                                                    val scaleY = if (options.quality == PrintQuality.DRAFT) scaleX * 0.5f else scaleX
                                                                    val drawWidth = bars.width * scaleX
                                                                    val drawHeight = bars.height * scaleY
                                                                    val left = (targetWidth - drawWidth) / 2f
                                                                    val top = (targetHeight - drawHeight) / 2f
                                                                    canvas.drawBitmap(bars, null, RectF(left, top, left + drawWidth, top + drawHeight), null)
                                                                    output
                                                                } finally { bars.recycle() }
                                                            }
                                                        }
                                                        try {
                                                            val encoded = withContext(Dispatchers.Default) {
                                                                Escp2RasterEncoder.encodeFullPage(bitmap, template, options.isColor, options.quality)
                                                            }
                                                            discoveryViewModel.sendEncodedPayload(deviceId, encoded, "${printSource.name} · page ${pageIndex + 1}")
                                                        } finally { bitmap.recycle() }
                                                    }
                                                }
                                                discoveryViewModel.finishUsbPrint("USB accepted ${pageCount * copies} page${if (pageCount * copies == 1) "" else "s"} for printing.")
                                            } catch (cancelled: CancellationException) {
                                                discoveryViewModel.finishUsbPrint("Printing cancelled.")
                                            } catch (failure: Exception) {
                                                discoveryViewModel.failUsbPrint(failure.message ?: "Could not print this file over USB.")
                                            } finally {
                                                renderer?.close()
                                                pfd?.close()
                                            }
                                        }
                                    } else {
                                        discoveryViewModel.failUsbPrint("No USB printer is connected. Connect the Epson over OTG and retry.")
                                    }
                                },
                                onBack = { navController.popBackStack() },
                            )
                        }
                    }
                }

                if (showWifiPermissionRationale) {
                    AlertDialog(
                        onDismissRequest = { showWifiPermissionRationale = false },
                        title = { Text("Find Wi-Fi printers") },
                        text = { Text("PocketPrint needs local network access to find and submit jobs to Wi-Fi IPP printers on your local network.") },
                        confirmButton = {
                            TextButton(onClick = {
                                showWifiPermissionRationale = false
                                localNetworkPermissionLauncher.launch(PrinterDiscoveryViewModel.ACCESS_LOCAL_NETWORK_PERMISSION)
                            }) { Text("Continue") }
                        },
                        dismissButton = {
                            TextButton(onClick = { showWifiPermissionRationale = false }) { Text("Not now") }
                        },
                    )
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        printerDiscoveryViewModel.refreshUsbDevices()
        if (Build.VERSION.SDK_INT < 37 ||
            checkSelfPermission(PrinterDiscoveryViewModel.ACCESS_LOCAL_NETWORK_PERMISSION) == android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            printerDiscoveryViewModel.startWifiDiscovery()
        } else {
            printerDiscoveryViewModel.markWifiPermissionRequired()
        }
    }

    override fun onStop() {
        printerDiscoveryViewModel.stopWifiDiscovery()
        super.onStop()
    }
}

private fun ContentResolver.displayName(uri: Uri): String {
    query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
        val nameColumn = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
        if (nameColumn >= 0 && cursor.moveToFirst()) {
            cursor.getString(nameColumn)?.let { return it }
        }
    }
    return uri.lastPathSegment?.substringAfterLast('/')?.substringAfterLast(':') ?: "Selected file"
}
