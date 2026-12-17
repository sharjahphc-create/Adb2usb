package com.example.adb

/**
 * Parsed payload from an Android 11+ Wireless Debugging QR code or direct host:port QR code.
 *
 * Official Android Wireless Debugging QR format:
 * `WIFI:T:ADB;S:<serviceName>;P:<password>;;`
 */
sealed interface ParsedAdbQr {
    data class PairingQr(
        val serviceName: String,
        val password: String,
    ) : ParsedAdbQr

    data class DirectTcpQr(
        val host: String,
        val port: Int,
    ) : ParsedAdbQr
}

object AdbQrParser {

    fun parse(raw: String): ParsedAdbQr? {
        val text = raw.trim()
        if (text.isEmpty()) return null

        if (text.startsWith("WIFI:", ignoreCase = true)) {
            val body = text.substring(5)
            val fields = parseWifiFields(body)
            val type = fields["T"]
            val serviceName = fields["S"]
            val password = fields["P"]
            if (
                type.equals("ADB", ignoreCase = true) &&
                !serviceName.isNullOrBlank() &&
                !password.isNullOrBlank()
            ) {
                return ParsedAdbQr.PairingQr(
                    serviceName = serviceName,
                    password = password,
                )
            }
        }

        // Also support direct host:port QR codes (e.g., 192.168.1.42:5555)
        val colonIdx = text.lastIndexOf(':')
        if (colonIdx > 0 && colonIdx < text.lastIndex) {
            val host = text.substring(0, colonIdx).trim()
            val port = text.substring(colonIdx + 1).trim().toIntOrNull()
            if (host.isNotEmpty() && port != null && port in 1..65535 && !host.contains(' ')) {
                return ParsedAdbQr.DirectTcpQr(host = host, port = port)
            }
        }

        return null
    }

    private fun parseWifiFields(body: String): Map<String, String> {
        val result = mutableMapOf<String, String>()
        val token = StringBuilder()
        var escaped = false

        fun flushToken() {
            val s = token.toString()
            token.clear()
            val sep = s.indexOf(':')
            if (sep > 0) {
                val key = s.substring(0, sep).uppercase()
                val value = s.substring(sep + 1)
                result[key] = value
            }
        }

        for (ch in body) {
            when {
                escaped -> {
                    token.append(ch)
                    escaped = false
                }
                ch == '\\' -> {
                    escaped = true
                }
                ch == ';' -> {
                    flushToken()
                }
                else -> {
                    token.append(ch)
                }
            }
        }
        flushToken()
        return result
    }
}
