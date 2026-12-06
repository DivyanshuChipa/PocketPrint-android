package com.real.pocketprint

import android.content.ContentResolver
import android.net.Uri
import android.os.Bundle
import android.os.Build
import android.provider.OpenableColumns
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
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.real.pocketprint.ui.home.HomeScreen
import com.real.pocketprint.ui.print.PrintJobViewModel
import com.real.pocketprint.ui.print.PrintPreviewScreen
import com.real.pocketprint.ui.print.PrintSource
import com.real.pocketprint.printer.PrinterDiscoveryViewModel
import com.real.pocketprint.printer.Escp2RasterEncoder
import com.real.pocketprint.printer.WifiPrinterDetails
import com.real.pocketprint.ui.theme.PocketPrintTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val printerDiscoveryViewModel: PrinterDiscoveryViewModel by viewModels()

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
                                    arrayOf(
                                        "application/pdf",
                                        "application/msword",
                                        "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                                        "text/plain",
                                    ),
                                )
                            },
                            onPrintPhotoClick = { photoPicker.launch("image/*") },
                            onBrowseFilesClick = {
                                documentPicker.launch(
                                    arrayOf("application/pdf", "application/msword", "application/vnd.openxmlformats-officedocument.wordprocessingml.document", "text/plain"),
                                )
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
                                onPrintUsb = { printSource ->
                                    val deviceId = discoveryState.usbDevices.firstOrNull()?.deviceId
                                    if (deviceId != null) {
                                        kotlinx.coroutines.CoroutineScope(Dispatchers.IO).launch {
                                            try {
                                                val printWidth = Escp2RasterEncoder.TEST_BITMAP_WIDTH // 2880
                                                val maxPageHeight = 4032
                                                val bitmap = if (printSource.uri != null && printSource.name.endsWith(".pdf", true)) {
                                                    val pfd = contentResolver.openFileDescriptor(printSource.uri, "r") ?: error("Cannot open PDF")
                                                    val renderer = android.graphics.pdf.PdfRenderer(pfd)
                                                    val page = renderer.openPage(0)
                                                    val pageW = page.width
                                                    val pageH = page.height
                                                    val scale = printWidth.toFloat() / pageW.toFloat()
                                                    val targetH = minOf(maxPageHeight, (pageH.toFloat() * scale).toInt())
                                                    val bmp = android.graphics.Bitmap.createBitmap(printWidth, targetH, android.graphics.Bitmap.Config.ARGB_8888)
                                                    val canvas = android.graphics.Canvas(bmp)
                                                    canvas.drawColor(android.graphics.Color.WHITE)
                                                    page.render(bmp, null, null, android.graphics.pdf.PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                                                    page.close()
                                                    renderer.close()
                                                    pfd.close()
                                                    bmp
                                                } else if (printSource.uri != null) {
                                                    val inputStream = contentResolver.openInputStream(printSource.uri) ?: error("Cannot open image")
                                                    val original = android.graphics.BitmapFactory.decodeStream(inputStream)
                                                    inputStream.close()
                                                    val scale = printWidth.toFloat() / original.width.toFloat()
                                                    val targetH = minOf(maxPageHeight, (original.height.toFloat() * scale).toInt())
                                                    val scaled = android.graphics.Bitmap.createScaledBitmap(original, printWidth, targetH, true)
                                                    if (scaled != original) original.recycle()
                                                    scaled
                                                } else {
                                                    Escp2RasterEncoder.createColorBarTestBitmap()
                                                }

                                                val template = assets.open(Escp2RasterEncoder.TEMPLATE_ASSET).use { it.readBytes() }
                                                val encoded = Escp2RasterEncoder.encodeFullPage(bitmap, template)
                                                bitmap.recycle()

                                                discoveryViewModel.sendEncodedPayload(deviceId, encoded, printSource.name)
                                            } catch (_: Exception) {
                                                // Handle error
                                            }
                                        }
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
