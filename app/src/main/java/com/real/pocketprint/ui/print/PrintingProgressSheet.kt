package com.real.pocketprint.ui.print

import android.app.Application
import android.widget.Toast
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.RectF
import android.graphics.pdf.PdfRenderer
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Print
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.Icon
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.real.pocketprint.util.FeedbackApi
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.real.pocketprint.printer.PclXlRasterEncoder
import com.real.pocketprint.printer.WifiPrinterDetails
import com.real.pocketprint.printer.PrinterDiscoveryUiState
import de.gmuth.ipp.client.IppJob
import de.gmuth.ipp.client.IppPrinter
import de.gmuth.ipp.core.IppOperation
import de.gmuth.ipp.core.IppRequest
import de.gmuth.ipp.core.IppTag
import java.io.File
import java.net.URI
import java.util.Locale

data class PrintJobUiState(
    val fileName: String = "",
    val copies: Int = 1,
    val paperSize: String = "A4",
    val colorMode: Boolean = true,
    val progress: Float? = null,
    val status: String = "Ready to print",
    val isRunning: Boolean = false,
    val isComplete: Boolean = false,
    val errorMessage: String? = null,
    val jobId: Int? = null,
    val printerName: String? = null,
)

class PrintJobViewModel(application: Application) : AndroidViewModel(application) {
    private val _uiState = MutableStateFlow(PrintJobUiState())
    val uiState = _uiState.asStateFlow()
    private var printJob: Job? = null
    @Volatile private var cancellationRequested = false

