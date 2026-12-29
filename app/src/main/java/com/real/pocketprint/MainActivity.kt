package com.real.pocketprint

import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Build
import android.provider.OpenableColumns
import android.widget.Toast
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.RectF
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Modifier
import androidx.core.content.IntentCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.lifecycleScope
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.real.pocketprint.ui.booklet.BookletScreen
import com.real.pocketprint.ui.collage.CollageScreen
import com.real.pocketprint.ui.home.HomeScreen
import com.real.pocketprint.ui.idcard.IdCardScreen
import com.real.pocketprint.ui.passport.PassportScreen
import com.real.pocketprint.ui.print.PrintJobViewModel
import com.real.pocketprint.ui.print.PrintPreviewScreen
import com.real.pocketprint.ui.print.PrintQueueScreen
import com.real.pocketprint.ui.settings.AboutLicensesScreen
import com.real.pocketprint.ui.settings.SettingsScreen
import com.real.pocketprint.ui.print.PrintSource
import com.real.pocketprint.ui.print.PrintOptions
import com.real.pocketprint.ui.print.resolveSelectedPages
import com.real.pocketprint.printer.PrinterDiscoveryViewModel
import com.real.pocketprint.printer.Escp2RasterEncoder
import com.real.pocketprint.printer.XqxRasterEncoder
import com.real.pocketprint.printer.PantumPlEncoder
import com.real.pocketprint.printer.QpdlRasterEncoder
import com.real.pocketprint.printer.KyoceraKpslEncoder
import com.real.pocketprint.printer.PrintQuality
import com.real.pocketprint.printer.PaperProfiles
import com.real.pocketprint.printer.PclXlRasterEncoder
import com.real.pocketprint.printer.WifiPrinterDetails
import com.real.pocketprint.ui.theme.PocketPrintTheme
import com.real.pocketprint.ui.welcome.WelcomeScreen
import com.real.pocketprint.util.AdManager
import com.real.pocketprint.util.SettingsManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun rotateBitmapIfLandscape(source: Bitmap, isLandscape: Boolean): Bitmap {
    if (!isLandscape) return source
    val matrix = Matrix().apply { postRotate(90f) }
    return Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
}

private fun fitUsbContentRect(
    sourceWidth: Int,
    sourceHeight: Int,
    targetWidth: Int,
    targetHeight: Int,
    options: PrintOptions,
    dpi: Float = 360f,
    isDraftVerticalHalf: Boolean = options.quality == PrintQuality.DRAFT,
): RectF {
    val virtualHeight = if (isDraftVerticalHalf) targetHeight * 2f else targetHeight.toFloat()
    val pixelsPerMm = dpi / 25.4f
    val safeLeft = options.marginLeftMm * pixelsPerMm
    val safeTop = options.marginTopMm * pixelsPerMm
    val safeRight = targetWidth - options.marginRightMm * pixelsPerMm
    val safeBottom = virtualHeight - options.marginBottomMm * pixelsPerMm
    val safeWidth = safeRight - safeLeft
    val safeHeight = safeBottom - safeTop
    require(safeWidth > 0f && safeHeight > 0f) { "Margins leave no printable content area." }

    val scale = minOf(safeWidth / sourceWidth, safeHeight / sourceHeight)
    val contentWidth = sourceWidth * scale
    val contentHeight = sourceHeight * scale
    val virtualLeft = safeLeft + (safeWidth - contentWidth) / 2f
    val virtualTop = safeTop + (safeHeight - contentHeight) / 2f
    val outputVerticalScale = if (isDraftVerticalHalf) 0.5f else 1f
    return RectF(
        virtualLeft,
        virtualTop * outputVerticalScale,
        virtualLeft + contentWidth,
        (virtualTop + contentHeight) * outputVerticalScale,
    )
}

