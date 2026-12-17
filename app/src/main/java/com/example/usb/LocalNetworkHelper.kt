package com.example.usb

import android.content.Context
import android.content.Intent
import android.provider.Settings
import java.net.Inet4Address
import java.net.NetworkInterface

/**
 * Identifies this phone's own local IPv4 addresses so DroidBridge can distinguish
 * "This Device" Wireless Debugging mDNS services from other phones on the same Wi-Fi,
 * and launches Android Developer Options / About Phone cleanly for non-technical users.
 */
object LocalNetworkHelper {

    fun getLocalIpv4Addresses(): Set<String> {
        val addresses = LinkedHashSet<String>()
        addresses.add("127.0.0.1")
        runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching
            while (interfaces.hasMoreElements()) {
                val iface = interfaces.nextElement()
                if (!iface.isUp) continue
                val addrs = iface.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr is Inet4Address) {
                        addr.hostAddress?.let { addresses.add(it) }
                    }
                }
            }
        }
        return addresses
    }

    fun isLocalHostIp(hostIp: String, localAddresses: Set<String> = getLocalIpv4Addresses()): Boolean {
        val trimmed = hostIp.trim()
        return trimmed == "127.0.0.1" ||
            trimmed.equals("localhost", ignoreCase = true) ||
            trimmed in localAddresses
    }

    fun isDeveloperOptionsEnabled(context: Context): Boolean {
        return runCatching {
            Settings.Global.getInt(
                context.contentResolver,
                Settings.Global.DEVELOPMENT_SETTINGS_ENABLED,
                0,
            ) == 1
        }.getOrDefault(false)
    }

    /**
     * Opens Developer Options directly if enabled; otherwise falls back to About Phone
     * so the user can tap Build Number 7 times.
     */
    fun openDeveloperOptions(context: Context): Boolean {
        val devIntent = Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (runCatching { context.startActivity(devIntent) }.isSuccess) {
            return true
        }
        return openAboutPhone(context)
    }

    fun openAboutPhone(context: Context): Boolean {
        val aboutIntent = Intent(Settings.ACTION_DEVICE_INFO_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (runCatching { context.startActivity(aboutIntent) }.isSuccess) {
            return true
        }
        val fallback = Intent(Settings.ACTION_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching { context.startActivity(fallback) }.isSuccess
    }
}
