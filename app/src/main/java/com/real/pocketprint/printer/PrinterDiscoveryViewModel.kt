package com.real.pocketprint.printer

import android.app.Application
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import org.json.JSONArray
import org.json.JSONObject
import android.content.IntentFilter
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbManager
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import com.real.pocketprint.util.AppLogger
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

data class UsbInterfaceDetails(
    val interfaceNumber: Int,
    val interfaceClass: Int,
    val interfaceSubClass: Int,
    val interfaceProtocol: Int,
    val endpoints: List<UsbEndpointDetails> = emptyList(),
    val claimCheck: String? = null,
) {
    val isPrinterInterface: Boolean get() = interfaceClass == UsbConstants.USB_CLASS_PRINTER
    val isIppOverUsb: Boolean get() = isPrinterInterface && interfaceProtocol == 0x04
}

data class UsbEndpointDetails(
    val address: Int,
    val direction: Int,
    val transferType: Int,
    val maxPacketSize: Int,
)

data class UsbDeviceDetails(
    val deviceId: Int,
    val productName: String?,
    val manufacturerName: String?,
    val vendorId: String,
    val productId: String,
    val deviceClass: Int,
    val deviceSubClass: Int,
    val deviceProtocol: Int,
    val interfaces: List<UsbInterfaceDetails>,
    val hasUsbPermission: Boolean,
    val permissionDenied: Boolean,
) {
    val hasPrinterClass: Boolean
        get() = deviceClass == UsbConstants.USB_CLASS_PRINTER || interfaces.any { it.isPrinterInterface }
}

data class WifiPrinterDetails(
    val serviceName: String,
    val hostAddress: String?,
    val port: Int,
    val resourcePath: String? = null,
) {
    fun ippUri(): java.net.URI {
        val host = hostAddress ?: error("Printer address is unavailable")
        val path = resourcePath?.takeIf { it.isNotBlank() } ?: error("IPP queue path is unavailable")
        return java.net.URI("ipp", null, host, port, "/${path.trimStart('/')}", null, null)
    }
}

enum class PrintJobStatus(val label: String) {
    PRINTING("Printing"),
    PRINTED("Printed"),
    CANCELLED("Cancelled"),
    FAILED("Failed"),
}

data class PrintHistoryItem(
    val id: Long,
    val title: String,
    val paperSize: String,
    val qualityLabel: String,
    val copies: Int,
    val timestampMillis: Long,
    val status: PrintJobStatus,
    val statusDetail: String,
    val uriString: String? = null,
    val isPhoto: Boolean = false,
)

data class PrinterDiscoveryUiState(
    val usbDevices: List<UsbDeviceDetails> = emptyList(),
    val wifiPrinters: List<WifiPrinterDetails> = emptyList(),
    val isScanningWifi: Boolean = false,
    val wifiPermissionRequired: Boolean = false,
    val wifiPermissionDenied: Boolean = false,
    val errorMessage: String? = null,
    val usbTransferDeviceId: Int? = null,
    val usbTransferSentBytes: Long = 0,
    val usbTransferTotalBytes: Long = 0,
    val usbTransferInProgress: Boolean = false,
    val usbTransferStatus: String? = null,
    val usbPrintProgressText: String? = null,
    val printHistory: List<PrintHistoryItem> = emptyList(),
)

class PrinterDiscoveryViewModel(application: Application) : AndroidViewModel(application) {
    private val appContext = application.applicationContext
    private val usbManager = appContext.getSystemService(Context.USB_SERVICE) as UsbManager
    private val nsdManager = appContext.getSystemService(Context.NSD_SERVICE) as NsdManager
    private val wifiManager = appContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
    private val _uiState = MutableStateFlow(PrinterDiscoveryUiState())
    val uiState = _uiState.asStateFlow()

