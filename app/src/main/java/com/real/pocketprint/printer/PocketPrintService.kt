package com.real.pocketprint.printer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.print.PrintAttributes
import android.print.PrinterCapabilitiesInfo
import android.print.PrinterId
import android.print.PrinterInfo
import android.printservice.PrintJob
import android.printservice.PrintService
import android.printservice.PrinterDiscoverySession
import com.real.pocketprint.util.AppLogger
import de.gmuth.ipp.client.IppJob
import de.gmuth.ipp.client.IppPrinter
import de.gmuth.ipp.core.IppOperation
import de.gmuth.ipp.core.IppRequest
import de.gmuth.ipp.core.IppTag
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.URI
import kotlin.coroutines.coroutineContext

/**
 * Native Android PrintService (Settings -> Printing -> PocketPrint).
 *
 * Phase 1: Manifest wiring + USB OTG & Wi-Fi IPP printer discovery (all callbacks on main thread).
 * Phase 2: Full PDF job dispatch into all 6 pure-Kotlin USB OTG encoders + Wi-Fi IPP.
 */
class PocketPrintService : PrintService() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val activeJobs = HashMap<String, Job>()
    internal val resolvedIppUris = HashMap<String, String>()

    override fun onCreatePrinterDiscoverySession(): PrinterDiscoverySession =
        PocketPrinterDiscoverySession(this, mainHandler)

    override fun onPrintJobQueued(printJob: PrintJob) {
        val jobKey = printJob.id.toString()
        val printerLocalId = printJob.info.printerId?.localId.orEmpty()
        AppLogger.log("PRINT_SERVICE", "Queued job=$jobKey printer=$printerLocalId")

        val dataFd = printJob.document.data
        if (dataFd == null) {
            printJob.fail("Could not read print document data.")
            return
        }

        // Copy the incoming PDF stream to a temp file immediately while the descriptor is valid.
        val tempPdf = try {
            File.createTempFile("pps_job_", ".pdf", cacheDir).also { file ->
                ParcelFileDescriptor.AutoCloseInputStream(dataFd).use { input ->
                    FileOutputStream(file).use { output -> input.copyTo(output) }
                }
            }
        } catch (error: Exception) {
            AppLogger.log("PRINT_SERVICE", "Failed to buffer PDF: ${error.message}")
            printJob.fail("Could not buffer print document.")
            return
        }

        val copies = printJob.info.copies.coerceIn(1, 99)
        val jobTitle = printJob.info.label?.takeIf { it.isNotBlank() } ?: "PocketPrint Job"
        val isColor = printJob.info.attributes.colorMode == PrintAttributes.COLOR_MODE_COLOR
        val mediaId = printJob.info.attributes.mediaSize?.id.orEmpty()

        val started = printJob.start()
        if (!started) {
            tempPdf.delete()
            return
        }

        val job = serviceScope.launch {
            try {
                when {
                    printerLocalId.startsWith("usb_") -> {
                        dispatchUsbPdf(tempPdf, printerLocalId, copies, jobTitle, isColor, mediaId)
                    }
                    printerLocalId.startsWith("ipp_") -> {
                        val ippUri = resolvedIppUris[printerLocalId]
                            ?: error("Wi-Fi printer address is still resolving. Try again in a moment.")
                        dispatchWifiIppPdf(tempPdf, ippUri, copies, jobTitle, isColor)
                    }
                    else -> error("Unsupported printer target.")
                }
                mainHandler.post {
                    activeJobs.remove(jobKey)
                    if (!printJob.isCancelled && !printJob.isCompleted && !printJob.isFailed) {
                        printJob.complete()
                    }
                }
            } catch (error: kotlinx.coroutines.CancellationException) {
                mainHandler.post {
                    activeJobs.remove(jobKey)
                    if (!printJob.isCancelled) printJob.cancel()
                }
            } catch (error: Exception) {
                AppLogger.log("PRINT_SERVICE", "Print job failed: ${error.message}")
                val msg = error.message?.takeIf { it.isNotBlank() } ?: "Print failed."
                mainHandler.post {
                    activeJobs.remove(jobKey)
                    if (!printJob.isCancelled && !printJob.isFailed) printJob.fail(msg)
                }
            } finally {
                tempPdf.delete()
            }
        }
        activeJobs[jobKey] = job
    }

    override fun onRequestCancelPrintJob(printJob: PrintJob) {
        val jobKey = printJob.id.toString()
        AppLogger.log("PRINT_SERVICE", "Cancel requested for job=$jobKey")
        activeJobs.remove(jobKey)?.cancel()
        if (!printJob.isCancelled) {
            printJob.cancel()
        }
    }

    override fun onDestroy() {
        serviceScope.cancel()
        activeJobs.clear()
        super.onDestroy()
    }

    private suspend fun dispatchUsbPdf(
        pdfFile: File,
        localId: String,
        copies: Int,
        jobTitle: String,
        isColor: Boolean,
        mediaId: String,
    ) {
        val parts = localId.split("_")
        val vid = parts.getOrNull(1)?.toIntOrNull() ?: error("Invalid USB printer ID.")
        val pid = parts.getOrNull(2)?.toIntOrNull() ?: error("Invalid USB printer ID.")

        val usbManager = getSystemService(Context.USB_SERVICE) as UsbManager
        val device = usbManager.deviceList.values.firstOrNull {
            it.vendorId == vid && it.productId == pid
        } ?: error("USB printer disconnected.")

        if (!usbManager.hasPermission(device)) {
            error("Open PocketPrint once to grant USB permission for this printer.")
        }

        val isHpM1005 = vid == 0x03F0 && pid == 0x3B17
        val isHpM438 = vid == 0x03F0 && pid == 0x0F71
        val isPantumP2200 = vid == 0x232B && pid == 0xA42E
        val isHp1188 = vid == 0x03F0 && pid == 0x079E
        val isKyocera1800 = vid == 0x0482 && pid == 0x0606
        val isEpson = vid == 0x04B8 && pid == 0x1188

        val paperLabel = when {
            mediaId.contains("A5", ignoreCase = true) -> "A5"
            mediaId.contains("A6", ignoreCase = true) -> "A6"
            else -> "A4"
        }
        val pclMedia = if (paperLabel == "A5") {
            PclXlRasterEncoder.PclMediaSize.A5
        } else {
            PclXlRasterEncoder.PclMediaSize.A4
        }
        val paperProfile = PaperProfiles.fromLabel(paperLabel)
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
            else -> paperProfile.standardRasterHeightPx
        }

        val pfd = ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY)
        pfd.use { descriptor ->
            val renderer = PdfRenderer(descriptor)
            renderer.use { pdf ->
                if (pdf.pageCount == 0) error("PDF has no pages.")
                val template = if (isEpson) {
                    assets.open(Escp2RasterEncoder.TEMPLATE_ASSET).use { it.readBytes() }
                } else {
                    ByteArray(0)
                }

                for (copyIndex in 0 until copies) {
                    coroutineContext.ensureActive()
                    when {
                        isHpM1005 -> {
                            val doc = XqxRasterEncoder.newDocument(copies = 1)
                            renderAllPages(pdf, targetWidth, targetHeight) { bitmap -> doc.addPage(bitmap) }
                            writeUsbPayload(usbManager, device, doc.finish())
                        }
                        isHpM438 -> {
                            renderAllPages(pdf, targetWidth, targetHeight) { bitmap ->
                                writeUsbPayload(
                                    usbManager,
                                    device,
                                    PclXlRasterEncoder.encodeFullPage(bitmap, pclMedia, copies = 1),
                                )
                            }
                        }
                        isPantumP2200 -> {
                            val doc = PantumPlEncoder.newDocument()
                            renderAllPages(pdf, targetWidth, targetHeight) { bitmap -> doc.addPage(bitmap) }
                            writeUsbPayload(usbManager, device, doc.finish())
                        }
                        isHp1188 -> {
                            val doc = QpdlRasterEncoder.newDocument(copies = 1)
                            renderAllPages(pdf, targetWidth, targetHeight) { bitmap -> doc.addPage(bitmap) }
                            writeUsbPayload(usbManager, device, doc.finish())
                        }
                        isKyocera1800 -> {
                            val doc = KyoceraKpslEncoder.newDocument(copies = 1, jobName = jobTitle)
                            renderAllPages(pdf, targetWidth, targetHeight) { bitmap -> doc.addPage(bitmap) }
                            writeUsbPayload(usbManager, device, doc.finish())
                        }
                        else -> {
                            // Epson L-Series ESC/P2 default path
                            renderAllPages(pdf, targetWidth, targetHeight) { bitmap ->
                                val encoded = Escp2RasterEncoder.encodeFullPage(
                                    bitmap = bitmap,
                                    capturedTemplate = template,
                                    isColor = isColor,
                                    quality = PrintQuality.STANDARD,
                                )
                                writeUsbPayload(usbManager, device, encoded)
                            }
                        }
                    }
                    AppLogger.log("PRINT_SERVICE", "USB copy ${copyIndex + 1}/$copies sent to $localId")
                }
            }
        }
    }

    private suspend fun renderAllPages(
        pdf: PdfRenderer,
        targetWidth: Int,
        targetHeight: Int,
        onPageBitmap: suspend (Bitmap) -> Unit,
    ) {
        for (pageIndex in 0 until pdf.pageCount) {
            coroutineContext.ensureActive()
            val bitmap = Bitmap.createBitmap(targetWidth, targetHeight, Bitmap.Config.ARGB_8888)
            try {
                Canvas(bitmap).drawColor(Color.WHITE)
                pdf.openPage(pageIndex).use { page ->
                    page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                }
                onPageBitmap(bitmap)
            } finally {
                bitmap.recycle()
            }
        }
    }

    private suspend fun writeUsbPayload(
        usbManager: UsbManager,
        device: UsbDevice,
        payload: ByteArray,
    ) {
        val printerInterface: UsbInterface = (0 until device.interfaceCount)
            .map(device::getInterface)
            .firstOrNull { iface ->
                iface.interfaceClass == UsbConstants.USB_CLASS_PRINTER &&
                    iface.interfaceProtocol == 0x02 &&
                    (0 until iface.endpointCount).map(iface::getEndpoint).any { ep ->
                        ep.type == UsbConstants.USB_ENDPOINT_XFER_BULK &&
                            ep.direction == UsbConstants.USB_DIR_OUT
                    }
            } ?: error("No bidirectional USB printer interface found.")

        val outEndpoint = (0 until printerInterface.endpointCount)
            .map(printerInterface::getEndpoint)
            .first {
                it.type == UsbConstants.USB_ENDPOINT_XFER_BULK &&
                    it.direction == UsbConstants.USB_DIR_OUT
            }

        var connection: UsbDeviceConnection? = null
        var claimed = false
        try {
            connection = usbManager.openDevice(device) ?: error("Could not open USB printer.")
            if (!connection.claimInterface(printerInterface, true)) {
                error("Could not claim USB printer interface.")
            }
            claimed = true
            var offset = 0
            var retries = 0
            while (offset < payload.size) {
                coroutineContext.ensureActive()
                val chunkLen = minOf(USB_WRITE_CHUNK_SIZE, payload.size - offset)
                val written = connection.bulkTransfer(outEndpoint, payload, offset, chunkLen, USB_BULK_TIMEOUT_MS)
                if (written > 0) {
                    offset += written
                    retries = 0
                } else {
                    retries++
                    if (retries > 20) error("USB transfer timed out.")
                }
            }
        } finally {
            if (claimed) runCatching { connection?.releaseInterface(printerInterface) }
            runCatching { connection?.close() }
        }
    }

    private fun dispatchWifiIppPdf(
        pdfFile: File,
        ippUriString: String,
        copies: Int,
        jobTitle: String,
        isColor: Boolean,
    ) {
        val printerUri = URI.create(ippUriString)
        val printer = IppPrinter(printerUri)
        val requestedMode = if (isColor) "color" else "monochrome"
        val modes: List<String> = if (printer.attributes.containsKey("print-color-mode-supported")) {
            printer.attributes.getValues("print-color-mode-supported")
        } else emptyList()

        FileInputStream(pdfFile).use { inputStream ->
            val request = IppRequest(IppOperation.PrintJob, printerUri).apply {
                operationGroup.attribute("document-format", IppTag.MimeMediaType, "application/pdf")
                createAttributesGroup(IppTag.Job).apply {
                    attribute("job-name", IppTag.NameWithoutLanguage, jobTitle)
                    attribute("copies", IppTag.Integer, copies.coerceIn(1, 99))
                    if (requestedMode in modes) {
                        attribute("print-color-mode", IppTag.Keyword, requestedMode)
                    }
                }
                documentInputStream = inputStream
            }
            val response = printer.ippClient.exchange(request)
            val ippJob = IppJob(printer, response)
            AppLogger.log("PRINT_SERVICE", "IPP job submitted id=${ippJob.id} uri=$ippUriString")
        }
    }

    companion object {
        private const val USB_WRITE_CHUNK_SIZE = 16_384
        private const val USB_BULK_TIMEOUT_MS = 5_000
    }
}