class MainActivity : ComponentActivity() {
    private val printerDiscoveryViewModel: PrinterDiscoveryViewModel by viewModels()
    private var usbPrintJob: Job? = null
    private var incomingPrintSource by mutableStateOf<PrintSource?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AdManager.initialize(applicationContext)
        AdManager.preloadInterstitial(this)
        handleIncomingIntent(intent)
        setContent {
            PocketPrintTheme {
                val navController = rememberNavController()
                val discoveryViewModel = printerDiscoveryViewModel
                val discoveryState by discoveryViewModel.uiState.collectAsState()
                val settingsManager = remember { SettingsManager(applicationContext) }
                val developerModeEnabled by settingsManager.developerModeEnabled.collectAsState()
                val startDestination = remember {
                    if (settingsManager.hasSeenWelcome.value) "home" else "welcome"
                }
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

                LaunchedEffect(incomingPrintSource) {
                    val source = incomingPrintSource ?: return@LaunchedEffect
                    incomingPrintSource = null
                    showPrintPreview(source)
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
                val scannerLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.StartIntentSenderForResult(),
                ) { result ->
                    if (result.resultCode == RESULT_OK) {
                        val scanResult = GmsDocumentScanningResult.fromActivityResultIntent(result.data)
                        val pdf = scanResult?.pdf
                        if (pdf != null) {
                            showPrintPreview(
                                PrintSource(
                                    name = "Scanned Document (${pdf.pageCount}p).pdf",
                                    uri = pdf.uri,
                                ),
                            )
                            AdManager.showInterstitialIfEligible(this@MainActivity)
                        } else {
                            Toast.makeText(this@MainActivity, "Scan did not produce a PDF.", Toast.LENGTH_SHORT).show()
                        }
                    } else if (result.resultCode != RESULT_CANCELED) {
                        Toast.makeText(this@MainActivity, "Document scan failed.", Toast.LENGTH_SHORT).show()
                    }
                }

                NavHost(
                    navController = navController,
                    startDestination = startDestination,
                    modifier = Modifier.fillMaxSize(),
                ) {
                    composable("welcome") {
                        WelcomeScreen(
                            onFinish = {
                                settingsManager.setHasSeenWelcome(true)
                                navController.navigate("home") {
                                    popUpTo("welcome") { inclusive = true }
                                    launchSingleTop = true
                                }
                            },
                        )
                    }
                    composable("home") {
                        HomeScreen(
                            onPrinterSettingsClick = {
                                navController.navigate("settings") { launchSingleTop = true }
                            },
                            onPrintDocumentClick = {
                                documentPicker.launch(
                                    arrayOf("application/pdf"),
                                )
                            },
                            onPrintPhotoClick = { photoPicker.launch("image/*") },
                            onCameraScanClick = {
                                val options = GmsDocumentScannerOptions.Builder()
                                    .setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_FULL)
                                    .setGalleryImportAllowed(true)
                                    .setPageLimit(20)
                                    .setResultFormats(GmsDocumentScannerOptions.RESULT_FORMAT_PDF)
                                    .build()
                                GmsDocumentScanning.getClient(options)
                                    .getStartScanIntent(this@MainActivity)
                                    .addOnSuccessListener { intentSender ->
                                        scannerLauncher.launch(IntentSenderRequest.Builder(intentSender).build())
                                    }
                                    .addOnFailureListener { error ->
                                        Toast.makeText(
                                            this@MainActivity,
                                            "Scanner unavailable: ${error.localizedMessage ?: "Google Play Services required"}",
                                            Toast.LENGTH_LONG,
                                        ).show()
                                    }
                            },
                            onPassportPrintClick = {
                                navController.navigate("passport") { launchSingleTop = true }
                            },
                            onPrintQueueClick = {
                                navController.navigate("queue") { launchSingleTop = true }
                            },
                            onIdCardPrintClick = {
                                navController.navigate("id_card") { launchSingleTop = true }
                            },
                            onCollagePrintClick = {
                                navController.navigate("collage") { launchSingleTop = true }
                            },
                            onBookletPrintClick = {
                                navController.navigate("booklet") { launchSingleTop = true }
                            },
                            printerDiscoveryState = discoveryState,
                            selectedWifiPrinter = selectedWifiPrinter,
                            onWifiPrinterClick = { selectedWifiPrinter = it },
                            onRetryUsbPermission = discoveryViewModel::retryUsbPermission,
                            selectedTransport = selectedTransport,
                            onTransportSelected = { selectedTransport = it },
                            onSendHpM1005TestCapture = discoveryViewModel::sendHpM1005TestCapture,
                            onSendUsbGeneratedTestPage = discoveryViewModel::sendUsbGeneratedTestPage,
                            onCancelUsbTestCapture = discoveryViewModel::cancelUsbTestCapture,
                            developerModeEnabled = developerModeEnabled,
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
                    composable("settings") {
                        SettingsScreen(
                            developerModeEnabled = developerModeEnabled,
                            onDeveloperModeChanged = settingsManager::setDeveloperModeEnabled,
                            onReplayWelcomeClick = {
                                navController.navigate("welcome") { launchSingleTop = true }
                            },
                            onOpenLicensesClick = {
                                navController.navigate("about_licenses") { launchSingleTop = true }
                            },
                            onBack = { navController.popBackStack() },
                        )
                    }
                    composable("about_licenses") {
                        AboutLicensesScreen(
                            onBack = { navController.popBackStack() },
                        )
                    }
                    composable("passport") {
                        PassportScreen(
                            onBack = { navController.popBackStack() },
                            onContinueToPreview = { sheetUri, paperLabel ->
                                showPrintPreview(
                                    PrintSource(
                                        name = "Passport Photos ($paperLabel)",
                                        uri = sheetUri,
                                        isPhoto = true,
                                        defaultPaperSize = paperLabel,
                                    ),
                                )
                                AdManager.showInterstitialIfEligible(this@MainActivity)
                            },
                        )
                    }
                    composable("id_card") {
                        IdCardScreen(
                            onBack = { navController.popBackStack() },
                            onContinueToPreview = { sheetUri ->
                                showPrintPreview(
                                    PrintSource(
                                        name = "ID Card (Front + Back)",
                                        uri = sheetUri,
                                        isPhoto = true,
                                    ),
                                )
                            },
                        )
                    }
                    composable("collage") {
                        CollageScreen(
                            onBack = { navController.popBackStack() },
                            onContinueToPrint = { sheetUri, sheetName, isLandscape ->
                                showPrintPreview(
                                    PrintSource(
                                        name = sheetName,
                                        uri = sheetUri,
                                        isPhoto = true,
                                        defaultPaperSize = "A4",
                                        defaultLandscape = isLandscape,
                                    ),
                                )
                            },
                        )
                    }
                    composable("booklet") {
                        BookletScreen(
                            onBack = { navController.popBackStack() },
                            onOpenPrintPreview = { pdfUri, title ->
                                showPrintPreview(
                                    PrintSource(
                                        name = title,
                                        uri = pdfUri,
                                        isPhoto = false,
                                        defaultPaperSize = "A4",
                                        defaultLandscape = true,
                                    ),
                                )
                            },
                        )
                    }
                    composable("queue") {
                        PrintQueueScreen(
                            uiState = discoveryState,
                            onBack = { navController.popBackStack() },
                            onCancelActiveJob = {
                                usbPrintJob?.cancel()
                                discoveryViewModel.cancelUsbTestCapture()
                            },
                            onClearHistory = discoveryViewModel::clearPrintHistory,
                            onReprintJob = { job ->
                                val uri = job.uriString?.let(Uri::parse)
                                val isReadable = uri != null && runCatching {
                                    contentResolver.openInputStream(uri)?.use { true } ?: false
                                }.getOrDefault(false)
                                if (isReadable && uri != null) {
                                    showPrintPreview(
                                        PrintSource(
                                            name = job.title,
                                            uri = uri,
                                            isPhoto = job.isPhoto,
                                            defaultPaperSize = job.paperSize,
                                        ),
                                    )
                                } else {
                                    Toast.makeText(
                                        this@MainActivity,
                                        "Original file is no longer accessible for reprint.",
                                        Toast.LENGTH_SHORT,
                                    ).show()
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
                                developerModeEnabled = developerModeEnabled,
                                printJobViewModel = printJobViewModel,
                                usbPrintState = discoveryState,
                                onCancelUsbPrint = {
                                    usbPrintJob?.cancel()
                                    discoveryViewModel.cancelUsbTestCapture()
                                },
                                onPrintUsb = { printSource, options ->
                                    if (!options.hasValidUsbContentArea()) {
                                        discoveryViewModel.failUsbPrint("Margins must leave at least 20 mm of printable content in both directions.")
                                    } else {
                                    val usbDevice = discoveryState.usbDevices.firstOrNull { it.hasPrinterClass }
                                        ?: discoveryState.usbDevices.firstOrNull()
                                    val deviceId = usbDevice?.deviceId
                                    val isHpM1005 = usbDevice?.vendorId == "0x03F0" && usbDevice.productId == "0x3B17"
                                    val isHpM438 = usbDevice?.vendorId == "0x03F0" && usbDevice.productId == "0x0F71"
                                    val isPantumP2200 = usbDevice?.vendorId == "0x232B" && usbDevice.productId == "0xA42E"
                                    val isHp1188 = usbDevice?.vendorId == "0x03F0" && usbDevice.productId == "0x079E"
                                    val isKyocera1800 = usbDevice?.vendorId == "0x0482" && usbDevice.productId == "0x0606"
                                    val isLaser600 = isHpM1005 || isHpM438 || isPantumP2200 || isHp1188 || isKyocera1800
                                    val pclMedia = when (options.paperSize.uppercase()) {
                                        "A5" -> PclXlRasterEncoder.PclMediaSize.A5
                                        else -> PclXlRasterEncoder.PclMediaSize.A4
                                    }
                                    if (deviceId != null) {
                                        discoveryViewModel.beginUsbPrint(
                                            progressText = "Preparing ${options.copies} ${if (options.copies == 1) "copy" else "copies"}…",
                                            title = printSource.name,
                                            paperSize = options.paperSize,
                                            qualityLabel = options.quality.name.lowercase().replace('_', ' '),
                                            copies = options.copies,
                                            uriString = printSource.uri?.toString(),
                                            isPhoto = printSource.isPhoto,
                                        )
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
                                                val selectedPages = if (renderer != null) {
                                                    resolveSelectedPages(options.pageRangeMode, options.customPageRange, pageCount)
                                                        ?: error("Selected page range is invalid.")
                                                } else {
                                                    listOf(0)
                                                }
                                                val copies = options.copies.coerceIn(1, 99)
                                                val paperProfile = PaperProfiles.fromLabel(options.paperSize)
                                                val targetWidth = when {
                                                    isHpM1005 -> XqxRasterEncoder.A4_WIDTH_PX
                                                    isHpM438 -> pclMedia.widthPx600
                                                    isPantumP2200 -> PantumPlEncoder.A4_WIDTH_PX
                                                    isHp1188 -> QpdlRasterEncoder.A4_WIDTH_PX
                                                    isKyocera1800 -> KyoceraKpslEncoder.PAGE_WIDTH_PX
                                                    else -> paperProfile.rasterWidthPx
                                                }
                                                val targetHeight = when {
                                                    isHpM1005 -> XqxRasterEncoder.A4_HEIGHT_PX
                                                    isHpM438 -> pclMedia.heightPx600
                                                    isPantumP2200 -> PantumPlEncoder.A4_HEIGHT_PX
                                                    isHp1188 -> QpdlRasterEncoder.A4_HEIGHT_PX
                                                    isKyocera1800 -> KyoceraKpslEncoder.PAGE_HEIGHT_PX
                                                    options.quality == PrintQuality.DRAFT -> paperProfile.draftRasterHeightPx
                                                    else -> paperProfile.standardRasterHeightPx
                                                }
                                                val template = if (isLaser600) {
                                                    ByteArray(0)
                                                } else {
                                                    assets.open(Escp2RasterEncoder.TEMPLATE_ASSET).use { it.readBytes() }
                                                }

                                                val renderPageBitmap: (Int) -> Bitmap = { pageIndex ->
                                                    val rawBitmap = when {
                                                        renderer != null -> {
                                                            val page = renderer!!.openPage(pageIndex)
                                                            try {
                                                                val output = Bitmap.createBitmap(targetWidth, targetHeight, Bitmap.Config.ARGB_8888)
                                                                Canvas(output).apply { drawColor(android.graphics.Color.WHITE) }
                                                                val srcW = if (options.isLandscape) page.height else page.width
                                                                val srcH = if (options.isLandscape) page.width else page.height
                                                                val dpi = if (isLaser600) 600f else 360f
                                                                val isDraftHalf = !isLaser600 && options.quality == PrintQuality.DRAFT
                                                                val fitted = fitUsbContentRect(srcW, srcH, targetWidth, targetHeight, options, dpi = dpi, isDraftVerticalHalf = isDraftHalf)
                                                                val scaleX = fitted.width() / srcW
                                                                val scaleY = if (isDraftHalf) scaleX * 0.5f else scaleX
                                                                val matrix = Matrix().apply {
                                                                    setScale(scaleX, scaleY)
                                                                    if (options.isLandscape) {
                                                                        postRotate(90f)
                                                                        postTranslate(fitted.right, fitted.top)
                                                                    } else {
                                                                        postTranslate(fitted.left, fitted.top)
                                                                    }
                                                                }
                                                                val clip = Rect(
                                                                    fitted.left.toInt().coerceAtLeast(0),
                                                                    fitted.top.toInt().coerceAtLeast(0),
                                                                    fitted.right.toInt().coerceAtMost(targetWidth),
                                                                    fitted.bottom.toInt().coerceAtMost(targetHeight),
                                                                )
                                                                page.render(output, clip, matrix, android.graphics.pdf.PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                                                                output
                                                            } finally { page.close() }
                                                        }
                                                        printSource.uri != null -> {
                                                            val decoded = contentResolver.openInputStream(printSource.uri).use { stream ->
                                                                stream?.let { android.graphics.BitmapFactory.decodeStream(it) }
                                                            } ?: error("The selected image could not be decoded.")
                                                            val original = rotateBitmapIfLandscape(decoded, options.isLandscape)
                                                            if (original !== decoded) decoded.recycle()
                                                            try {
                                                                val output = Bitmap.createBitmap(targetWidth, targetHeight, Bitmap.Config.ARGB_8888)
                                                                val canvas = Canvas(output).apply { drawColor(android.graphics.Color.WHITE) }
                                                                val dpi = if (isLaser600) 600f else 360f
                                                                val isDraftHalf = !isLaser600 && options.quality == PrintQuality.DRAFT
                                                                val fitted = fitUsbContentRect(original.width, original.height, targetWidth, targetHeight, options, dpi = dpi, isDraftVerticalHalf = isDraftHalf)
                                                                canvas.drawBitmap(original, null, fitted, null)
                                                                output
                                                            } finally { original.recycle() }
                                                        }
                                                        else -> {
                                                            val rawBars = Escp2RasterEncoder.createColorBarTestBitmap()
                                                            val bars = rotateBitmapIfLandscape(rawBars, options.isLandscape)
                                                            if (bars !== rawBars) rawBars.recycle()
                                                            try {
                                                                val output = Bitmap.createBitmap(targetWidth, targetHeight, Bitmap.Config.ARGB_8888)
                                                                val canvas = Canvas(output).apply { drawColor(android.graphics.Color.WHITE) }
                                                                val dpi = if (isLaser600) 600f else 360f
                                                                val isDraftHalf = !isLaser600 && options.quality == PrintQuality.DRAFT
                                                                val fitted = fitUsbContentRect(bars.width, bars.height, targetWidth, targetHeight, options, dpi = dpi, isDraftVerticalHalf = isDraftHalf)
                                                                canvas.drawBitmap(bars, null, fitted, null)
                                                                output
                                                            } finally { bars.recycle() }
                                                        }
                                                    }
                                                    if (options.crispBw) {
                                                        try {
                                                            applyXeroxCrispBw(rawBitmap)
                                                        } finally {
                                                            rawBitmap.recycle()
                                                        }
                                                    } else {
                                                        rawBitmap
                                                    }
                                                }

                                                for (copyIndex in 0 until copies) {
                                                    if (isHpM1005) {
                                                        val hpDocument = XqxRasterEncoder.newDocument()
                                                        selectedPages.forEachIndexed { selectedPos, pageIndex ->
                                                            kotlinx.coroutines.currentCoroutineContext().ensureActive()
                                                            discoveryViewModel.updateUsbPrintProgress(
                                                                "Printing page ${pageIndex + 1}/$pageCount (${selectedPos + 1}/${selectedPages.size}) · copy ${copyIndex + 1}/$copies",
                                                            )
                                                            val bitmap = renderPageBitmap(pageIndex)
                                                            try {
                                                                withContext(Dispatchers.Default) {
                                                                    hpDocument.addPage(bitmap)
                                                                }
                                                            } finally { bitmap.recycle() }
                                                        }
                                                        val encoded = withContext(Dispatchers.Default) { hpDocument.finish() }
                                                        if (developerModeEnabled) {
                                                            getExternalFilesDir(null)?.let { dir ->
                                                                java.io.File(dir, "last_m1005.prn").writeBytes(encoded)
                                                            }
                                                        }
                                                        discoveryViewModel.sendEncodedPayload(
                                                            deviceId,
                                                            encoded,
                                                            "${printSource.name} · copy ${copyIndex + 1}",
                                                        )
                                                    } else if (isHpM438) {
                                                        selectedPages.forEachIndexed { selectedPos, pageIndex ->
                                                            kotlinx.coroutines.currentCoroutineContext().ensureActive()
                                                            discoveryViewModel.updateUsbPrintProgress(
                                                                "Printing page ${pageIndex + 1}/$pageCount (${selectedPos + 1}/${selectedPages.size}) · copy ${copyIndex + 1}/$copies",
                                                            )
                                                            val bitmap = renderPageBitmap(pageIndex)
                                                            val encoded = try {
                                                                withContext(Dispatchers.Default) {
                                                                    PclXlRasterEncoder.encodeFullPage(bitmap, pclMedia, copies = 1)
                                                                }
                                                            } finally {
                                                                bitmap.recycle()
                                                            }
                                                            if (developerModeEnabled) {
                                                                getExternalFilesDir(null)?.let { dir ->
                                                                    java.io.File(dir, "last_m438.prn").writeBytes(encoded)
                                                                }
                                                            }
                                                            discoveryViewModel.sendEncodedPayload(
                                                                deviceId,
                                                                encoded,
                                                                "${printSource.name} · page ${pageIndex + 1}",
                                                            )
                                                        }
                                                    } else if (isPantumP2200) {
                                                        val pantumDocument = PantumPlEncoder.newDocument()
                                                        selectedPages.forEachIndexed { selectedPos, pageIndex ->
                                                            kotlinx.coroutines.currentCoroutineContext().ensureActive()
                                                            discoveryViewModel.updateUsbPrintProgress(
                                                                "Printing page ${pageIndex + 1}/$pageCount (${selectedPos + 1}/${selectedPages.size}) · copy ${copyIndex + 1}/$copies",
                                                            )
                                                            val bitmap = renderPageBitmap(pageIndex)
                                                            try {
                                                                withContext(Dispatchers.Default) {
                                                                    pantumDocument.addPage(bitmap)
                                                                }
                                                            } finally { bitmap.recycle() }
                                                        }
                                                        val encoded = withContext(Dispatchers.Default) { pantumDocument.finish() }
                                                        if (developerModeEnabled) {
                                                            getExternalFilesDir(null)?.let { dir ->
                                                                java.io.File(dir, "last_pantum.prn").writeBytes(encoded)
                                                            }
                                                        }
                                                        discoveryViewModel.sendEncodedPayload(
                                                            deviceId,
                                                            encoded,
                                                            "${printSource.name} · copy ${copyIndex + 1}",
                                                        )
                                                    } else if (isHp1188) {
                                                        val qpdlDocument = QpdlRasterEncoder.newDocument(copies = 1)
                                                        selectedPages.forEachIndexed { selectedPos, pageIndex ->
                                                            kotlinx.coroutines.currentCoroutineContext().ensureActive()
                                                            discoveryViewModel.updateUsbPrintProgress(
                                                                "Printing page ${pageIndex + 1}/$pageCount (${selectedPos + 1}/${selectedPages.size}) · copy ${copyIndex + 1}/$copies",
                                                            )
                                                            val bitmap = renderPageBitmap(pageIndex)
                                                            try {
                                                                withContext(Dispatchers.Default) {
                                                                    qpdlDocument.addPage(bitmap)
                                                                }
                                                            } finally { bitmap.recycle() }
                                                        }
                                                        val encoded = withContext(Dispatchers.Default) { qpdlDocument.finish() }
                                                        if (developerModeEnabled) {
                                                            getExternalFilesDir(null)?.let { dir ->
                                                                java.io.File(dir, "last_hp1188.prn").writeBytes(encoded)
                                                            }
                                                        }
                                                        discoveryViewModel.sendEncodedPayload(
                                                            deviceId,
                                                            encoded,
                                                            "${printSource.name} · copy ${copyIndex + 1}",
                                                        )
                                                    } else if (isKyocera1800) {
                                                        val kpslDocument = KyoceraKpslEncoder.newDocument(
                                                            copies = 1,
                                                            jobName = printSource.name,
                                                        )
                                                        selectedPages.forEachIndexed { selectedPos, pageIndex ->
                                                            kotlinx.coroutines.currentCoroutineContext().ensureActive()
                                                            discoveryViewModel.updateUsbPrintProgress(
                                                                "Printing page ${pageIndex + 1}/$pageCount (${selectedPos + 1}/${selectedPages.size}) · copy ${copyIndex + 1}/$copies",
                                                            )
                                                            val bitmap = renderPageBitmap(pageIndex)
                                                            try {
                                                                withContext(Dispatchers.Default) {
                                                                    kpslDocument.addPage(bitmap)
                                                                }
                                                            } finally { bitmap.recycle() }
                                                        }
                                                        val encoded = withContext(Dispatchers.Default) { kpslDocument.finish() }
                                                        if (developerModeEnabled) {
                                                            getExternalFilesDir(null)?.let { dir ->
                                                                java.io.File(dir, "last_kyocera.prn").writeBytes(encoded)
                                                            }
                                                        }
                                                        discoveryViewModel.sendEncodedPayload(
                                                            deviceId,
                                                            encoded,
                                                            "${printSource.name} · copy ${copyIndex + 1}",
                                                        )
                                                    } else {
                                                        // Bounded 1-page lookahead pipeline: encode page i+1 on Dispatchers.Default while page i streams over USB.
                                                        coroutineScope {
                                                            val encodedChannel = Channel<Pair<Int, ByteArray>>(capacity = 1)
                                                            launch(Dispatchers.Default) {
                                                                try {
                                                                    for (pageIndex in selectedPages) {
                                                                        ensureActive()
                                                                        val bitmap = renderPageBitmap(pageIndex)
                                                                        val encoded = try {
                                                                            Escp2RasterEncoder.encodeFullPage(bitmap, template, options.isColor, options.quality)
                                                                        } finally {
                                                                            bitmap.recycle()
                                                                        }
                                                                        encodedChannel.send(pageIndex to encoded)
                                                                    }
                                                                    encodedChannel.close()
                                                                } catch (t: Throwable) {
                                                                    encodedChannel.close(t)
                                                                }
                                                            }
                                                            var selectedPos = 0
                                                            for ((pageIndex, encoded) in encodedChannel) {
                                                                ensureActive()
                                                                discoveryViewModel.updateUsbPrintProgress(
                                                                    "Printing page ${pageIndex + 1}/$pageCount (${selectedPos + 1}/${selectedPages.size}) · copy ${copyIndex + 1}/$copies",
                                                                )
                                                                discoveryViewModel.sendEncodedPayload(
                                                                    deviceId,
                                                                    encoded,
                                                                    "${printSource.name} · page ${pageIndex + 1}",
                                                                )
                                                                selectedPos++
                                                            }
                                                        }
                                                    }
                                                }
                                                val submittedPageCount = selectedPages.size * copies
                                                discoveryViewModel.finishUsbPrint("USB accepted $submittedPageCount page${if (submittedPageCount == 1) "" else "s"} for printing.")
                                            } catch (cancelled: CancellationException) {
                                                discoveryViewModel.finishUsbPrint("Printing cancelled.", cancelled = true)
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

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        val uri = when (intent.action) {
            Intent.ACTION_SEND -> IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
            Intent.ACTION_VIEW -> intent.data
            else -> null
        } ?: return

        val mimeType = intent.type ?: contentResolver.getType(uri)
        val isImage = mimeType?.startsWith("image/") == true
        incomingPrintSource = PrintSource(
            name = contentResolver.displayName(uri),
            uri = uri,
            isPhoto = isImage,
        )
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

private fun applyXeroxCrispBw(source: Bitmap): Bitmap {
    val output = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
    val bw = android.graphics.ColorMatrix().apply { setSaturation(0f) }
    val c = 1.65f
    val b = -45f
    val contrast = android.graphics.ColorMatrix(
        floatArrayOf(
            c, 0f, 0f, 0f, b,
            0f, c, 0f, 0f, b,
            0f, 0f, c, 0f, b,
            0f, 0f, 0f, 1f, 0f,
        ),
    )
    contrast.preConcat(bw)
    val paint = android.graphics.Paint().apply {
        colorFilter = android.graphics.ColorMatrixColorFilter(contrast)
    }
    Canvas(output).drawBitmap(source, 0f, 0f, paint)
    return output
}
