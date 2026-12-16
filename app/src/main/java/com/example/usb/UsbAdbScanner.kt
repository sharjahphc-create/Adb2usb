package com.example.usb

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbManager
import android.os.Build

/**
 * Discovers USB devices exposing the ADB interface (class 0xFF, subclass 0x42, protocol 0x01)
 * and requests runtime Android USB Host permission.
 */
class UsbAdbScanner(
    private val context: Context,
    private val usbManager: UsbManager,
) {
    fun isUsbHostSupported(): Boolean {
        return context.packageManager.hasSystemFeature(PackageManager.FEATURE_USB_HOST)
    }

    fun scan(): UsbScanResult {
        val supported = isUsbHostSupported()
        val adbDevices = mutableListOf<UsbAdbDevice>()
        val nonAdbSummaries = mutableListOf<String>()

        val deviceMap = runCatching { usbManager.deviceList }.getOrDefault(emptyMap())
        for (device in deviceMap.values) {
            val match = findAdbDevice(device)
            if (match != null) {
                adbDevices.add(match)
            } else {
                val vid = device.vendorId.toString(16).uppercase().padStart(4, '0')
                val pid = device.productId.toString(16).uppercase().padStart(4, '0')
                val label = device.productName?.takeIf { it.isNotBlank() } ?: "USB Device"
                nonAdbSummaries.add("$label (0x$vid:0x$pid, ${device.interfaceCount} interfaces)")
            }
        }

        return UsbScanResult(
            usbHostSupported = supported,
            adbDevices = adbDevices,
            nonAdbDeviceCount = nonAdbSummaries.size,
            nonAdbDeviceSummaries = nonAdbSummaries,
        )
    }

    fun findAdbDevice(device: UsbDevice): UsbAdbDevice? {
        for (i in 0 until device.interfaceCount) {
            val iface = device.getInterface(i)
            if (
                iface.interfaceClass == ADB_CLASS &&
                iface.interfaceSubclass == ADB_SUBCLASS &&
                iface.interfaceProtocol == ADB_PROTOCOL
            ) {
                var epIn: UsbEndpoint? = null
                var epOut: UsbEndpoint? = null
                for (e in 0 until iface.endpointCount) {
                    val ep = iface.getEndpoint(e)
                    if (ep.type == UsbConstants.USB_ENDPOINT_XFER_BULK) {
                        if (ep.direction == UsbConstants.USB_DIR_IN && epIn == null) {
                            epIn = ep
                        } else if (ep.direction == UsbConstants.USB_DIR_OUT && epOut == null) {
                            epOut = ep
                        }
                    }
                }
                if (epIn != null && epOut != null) {
                    return UsbAdbDevice(
                        device = device,
                        adbInterface = iface,
                        endpointIn = epIn,
                        endpointOut = epOut,
                    )
                }
            }
        }
        return null
    }

    fun hasPermission(device: UsbDevice): Boolean {
        return runCatching { usbManager.hasPermission(device) }.getOrDefault(false)
    }

    fun requestPermission(device: UsbDevice) {
        val intent = Intent(ACTION_USB_PERMISSION).apply {
            setPackage(context.packageName)
        }
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        val pendingIntent = PendingIntent.getBroadcast(
            context,
            REQUEST_CODE_USB_PERMISSION,
            intent,
            flags,
        )
        usbManager.requestPermission(device, pendingIntent)
    }

    companion object {
        const val ADB_CLASS = 0xFF
        const val ADB_SUBCLASS = 0x42
        const val ADB_PROTOCOL = 0x01

        const val ACTION_USB_PERMISSION = "com.example.droidbridge.USB_PERMISSION"
        private const val REQUEST_CODE_USB_PERMISSION = 4201
    }
}
