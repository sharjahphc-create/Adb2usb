package com.example.usb

import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface

/**
 * Represents a physically attached USB device that exposes an Android Debug Bridge (ADB)
 * interface (class 0xFF, subclass 0x42, protocol 0x01) with both bulk IN and bulk OUT endpoints.
 */
data class UsbAdbDevice(
    val device: UsbDevice,
    val adbInterface: UsbInterface,
    val endpointIn: UsbEndpoint,
    val endpointOut: UsbEndpoint,
) {
    val deviceName: String get() = device.deviceName
    val vendorIdHex: String get() = "0x${device.vendorId.toString(16).uppercase().padStart(4, '0')}"
    val productIdHex: String get() = "0x${device.productId.toString(16).uppercase().padStart(4, '0')}"
    val vidPid: String get() = "$vendorIdHex:$productIdHex"

    val displayName: String
        get() {
            val product = device.productName?.trim().orEmpty()
            val mfg = device.manufacturerName?.trim().orEmpty()
            return when {
                product.isNotEmpty() && mfg.isNotEmpty() && !product.startsWith(mfg, ignoreCase = true) ->
                    "$mfg $product"
                product.isNotEmpty() -> product
                mfg.isNotEmpty() -> "$mfg USB Device"
                else -> "USB Android Device ($vidPid)"
            }
        }

    val endpointSummary: String
        get() = "IF#${adbInterface.id} IN=0x${endpointIn.address.toString(16)} (${endpointIn.maxPacketSize}B) " +
            "OUT=0x${endpointOut.address.toString(16)} (${endpointOut.maxPacketSize}B)"
}

/**
 * Result of scanning the Android USB Host bus.
 */
data class UsbScanResult(
    val usbHostSupported: Boolean,
    val adbDevices: List<UsbAdbDevice>,
    val nonAdbDeviceCount: Int,
    val nonAdbDeviceSummaries: List<String>,
)