    private val pendingUsbPermissions = mutableSetOf<Int>()
    private val deniedUsbPermissions = mutableSetOf<Int>()
    private val usbClaimChecks = mutableMapOf<Pair<Int, Int>, String>()
    private val historyPrefs = appContext.getSharedPreferences("pocketprint_history", Context.MODE_PRIVATE)
    private val pendingUsbClaimChecks = mutableSetOf<Pair<Int, Int>>()
    private val resolvingWifiServices = mutableSetOf<String>()
    private val wifiPrintersByName = linkedMapOf<String, WifiPrinterDetails>()
    private var receiverRegistered = false
    private var discoveryListener: NsdManager.DiscoveryListener? = null
    private var multicastLock: WifiManager.MulticastLock? = null
    private var usbTransferJob: Job? = null

    private val usbReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                UsbManager.ACTION_USB_DEVICE_ATTACHED -> {
                    intent.usbDevice()?.let { deniedUsbPermissions.remove(it.deviceId) }
                    refreshUsbDevices(requestPermissions = true)
                }

                UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                    intent.usbDevice()?.let {
                        if (_uiState.value.usbTransferDeviceId == it.deviceId) cancelUsbTestCapture()
                        pendingUsbPermissions.remove(it.deviceId)
                        deniedUsbPermissions.remove(it.deviceId)
                        usbClaimChecks.keys.removeAll { key -> key.first == it.deviceId }
                        pendingUsbClaimChecks.removeAll { key -> key.first == it.deviceId }
                    }
                    refreshUsbDevices(requestPermissions = true)
                }

                ACTION_USB_PERMISSION -> {
                    val device = intent.usbDevice() ?: return
                    pendingUsbPermissions.remove(device.deviceId)
                    if (usbManager.hasPermission(device)) {
                        deniedUsbPermissions.remove(device.deviceId)
                        scheduleUsbClaimChecks(device)
                    } else {
                        deniedUsbPermissions.add(device.deviceId)
                    }
                    refreshUsbDevices(requestPermissions = false)
                }
            }
        }
    }

    init {
        loadSavedHistory()
        registerUsbReceiver()
        refreshUsbDevices(requestPermissions = true)
    }

    fun refreshUsbDevices(requestPermissions: Boolean = true) {
        val devices = usbManager.deviceList.values.map { device ->
            val interfaces = (0 until device.interfaceCount).map { index ->
                val usbInterface = device.getInterface(index)
                UsbInterfaceDetails(
                    interfaceNumber = usbInterface.id,
                    interfaceClass = usbInterface.interfaceClass,
                    interfaceSubClass = usbInterface.interfaceSubclass,
                    interfaceProtocol = usbInterface.interfaceProtocol,
                    endpoints = (0 until usbInterface.endpointCount).map { endpointIndex ->
                        val endpoint = usbInterface.getEndpoint(endpointIndex)
                        UsbEndpointDetails(
                            address = endpoint.address,
                            direction = endpoint.direction,
                            transferType = endpoint.type,
                            maxPacketSize = endpoint.maxPacketSize,
                        )
                    },
                    claimCheck = usbClaimChecks[device.deviceId to usbInterface.id],
                )
            }
            val isPrinterCandidate =
                device.deviceClass == UsbConstants.USB_CLASS_PRINTER ||
                    interfaces.any { it.isPrinterInterface }
            val hasPermission = usbManager.hasPermission(device)

            if (requestPermissions && isPrinterCandidate && !hasPermission &&
                device.deviceId !in pendingUsbPermissions && device.deviceId !in deniedUsbPermissions
            ) {
                requestUsbPermission(device)
            }

            UsbDeviceDetails(
                deviceId = device.deviceId,
                productName = runCatching { device.productName }.getOrNull(),
                manufacturerName = runCatching { device.manufacturerName }.getOrNull(),
                vendorId = device.vendorId.toHexId(),
                productId = device.productId.toHexId(),
                deviceClass = device.deviceClass,
                deviceSubClass = device.deviceSubclass,
                deviceProtocol = device.deviceProtocol,
                interfaces = interfaces,
                hasUsbPermission = hasPermission,
                permissionDenied = device.deviceId in deniedUsbPermissions,
            )
        }.sortedWith(compareByDescending<UsbDeviceDetails> { it.hasPrinterClass }.thenBy { it.productName.orEmpty() })

        _uiState.value = _uiState.value.copy(usbDevices = devices)
        usbManager.deviceList.values
            .filter { usbManager.hasPermission(it) }
            .forEach(::scheduleUsbClaimChecks)
    }

    fun retryUsbPermission(deviceId: Int) {
        val device = usbManager.deviceList.values.firstOrNull { it.deviceId == deviceId }
        if (device == null) {
            refreshUsbDevices(requestPermissions = false)
            return
        }
        if (usbManager.hasPermission(device)) {
            refreshUsbDevices(requestPermissions = false)
            scheduleUsbClaimChecks(device)
            return
        }
        pendingUsbPermissions.remove(deviceId)
        deniedUsbPermissions.remove(deviceId)
        requestUsbPermission(device)
        refreshUsbDevices(requestPermissions = false)
    }

    fun sendUsbTestCapture(deviceId: Int) {
        startUsbPayload(deviceId, "captured test page", "l3215_test.prn") {
            appContext.assets.open(TEST_CAPTURE_ASSET).use { it.readBytes() }
        }
    }

    fun sendHpM1005TestCapture(deviceId: Int) {
        startUsbPayload(
            deviceId = deviceId,
            jobDescription = "HP M1005 test capture",
            statusName = HP_M1005_TEST_ASSET,
            expectedVendorId = HP_M1005_VENDOR_ID,
            expectedProductId = HP_M1005_PRODUCT_ID,
        ) {
            appContext.assets.open(HP_M1005_TEST_ASSET).use { it.readBytes() }
        }
    }

    fun sendUsbGeneratedTestPage(deviceId: Int) {
        startUsbPayload(deviceId, "generated color-bar test", "generated color bars") {
            val template = appContext.assets.open(Escp2RasterEncoder.TEMPLATE_ASSET).use { it.readBytes() }
            val bitmap = Escp2RasterEncoder.createColorBarTestBitmap()
            try {
                Escp2RasterEncoder.encodeSingleBand(bitmap, template)
            } finally {
                bitmap.recycle()
            }
        }
    }

    suspend fun sendEncodedPayload(deviceId: Int, payload: ByteArray, jobName: String) {
        val transfer = startUsbPayload(
            deviceId = deviceId,
            jobDescription = jobName,
            statusName = jobName,
            expectedVendorId = null,
            expectedProductId = null,
        ) {
            payload
        }
        transfer?.join() ?: error(_uiState.value.usbTransferStatus ?: "Could not start USB transfer.")
        val status = _uiState.value.usbTransferStatus.orEmpty()
        if (status.contains("failed", ignoreCase = true) || status.contains("cancelled", ignoreCase = true)) {
            error(status)
        }
    }

    fun beginUsbPrint(
        progressText: String,
        title: String = "USB Print Job",
        paperSize: String = "A4",
        qualityLabel: String = "Standard",
        copies: Int = 1,
        uriString: String? = null,
        isPhoto: Boolean = false,
    ) {
        val newItem = PrintHistoryItem(
            id = System.nanoTime(),
            title = title,
            paperSize = paperSize,
            qualityLabel = qualityLabel,
            copies = copies,
            timestampMillis = System.currentTimeMillis(),
            status = PrintJobStatus.PRINTING,
            statusDetail = progressText,
            uriString = uriString,
            isPhoto = isPhoto,
        )
        val updatedHistory = (listOf(newItem) + _uiState.value.printHistory).take(30)
        _uiState.value = _uiState.value.copy(
            usbTransferInProgress = true,
            usbTransferSentBytes = 0,
            usbTransferTotalBytes = 0,
            usbPrintProgressText = progressText,
            usbTransferStatus = progressText,
            printHistory = updatedHistory,
        )
    }

    fun updateUsbPrintProgress(progressText: String) {
        val updatedHistory = _uiState.value.printHistory.mapIndexed { index, item ->
            if (index == 0 && item.status == PrintJobStatus.PRINTING) {
                item.copy(statusDetail = progressText)
            } else item
        }
        _uiState.value = _uiState.value.copy(
            usbTransferInProgress = true,
            usbTransferSentBytes = 0,
            usbTransferTotalBytes = 0,
            usbPrintProgressText = progressText,
            usbTransferStatus = progressText,
            printHistory = updatedHistory,
        )
    }

    fun finishUsbPrint(status: String, cancelled: Boolean = false) {
        val targetStatus = if (cancelled) PrintJobStatus.CANCELLED else PrintJobStatus.PRINTED
        val updatedHistory = _uiState.value.printHistory.mapIndexed { index, item ->
            if (index == 0 && item.status == PrintJobStatus.PRINTING) {
                item.copy(status = targetStatus, statusDetail = status)
            } else item
        }
        _uiState.value = _uiState.value.copy(
            usbTransferInProgress = false,
            usbPrintProgressText = status,
            usbTransferStatus = status,
            printHistory = updatedHistory,
        )
        saveHistory(updatedHistory)
    }

    fun failUsbPrint(message: String) {
        val updatedHistory = _uiState.value.printHistory.mapIndexed { index, item ->
            if (index == 0 && item.status == PrintJobStatus.PRINTING) {
                item.copy(status = PrintJobStatus.FAILED, statusDetail = message)
            } else item
        }
        _uiState.value = _uiState.value.copy(
            usbTransferInProgress = false,
            usbPrintProgressText = "Print failed · $message",
            usbTransferStatus = "Print failed: $message",
            printHistory = updatedHistory,
        )
        saveHistory(updatedHistory)
    }

    fun clearPrintHistory() {
        val remaining = _uiState.value.printHistory.filter { it.status == PrintJobStatus.PRINTING }
        _uiState.value = _uiState.value.copy(printHistory = remaining)
        saveHistory(remaining)
    }

    private fun loadSavedHistory() {
        val raw = historyPrefs.getString("items", null) ?: return
        val loaded = runCatching {
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.getJSONObject(i)
                    val parsedStatus = runCatching {
                        PrintJobStatus.valueOf(obj.getString("status"))
                    }.getOrDefault(PrintJobStatus.PRINTED)
                    val safeStatus = if (parsedStatus == PrintJobStatus.PRINTING) PrintJobStatus.CANCELLED else parsedStatus
                    add(
                        PrintHistoryItem(
                            id = obj.getLong("id"),
                            title = obj.getString("title"),
                            paperSize = obj.getString("paperSize"),
                            qualityLabel = obj.getString("qualityLabel"),
                            copies = obj.getInt("copies"),
                            timestampMillis = obj.getLong("timestampMillis"),
                            status = safeStatus,
                            statusDetail = obj.optString("statusDetail", ""),
                            uriString = obj.optString("uriString", "").takeIf { it.isNotEmpty() },
                            isPhoto = obj.optBoolean("isPhoto", false),
                        ),
                    )
                }
            }
        }.getOrDefault(emptyList())
        if (loaded.isNotEmpty()) {
            _uiState.value = _uiState.value.copy(printHistory = loaded.take(30))
        }
    }

    private fun saveHistory(items: List<PrintHistoryItem>) {
        val array = JSONArray()
        items.take(30).forEach { item ->
            array.put(
                JSONObject().apply {
                    put("id", item.id)
                    put("title", item.title)
                    put("paperSize", item.paperSize)
                    put("qualityLabel", item.qualityLabel)
                    put("copies", item.copies)
                    put("timestampMillis", item.timestampMillis)
                    put("status", item.status.name)
                    put("statusDetail", item.statusDetail)
                    put("uriString", item.uriString ?: "")
                    put("isPhoto", item.isPhoto)
                },
            )
        }
        historyPrefs.edit().putString("items", array.toString()).apply()
    }

    private fun startUsbPayload(
        deviceId: Int,
        jobDescription: String,
        statusName: String,
        expectedVendorId: Int? = CAPTURE_VENDOR_ID,
        expectedProductId: Int? = CAPTURE_PRODUCT_ID,
        payloadFactory: suspend () -> ByteArray,
    ): Job? {
        if (usbTransferJob?.isActive == true) return null
        val device = usbManager.deviceList.values.firstOrNull { it.deviceId == deviceId }
        if (device == null) {
            _uiState.value = _uiState.value.copy(usbTransferStatus = "USB printer is disconnected.")
            refreshUsbDevices(requestPermissions = false)
            return null
        }
        if (expectedVendorId != null && expectedProductId != null &&
            (device.vendorId != expectedVendorId || device.productId != expectedProductId)
        ) {
            _uiState.value = _uiState.value.copy(
                usbTransferStatus = "This USB capture is only for VID 0x${expectedVendorId.toString(16).uppercase()} / PID 0x${expectedProductId.toString(16).uppercase()}.",
            )
            return null
        }
        if (!usbManager.hasPermission(device)) {
            _uiState.value = _uiState.value.copy(usbTransferStatus = "Grant USB permission before sending the test page.")
            retryUsbPermission(deviceId)
            return null
        }

        val job = viewModelScope.launch(Dispatchers.IO) {
            var connection: android.hardware.usb.UsbDeviceConnection? = null
            var claimed: android.hardware.usb.UsbInterface? = null
            try {
                withContext(Dispatchers.Main) {
                    _uiState.value = _uiState.value.copy(
                        usbTransferDeviceId = deviceId,
                        usbTransferSentBytes = 0,
                        usbTransferTotalBytes = 0,
                        usbTransferInProgress = true,
                        usbTransferStatus = "Preparing $jobDescription…",
                    )
                }
                val payload = payloadFactory()
                if (!usbManager.hasPermission(device)) error("USB permission was lost before transfer.")
                val printerInterface = (0 until device.interfaceCount)
                    .map(device::getInterface)
                    .firstOrNull { iface ->
                        iface.interfaceClass == UsbConstants.USB_CLASS_PRINTER &&
                            iface.interfaceProtocol == 0x02 &&
                            (0 until iface.endpointCount).map(iface::getEndpoint).any { ep ->
                                ep.type == UsbConstants.USB_ENDPOINT_XFER_BULK && ep.direction == UsbConstants.USB_DIR_OUT
                            }
                    } ?: error("No bidirectional USB printer interface with a Bulk OUT endpoint was found.")
                val outEndpoint = (0 until printerInterface.endpointCount)
                    .map(printerInterface::getEndpoint)
                    .first { it.type == UsbConstants.USB_ENDPOINT_XFER_BULK && it.direction == UsbConstants.USB_DIR_OUT }
                val totalBytes = payload.size.toLong()
                withContext(Dispatchers.Main) {
                    _uiState.value = _uiState.value.copy(
                        usbTransferDeviceId = deviceId,
                        usbTransferSentBytes = 0,
                        usbTransferTotalBytes = totalBytes,
                        usbTransferInProgress = true,
                        usbTransferStatus = "Claiming interface ${printerInterface.id} · endpoint 0x${outEndpoint.address.toString(16).uppercase().padStart(2, '0')} OUT.",
                    )
                }
                AppLogger.log("USB", "Claiming interface ${printerInterface.id}...")
                connection = usbManager.openDevice(device) ?: error("Could not open the USB printer.")
                if (!connection.claimInterface(printerInterface, true)) {
                    AppLogger.log("USB", "Failed to claim interface ${printerInterface.id}.")
                    error("Could not claim USB printer interface ${printerInterface.id}.")
                }
                AppLogger.log("USB", "Interface ${printerInterface.id} claimed successfully.")
                claimed = printerInterface
                checkPrinterPortStatus(connection!!, printerInterface.id)
                var sent = 0L
                var attempts = 0
                var chunkIndex = 0
                while (sent < totalBytes) {
                    coroutineContext.ensureActive()
                    val offset = sent.toInt()
                    val requestLength = minOf(USB_WRITE_CHUNK_SIZE, payload.size - offset)
                    var written = -1
                    val chunkStart = System.currentTimeMillis()
                    while (written <= 0) {
                        coroutineContext.ensureActive()
                        written = connection!!.bulkTransfer(outEndpoint, payload, offset, requestLength, USB_BULK_TIMEOUT_MS)
                        if (written > 0) {
                            attempts = 0
                            break
                        }
                        attempts++
                        checkPrinterPortStatus(connection!!, printerInterface.id)
                        AppLogger.log("USB", "Printer buffer busy at $sent/$totalBytes bytes (retry $attempts)...")
                        if (System.currentTimeMillis() - chunkStart > 90_000L) {
                            AppLogger.log("USB", "USB write timed out after $sent of $totalBytes bytes (printer paused/charging).")
                            error("USB write timed out after $sent of $totalBytes bytes (printer paused/charging).")
                        }
                        kotlinx.coroutines.delay(150)
                    }
                    sent += written
                    chunkIndex++
                    withContext(Dispatchers.Main) {
                        _uiState.value = _uiState.value.copy(usbTransferSentBytes = sent)
                    }
                }
                withContext(Dispatchers.Main) {
                    _uiState.value = _uiState.value.copy(
                        usbTransferInProgress = false,
                        usbTransferStatus = "USB accepted $totalBytes bytes for $statusName. Check the printer output.",
                    )
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                AppLogger.log("USB", "USB transfer cancelled after ${_uiState.value.usbTransferSentBytes} bytes.")
                withContext(NonCancellable + Dispatchers.Main) {
                    _uiState.value = _uiState.value.copy(
                        usbTransferInProgress = false,
                        usbTransferStatus = "USB transfer cancelled after ${_uiState.value.usbTransferSentBytes} bytes.",
                    )
                }
                throw cancelled
            } catch (failure: Exception) {
                AppLogger.log("USB", "USB print failed: ${failure.message}")
                withContext(Dispatchers.Main) {
                    _uiState.value = _uiState.value.copy(
                        usbTransferInProgress = false,
                        usbTransferStatus = "USB print failed: ${failure.message ?: "USB error"}",
                    )
                }
            } finally {
                runCatching { claimed?.let { connection?.releaseInterface(it) } }
                runCatching { connection?.close() }
                withContext(NonCancellable + Dispatchers.Main) { refreshUsbDevices(requestPermissions = false) }
            }
        }
        usbTransferJob = job
        return job
    }

    private fun checkPrinterPortStatus(
        connection: android.hardware.usb.UsbDeviceConnection,
        interfaceId: Int,
    ) {
        val statusBytes = ByteArray(1)
        val statusRead = connection.controlTransfer(
            UsbConstants.USB_DIR_IN or UsbConstants.USB_TYPE_CLASS or USB_RECIPIENT_INTERFACE,
            REQUEST_GET_PORT_STATUS,
            0,
            interfaceId,
            statusBytes,
            statusBytes.size,
            USB_CONTROL_TIMEOUT_MS,
        )
        if (statusRead != 1) {
            error("Printer status unavailable — printing stopped for safety.")
        }

        val status = statusBytes[0].toInt() and 0xFF
        AppLogger.log("USB", "GET_PORT_STATUS byte: 0x${status.toString(16).uppercase().padStart(2, '0')}")
        if (status and USB_PORT_STATUS_PAPER_EMPTY != 0) {
            error("Paper out — printing stopped.")
        }
        if (status and USB_PORT_STATUS_NO_ERROR == 0) {
            error("Printer error — printing stopped.")
        }
    }

    fun cancelUsbTestCapture() {
        usbTransferJob?.cancel()
    }

    private fun scheduleUsbClaimChecks(device: UsbDevice) {
        val printerInterfaces = (0 until device.interfaceCount)
            .map { device.getInterface(it) }
            .filter { it.interfaceClass == UsbConstants.USB_CLASS_PRINTER }
        printerInterfaces.forEach { usbInterface ->
            val key = device.deviceId to usbInterface.id
            if (!pendingUsbClaimChecks.add(key) || key in usbClaimChecks) return@forEach
            viewModelScope.launch(Dispatchers.IO) {
                val result = runCatching {
                    val connection = usbManager.openDevice(device)
                        ?: error("USB open failed")
                    try {
                        if (!connection.claimInterface(usbInterface, true)) {
                            error("Interface claim failed")
                        }
                        val statusBytes = ByteArray(1)
                        val statusRead = connection.controlTransfer(
                            UsbConstants.USB_DIR_IN or UsbConstants.USB_TYPE_CLASS or USB_RECIPIENT_INTERFACE,
                            REQUEST_GET_PORT_STATUS,
                            0,
                            usbInterface.id,
                            statusBytes,
                            statusBytes.size,
                            USB_CONTROL_TIMEOUT_MS,
                        )
                        val statusSummary = if (statusRead == 1) {
                            val status = statusBytes[0].toInt() and 0xFF
                            val paperState = if (status and 0x20 != 0) "paper empty" else "paper present"
                            val selectState = if (status and 0x10 != 0) "selected" else "not selected"
                            val errorState = if (status and 0x08 != 0) "no error" else "error reported"
                            " · GET_PORT_STATUS 0x${status.toString(16).uppercase().padStart(2, '0')} ($selectState, $paperState, $errorState)"
                        } else {
                            " · status query unavailable ($statusRead)"
                        }
                        connection.releaseInterface(usbInterface)
                        "Interface claimed/released$statusSummary · no print data sent"
                    } finally {
                        connection.close()
                    }
                }.fold(
                    onSuccess = { it },
                    onFailure = { "Read-only claim check failed · ${it.message ?: "USB error"}" },
                )
                withContext(Dispatchers.Main) {
                    pendingUsbClaimChecks.remove(key)
                    usbClaimChecks[key] = result
                    refreshUsbDevices(requestPermissions = false)
                }
            }
        }
    }

    fun startWifiDiscovery() {
        if (discoveryListener != null) stopWifiDiscovery()
        wifiPrintersByName.clear()
        resolvingWifiServices.clear()
        publishWifiPrinters()
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) {
                _uiState.value = _uiState.value.copy(isScanningWifi = true, errorMessage = null)
            }

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                if (serviceInfo.serviceType.trimEnd('.') != IPP_SERVICE_TYPE) return
                val key = serviceInfo.serviceName
                if (!resolvingWifiServices.add(key)) return
                nsdManager.resolveService(serviceInfo, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                        resolvingWifiServices.remove(key)
                    }

                    override fun onServiceResolved(resolved: NsdServiceInfo) {
                        resolvingWifiServices.remove(key)
                        wifiPrintersByName[resolved.serviceName] = WifiPrinterDetails(
                            serviceName = resolved.serviceName,
                            hostAddress = resolved.host?.hostAddress,
                            port = resolved.port,
                            resourcePath = resolved.attributes
                                ?.entries
                                ?.firstOrNull { it.key.equals("rp", ignoreCase = true) }
                                ?.value
                                ?.toString(Charsets.UTF_8),
                        )
                        publishWifiPrinters()
                    }
                })
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                wifiPrintersByName.remove(serviceInfo.serviceName)
                publishWifiPrinters()
            }

            override fun onDiscoveryStopped(serviceType: String) {
                _uiState.value = _uiState.value.copy(isScanningWifi = false)
            }

            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                discoveryListener?.let { runCatching { nsdManager.stopServiceDiscovery(it) } }
                discoveryListener = null
                releaseMulticastLock()
                _uiState.value = _uiState.value.copy(
                    isScanningWifi = false,
                    errorMessage = "Wi-Fi printer discovery failed ($errorCode).",
                )
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                discoveryListener?.let { runCatching { nsdManager.stopServiceDiscovery(it) } }
                discoveryListener = null
                releaseMulticastLock()
                _uiState.value = _uiState.value.copy(
                    isScanningWifi = false,
                    errorMessage = "Wi-Fi printer scan could not stop ($errorCode).",
                )
            }
        }

        try {
            acquireMulticastLock()
            discoveryListener = listener
            nsdManager.discoverServices(IPP_SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
            _uiState.value = _uiState.value.copy(isScanningWifi = true, errorMessage = null)
        } catch (exception: SecurityException) {
            discoveryListener = null
            releaseMulticastLock()
            _uiState.value = _uiState.value.copy(
                isScanningWifi = false,
                wifiPermissionRequired = true,
                errorMessage = "Allow local network access to discover Wi-Fi printers.",
            )
        } catch (exception: IllegalArgumentException) {
            discoveryListener = null
            releaseMulticastLock()
            _uiState.value = _uiState.value.copy(
                isScanningWifi = false,
                errorMessage = "Wi-Fi printer discovery is unavailable on this device.",
            )
        }
    }

    fun stopWifiDiscovery() {
        val listener = discoveryListener ?: return
        discoveryListener = null
        runCatching { nsdManager.stopServiceDiscovery(listener) }
        releaseMulticastLock()
        _uiState.value = _uiState.value.copy(isScanningWifi = false)
    }

    fun setWifiPermissionResult(granted: Boolean) {
        _uiState.value = _uiState.value.copy(
            wifiPermissionRequired = !granted,
            wifiPermissionDenied = !granted,
            errorMessage = if (granted) null else "Local network permission is needed to find Wi-Fi printers.",
        )
        if (granted) startWifiDiscovery()
    }

    fun markWifiPermissionRequired() {
        _uiState.value = _uiState.value.copy(wifiPermissionRequired = true)
    }

    private fun publishWifiPrinters() {
        _uiState.value = _uiState.value.copy(wifiPrinters = wifiPrintersByName.values.toList())
    }

    private fun registerUsbReceiver() {
        if (receiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
            addAction(ACTION_USB_PERMISSION)
        }
        ContextCompat.registerReceiver(
            appContext,
            usbReceiver,
            filter,
            ContextCompat.RECEIVER_EXPORTED,
        )
        receiverRegistered = true
    }

    private fun requestUsbPermission(device: UsbDevice) {
        pendingUsbPermissions.add(device.deviceId)
        val permissionIntent = PendingIntent.getBroadcast(
            appContext,
            device.deviceId,
            Intent(ACTION_USB_PERMISSION).setPackage(appContext.packageName),
            PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                PendingIntent.FLAG_MUTABLE
            } else {
                0
            },
        )
        usbManager.requestPermission(device, permissionIntent)
    }

    private fun acquireMulticastLock() {
        if (multicastLock?.isHeld == true) return
        multicastLock = wifiManager.createMulticastLock("PocketPrintNsdDiscovery").apply {
            setReferenceCounted(false)
            acquire()
        }
    }

    private fun releaseMulticastLock() {
        multicastLock?.let { lock ->
            if (lock.isHeld) lock.release()
        }
        multicastLock = null
    }

    override fun onCleared() {
        stopWifiDiscovery()
        if (receiverRegistered) {
            runCatching { appContext.unregisterReceiver(usbReceiver) }
            receiverRegistered = false
        }
        super.onCleared()
    }

    private fun Int.toHexId(): String = "0x${toString(16).uppercase().padStart(4, '0')}"

    private fun Intent.usbDevice(): UsbDevice? = if (Build.VERSION.SDK_INT >= 33) {
        getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
    } else {
        @Suppress("DEPRECATION")
        getParcelableExtra(UsbManager.EXTRA_DEVICE)
    }

    companion object {
        const val IPP_SERVICE_TYPE = "_ipp._tcp"
        const val ACCESS_LOCAL_NETWORK_PERMISSION = "android.permission.ACCESS_LOCAL_NETWORK"
        private const val ACTION_USB_PERMISSION = "com.real.pocketprint.USB_PERMISSION"
        private const val REQUEST_GET_PORT_STATUS = 1
        private const val USB_RECIPIENT_INTERFACE = 0x01
        private const val USB_CONTROL_TIMEOUT_MS = 1500
        private const val USB_PORT_STATUS_PAPER_EMPTY = 0x20
        private const val USB_PORT_STATUS_NO_ERROR = 0x08
        private const val CAPTURE_VENDOR_ID = 0x04B8
        private const val CAPTURE_PRODUCT_ID = 0x1188
        private const val HP_M1005_VENDOR_ID = 0x03F0
        private const val HP_M1005_PRODUCT_ID = 0x3B17
        private const val TEST_CAPTURE_ASSET = "l3215_test.prn"
        private const val HP_M1005_TEST_ASSET = "hp_m1005_test.prn"
        private const val USB_WRITE_CHUNK_SIZE = 16384
        private const val USB_BULK_TIMEOUT_MS = 5000
    }
}
