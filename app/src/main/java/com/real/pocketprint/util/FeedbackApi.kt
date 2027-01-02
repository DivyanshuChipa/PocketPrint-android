package com.real.pocketprint.util

import android.content.Context
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class UsbPrinterFingerprint(
    val printerModelLabel: String,
    val diagnosticsSummary: String,
)

/**
 * Shared, consent-first feedback API client (zero silent background tracking).
 * Reuses the existing https://pocketprint.intratools.in/api/feedback endpoint.
 */
object FeedbackApi {
    private const val ENDPOINT = "https://pocketprint.intratools.in/api/feedback"
    private const val APP_VERSION = "1.9.0"

    suspend fun submit(printerModel: String, message: String): Boolean =
        withContext(Dispatchers.IO) {
            runCatching {
                val conn = (URL(ENDPOINT).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 8000
                    readTimeout = 8000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                }
                try {
                    val payload = JSONObject().apply {
                        put("printerModel", printerModel)
                        put("message", message)
                        put("appVersion", APP_VERSION)
                        put("deviceModel", "${Build.MANUFACTURER} ${Build.MODEL}".trim())
                    }.toString()
                    conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
                    conn.responseCode in 200..299
                } finally {
                    conn.disconnect()
                }
            }.getOrDefault(false)
        }

    /** Reads the currently attached USB OTG printer's VID/PID & interface protocol for user-confirmed reports. */
    fun readConnectedUsbPrinter(context: Context): UsbPrinterFingerprint? = runCatching {
        val usbManager = context.getSystemService(Context.USB_SERVICE) as? UsbManager ?: return null
        val device = usbManager.deviceList.values.firstOrNull(::isPrinterDevice) ?: return null
        val vid = "0x" + device.vendorId.toString(16).uppercase().padStart(4, '0')
        val pid = "0x" + device.productId.toString(16).uppercase().padStart(4, '0')
        val name = buildString {
            device.manufacturerName?.takeIf { it.isNotBlank() }?.let { append(it.trim()).append(' ') }
            device.productName?.takeIf { it.isNotBlank() }?.let { append(it.trim()) }
        }.ifBlank { "USB Printer" }

        val protocols = (0 until device.interfaceCount).map { idx ->
            val iface = device.getInterface(idx)
            val protoHex = "0x" + iface.interfaceProtocol.toString(16).uppercase().padStart(2, '0')
            val clsHex = "0x" + iface.interfaceClass.toString(16).uppercase().padStart(2, '0')
            "if${iface.id}:cls=$clsHex/proto=$protoHex"
        }.joinToString(", ")

        UsbPrinterFingerprint(
            printerModelLabel = "$name ($vid · $pid)",
            diagnosticsSummary = "USB VID=$vid PID=$pid [$protocols]",
        )
    }.getOrNull()

    private fun isPrinterDevice(device: UsbDevice): Boolean {
        if (device.deviceClass == UsbConstants.USB_CLASS_PRINTER) return true
        for (i in 0 until device.interfaceCount) {
            if (device.getInterface(i).interfaceClass == UsbConstants.USB_CLASS_PRINTER) {
                return true
            }
        }
        return false
    }
}