private class PocketPrinterDiscoverySession(
    private val service: PocketPrintService,
    private val mainHandler: Handler,
) : PrinterDiscoverySession() {
    private val usbManager = service.getSystemService(Context.USB_SERVICE) as UsbManager
    private val nsdManager = service.getSystemService(Context.NSD_SERVICE) as NsdManager
    private val discovered = LinkedHashMap<PrinterId, PrinterInfo>()
    private var nsdListener: NsdManager.DiscoveryListener? = null
    private var isDiscovering = false
    private var isDestroyed = false

    override fun onStartPrinterDiscovery(priorityList: List<PrinterId>) {
        if (isDestroyed || isDiscovering) return
        isDiscovering = true
        AppLogger.log("PRINT_SERVICE", "Starting system printer discovery")
        runCatching { discoverUsbPrinters() }
            .onFailure { AppLogger.log("PRINT_SERVICE", "USB discovery failed: ${it.message}") }
        startWifiIppDiscovery()
    }

    override fun onStopPrinterDiscovery() {
        if (!isDiscovering) return
        isDiscovering = false
        stopWifiIppDiscovery()
    }

    override fun onValidatePrinters(printerIds: List<PrinterId>) {
        val valid = printerIds.mapNotNull { id -> discovered[id] }
        if (valid.isNotEmpty()) {
            addPrinters(valid)
        }
    }

    override fun onStartPrinterStateTracking(printerId: PrinterId) {
        val existing = discovered[printerId] ?: return
        addPrinters(listOf(existing))
    }

    override fun onStopPrinterStateTracking(printerId: PrinterId) = Unit

    override fun onDestroy() {
        isDestroyed = true
        isDiscovering = false
        stopWifiIppDiscovery()
        discovered.clear()
    }

    private fun discoverUsbPrinters() {
        val usbPrinters = usbManager.deviceList.values
            .filter(::isPrinterCandidate)
            .map(::buildUsbPrinterInfo)

        if (usbPrinters.isNotEmpty()) {
            usbPrinters.forEach { discovered[it.id] = it }
            addPrinters(usbPrinters)
            AppLogger.log("PRINT_SERVICE", "Discovered ${usbPrinters.size} USB printer(s)")
        }
    }

    private fun isPrinterCandidate(device: UsbDevice): Boolean {
        if (device.deviceClass == UsbConstants.USB_CLASS_PRINTER) return true
        for (i in 0 until device.interfaceCount) {
            if (device.getInterface(i).interfaceClass == UsbConstants.USB_CLASS_PRINTER) {
                return true
            }
        }
        return false
    }

    private fun buildUsbPrinterInfo(device: UsbDevice): PrinterInfo {
        val vid = device.vendorId
        val pid = device.productId
        val localId = "usb_${vid}_${pid}_${device.deviceId}"
        val printerId = service.generatePrinterId(localId)

        val (friendlyName, isMonoOnly, supportsA5A6) = when {
            vid == 0x04B8 && pid == 0x1188 -> Triple("Epson L-Series (USB OTG)", false, true)
            vid == 0x03F0 && pid == 0x3B17 -> Triple("HP LaserJet M1005 (USB OTG)", true, false)
            vid == 0x03F0 && pid == 0x0F71 -> Triple("HP LaserJet M438nda (USB OTG)", true, true)
            vid == 0x232B && pid == 0xA42E -> Triple("Pantum P2200 (USB OTG)", true, false)
            vid == 0x03F0 && pid == 0x079E -> Triple("HP Laser MFP 1188a (USB OTG)", true, false)
            vid == 0x0482 && pid == 0x0606 -> Triple("Kyocera TASKalfa 1800 (USB OTG)", true, false)
            else -> {
                val label = device.productName?.takeIf { it.isNotBlank() } ?: "USB Printer"
                Triple("$label (USB OTG)", false, false)
            }
        }

        val caps = PrinterCapabilitiesInfo.Builder(printerId).apply {
            addMediaSize(PrintAttributes.MediaSize.ISO_A4, true)
            if (supportsA5A6) {
                addMediaSize(PrintAttributes.MediaSize.ISO_A5, false)
                if (!isMonoOnly) {
                    addMediaSize(PrintAttributes.MediaSize.ISO_A6, false)
                }
            }
            if (isMonoOnly) {
                addResolution(PrintAttributes.Resolution("600dpi", "600 DPI", 600, 600), true)
                setColorModes(
                    PrintAttributes.COLOR_MODE_MONOCHROME,
                    PrintAttributes.COLOR_MODE_MONOCHROME,
                )
            } else {
                addResolution(PrintAttributes.Resolution("360dpi", "360 DPI", 360, 360), true)
                setColorModes(
                    PrintAttributes.COLOR_MODE_COLOR or PrintAttributes.COLOR_MODE_MONOCHROME,
                    PrintAttributes.COLOR_MODE_COLOR,
                )
            }
            setMinMargins(PrintAttributes.Margins.NO_MARGINS)
        }.build()

        return PrinterInfo.Builder(printerId, friendlyName, PrinterInfo.STATUS_IDLE)
            .setDescription("PocketPrint Direct USB")
            .setCapabilities(caps)
            .build()
    }

    private fun startWifiIppDiscovery() {
        val listener = object : NsdManager.DiscoveryListener {
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                AppLogger.log("PRINT_SERVICE", "NSD start failed: $errorCode")
                nsdListener = null
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                AppLogger.log("PRINT_SERVICE", "NSD stop failed: $errorCode")
            }

            override fun onDiscoveryStarted(serviceType: String) = Unit

            override fun onDiscoveryStopped(serviceType: String) = Unit

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                if (serviceInfo.serviceType?.contains("_ipp") != true) return
                val serviceName = serviceInfo.serviceName ?: return
                val localId = "ipp_$serviceName"

                // Resolve host/port/rp in background so Phase 2 IPP dispatch has the exact URI.
                runCatching {
                    nsdManager.resolveService(
                        serviceInfo,
                        object : NsdManager.ResolveListener {
                            override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) = Unit

                            override fun onServiceResolved(resolved: NsdServiceInfo) {
                                val host = resolved.host?.hostAddress ?: return
                                val port = if (resolved.port > 0) resolved.port else 631
                                val rpBytes = resolved.attributes["rp"]
                                val rp = rpBytes?.decodeToString()?.trim('/') ?: "ipp/print"
                                service.resolvedIppUris[localId] = "ipp://$host:$port/$rp"
                            }
                        },
                    )
                }

                // generatePrinterId() and addPrinters() MUST run on the main thread!
                mainHandler.post {
                    if (isDestroyed || !isDiscovering) return@post
                    val printerId = service.generatePrinterId(localId)
                    val caps = PrinterCapabilitiesInfo.Builder(printerId)
                        .addMediaSize(PrintAttributes.MediaSize.ISO_A4, true)
                        .addMediaSize(PrintAttributes.MediaSize.ISO_A5, false)
                        .addResolution(PrintAttributes.Resolution("600dpi", "600 DPI", 600, 600), true)
                        .setColorModes(
                            PrintAttributes.COLOR_MODE_COLOR or PrintAttributes.COLOR_MODE_MONOCHROME,
                            PrintAttributes.COLOR_MODE_COLOR,
                        )
                        .setMinMargins(PrintAttributes.Margins.NO_MARGINS)
                        .build()
                    val info = PrinterInfo.Builder(
                        printerId,
                        "$serviceName (Wi-Fi)",
                        PrinterInfo.STATUS_IDLE,
                    )
                        .setDescription("PocketPrint Wi-Fi IPP")
                        .setCapabilities(caps)
                        .build()

                    discovered[printerId] = info
                    addPrinters(listOf(info))
                }
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                val serviceName = serviceInfo.serviceName ?: return
                val localId = "ipp_$serviceName"
                service.resolvedIppUris.remove(localId)
                mainHandler.post {
                    if (isDestroyed) return@post
                    val printerId = service.generatePrinterId(localId)
                    if (discovered.remove(printerId) != null) {
                        removePrinters(listOf(printerId))
                    }
                }
            }
        }

        nsdListener = listener
        runCatching {
            nsdManager.discoverServices(IPP_SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
        }.onFailure { error ->
            AppLogger.log("PRINT_SERVICE", "NSD discovery unavailable: ${error.message}")
            nsdListener = null
        }
    }

    private fun stopWifiIppDiscovery() {
        val listener = nsdListener ?: return
        nsdListener = null
        runCatching { nsdManager.stopServiceDiscovery(listener) }
    }

    companion object {
        private const val IPP_SERVICE_TYPE = "_ipp._tcp."
    }
}
