package com.example.usb

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import com.example.adb.AdbLogLevel
import com.example.adb.AdbLogger
import java.net.Inet4Address
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.withTimeoutOrNull

data class DiscoveredWirelessService(
    val serviceName: String,
    val hostIp: String,
    val port: Int,
    val isPairingService: Boolean,
) {
    val endpoint: String get() = "$hostIp:$port"
}

/**
 * Discovers Android 11+ Wireless Debugging mDNS services on the local Wi-Fi network:
 * - `_adb-tls-pairing._tcp.` (QR code & pairing code endpoints)
 * - `_adb-tls-connect._tcp.` (Live Wireless Debugging ADB-over-TLS endpoints)
 */
class AdbNsdDiscovery(
    context: Context,
    private val logger: AdbLogger,
) {
    private val nsdManager = context.getSystemService(Context.NSD_SERVICE) as NsdManager
    private val resolveExecutor = Executors.newSingleThreadExecutor()

    private val connectMap = ConcurrentHashMap<String, DiscoveredWirelessService>()
    private val pairingMap = ConcurrentHashMap<String, DiscoveredWirelessService>()

    private val _connectServices = MutableStateFlow<List<DiscoveredWirelessService>>(emptyList())
    val connectServices: StateFlow<List<DiscoveredWirelessService>> = _connectServices.asStateFlow()

    private val _pairingServices = MutableStateFlow<List<DiscoveredWirelessService>>(emptyList())
    val pairingServices: StateFlow<List<DiscoveredWirelessService>> = _pairingServices.asStateFlow()

    private var connectDiscoveryListener: NsdManager.DiscoveryListener? = null
    private var pairingDiscoveryListener: NsdManager.DiscoveryListener? = null
    private val activeInfoCallbacks = mutableListOf<Any>()

    @Volatile
    private var started = false

    fun start() {
        if (started) return
        started = true
        startServiceDiscovery(TYPE_CONNECT, isPairing = false)
        startServiceDiscovery(TYPE_PAIRING, isPairing = true)
    }

    fun stop() {
        if (!started) return
        started = false
        connectDiscoveryListener?.let { runCatching { nsdManager.stopServiceDiscovery(it) } }
        pairingDiscoveryListener?.let { runCatching { nsdManager.stopServiceDiscovery(it) } }
        connectDiscoveryListener = null
        pairingDiscoveryListener = null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            synchronized(activeInfoCallbacks) {
                for (cb in activeInfoCallbacks) {
                    if (cb is NsdManager.ServiceInfoCallback) {
                        runCatching { nsdManager.unregisterServiceInfoCallback(cb) }
                    }
                }
                activeInfoCallbacks.clear()
            }
        }
    }

    fun restart() {
        stop()
        connectMap.clear()
        pairingMap.clear()
        _connectServices.value = emptyList()
        _pairingServices.value = emptyList()
        start()
    }

    suspend fun awaitPairingService(
        serviceName: String,
        timeoutMs: Long = 15_000L,
    ): DiscoveredWirelessService? {
        if (!started) start()
        return withTimeoutOrNull(timeoutMs) {
            pairingServices.firstOrNull { list ->
                list.any { it.serviceName == serviceName }
            }?.firstOrNull { it.serviceName == serviceName }
        }
    }

    suspend fun awaitConnectServiceForHost(
        hostIp: String,
        timeoutMs: Long = 12_000L,
    ): DiscoveredWirelessService? {
        if (!started) start()
        return withTimeoutOrNull(timeoutMs) {
            connectServices.firstOrNull { list ->
                list.any { it.hostIp == hostIp }
            }?.firstOrNull { it.hostIp == hostIp }
        }
    }

    private fun startServiceDiscovery(serviceType: String, isPairing: Boolean) {
        val listener = object : NsdManager.DiscoveryListener {
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                logger.log(AdbLogLevel.WARN, TAG_NSD, "mDNS start failed ($serviceType, code=$errorCode)")
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit

            override fun onDiscoveryStarted(serviceType: String) {
                logger.log(AdbLogLevel.INFO, TAG_NSD, "Listening for mDNS $serviceType")
            }

            override fun onDiscoveryStopped(serviceType: String) = Unit

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                resolveServiceInfo(serviceInfo, isPairing)
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                val map = if (isPairing) pairingMap else connectMap
                if (map.remove(serviceInfo.serviceName) != null) {
                    publishMaps()
                }
            }
        }

        if (isPairing) {
            pairingDiscoveryListener = listener
        } else {
            connectDiscoveryListener = listener
        }

        runCatching {
            nsdManager.discoverServices(serviceType, NsdManager.PROTOCOL_DNS_SD, listener)
        }.onFailure { err ->
            logger.log(AdbLogLevel.WARN, TAG_NSD, "Could not start mDNS ($serviceType): ${err.message}")
        }
    }

    private fun resolveServiceInfo(serviceInfo: NsdServiceInfo, isPairing: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val cb = object : NsdManager.ServiceInfoCallback {
                override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) = Unit

                override fun onServiceUpdated(info: NsdServiceInfo) {
                    val hostIp = info.hostAddresses
                        .firstOrNull { it is Inet4Address }?.hostAddress
                        ?: info.hostAddresses.firstOrNull()?.hostAddress
                        ?: return
                    if (info.port <= 0) return
                    recordResolved(info.serviceName, hostIp, info.port, isPairing)
                }

                override fun onServiceLost() {
                    val map = if (isPairing) pairingMap else connectMap
                    if (map.remove(serviceInfo.serviceName) != null) {
                        publishMaps()
                    }
                }

                override fun onServiceInfoCallbackUnregistered() = Unit
            }
            synchronized(activeInfoCallbacks) {
                activeInfoCallbacks.add(cb)
            }
            runCatching {
                nsdManager.registerServiceInfoCallback(serviceInfo, resolveExecutor, cb)
            }
        } else {
            resolveExecutor.execute {
                @Suppress("DEPRECATION")
                runCatching {
                    nsdManager.resolveService(
                        serviceInfo,
                        object : NsdManager.ResolveListener {
                            override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) = Unit

                            override fun onServiceResolved(resolved: NsdServiceInfo) {
                                @Suppress("DEPRECATION")
                                val hostIp = resolved.host?.hostAddress ?: return
                                if (resolved.port <= 0) return
                                recordResolved(resolved.serviceName, hostIp, resolved.port, isPairing)
                            }
                        },
                    )
                }
            }
        }
    }

    private fun recordResolved(
        serviceName: String,
        hostIp: String,
        port: Int,
        isPairing: Boolean,
    ) {
        val entry = DiscoveredWirelessService(
            serviceName = serviceName,
            hostIp = hostIp,
            port = port,
            isPairingService = isPairing,
        )
        val map = if (isPairing) pairingMap else connectMap
        val previous = map.put(serviceName, entry)
        if (previous != entry) {
            logger.log(
                AdbLogLevel.INFO,
                TAG_NSD,
                "Discovered ${if (isPairing) "pairing" else "wireless ADB"}: $serviceName @ $hostIp:$port",
            )
            publishMaps()
        }
    }

    private fun publishMaps() {
        _connectServices.value = connectMap.values.sortedBy { it.serviceName }
        _pairingServices.value = pairingMap.values.sortedBy { it.serviceName }
    }

    companion object {
        const val TYPE_CONNECT = "_adb-tls-connect._tcp."
        const val TYPE_PAIRING = "_adb-tls-pairing._tcp."
        private const val TAG_NSD = "mDNS"
    }
}