    fun startPrint(
        source: PrintSource,
        printerDetails: WifiPrinterDetails?,
        copies: Int,
        paperSize: String,
        colorMode: Boolean,
    ) {
        printJob?.cancel()
        cancellationRequested = false
        val printerName = printerDetails?.serviceName
        _uiState.value = PrintJobUiState(
            fileName = source.name,
            copies = copies,
            paperSize = paperSize,
            colorMode = colorMode,
            status = "Connecting to Wi-Fi printer…",
            isRunning = true,
            printerName = printerName,
        )
        printJob = viewModelScope.launch {
            var tempDocument: File? = null
            try {
                val details = requireNotNull(printerDetails) { "Select a discovered Wi-Fi IPP printer on Home first." }
                val uri = details.ippUri()
                _uiState.value = _uiState.value.copy(status = "Checking printer formats…")
                val printer = withContext(Dispatchers.IO) { IppPrinter(uri) }
                val inputFile = withContext(Dispatchers.IO) { prepareInputFile(source) }
                tempDocument = inputFile.first
                val directMimeType = inputFile.second
                val (submitFile, mimeType) = when {
                    directMimeType in printer.documentFormatSupported -> inputFile
                    "application/vnd.hp-PCLXL" in printer.documentFormatSupported -> {
                        _uiState.value = _uiState.value.copy(status = "Encoding PCL-XL for printer…")
                        val pclFile = withContext(Dispatchers.Default) {
                            encodeSourceToPclXlFile(source, directMimeType, paperSize, copies)
                        }
                        inputFile.first.delete()
                        tempDocument = pclFile
                        pclFile to "application/vnd.hp-PCLXL"
                    }
                    else -> error(
                        "${details.serviceName} does not advertise $directMimeType. Supported: ${printer.documentFormatSupported.joinToString().ifBlank { "none reported" }}",
                    )
                }

                val requestedMode = if (colorMode) "color" else "monochrome"
                val modes: List<String> = if (printer.attributes.containsKey("print-color-mode-supported")) {
                    printer.attributes.getValues("print-color-mode-supported")
                } else emptyList()
                val mediaCodes = printer.mediaSupported
                val requestedMedia = when (paperSize.uppercase()) {
                    "A4" -> mediaCodes.firstOrNull { it.contains("a4", true) }
                    "A5" -> mediaCodes.firstOrNull { it.contains("a5", true) }
                    "A6" -> mediaCodes.firstOrNull { it.contains("a6", true) }
                    else -> null
                }
                _uiState.value = _uiState.value.copy(status = "Submitting print job…")
                val ippJob = withContext(Dispatchers.IO) {
                    val documentStream = submitFile.inputStream()
                    val request = IppRequest(IppOperation.PrintJob, uri).apply {
                        operationGroup.attribute("document-format", IppTag.MimeMediaType, mimeType)
                        createAttributesGroup(IppTag.Job).apply {
                            attribute("job-name", IppTag.NameWithoutLanguage, source.name)
                            attribute("copies", IppTag.Integer, copies.coerceIn(1, 99))
                            if (requestedMode in modes) {
                                attribute("print-color-mode", IppTag.Keyword, requestedMode)
                            }
                            requestedMedia?.let { attribute("media", IppTag.Keyword, it) }
                        }
                        documentInputStream = documentStream
                    }
                    val response = try {
                        printer.ippClient.exchange(request)
                    } finally {
                        documentStream.close()
                    }
                    IppJob(printer, response)
                }
                _uiState.value = _uiState.value.copy(
                    jobId = ippJob.id,
                    status = "Job ${ippJob.id} accepted · ${ippJob.state}",
                )
                if (cancellationRequested) {
                    withContext(Dispatchers.IO) { ippJob.cancel() }
                    _uiState.value = _uiState.value.copy(status = "Cancellation requested", isRunning = false)
                    return@launch
                }

                while (true) {
                    currentCoroutineContext().ensureActive()
                    if (cancellationRequested) {
                        _uiState.value = _uiState.value.copy(status = "Cancelling print job…")
                        withContext(Dispatchers.IO) { ippJob.cancel() }
                        _uiState.value = _uiState.value.copy(status = "Cancellation requested", isRunning = false)
                        break
                    }
                    delay(1800)
                    withContext(Dispatchers.IO) { ippJob.updateAttributes() }
                    val stateText = ippJob.state.toString()
                    val completed = runCatching { ippJob.impressionsCompleted }.getOrNull()
                    val isTerminal = ippJob.isTerminated()
                    _uiState.value = _uiState.value.copy(
                        status = buildString {
                            append("Printer job: ").append(stateText)
                            if (completed != null && completed > 0) append(" · $completed impressions completed")
                        },
                        progress = null,
                        isRunning = !isTerminal,
                        isComplete = ippJob.isCompleted(),
                    )
                    if (isTerminal) break
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (exception: Exception) {
                _uiState.value = _uiState.value.copy(
                    status = "Print job failed",
                    isRunning = false,
                    isComplete = false,
                    errorMessage = exception.message ?: exception.javaClass.simpleName,
                )
            } finally {
                tempDocument?.delete()
            }
        }
    }

    fun cancelPrint() {
        cancellationRequested = true
        _uiState.value = _uiState.value.copy(status = "Stopping print submission…")
    }

    private fun encodeSourceToPclXlFile(
        source: PrintSource,
        directMimeType: String,
        paperSize: String,
        copies: Int,
    ): File {
        val uri = requireNotNull(source.uri) { "No file URI available for PCL-XL conversion." }
        val resolver = getApplication<Application>().contentResolver
        val pclMedia = when (paperSize.uppercase(Locale.ROOT)) {
            "A5" -> PclXlRasterEncoder.PclMediaSize.A5
            else -> PclXlRasterEncoder.PclMediaSize.A4
        }
        val targetW = pclMedia.widthPx600
        val targetH = pclMedia.heightPx600
        val canvasBitmap = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
        val encoded = try {
            val canvas = Canvas(canvasBitmap).apply { drawColor(AndroidColor.WHITE) }
            if (directMimeType == "application/pdf") {
                resolver.openFileDescriptor(uri, "r")?.use { pfd ->
                    PdfRenderer(pfd).use { renderer ->
                        require(renderer.pageCount > 0) { "PDF has no pages." }
                        renderer.openPage(0).use { page ->
                            val scale = minOf(targetW.toFloat() / page.width, targetH.toFloat() / page.height)
                            val drawW = page.width * scale
                            val drawH = page.height * scale
                            val bmpW = drawW.toInt().coerceAtLeast(1)
                            val bmpH = drawH.toInt().coerceAtLeast(1)
                            val pageBmp = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
                            try {
                                Canvas(pageBmp).drawColor(AndroidColor.WHITE)
                                page.render(pageBmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                                val left = (targetW - drawW) / 2f
                                val top = (targetH - drawH) / 2f
                                canvas.drawBitmap(pageBmp, null, RectF(left, top, left + drawW, top + drawH), null)
                            } finally {
                                pageBmp.recycle()
                            }
                        }
                    }
                } ?: error("Could not open PDF for PCL-XL rendering.")
            } else {
                val decoded = resolver.openInputStream(uri)?.use(BitmapFactory::decodeStream)
                    ?: error("Could not decode image for PCL-XL rendering.")
                try {
                    val scale = minOf(targetW.toFloat() / decoded.width, targetH.toFloat() / decoded.height)
                    val drawW = decoded.width * scale
                    val drawH = decoded.height * scale
                    val left = (targetW - drawW) / 2f
                    val top = (targetH - drawH) / 2f
                    canvas.drawBitmap(decoded, null, RectF(left, top, left + drawW, top + drawH), null)
                } finally {
                    decoded.recycle()
                }
            }
            PclXlRasterEncoder.encodeFullPage(canvasBitmap, pclMedia, copies)
        } finally {
            canvasBitmap.recycle()
        }
        return File.createTempFile("pocketprint-pclxl-", ".prn", getApplication<Application>().cacheDir).apply {
            writeBytes(encoded)
        }
    }

    private fun prepareInputFile(source: PrintSource): Pair<File, String> {
        val uri = requireNotNull(source.uri) { "This recent-file preview has no file content. Pick a file from Browse to print it." }
        val resolver = getApplication<Application>().contentResolver
        val mimeType = (resolver.getType(uri) ?: mimeFromName(source.name))
            ?.lowercase(Locale.ROOT)
            ?: error("Could not identify the selected file format.")
        require(mimeType == "application/pdf" || mimeType == "image/jpeg" || mimeType == "image/png") {
            "Only PDF, JPEG, and PNG are supported for this IPP print path (selected: $mimeType)."
        }
        val output = File.createTempFile("pocketprint-", ".${if (mimeType == "application/pdf") "pdf" else if (mimeType == "image/png") "png" else "jpg"}", getApplication<Application>().cacheDir)
        resolver.openInputStream(uri)?.use { input -> output.outputStream().use(input::copyTo) }
            ?: error("Could not open the selected file.")
        return output to mimeType
    }

    private fun mimeFromName(name: String): String? = when (name.substringAfterLast('.', "").lowercase(Locale.ROOT)) {
        "pdf" -> "application/pdf"
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        else -> null
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun PrintingProgressSheet(
    printJobViewModel: PrintJobViewModel,
    onDismiss: () -> Unit,
    onCancel: () -> Unit,
) {
    val job by printJobViewModel.uiState.collectAsState()
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = MaterialTheme.shapes.extraLarge,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            Surface(
                modifier = Modifier.align(Alignment.CenterHorizontally).size(width = 36.dp, height = 4.dp),
                shape = CircleShape,
                color = MaterialTheme.colorScheme.outlineVariant,
            ) {}

            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Surface(
                    modifier = Modifier.size(48.dp),
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                ) {
                    Icon(
                        if (job.isComplete) Icons.Rounded.CheckCircle else Icons.Rounded.Print,
                        contentDescription = null,
                        modifier = Modifier.padding(11.dp),
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        when {
                            job.isComplete -> "Print Complete"
                            job.jobId != null -> "Printing ${job.fileName}"
                            else -> "Preparing ${job.fileName}"
                        },
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                    )
                    Text(
                        "${job.paperSize} • ${if (job.colorMode) "Color" else "B&W"} • ${job.copies} ${if (job.copies == 1) "copy" else "copies"}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                job.jobId?.let { Text("#$it", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary) }
            }

            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(job.status, style = MaterialTheme.typography.bodyMedium)
                    Text(job.printerName ?: "IPP", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (job.isRunning) {
                    val progress = job.progress
                    if (progress == null) LinearProgressIndicator(modifier = Modifier.fillMaxWidth().height(10.dp))
                    else LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth().height(10.dp))
                }
                job.errorMessage?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }

            Text(
                "Status is read from the printer's IPP job. Printers may not report a percentage.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (!job.isRunning) {
                val context = LocalContext.current
                val reportScope = rememberCoroutineScope()
                var reporting by remember { mutableStateOf(false) }
                var reported by remember { mutableStateOf(false) }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (job.errorMessage != null && !job.isComplete) {
                        OutlinedButton(
                            enabled = !reporting && !reported,
                            onClick = {
                                reporting = true
                                val modelLabel = job.printerName ?: "Wi-Fi IPP Printer"
                                val details = "IPP error: ${job.errorMessage}"
                                reportScope.launch {
                                    val ok = FeedbackApi.submit(modelLabel, details)
                                    reporting = false
                                    if (ok) {
                                        reported = true
                                        Toast.makeText(context, "Issue reported. Thanks!", Toast.LENGTH_SHORT).show()
                                    } else {
                                        Toast.makeText(context, "Could not send report. Check internet.", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxWidth().height(46.dp),
                        ) {
                            Text(
                                when {
                                    reported -> "Issue Reported ✓"
                                    reporting -> "Sending Report…"
                                    else -> "Report Printer Issue"
                                },
                            )
                        }
                    }
                    Button(onClick = onDismiss, modifier = Modifier.fillMaxWidth().height(50.dp)) {
                        Text(if (job.isComplete) "Done" else "Close")
                    }
                }
            } else {
                OutlinedButton(onClick = onCancel, modifier = Modifier.fillMaxWidth().height(50.dp)) {
                    Text("Cancel")
                }
            }
            Spacer(Modifier.height(2.dp))
        }
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun UsbPrintingProgressSheet(
    state: PrinterDiscoveryUiState,
    onDismiss: () -> Unit,
    onCancel: () -> Unit,
) {
    val transferDevice = state.usbDevices.firstOrNull { it.deviceId == state.usbTransferDeviceId }
        ?: state.usbDevices.firstOrNull { it.hasPrinterClass }
    val printerLabel = when {
        transferDevice?.vendorId == "0x03F0" && transferDevice?.productId == "0x3B17" ->
            "HP LaserJet M1005 · USB OTG"
        transferDevice?.manufacturerName?.contains("epson", ignoreCase = true) == true ||
            transferDevice?.productName?.contains("epson", ignoreCase = true) == true ->
            "Epson USB OTG"
        !transferDevice?.productName.isNullOrBlank() -> "${transferDevice?.productName} · USB OTG"
        else -> "USB OTG printer"
    }

    ModalBottomSheet(
        onDismissRequest = { if (!state.usbTransferInProgress) onDismiss() },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = MaterialTheme.shapes.extraLarge,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Surface(
                modifier = Modifier.align(Alignment.CenterHorizontally).size(width = 36.dp, height = 4.dp),
                shape = CircleShape,
                color = MaterialTheme.colorScheme.outlineVariant,
            ) {}
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Surface(
                    modifier = Modifier.size(48.dp),
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                ) {
                    Icon(
                        if (state.usbTransferInProgress) Icons.Rounded.Print else Icons.Rounded.CheckCircle,
                        contentDescription = null,
                        modifier = Modifier.padding(11.dp),
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        if (state.usbTransferInProgress) "Printing over USB" else "USB print status",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(printerLabel, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Text(
                state.usbPrintProgressText ?: state.usbTransferStatus ?: "Preparing print…",
                style = MaterialTheme.typography.bodyMedium,
            )
            if (state.usbTransferInProgress) {
                if (state.usbTransferTotalBytes > 0) {
                    LinearProgressIndicator(
                        progress = {
                            (state.usbTransferSentBytes.toFloat() / state.usbTransferTotalBytes.toFloat()).coerceIn(0f, 1f)
                        },
                        modifier = Modifier.fillMaxWidth().height(10.dp),
                    )
                    Text(
                        "${state.usbTransferSentBytes / 1024} / ${state.usbTransferTotalBytes / 1024} KB sent",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth().height(10.dp))
                }
                OutlinedButton(onClick = onCancel, modifier = Modifier.fillMaxWidth().height(50.dp)) {
                    Text("Cancel printing")
                }
            } else {
                state.usbTransferStatus?.takeIf { it.contains("failed", true) || it.contains("error", true) }?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
                Button(onClick = onDismiss, modifier = Modifier.fillMaxWidth().height(50.dp)) { Text("Done") }
            }
        }
    }
}
