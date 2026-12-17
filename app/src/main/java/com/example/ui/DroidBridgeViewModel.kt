package com.example.ui

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.net.Uri
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.adb.AdCleanerManager
import com.example.adb.AdbClient
import com.example.adb.AdbDisconnectedException
import com.example.adb.AdbKeyManager
import com.example.adb.AdbLogLevel
import com.example.adb.AdbLogger
import com.example.adb.AdbQrParser
import com.example.adb.AdbUnauthorizedException
import com.example.adb.AdbWirelessPairingClient
import com.example.adb.DebloatItemStatus
import com.example.adb.ParsedAdbQr
import com.example.adb.PrivateDnsPreset
import com.example.adb.RemotePackageFilter
import com.example.adb.RemotePackageManager
import com.example.adb.SplitApkPart
import com.example.adb.TcpAdbTransport
import com.example.usb.AdbNsdDiscovery
import com.example.usb.ApkDocumentHelper
import com.example.usb.DiscoveredWirelessService
import com.example.usb.LocalAppExtractor
import com.example.usb.LocalInstalledApp
import com.example.usb.LocalNetworkHelper
import com.example.usb.SelfPairingNotificationHelper
import com.example.usb.UsbAdbDevice
import com.example.usb.UsbAdbScanner
import com.example.usb.UsbAdbTransport
import java.io.File
import java.io.FileInputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class DroidBridgeViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext: Context = application.applicationContext
    private val usbManager: UsbManager =
        appContext.getSystemService(Context.USB_SERVICE) as UsbManager
    private val scanner = UsbAdbScanner(appContext, usbManager)
    private val keyManager = AdbKeyManager(File(appContext.filesDir, "adb_keys"))

    private val idCounter = AtomicLong(1L)
    private val timeFormat = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    private val _uiState = MutableStateFlow(DroidBridgeUiState())
    val uiState: StateFlow<DroidBridgeUiState> = _uiState.asStateFlow()

    @Volatile
    private var activeClient: AdbClient? = null

    @Volatile
    private var activeUsbDevice: UsbAdbDevice? = null

    private var connectJob: Job? = null
    private var pairingJob: Job? = null
    private var batchInstallJob: Job? = null
    private var remoteAppsJob: Job? = null
    private var debloatJob: Job? = null
    private var adCleanerJob: Job? = null
    private var shellJob: Job? = null
    private var localAppsLoaded = false

    private val adbLogger = AdbLogger { level, tag, message ->
        appendLog(level, tag, message)
    }

    private val nsdDiscovery = AdbNsdDiscovery(appContext, adbLogger)
    private val pairingClient = AdbWirelessPairingClient(keyManager, adbLogger)
    private val selfPairingNotifications = SelfPairingNotificationHelper(appContext)
    private var lastNotifiedSelfPairPort: Int? = null

    private val selfPairReplyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != SelfPairingNotificationHelper.ACTION_SELF_PAIR_REPLY) return
            val code = SelfPairingNotificationHelper.extractPairingCode(intent)?.filter { it.isDigit() }
            val host = intent.getStringExtra(SelfPairingNotificationHelper.EXTRA_HOST_IP)
            val port = intent.getIntExtra(SelfPairingNotificationHelper.EXTRA_PAIRING_PORT, -1)
            if (!code.isNullOrBlank() && port in 1..65535) {
                appendLog(AdbLogLevel.INFO, TAG_SELF, "Received 6-digit pairing code from notification for port $port")
                submitSelfPairing(
                    hostOverride = host,
                    portOverride = port,
                    codeOverride = code,
                    fromNotification = true,
                )
            }
        }
    }

    init {
        registerSelfPairReceiver()
        refreshSelfPairingEnvironment()
        initializeKeyAndScan()
        startWirelessDiscovery()
    }

    private fun registerSelfPairReceiver() {
        ContextCompat.registerReceiver(
            appContext,
            selfPairReplyReceiver,
            IntentFilter(SelfPairingNotificationHelper.ACTION_SELF_PAIR_REPLY),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }

    private fun startWirelessDiscovery() {
        nsdDiscovery.start()
        viewModelScope.launch {
            nsdDiscovery.connectServices.collect { services ->
                val localIps = LocalNetworkHelper.getLocalIpv4Addresses()
                val localConnect = services.firstOrNull { LocalNetworkHelper.isLocalHostIp(it.hostIp, localIps) }
                _uiState.update { state ->
                    state.copy(
                        wirelessState = state.wirelessState.copy(discoveredDevices = services),
                        selfPairing = state.selfPairing.copy(detectedLocalConnectService = localConnect),
                    )
                }
            }
        }
        viewModelScope.launch {
            nsdDiscovery.pairingServices.collect { pairingServices ->
                val localIps = LocalNetworkHelper.getLocalIpv4Addresses()
                val localPair = pairingServices.firstOrNull { LocalNetworkHelper.isLocalHostIp(it.hostIp, localIps) }
                _uiState.update { state ->
                    state.copy(
                        selfPairing = state.selfPairing.copy(
                            detectedLocalPairingService = localPair,
                            manualPort = if (localPair != null) localPair.port.toString() else state.selfPairing.manualPort,
                        ),
                    )
                }
                if (localPair != null && _uiState.value.selfPairing.isListeningForPairing && lastNotifiedSelfPairPort != localPair.port) {
                    lastNotifiedSelfPairPort = localPair.port
                    appendLog(AdbLogLevel.INFO, TAG_SELF, "Detected this phone's pairing service on ${localPair.endpoint}")
                    selfPairingNotifications.showEnterPairingCodePrompt(localPair.hostIp, localPair.port)
                }
            }
        }
    }

    private fun initializeKeyAndScan() {
        viewModelScope.launch {
            val existed = withContext(Dispatchers.IO) { keyManager.hasPersistedKey() }
            val fingerprint = withContext(Dispatchers.IO) {
                keyManager.getOrCreateKeyPair()
                keyManager.getMd5Fingerprint()
            }
            _uiState.update { it.copy(rsaKeyFingerprint = fingerprint) }
            appendLog(
                AdbLogLevel.INFO,
                TAG_KEY,
                if (existed) {
                    "Loaded persisted 2048-bit RSA key (MD5 $fingerprint)"
                } else {
                    "Generated & saved new 2048-bit RSA key (MD5 $fingerprint)"
                },
            )
            scanUsbDevices(autoConnectIfPermitted = true)
        }
    }

    fun selectTab(tab: DroidBridgeTab) {
        _uiState.update { it.copy(activeTab = tab) }
        if (tab == DroidBridgeTab.SIDELOAD && !localAppsLoaded) {
            loadLocalApps()
        }
        if (
            tab == DroidBridgeTab.APPS &&
            _uiState.value.connectionState is ConnectionUiState.Connected &&
            _uiState.value.remoteApps.packages.isEmpty() &&
            !_uiState.value.remoteApps.isLoading
        ) {
            refreshRemotePackages()
        }
    }

    // region USB Host & Connection

    fun scanUsbDevices(autoConnectIfPermitted: Boolean = false) {
        val currentConn = _uiState.value.connectionState
        if (currentConn is ConnectionUiState.Connected) {
            if (currentConn.isWireless) {
                appendLog(AdbLogLevel.INFO, TAG_WIFI, "Active Wi-Fi ADB session: ${currentConn.wifiEndpoint}")
                return
            }
            val usbDev = currentConn.usbDevice
            val stillAttached = usbDev != null && runCatching {
                usbManager.deviceList.containsKey(usbDev.deviceName)
            }.getOrDefault(false)
            if (stillAttached) {
                appendLog(AdbLogLevel.INFO, TAG_USB, "ADB USB session still active on ${usbDev.vidPid}")
                return
            } else {
                handleUsbDetached(usbDev?.deviceName)
                return
            }
        }

        val scan = scanner.scan()
        if (!scan.usbHostSupported) {
            appendLog(AdbLogLevel.WARN, TAG_USB, "Device does not report FEATURE_USB_HOST")
            _uiState.update { it.copy(connectionState = ConnectionUiState.UsbHostUnsupported) }
            return
        }

        val adbDevice = scan.adbDevices.firstOrNull()
        if (adbDevice == null) {
            if (scan.nonAdbDeviceCount > 0) {
                appendLog(
                    AdbLogLevel.WARN,
                    TAG_USB,
                    "Found ${scan.nonAdbDeviceCount} USB device(s) without ADB (0xFF/0x42/0x01): ${scan.nonAdbDeviceSummaries.joinToString()}",
                )
            } else {
                appendLog(AdbLogLevel.INFO, TAG_USB, "USB bus scan complete: no OTG devices attached")
            }
            _uiState.update {
                it.copy(
                    connectionState = ConnectionUiState.NoDevice(
                        nonAdbDeviceCount = scan.nonAdbDeviceCount,
                        nonAdbSummaries = scan.nonAdbDeviceSummaries,
                    ),
                )
            }
            return
        }

        appendLog(
            AdbLogLevel.INFO,
            TAG_USB,
            "Found ADB device ${adbDevice.displayName} [${adbDevice.vidPid}] ${adbDevice.endpointSummary}",
        )

        if (scanner.hasPermission(adbDevice.device)) {
            _uiState.update { it.copy(connectionState = ConnectionUiState.ReadyToConnect(adbDevice)) }
            if (autoConnectIfPermitted) {
                connectToUsbDevice(adbDevice)
            }
        } else {
            appendLog(AdbLogLevel.INFO, TAG_USB, "USB Host permission not yet granted for ${adbDevice.vidPid}")
            _uiState.update { it.copy(connectionState = ConnectionUiState.PermissionRequired(adbDevice)) }
        }
    }

    fun onUsbDeviceAttached(device: UsbDevice?) {
        if (device == null) {
            scanUsbDevices(autoConnectIfPermitted = true)
            return
        }
        appendLog(
            AdbLogLevel.INFO,
            TAG_USB,
            "USB_DEVICE_ATTACHED: ${device.deviceName} (0x${device.vendorId.toString(16)}:0x${device.productId.toString(16)})",
        )
        val adbDevice = scanner.findAdbDevice(device)
        if (adbDevice == null) {
            appendLog(
                AdbLogLevel.WARN,
                TAG_USB,
                "Attached device has no ADB interface (0xFF/0x42/0x01); check USB Debugging on Phone B",
            )
            scanUsbDevices(autoConnectIfPermitted = false)
            return
        }
        if (scanner.hasPermission(adbDevice.device)) {
            connectToUsbDevice(adbDevice)
        } else {
            _uiState.update { it.copy(connectionState = ConnectionUiState.PermissionRequired(adbDevice)) }
            requestUsbPermission(adbDevice)
        }
    }

    fun onUsbPermissionResult(device: UsbDevice?, granted: Boolean) {
        appendLog(
            if (granted) AdbLogLevel.INFO else AdbLogLevel.WARN,
            TAG_USB,
            "USB permission ${if (granted) "GRANTED" else "DENIED"} for ${device?.deviceName ?: "unknown device"}",
        )
        val adbDevice = device?.let { scanner.findAdbDevice(it) }
            ?: scanner.scan().adbDevices.firstOrNull()

        if (adbDevice == null) {
            scanUsbDevices(autoConnectIfPermitted = false)
            return
        }

        if (granted) {
            connectToUsbDevice(adbDevice)
        } else {
            _uiState.update { it.copy(connectionState = ConnectionUiState.PermissionRequired(adbDevice)) }
        }
    }

    fun onUsbDeviceDetached(device: UsbDevice?) {
        handleUsbDetached(device?.deviceName)
    }

    private fun handleUsbDetached(detachedDeviceName: String?) {
        // If we already switched to Wireless Wi-Fi ADB, unplugging USB is expected and shouldn't drop Wi-Fi!
        val currentConn = _uiState.value.connectionState
        if (currentConn is ConnectionUiState.Connected && currentConn.isWireless) {
            appendLog(AdbLogLevel.INFO, TAG_USB, "USB cable unplugged — Wireless Wi-Fi ADB session remains active")
            return
        }

        val currentActive = activeUsbDevice
        val wasTrackingThis = currentActive == null ||
            detachedDeviceName == null ||
            currentActive.deviceName == detachedDeviceName

        appendLog(AdbLogLevel.WARN, TAG_USB, "USB_DEVICE_DETACHED: ${detachedDeviceName ?: "active device"}")
        if (!wasTrackingThis) return

        val wasInstalling = _uiState.value.isBatchInstalling
        val lastLabel = currentActive?.displayName
            ?: (currentConn as? ConnectionUiState.Connected)?.session?.banner?.displayTitle

        teardownActiveSession()

        _uiState.update { state ->
            state.copy(
                connectionState = ConnectionUiState.Unplugged(
                    lastDeviceLabel = lastLabel,
                    duringTransfer = wasInstalling,
                ),
                isBatchInstalling = false,
                sideloadQueue = if (wasInstalling) {
                    markInstallingItemsFailed(state.sideloadQueue, "USB cable unplugged during transfer.")
                } else {
                    state.sideloadQueue
                },
            )
        }
    }

    fun requestUsbPermission(adbDevice: UsbAdbDevice) {
        appendLog(AdbLogLevel.INFO, TAG_USB, "Requesting Android USB permission for ${adbDevice.vidPid}")
        scanner.requestPermission(adbDevice.device)
    }

    fun connectToUsbDevice(adbDevice: UsbAdbDevice) {
        if (!scanner.hasPermission(adbDevice.device)) {
            _uiState.update { it.copy(connectionState = ConnectionUiState.PermissionRequired(adbDevice)) }
            requestUsbPermission(adbDevice)
            return
        }

        teardownActiveSession()
        activeUsbDevice = adbDevice
        _uiState.update {
            it.copy(
                connectionState = ConnectionUiState.Connecting(
                    label = adbDevice.displayName,
                    usbDevice = adbDevice,
                ),
                remoteApps = it.remoteApps.copy(packages = emptyList(), errorMessage = null),
            )
        }

        connectJob = viewModelScope.launch {
            try {
                val client = withContext(Dispatchers.IO) {
                    appendLog(
                        AdbLogLevel.INFO,
                        TAG_USB,
                        "Opening USB connection & claiming ADB interface #${adbDevice.adbInterface.id}",
                    )
                    val transport = UsbAdbTransport.open(usbManager, adbDevice)
                    AdbClient(transport, keyManager, adbLogger)
                }
                activeClient = client

                val session = withContext(Dispatchers.IO) {
                    client.connect(
                        authWaitTimeoutMs = 60_000L,
                        onAwaitingAuthorization = {
                            _uiState.update {
                                it.copy(
                                    connectionState = ConnectionUiState.Unauthorized(
                                        label = adbDevice.displayName,
                                        usbDevice = adbDevice,
                                        awaitingApproval = true,
                                        detailMessage = "Sent host RSA public key. Tap Allow on Phone B.",
                                    ),
                                )
                            }
                        },
                    )
                }

                _uiState.update {
                    it.copy(
                        connectionState = ConnectionUiState.Connected(
                            session = session,
                            usbDevice = adbDevice,
                        ),
                    )
                }

                // Auto-detect Phone B's Wi-Fi IP in the background so switching to Wireless ADB is 1 tap
                detectPhoneBWifiIpSilently(client)
            } catch (_: CancellationException) {
                appendLog(AdbLogLevel.INFO, TAG_ADB, "Connection attempt cancelled")
            } catch (e: AdbUnauthorizedException) {
                teardownActiveSession()
                _uiState.update {
                    it.copy(
                        connectionState = ConnectionUiState.Unauthorized(
                            label = adbDevice.displayName,
                            usbDevice = adbDevice,
                            awaitingApproval = false,
                            detailMessage = e.message ?: "Phone B is unauthorized.",
                        ),
                    )
                }
            } catch (e: AdbDisconnectedException) {
                appendLog(AdbLogLevel.WARN, TAG_USB, e.message ?: "USB disconnected during handshake")
                teardownActiveSession()
                _uiState.update {
                    it.copy(
                        connectionState = ConnectionUiState.Unplugged(
                            lastDeviceLabel = adbDevice.displayName,
                            duringTransfer = false,
                        ),
                    )
                }
            } catch (e: Exception) {
                appendLog(AdbLogLevel.ERROR, TAG_ADB, "Handshake failed: ${e.message}")
                teardownActiveSession()
                _uiState.update {
                    it.copy(
                        connectionState = ConnectionUiState.Error(
                            usbDevice = adbDevice,
                            message = e.message ?: "ADB connection error",
                        ),
                    )
                }
            }
        }
    }

    private fun detectPhoneBWifiIpSilently(client: AdbClient) {
        viewModelScope.launch {
            val ip = withContext(Dispatchers.IO) {
                runCatching { client.detectDeviceWifiIp() }.getOrNull()
            }
            if (!ip.isNullOrBlank()) {
                appendLog(AdbLogLevel.INFO, TAG_WIFI, "Detected Phone B Wi-Fi IP: $ip")
                _uiState.update { state ->
                    if (state.wirelessState.hostIp.isBlank()) {
                        state.copy(wirelessState = state.wirelessState.copy(hostIp = ip))
                    } else {
                        state
                    }
                }
            }
        }
    }

    // endregion

    // region Wireless Wi-Fi ADB

    fun updateWirelessHostIp(ip: String) {
        _uiState.update {
            it.copy(wirelessState = it.wirelessState.copy(hostIp = ip, statusHint = null, isErrorHint = false))
        }
    }

    fun updateWirelessPort(port: String) {
        val digitsOnly = port.filter { it.isDigit() }.take(5)
        _uiState.update {
            it.copy(wirelessState = it.wirelessState.copy(port = digitsOnly, statusHint = null, isErrorHint = false))
        }
    }

    fun updatePairingHostIp(ip: String) {
        _uiState.update {
            it.copy(wirelessState = it.wirelessState.copy(pairingHostIp = ip, statusHint = null, isErrorHint = false))
        }
    }

    fun updatePairingPort(port: String) {
        val digitsOnly = port.filter { it.isDigit() }.take(5)
        _uiState.update {
            it.copy(wirelessState = it.wirelessState.copy(pairingPort = digitsOnly, statusHint = null, isErrorHint = false))
        }
    }

    fun updatePairingCode(code: String) {
        val digitsOnly = code.filter { it.isDigit() }.take(8)
        _uiState.update {
            it.copy(wirelessState = it.wirelessState.copy(pairingCode = digitsOnly, statusHint = null, isErrorHint = false))
        }
    }

    fun refreshWirelessDiscovery() {
        appendLog(AdbLogLevel.INFO, TAG_WIFI, "Refreshing Wi-Fi mDNS Wireless Debugging discovery…")
        nsdDiscovery.restart()
    }

    fun connectToDiscoveredWireless(service: DiscoveredWirelessService) {
        val isLocal = LocalNetworkHelper.isLocalHostIp(service.hostIp)
        connectToWifiAdb(service.hostIp, service.port, isSelfDevice = isLocal)
    }

    // region This Device (Self-Pairing Mode)

    fun refreshSelfPairingEnvironment() {
        val devEnabled = LocalNetworkHelper.isDeveloperOptionsEnabled(appContext)
        _uiState.update {
            it.copy(selfPairing = it.selfPairing.copy(isDeveloperOptionsEnabled = devEnabled))
        }
    }

    fun startSelfPairingListening(openSettings: Boolean) {
        refreshSelfPairingEnvironment()
        lastNotifiedSelfPairPort = null
        nsdDiscovery.restart()

        val existingPair = _uiState.value.selfPairing.detectedLocalPairingService
        _uiState.update {
            it.copy(
                selfPairing = it.selfPairing.copy(
                    isListeningForPairing = true,
                    statusMessage = null,
                    isError = false,
                ),
            )
        }

        if (existingPair != null) {
            lastNotifiedSelfPairPort = existingPair.port
            selfPairingNotifications.showEnterPairingCodePrompt(existingPair.hostIp, existingPair.port)
        } else {
            selfPairingNotifications.showWaitingForPairingCode()
        }
        appendLog(AdbLogLevel.INFO, TAG_SELF, "Started This Device pairing listener (waiting for Wireless Debugging)")

        if (openSettings) {
            LocalNetworkHelper.openDeveloperOptions(appContext)
        }
    }

    fun stopSelfPairingListening() {
        lastNotifiedSelfPairPort = null
        selfPairingNotifications.cancel()
        _uiState.update {
            it.copy(
                selfPairing = it.selfPairing.copy(
                    isListeningForPairing = false,
                    statusMessage = null,
                    isError = false,
                ),
            )
        }
    }

    fun openDeveloperOptions() {
        LocalNetworkHelper.openDeveloperOptions(appContext)
    }

    fun openAboutPhoneSettings() {
        LocalNetworkHelper.openAboutPhone(appContext)
    }

    fun updateSelfPairingPort(port: String) {
        val digits = port.filter { it.isDigit() }.take(5)
        _uiState.update {
            it.copy(selfPairing = it.selfPairing.copy(manualPort = digits, statusMessage = null, isError = false))
        }
    }

    fun updateSelfPairingCode(code: String) {
        val digits = code.filter { it.isDigit() }.take(8)
        _uiState.update {
            it.copy(selfPairing = it.selfPairing.copy(manualCode = digits, statusMessage = null, isError = false))
        }
    }

    fun connectToThisDevice() {
        val svc = _uiState.value.selfPairing.detectedLocalConnectService
        if (svc == null) {
            _uiState.update {
                it.copy(
                    selfPairing = it.selfPairing.copy(
                        statusMessage = "Turn on Wireless debugging in Developer Options first.",
                        isError = true,
                    ),
                )
            }
            return
        }
        connectToWifiAdb(svc.hostIp, svc.port, isSelfDevice = true)
    }

    fun submitSelfPairing(
        hostOverride: String? = null,
        portOverride: Int? = null,
        codeOverride: String? = null,
        fromNotification: Boolean = false,
    ) {
        val sp = _uiState.value.selfPairing
        val detected = sp.detectedLocalPairingService
        val host = hostOverride ?: detected?.hostIp ?: "127.0.0.1"
        val port = portOverride ?: sp.manualPort.toIntOrNull() ?: detected?.port
        val code = (codeOverride ?: sp.manualCode).trim()

        if (port == null || port !in 1..65535 || code.isEmpty()) {
            val err = "Enter both the pairing port and the 6-digit code shown on screen."
            if (fromNotification) {
                selfPairingNotifications.showPairingResult(succeeded = false, message = err)
            }
            _uiState.update {
                it.copy(selfPairing = it.selfPairing.copy(statusMessage = err, isError = true))
            }
            return
        }

        pairingJob?.cancel()
        _uiState.update {
            it.copy(
                selfPairing = it.selfPairing.copy(
                    isPairing = true,
                    statusMessage = "Pairing with this phone ($host:$port)…",
                    isError = false,
                ),
            )
        }

        pairingJob = viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    pairingClient.pair(
                        host = host,
                        pairingPort = port,
                        pairingCode = code,
                    )
                }

                appendLog(AdbLogLevel.INFO, TAG_SELF, "Successfully paired with this phone ($host:$port)!")
                _uiState.update {
                    it.copy(
                        selfPairing = it.selfPairing.copy(
                            isListeningForPairing = false,
                            manualCode = "",
                            statusMessage = "Paired! Connecting to Wireless Debugging on this phone…",
                            isError = false,
                        ),
                    )
                }

                val localIps = LocalNetworkHelper.getLocalIpv4Addresses()
                val connectService = _uiState.value.selfPairing.detectedLocalConnectService
                    ?: nsdDiscovery.awaitConnectServiceForHost(host, timeoutMs = 8_000L)
                    ?: nsdDiscovery.connectServices.value.firstOrNull {
                        LocalNetworkHelper.isLocalHostIp(it.hostIp, localIps)
                    }

                _uiState.update { it.copy(selfPairing = it.selfPairing.copy(isPairing = false)) }
                lastNotifiedSelfPairPort = null

                if (connectService != null) {
                    selfPairingNotifications.showPairingResult(
                        succeeded = true,
                        message = "Connected to this phone (${connectService.endpoint}). Tap to return to DroidBridge.",
                    )
                    connectToWifiAdb(connectService.hostIp, connectService.port, isSelfDevice = true)
                } else {
                    val okMsg = "Paired with this phone! Return to DroidBridge and tap Connect to This Phone."
                    selfPairingNotifications.showPairingResult(succeeded = true, message = okMsg)
                    _uiState.update {
                        it.copy(selfPairing = it.selfPairing.copy(statusMessage = okMsg, isError = false))
                    }
                }
            } catch (_: CancellationException) {
                _uiState.update { it.copy(selfPairing = it.selfPairing.copy(isPairing = false)) }
            } catch (e: Exception) {
                val msg = e.message ?: "Could not pair with this phone. Check the 6-digit code and try again."
                appendLog(AdbLogLevel.ERROR, TAG_SELF, msg)
                selfPairingNotifications.showPairingResult(succeeded = false, message = msg)
                _uiState.update {
                    it.copy(
                        selfPairing = it.selfPairing.copy(
                            isPairing = false,
                            statusMessage = msg,
                            isError = true,
                        ),
                    )
                }
            }
        }
    }

    // endregion

    fun onQrCodeScanned(rawQr: String) {
        val parsed = AdbQrParser.parse(rawQr)
        if (parsed == null) {
            appendLog(AdbLogLevel.WARN, TAG_QR, "Scanned QR code is not a valid Android ADB QR payload")
            _uiState.update {
                it.copy(
                    wirelessState = it.wirelessState.copy(
                        statusHint = "Unrecognized QR code. Open Wireless debugging → Pair device with QR code on Phone B.",
                        isErrorHint = true,
                    ),
                )
            }
            return
        }

        when (parsed) {
            is ParsedAdbQr.DirectTcpQr -> {
                appendLog(AdbLogLevel.INFO, TAG_QR, "Scanned direct TCP ADB QR: ${parsed.host}:${parsed.port}")
                connectToWifiAdb(parsed.host, parsed.port)
            }

            is ParsedAdbQr.PairingQr -> {
                appendLog(AdbLogLevel.INFO, TAG_QR, "Scanned Android 11+ ADB Pairing QR (service=${parsed.serviceName})")
                pairViaQrService(parsed.serviceName, parsed.password)
            }
        }
    }

    private fun pairViaQrService(serviceName: String, password: String) {
        pairingJob?.cancel()
        _uiState.update {
            it.copy(
                wirelessState = it.wirelessState.copy(
                    isPairing = true,
                    statusHint = "Looking for Phone B ($serviceName) on local Wi-Fi…",
                    isErrorHint = false,
                ),
            )
        }

        pairingJob = viewModelScope.launch {
            try {
                // Ensure mDNS discovery is active and wait for Phone B's _adb-tls-pairing._tcp advertisement
                val pairingService = nsdDiscovery.awaitPairingService(serviceName, timeoutMs = 15_000L)
                if (pairingService == null) {
                    val msg = "Could not find $serviceName on Wi-Fi. Keep both phones on the same Wi-Fi and leave the QR screen open."
                    appendLog(AdbLogLevel.WARN, TAG_QR, msg)
                    _uiState.update {
                        it.copy(
                            wirelessState = it.wirelessState.copy(
                                isPairing = false,
                                statusHint = msg,
                                isErrorHint = true,
                            ),
                        )
                    }
                    return@launch
                }

                performPairingAndAutoConnect(
                    hostIp = pairingService.hostIp,
                    pairingPort = pairingService.port,
                    pairingCode = password,
                )
            } catch (_: CancellationException) {
                _uiState.update { it.copy(wirelessState = it.wirelessState.copy(isPairing = false)) }
            }
        }
    }

    fun submitManualPairing() {
        val ws = _uiState.value.wirelessState
        val host = ws.pairingHostIp.trim()
        val port = ws.pairingPort.toIntOrNull()
        val code = ws.pairingCode.trim()

        if (host.isEmpty() || port == null || port !in 1..65535 || code.isEmpty()) {
            _uiState.update {
                it.copy(
                    wirelessState = it.wirelessState.copy(
                        statusHint = "Enter Phone B's IP, pairing port, and 6-digit pairing code.",
                        isErrorHint = true,
                    ),
                )
            }
            return
        }

        pairingJob?.cancel()
        pairingJob = viewModelScope.launch {
            performPairingAndAutoConnect(hostIp = host, pairingPort = port, pairingCode = code)
        }
    }

    private suspend fun performPairingAndAutoConnect(
        hostIp: String,
        pairingPort: Int,
        pairingCode: String,
    ) {
        _uiState.update {
            it.copy(
                wirelessState = it.wirelessState.copy(
                    isPairing = true,
                    statusHint = "Pairing with $hostIp:$pairingPort via TLS 1.3 + SPAKE2…",
                    isErrorHint = false,
                ),
            )
        }

        try {
            withContext(Dispatchers.IO) {
                pairingClient.pair(
                    host = hostIp,
                    pairingPort = pairingPort,
                    pairingCode = pairingCode,
                )
            }

            _uiState.update {
                it.copy(
                    wirelessState = it.wirelessState.copy(
                        hostIp = hostIp,
                        pairingCode = "",
                        statusHint = "Paired with $hostIp! Finding Wireless Debugging connect port…",
                        isErrorHint = false,
                    ),
                )
            }

            val connectService = nsdDiscovery.awaitConnectServiceForHost(hostIp, timeoutMs = 10_000L)
            _uiState.update { it.copy(wirelessState = it.wirelessState.copy(isPairing = false)) }

            if (connectService != null) {
                appendLog(
                    AdbLogLevel.INFO,
                    TAG_WIFI,
                    "Auto-connecting to paired device at ${connectService.endpoint}",
                )
                connectToWifiAdb(connectService.hostIp, connectService.port)
            } else {
                _uiState.update {
                    it.copy(
                        wirelessState = it.wirelessState.copy(
                            hostIp = hostIp,
                            statusHint = "Paired with $hostIp! Enter Phone B's Wireless Debugging port and tap Connect Wi-Fi.",
                            isErrorHint = false,
                        ),
                    )
                }
            }
        } catch (_: CancellationException) {
            _uiState.update { it.copy(wirelessState = it.wirelessState.copy(isPairing = false)) }
        } catch (e: Exception) {
            val msg = e.message ?: "Wireless pairing failed"
            appendLog(AdbLogLevel.ERROR, TAG_QR, "Pairing error: $msg")
            _uiState.update {
                it.copy(
                    wirelessState = it.wirelessState.copy(
                        isPairing = false,
                        statusHint = msg,
                        isErrorHint = true,
                    ),
                )
            }
        }
    }

    /**
     * Enables `adb tcpip <port>` on a currently USB-connected Phone B, discovers its Wi-Fi IP,
     * and optionally connects straight over Wi-Fi so the user can unplug the USB cable.
     */
    fun switchUsbToWirelessAdb() {
        val client = activeClient
        val conn = _uiState.value.connectionState
        if (client == null || conn !is ConnectionUiState.Connected || conn.isWireless) {
            return
        }

        val port = _uiState.value.wirelessState.port.toIntOrNull()?.takeIf { it in 1..65535 } ?: 5555

        _uiState.update {
            it.copy(
                wirelessState = it.wirelessState.copy(
                    isEnablingTcpIp = true,
                    statusHint = "Enabling TCP/IP mode on port $port…",
                    isErrorHint = false,
                ),
            )
        }

        viewModelScope.launch {
            try {
                val detectedIp = withContext(Dispatchers.IO) {
                    client.detectDeviceWifiIp()
                } ?: _uiState.value.wirelessState.hostIp.trim()

                val tcpResponse = withContext(Dispatchers.IO) {
                    client.enableTcpIp(port)
                }.trim()

                appendLog(
                    AdbLogLevel.INFO,
                    TAG_WIFI,
                    "tcpip:$port response: ${tcpResponse.ifEmpty { "restarting in TCP mode" }}",
                )

                teardownActiveSession()

                if (detectedIp.isNotBlank()) {
                    _uiState.update {
                        it.copy(
                            wirelessState = it.wirelessState.copy(
                                hostIp = detectedIp,
                                port = port.toString(),
                                isEnablingTcpIp = false,
                                statusHint = "Phone B restarted in Wi-Fi ADB mode ($detectedIp:$port). Connecting…",
                                isErrorHint = false,
                            ),
                        )
                    }
                    // Give Phone B's adbd a moment to restart and bind TCP port
                    delay(1_500L)
                    connectToWifiAdb(detectedIp, port)
                } else {
                    _uiState.update {
                        it.copy(
                            connectionState = ConnectionUiState.NoDevice(),
                            wirelessState = it.wirelessState.copy(
                                isEnablingTcpIp = false,
                                statusHint = "TCP/IP enabled on port $port. Enter Phone B's Wi-Fi IP below and tap Connect Wi-Fi.",
                                isErrorHint = false,
                            ),
                        )
                    }
                }
            } catch (e: Exception) {
                val msg = e.message ?: "Failed to switch to Wi-Fi ADB"
                appendLog(AdbLogLevel.ERROR, TAG_WIFI, msg)
                _uiState.update {
                    it.copy(
                        wirelessState = it.wirelessState.copy(
                            isEnablingTcpIp = false,
                            statusHint = msg,
                            isErrorHint = true,
                        ),
                    )
                }
            }
        }
    }

    fun connectToWifiAdb(
        hostOverride: String? = null,
        portOverride: Int? = null,
        isSelfDevice: Boolean? = null,
    ) {
        val host = (hostOverride ?: _uiState.value.wirelessState.hostIp).trim()
        val port = portOverride ?: _uiState.value.wirelessState.port.toIntOrNull()
        val selfMode = isSelfDevice ?: LocalNetworkHelper.isLocalHostIp(host)

        if (host.isEmpty()) {
            _uiState.update {
                it.copy(
                    wirelessState = it.wirelessState.copy(
                        statusHint = "Enter Phone B's Wi-Fi IP address (e.g. 192.168.1.42).",
                        isErrorHint = true,
                    ),
                )
            }
            return
        }
        if (port == null || port !in 1..65535) {
            _uiState.update {
                it.copy(
                    wirelessState = it.wirelessState.copy(
                        statusHint = "Enter a valid TCP port (default 5555).",
                        isErrorHint = true,
                    ),
                )
            }
            return
        }

        val endpoint = "$host:$port"
        teardownActiveSession()
        _uiState.update {
            it.copy(
                connectionState = ConnectionUiState.Connecting(
                    label = if (selfMode) "This Phone ($endpoint)" else endpoint,
                    wifiTarget = endpoint,
                    isSelfDevice = selfMode,
                ),
                wirelessState = it.wirelessState.copy(
                    hostIp = host,
                    port = port.toString(),
                    statusHint = null,
                    isErrorHint = false,
                ),
                remoteApps = it.remoteApps.copy(packages = emptyList(), errorMessage = null),
                debloater = DebloaterUiState(),
                adCleaner = AdCleanerUiState(),
            )
        }

        connectJob = viewModelScope.launch {
            try {
                val client = withContext(Dispatchers.IO) {
                    appendLog(AdbLogLevel.INFO, TAG_WIFI, "Connecting TCP socket to $endpoint…")
                    val transport = TcpAdbTransport.connect(host, port)
                    AdbClient(transport, keyManager, adbLogger)
                }
                activeClient = client

                val session = withContext(Dispatchers.IO) {
                    client.connect(
                        authWaitTimeoutMs = 60_000L,
                        onAwaitingAuthorization = {
                            _uiState.update {
                                it.copy(
                                    connectionState = ConnectionUiState.Unauthorized(
                                        label = if (selfMode) "This Phone" else endpoint,
                                        wifiTarget = endpoint,
                                        isSelfDevice = selfMode,
                                        awaitingApproval = true,
                                        detailMessage = "Sent host RSA public key over Wi-Fi. Tap Allow on the debugging prompt.",
                                    ),
                                )
                            }
                        },
                    )
                }

                _uiState.update {
                    it.copy(
                        connectionState = ConnectionUiState.Connected(
                            session = session,
                            wifiEndpoint = endpoint,
                            isSelfDevice = selfMode,
                        ),
                        wirelessState = it.wirelessState.copy(
                            statusHint = if (selfMode) {
                                "Connected to this phone ($endpoint)."
                            } else {
                                "Connected over Wi-Fi ($endpoint). You can safely unplug USB."
                            },
                            isErrorHint = false,
                        ),
                        selfPairing = if (selfMode) {
                            it.selfPairing.copy(
                                isListeningForPairing = false,
                                statusMessage = null,
                                isError = false,
                            )
                        } else {
                            it.selfPairing
                        },
                    )
                }
            } catch (_: CancellationException) {
                appendLog(AdbLogLevel.INFO, TAG_WIFI, "Wi-Fi ADB connection cancelled")
            } catch (e: AdbUnauthorizedException) {
                teardownActiveSession()
                _uiState.update {
                    it.copy(
                        connectionState = ConnectionUiState.Unauthorized(
                            label = if (selfMode) "This Phone" else endpoint,
                            wifiTarget = endpoint,
                            isSelfDevice = selfMode,
                            awaitingApproval = false,
                            detailMessage = e.message ?: "Device is unauthorized over Wi-Fi.",
                        ),
                    )
                }
            } catch (e: Exception) {
                val msg = e.message ?: "Wi-Fi ADB connection failed"
                appendLog(AdbLogLevel.ERROR, TAG_WIFI, msg)
                teardownActiveSession()
                _uiState.update {
                    it.copy(
                        connectionState = ConnectionUiState.Error(
                            wifiTarget = endpoint,
                            message = msg,
                        ),
                        wirelessState = it.wirelessState.copy(
                            statusHint = msg,
                            isErrorHint = true,
                        ),
                    )
                }
            }
        }
    }

    fun cancelConnection() {
        val dev = activeUsbDevice
        teardownActiveSession()
        if (dev != null && scanner.hasPermission(dev.device)) {
            _uiState.update { it.copy(connectionState = ConnectionUiState.ReadyToConnect(dev)) }
        } else {
            scanUsbDevices(autoConnectIfPermitted = false)
        }
    }

    fun disconnect() {
        appendLog(AdbLogLevel.INFO, TAG_ADB, "Disconnecting ADB session")
        val dev = activeUsbDevice
        teardownActiveSession()
        _uiState.update {
            it.copy(
                isBatchInstalling = false,
                remoteApps = it.remoteApps.copy(packages = emptyList(), isLoading = false, busyPackage = null),
                debloater = DebloaterUiState(),
                adCleaner = AdCleanerUiState(),
            )
        }
        if (dev != null && runCatching { usbManager.deviceList.containsKey(dev.deviceName) }.getOrDefault(false)) {
            _uiState.update { it.copy(connectionState = ConnectionUiState.ReadyToConnect(dev)) }
        } else {
            scanUsbDevices(autoConnectIfPermitted = false)
        }
    }

    // endregion

    // region Batch Sideload Queue & Local App Extractor

    fun onApksPicked(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            val addedItems = mutableListOf<SideloadQueueItem>()
            var lastError: String? = null

            withContext(Dispatchers.IO) {
                for (uri in uris) {
                    try {
                        val apk = ApkDocumentHelper.inspect(appContext.contentResolver, uri)
                        addedItems.add(
                            SideloadQueueItem(
                                id = idCounter.getAndIncrement(),
                                displayName = apk.displayName,
                                subtitle = "APK file",
                                sizeBytes = apk.sizeBytes,
                                splitCount = 1,
                                source = SideloadSource.DocumentUri(apk.uri),
                            ),
                        )
                        appendLog(
                            AdbLogLevel.INFO,
                            TAG_APK,
                            "Queued ${apk.displayName} (${ApkDocumentHelper.formatBytes(apk.sizeBytes)}, ${apk.sizeBytes} bytes)",
                        )
                    } catch (e: Exception) {
                        val err = e.message ?: "Unable to read selected APK"
                        lastError = err
                        appendLog(AdbLogLevel.ERROR, TAG_APK, err)
                    }
                }
            }

            _uiState.update { state ->
                state.copy(
                    sideloadQueue = state.sideloadQueue + addedItems,
                    apkSelectionError = lastError,
                )
            }
        }
    }

    fun loadLocalApps() {
        if (_uiState.value.localApps.isLoading) return
        _uiState.update { it.copy(localApps = it.localApps.copy(isLoading = true)) }

        viewModelScope.launch {
            val apps = withContext(Dispatchers.IO) {
                runCatching { LocalAppExtractor.loadLaunchableApps(appContext) }.getOrDefault(emptyList())
            }
            localAppsLoaded = true
            appendLog(AdbLogLevel.INFO, TAG_CLONE, "Indexed ${apps.size} launchable apps on Phone A")
            _uiState.update {
                it.copy(
                    localApps = it.localApps.copy(
                        apps = apps,
                        isLoading = false,
                    ),
                )
            }
        }
    }

    fun updateLocalAppsSearch(query: String) {
        _uiState.update { it.copy(localApps = it.localApps.copy(searchQuery = query)) }
    }

    fun toggleLocalSystemApps(show: Boolean) {
        _uiState.update { it.copy(localApps = it.localApps.copy(showSystemApps = show)) }
    }

    fun enqueueLocalApp(app: LocalInstalledApp, startImmediately: Boolean) {
        val item = SideloadQueueItem(
            id = idCounter.getAndIncrement(),
            displayName = app.appName,
            subtitle = if (app.isSplitApk) {
                "${app.packageName} • ${app.apkFiles.size} split APKs"
            } else {
                app.packageName
            },
            sizeBytes = app.totalSizeBytes,
            splitCount = app.apkFiles.size,
            source = SideloadSource.LocalApkFiles(app.apkFiles),
        )
        appendLog(
            AdbLogLevel.INFO,
            TAG_CLONE,
            "Queued ${app.appName} (${app.packageName}, ${app.apkFiles.size} APK part(s), ${ApkDocumentHelper.formatBytes(app.totalSizeBytes)})",
        )
        _uiState.update { state ->
            state.copy(sideloadQueue = state.sideloadQueue + item)
        }
        if (startImmediately && _uiState.value.connectionState is ConnectionUiState.Connected) {
            startBatchInstall()
        }
    }

    fun removeQueueItem(itemId: Long) {
        _uiState.update { state ->
            state.copy(
                sideloadQueue = state.sideloadQueue.filterNot {
                    it.id == itemId && it.status !is QueueItemStatus.Installing
                },
            )
        }
    }

    fun clearCompletedQueueItems() {
        _uiState.update { state ->
            state.copy(
                sideloadQueue = state.sideloadQueue.filter {
                    it.status is QueueItemStatus.Pending || it.status is QueueItemStatus.Installing
                },
            )
        }
    }

    fun retryFailedQueueItems() {
        _uiState.update { state ->
            state.copy(
                sideloadQueue = state.sideloadQueue.map { item ->
                    if (item.status is QueueItemStatus.Failed) {
                        item.copy(status = QueueItemStatus.Pending)
                    } else {
                        item
                    }
                },
            )
        }
        if (_uiState.value.connectionState is ConnectionUiState.Connected) {
            startBatchInstall()
        }
    }

    fun startBatchInstall() {
        val client = activeClient
        val connState = _uiState.value.connectionState
        if (client == null || connState !is ConnectionUiState.Connected) {
            appendLog(AdbLogLevel.WARN, TAG_APK, "Cannot install queue: Phone B is not connected")
            return
        }
        if (batchInstallJob?.isActive == true) return

        val pendingExists = _uiState.value.sideloadQueue.any { it.status is QueueItemStatus.Pending }
        if (!pendingExists) return

        _uiState.update { it.copy(isBatchInstalling = true) }

        batchInstallJob = viewModelScope.launch {
            try {
                while (true) {
                    val nextItem = _uiState.value.sideloadQueue.firstOrNull {
                        it.status is QueueItemStatus.Pending
                    } ?: break

                    installSingleQueueItem(client, connState, nextItem)
                }
            } finally {
                _uiState.update { it.copy(isBatchInstalling = false) }
            }
        }
    }

    private suspend fun installSingleQueueItem(
        client: AdbClient,
        connState: ConnectionUiState.Connected,
        item: SideloadQueueItem,
    ) {
        try {
            val outcome = withContext(Dispatchers.IO) {
                when (val src = item.source) {
                    is SideloadSource.DocumentUri -> {
                        ApkDocumentHelper.openInputStream(appContext.contentResolver, src.uri).use { stream ->
                            client.installApk(
                                apkInputStream = stream,
                                apkSize = item.sizeBytes,
                                onProgress = { progress ->
                                    updateQueueItemStatus(item.id, QueueItemStatus.Installing(progress))
                                },
                            )
                        }
                    }

                    is SideloadSource.LocalApkFiles -> {
                        if (src.files.size == 1) {
                            val file = src.files.first()
                            FileInputStream(file).use { stream ->
                                client.installApk(
                                    apkInputStream = stream,
                                    apkSize = file.length(),
                                    onProgress = { progress ->
                                        updateQueueItemStatus(item.id, QueueItemStatus.Installing(progress))
                                    },
                                )
                            }
                        } else {
                            val parts = src.files.map { file ->
                                SplitApkPart(
                                    name = file.name,
                                    sizeBytes = file.length(),
                                    openStream = { FileInputStream(file) },
                                )
                            }
                            client.installSplitApks(
                                parts = parts,
                                onProgress = { progress ->
                                    updateQueueItemStatus(item.id, QueueItemStatus.Installing(progress))
                                },
                            )
                        }
                    }
                }
            }

            if (outcome.succeeded) {
                updateQueueItemStatus(item.id, QueueItemStatus.Succeeded(outcome))
            } else {
                updateQueueItemStatus(
                    item.id,
                    QueueItemStatus.Failed(outcome.rawOutput, outcome.durationMs),
                )
            }
        } catch (e: CancellationException) {
            appendLog(AdbLogLevel.WARN, TAG_APK, "Install cancelled: ${item.displayName}")
            updateQueueItemStatus(item.id, QueueItemStatus.Failed("Installation cancelled."))
            throw e
        } catch (e: AdbDisconnectedException) {
            appendLog(AdbLogLevel.ERROR, TAG_USB, e.message ?: "Connection lost during install")
            updateQueueItemStatus(item.id, QueueItemStatus.Failed("Connection lost during APK transfer."))
            val label = connState.session.banner.displayTitle
            teardownActiveSession()
            _uiState.update {
                it.copy(
                    connectionState = ConnectionUiState.Unplugged(
                        lastDeviceLabel = label,
                        duringTransfer = true,
                    ),
                )
            }
            throw CancellationException("Disconnected")
        } catch (e: Exception) {
            val msg = e.message ?: "Unknown installation error"
            appendLog(AdbLogLevel.ERROR, TAG_APK, "Install failed (${item.displayName}): $msg")
            updateQueueItemStatus(item.id, QueueItemStatus.Failed(msg))
        }
    }

    fun cancelBatchInstall() {
        batchInstallJob?.cancel()
        batchInstallJob = null
        _uiState.update { it.copy(isBatchInstalling = false) }
    }

    private fun updateQueueItemStatus(itemId: Long, status: QueueItemStatus) {
        _uiState.update { state ->
            state.copy(
                sideloadQueue = state.sideloadQueue.map { item ->
                    if (item.id == itemId) item.copy(status = status) else item
                },
            )
        }
    }

    private fun markInstallingItemsFailed(
        queue: List<SideloadQueueItem>,
        message: String,
    ): List<SideloadQueueItem> {
        return queue.map { item ->
            if (item.status is QueueItemStatus.Installing) {
                item.copy(status = QueueItemStatus.Failed(message))
            } else {
                item
            }
        }
    }

    // endregion

    // region Remote App Manager (Phone B)

    fun setRemotePackageFilter(filter: RemotePackageFilter) {
        _uiState.update {
            it.copy(remoteApps = it.remoteApps.copy(filter = filter, errorMessage = null))
        }
        if (_uiState.value.connectionState is ConnectionUiState.Connected) {
            refreshRemotePackages()
        }
    }

    fun updateRemoteAppsSearch(query: String) {
        _uiState.update { it.copy(remoteApps = it.remoteApps.copy(searchQuery = query)) }
    }

    fun refreshRemotePackages() {
        val client = activeClient ?: return
        val filter = _uiState.value.remoteApps.filter
        remoteAppsJob?.cancel()

        _uiState.update {
            it.copy(remoteApps = it.remoteApps.copy(isLoading = true, errorMessage = null))
        }

        remoteAppsJob = viewModelScope.launch {
            try {
                val list = withContext(Dispatchers.IO) {
                    RemotePackageManager.listPackages(client, filter)
                }
                appendLog(AdbLogLevel.INFO, TAG_APPS, "Loaded ${list.size} packages from Phone B ($filter)")
                _uiState.update {
                    it.copy(
                        remoteApps = it.remoteApps.copy(
                            packages = list,
                            isLoading = false,
                            errorMessage = null,
                        ),
                    )
                }
            } catch (_: CancellationException) {
                // Ignored
            } catch (e: AdbDisconnectedException) {
                handleUnexpectedDisconnect(e.message ?: "Connection lost")
            } catch (e: Exception) {
                val msg = e.message ?: "Failed to list packages"
                appendLog(AdbLogLevel.ERROR, TAG_APPS, msg)
                _uiState.update {
                    it.copy(remoteApps = it.remoteApps.copy(isLoading = false, errorMessage = msg))
                }
            }
        }
    }

    fun uninstallRemotePackage(packageName: String, forCurrentUserOnly: Boolean) {
        val client = activeClient ?: return
        runRemotePackageAction(packageName) {
            val res = RemotePackageManager.uninstallPackage(client, packageName, forCurrentUserOnly)
            if (res.succeeded) {
                _uiState.update { state ->
                    state.copy(
                        remoteApps = state.remoteApps.copy(
                            packages = state.remoteApps.packages.filterNot { it.packageName == packageName },
                        ),
                    )
                }
            }
            res
        }
    }

    fun clearRemotePackageData(packageName: String) {
        val client = activeClient ?: return
        runRemotePackageAction(packageName) {
            RemotePackageManager.clearPackageData(client, packageName)
        }
    }

    fun forceStopRemotePackage(packageName: String) {
        val client = activeClient ?: return
        runRemotePackageAction(packageName) {
            RemotePackageManager.forceStopPackage(client, packageName)
        }
    }

    fun launchRemotePackage(packageName: String) {
        val client = activeClient ?: return
        runRemotePackageAction(packageName) {
            RemotePackageManager.launchPackage(client, packageName)
        }
    }

    private fun runRemotePackageAction(
        packageName: String,
        action: suspend () -> com.example.adb.RemotePackageActionResult,
    ) {
        _uiState.update {
            it.copy(remoteApps = it.remoteApps.copy(busyPackage = packageName, errorMessage = null))
        }
        viewModelScope.launch {
            try {
                val result = withContext(Dispatchers.IO) { action() }
                appendLog(
                    if (result.succeeded) AdbLogLevel.INFO else AdbLogLevel.ERROR,
                    TAG_APPS,
                    "${result.actionLabel} $packageName -> ${result.rawOutput}",
                )
                _uiState.update {
                    it.copy(
                        remoteApps = it.remoteApps.copy(
                            busyPackage = null,
                            lastActionResult = result,
                        ),
                    )
                }
            } catch (e: AdbDisconnectedException) {
                handleUnexpectedDisconnect(e.message ?: "Connection lost")
            } catch (e: Exception) {
                val msg = e.message ?: "Action failed"
                appendLog(AdbLogLevel.ERROR, TAG_APPS, msg)
                _uiState.update {
                    it.copy(remoteApps = it.remoteApps.copy(busyPackage = null, errorMessage = msg))
                }
            }
        }
    }

    // endregion

    // region Safe Debloater & Pop-Up Ad Cleaner

    fun setDebloatFilter(filter: DebloatFilter) {
        _uiState.update {
            it.copy(
                debloater = it.debloater.copy(
                    filter = filter,
                    selectedPackages = emptySet(),
                    statusMessage = null,
                    isError = false,
                ),
            )
        }
    }

    fun updateDebloatSearch(query: String) {
        _uiState.update { it.copy(debloater = it.debloater.copy(searchQuery = query)) }
    }

    fun toggleDebloatSelection(packageName: String) {
        _uiState.update { state ->
            val current = state.debloater.selectedPackages
            val next = if (packageName in current) current - packageName else current + packageName
            state.copy(debloater = state.debloater.copy(selectedPackages = next))
        }
    }

    fun selectRecommendedBloat() {
        _uiState.update { state ->
            val recommended = state.debloater.packages
                .filter { it.status == DebloatItemStatus.ACTIVE && it.isRecommendedBloat && !it.isProtected }
                .map { it.packageName }
                .toSet()
            state.copy(debloater = state.debloater.copy(selectedPackages = recommended))
        }
    }

    fun clearDebloatSelection() {
        _uiState.update { it.copy(debloater = it.debloater.copy(selectedPackages = emptySet())) }
    }

    fun refreshDebloatPackages() {
        val client = activeClient ?: return
        debloatJob?.cancel()
        _uiState.update {
            it.copy(debloater = it.debloater.copy(isLoading = true, statusMessage = null, isError = false))
        }
        debloatJob = viewModelScope.launch {
            try {
                val entries = withContext(Dispatchers.IO) {
                    AdCleanerManager.loadDebloatPackages(client)
                }
                val bloatCount = entries.count { it.status == DebloatItemStatus.ACTIVE && it.isRecommendedBloat }
                appendLog(AdbLogLevel.INFO, TAG_DEBLOAT, "Scanned ${entries.size} system packages ($bloatCount recommended bloat/ads)")
                _uiState.update {
                    it.copy(
                        debloater = it.debloater.copy(
                            packages = entries,
                            selectedPackages = emptySet(),
                            isLoading = false,
                        ),
                    )
                }
            } catch (_: CancellationException) {
                // Ignored
            } catch (e: AdbDisconnectedException) {
                handleUnexpectedDisconnect(e.message ?: "Connection lost")
            } catch (e: Exception) {
                val msg = e.message ?: "Failed to scan system packages"
                appendLog(AdbLogLevel.ERROR, TAG_DEBLOAT, msg)
                _uiState.update {
                    it.copy(debloater = it.debloater.copy(isLoading = false, statusMessage = msg, isError = true))
                }
            }
        }
    }

    fun disableDebloatPackages(packages: List<String>) {
        runDebloatBatchAction(packages, removeForUserZero = false)
    }

    fun removeDebloatPackages(packages: List<String>) {
        runDebloatBatchAction(packages, removeForUserZero = true)
    }

    private fun runDebloatBatchAction(packages: List<String>, removeForUserZero: Boolean) {
        val client = activeClient ?: return
        if (packages.isEmpty()) return
        debloatJob?.cancel()
        _uiState.update {
            it.copy(debloater = it.debloater.copy(isRunningAction = true, statusMessage = null, isError = false))
        }
        debloatJob = viewModelScope.launch {
            try {
                var succeededCount = 0
                var failedCount = 0
                var lastFailure = ""
                withContext(Dispatchers.IO) {
                    for (pkg in packages) {
                        val res = runCatching {
                            if (removeForUserZero) {
                                AdCleanerManager.removeForUserZero(client, pkg)
                            } else {
                                AdCleanerManager.disablePackage(client, pkg)
                            }
                        }.getOrElse { err ->
                            com.example.adb.RemotePackageActionResult(
                                packageName = pkg,
                                actionLabel = if (removeForUserZero) "Remove" else "Disable",
                                succeeded = false,
                                rawOutput = err.message ?: "Failed",
                            )
                        }
                        appendLog(
                            if (res.succeeded) AdbLogLevel.INFO else AdbLogLevel.WARN,
                            TAG_DEBLOAT,
                            "${res.actionLabel} $pkg -> ${res.rawOutput}",
                        )
                        if (res.succeeded) succeededCount++ else {
                            failedCount++
                            lastFailure = "${pkg}: ${res.rawOutput}"
                        }
                    }
                }
                val updatedEntries = withContext(Dispatchers.IO) {
                    AdCleanerManager.loadDebloatPackages(client)
                }
                val verb = if (removeForUserZero) "Removed" else "Disabled"
                val summary = if (failedCount == 0) {
                    "$verb $succeededCount package(s). Restore anytime under Restore."
                } else {
                    "$verb $succeededCount, failed $failedCount ($lastFailure)"
                }
                _uiState.update {
                    it.copy(
                        debloater = it.debloater.copy(
                            packages = updatedEntries,
                            selectedPackages = emptySet(),
                            isRunningAction = false,
                            statusMessage = summary,
                            isError = failedCount > 0 && succeededCount == 0,
                        ),
                    )
                }
            } catch (_: CancellationException) {
                _uiState.update { it.copy(debloater = it.debloater.copy(isRunningAction = false)) }
            } catch (e: AdbDisconnectedException) {
                handleUnexpectedDisconnect(e.message ?: "Connection lost")
            } catch (e: Exception) {
                val msg = e.message ?: "Debloat action failed"
                appendLog(AdbLogLevel.ERROR, TAG_DEBLOAT, msg)
                _uiState.update {
                    it.copy(debloater = it.debloater.copy(isRunningAction = false, statusMessage = msg, isError = true))
                }
            }
        }
    }

    fun restoreDebloatPackage(packageName: String) {
        val client = activeClient ?: return
        debloatJob?.cancel()
        _uiState.update {
            it.copy(debloater = it.debloater.copy(isRunningAction = true, statusMessage = null, isError = false))
        }
        debloatJob = viewModelScope.launch {
            try {
                val res = withContext(Dispatchers.IO) {
                    AdCleanerManager.restorePackage(client, packageName)
                }
                appendLog(
                    if (res.succeeded) AdbLogLevel.INFO else AdbLogLevel.ERROR,
                    TAG_DEBLOAT,
                    "Restore $packageName -> ${res.rawOutput}",
                )
                val updatedEntries = withContext(Dispatchers.IO) {
                    AdCleanerManager.loadDebloatPackages(client)
                }
                _uiState.update {
                    it.copy(
                        debloater = it.debloater.copy(
                            packages = updatedEntries,
                            isRunningAction = false,
                            statusMessage = if (res.succeeded) "Restored $packageName" else res.rawOutput,
                            isError = !res.succeeded,
                        ),
                    )
                }
            } catch (_: CancellationException) {
                _uiState.update { it.copy(debloater = it.debloater.copy(isRunningAction = false)) }
            } catch (e: AdbDisconnectedException) {
                handleUnexpectedDisconnect(e.message ?: "Connection lost")
            } catch (e: Exception) {
                val msg = e.message ?: "Restore failed"
                appendLog(AdbLogLevel.ERROR, TAG_DEBLOAT, msg)
                _uiState.update {
                    it.copy(debloater = it.debloater.copy(isRunningAction = false, statusMessage = msg, isError = true))
                }
            }
        }
    }

    fun loadPrivateDnsStatus() {
        val client = activeClient ?: return
        viewModelScope.launch {
            try {
                val dns = withContext(Dispatchers.IO) {
                    AdCleanerManager.getPrivateDnsStatus(client)
                }
                appendLog(AdbLogLevel.INFO, TAG_CLEANER, "Phone B Private DNS: ${dns.summaryText}")
                _uiState.update { it.copy(adCleaner = it.adCleaner.copy(privateDnsStatus = dns)) }
            } catch (e: AdbDisconnectedException) {
                handleUnexpectedDisconnect(e.message ?: "Connection lost")
            } catch (e: Exception) {
                appendLog(AdbLogLevel.WARN, TAG_CLEANER, "Could not read Private DNS: ${e.message}")
            }
        }
    }

    fun detectForegroundPopupApp() {
        val client = activeClient ?: return
        adCleanerJob?.cancel()
        _uiState.update {
            it.copy(adCleaner = it.adCleaner.copy(isDetectingForeground = true, statusMessage = null, isError = false))
        }
        adCleanerJob = viewModelScope.launch {
            try {
                val fg = withContext(Dispatchers.IO) {
                    AdCleanerManager.detectForegroundApp(client)
                }
                if (fg != null) {
                    appendLog(AdbLogLevel.INFO, TAG_CLEANER, "Foreground app on Phone B: ${fg.packageName} (${fg.activityName ?: ""})")
                    _uiState.update {
                        it.copy(
                            adCleaner = it.adCleaner.copy(
                                detectedForeground = fg,
                                isDetectingForeground = false,
                                statusMessage = "Detected active app: ${fg.packageName}",
                                isError = false,
                            ),
                        )
                    }
                } else {
                    _uiState.update {
                        it.copy(
                            adCleaner = it.adCleaner.copy(
                                isDetectingForeground = false,
                                statusMessage = "No foreground app window detected (is Phone B screen awake?).",
                                isError = true,
                            ),
                        )
                    }
                }
            } catch (_: CancellationException) {
                _uiState.update { it.copy(adCleaner = it.adCleaner.copy(isDetectingForeground = false)) }
            } catch (e: AdbDisconnectedException) {
                handleUnexpectedDisconnect(e.message ?: "Connection lost")
            } catch (e: Exception) {
                val msg = e.message ?: "Failed to detect foreground app"
                appendLog(AdbLogLevel.ERROR, TAG_CLEANER, msg)
                _uiState.update {
                    it.copy(adCleaner = it.adCleaner.copy(isDetectingForeground = false, statusMessage = msg, isError = true))
                }
            }
        }
    }

    fun scanOverlaySuspects() {
        val client = activeClient ?: return
        adCleanerJob?.cancel()
        _uiState.update {
            it.copy(adCleaner = it.adCleaner.copy(isScanningOverlays = true, statusMessage = null, isError = false))
        }
        adCleanerJob = viewModelScope.launch {
            try {
                val suspects = withContext(Dispatchers.IO) {
                    AdCleanerManager.scanOverlaySuspects(client)
                }
                appendLog(AdbLogLevel.INFO, TAG_CLEANER, "Overlay scan found ${suspects.size} app(s) with SYSTEM_ALERT_WINDOW allow")
                _uiState.update {
                    it.copy(
                        adCleaner = it.adCleaner.copy(
                            overlaySuspects = suspects,
                            hasScannedOverlays = true,
                            isScanningOverlays = false,
                            statusMessage = "Found ${suspects.size} app(s) allowed to display over other apps.",
                            isError = false,
                        ),
                    )
                }
            } catch (_: CancellationException) {
                _uiState.update { it.copy(adCleaner = it.adCleaner.copy(isScanningOverlays = false)) }
            } catch (e: AdbDisconnectedException) {
                handleUnexpectedDisconnect(e.message ?: "Connection lost")
            } catch (e: Exception) {
                val msg = e.message ?: "Overlay permission scan failed"
                appendLog(AdbLogLevel.ERROR, TAG_CLEANER, msg)
                _uiState.update {
                    it.copy(adCleaner = it.adCleaner.copy(isScanningOverlays = false, statusMessage = msg, isError = true))
                }
            }
        }
    }

    fun revokeOverlayForPackage(packageName: String) {
        val client = activeClient ?: return
        _uiState.update {
            it.copy(adCleaner = it.adCleaner.copy(busyPackage = packageName, statusMessage = null, isError = false))
        }
        viewModelScope.launch {
            try {
                val res = withContext(Dispatchers.IO) {
                    AdCleanerManager.revokeOverlayPermission(client, packageName)
                }
                appendLog(
                    if (res.succeeded) AdbLogLevel.INFO else AdbLogLevel.ERROR,
                    TAG_CLEANER,
                    "Revoke overlay $packageName -> ${res.rawOutput}",
                )
                _uiState.update { state ->
                    state.copy(
                        adCleaner = state.adCleaner.copy(
                            busyPackage = null,
                            overlaySuspects = if (res.succeeded) {
                                state.adCleaner.overlaySuspects.filterNot { it.packageName == packageName }
                            } else {
                                state.adCleaner.overlaySuspects
                            },
                            statusMessage = if (res.succeeded) {
                                "Blocked overlay permission & stopped $packageName"
                            } else {
                                res.rawOutput
                            },
                            isError = !res.succeeded,
                        ),
                    )
                }
            } catch (e: AdbDisconnectedException) {
                handleUnexpectedDisconnect(e.message ?: "Connection lost")
            } catch (e: Exception) {
                val msg = e.message ?: "Could not revoke overlay permission"
                appendLog(AdbLogLevel.ERROR, TAG_CLEANER, msg)
                _uiState.update {
                    it.copy(adCleaner = it.adCleaner.copy(busyPackage = null, statusMessage = msg, isError = true))
                }
            }
        }
    }

    fun forceStopCleanerPackage(packageName: String) {
        val client = activeClient ?: return
        _uiState.update {
            it.copy(adCleaner = it.adCleaner.copy(busyPackage = packageName, statusMessage = null, isError = false))
        }
        viewModelScope.launch {
            try {
                val res = withContext(Dispatchers.IO) {
                    RemotePackageManager.forceStopPackage(client, packageName)
                }
                appendLog(AdbLogLevel.INFO, TAG_CLEANER, "Force stop $packageName -> ${res.rawOutput}")
                _uiState.update {
                    it.copy(
                        adCleaner = it.adCleaner.copy(
                            busyPackage = null,
                            statusMessage = res.rawOutput,
                            isError = !res.succeeded,
                        ),
                    )
                }
            } catch (e: AdbDisconnectedException) {
                handleUnexpectedDisconnect(e.message ?: "Connection lost")
            } catch (e: Exception) {
                val msg = e.message ?: "Force stop failed"
                _uiState.update {
                    it.copy(adCleaner = it.adCleaner.copy(busyPackage = null, statusMessage = msg, isError = true))
                }
            }
        }
    }

    fun uninstallAdwarePackage(packageName: String) {
        val client = activeClient ?: return
        _uiState.update {
            it.copy(adCleaner = it.adCleaner.copy(busyPackage = packageName, statusMessage = null, isError = false))
        }
        viewModelScope.launch {
            try {
                val res = withContext(Dispatchers.IO) {
                    val direct = RemotePackageManager.uninstallPackage(client, packageName, forCurrentUserOnly = false)
                    if (direct.succeeded) direct else RemotePackageManager.uninstallPackage(client, packageName, forCurrentUserOnly = true)
                }
                appendLog(
                    if (res.succeeded) AdbLogLevel.INFO else AdbLogLevel.ERROR,
                    TAG_CLEANER,
                    "Uninstall $packageName -> ${res.rawOutput}",
                )
                _uiState.update { state ->
                    state.copy(
                        adCleaner = state.adCleaner.copy(
                            busyPackage = null,
                            overlaySuspects = if (res.succeeded) {
                                state.adCleaner.overlaySuspects.filterNot { it.packageName == packageName }
                            } else {
                                state.adCleaner.overlaySuspects
                            },
                            detectedForeground = if (res.succeeded && state.adCleaner.detectedForeground?.packageName == packageName) {
                                null
                            } else {
                                state.adCleaner.detectedForeground
                            },
                            statusMessage = if (res.succeeded) "Uninstalled $packageName" else res.rawOutput,
                            isError = !res.succeeded,
                        ),
                    )
                }
            } catch (e: AdbDisconnectedException) {
                handleUnexpectedDisconnect(e.message ?: "Connection lost")
            } catch (e: Exception) {
                val msg = e.message ?: "Uninstall failed"
                _uiState.update {
                    it.copy(adCleaner = it.adCleaner.copy(busyPackage = null, statusMessage = msg, isError = true))
                }
            }
        }
    }

    fun applyPrivateDnsPreset(preset: PrivateDnsPreset) {
        val client = activeClient ?: return
        _uiState.update {
            it.copy(adCleaner = it.adCleaner.copy(isUpdatingDns = true, statusMessage = null, isError = false))
        }
        viewModelScope.launch {
            try {
                val status = withContext(Dispatchers.IO) {
                    AdCleanerManager.applyPrivateDnsPreset(client, preset)
                }
                appendLog(AdbLogLevel.INFO, TAG_CLEANER, "Updated Phone B Private DNS -> ${status.summaryText}")
                _uiState.update {
                    it.copy(
                        adCleaner = it.adCleaner.copy(
                            privateDnsStatus = status,
                            isUpdatingDns = false,
                            statusMessage = "Private DNS set to ${status.summaryText}",
                            isError = false,
                        ),
                    )
                }
            } catch (e: AdbDisconnectedException) {
                handleUnexpectedDisconnect(e.message ?: "Connection lost")
            } catch (e: Exception) {
                val msg = e.message ?: "Failed to update Private DNS"
                appendLog(AdbLogLevel.ERROR, TAG_CLEANER, msg)
                _uiState.update {
                    it.copy(adCleaner = it.adCleaner.copy(isUpdatingDns = false, statusMessage = msg, isError = true))
                }
            }
        }
    }

    // endregion

    // region Interactive ADB Shell

    fun updateShellInput(command: String) {
        _uiState.update { it.copy(shell = it.shell.copy(commandInput = command)) }
    }

    fun runShellCommand(commandOverride: String? = null) {
        val client = activeClient
        if (client == null || _uiState.value.connectionState !is ConnectionUiState.Connected) {
            appendLog(AdbLogLevel.WARN, TAG_SHELL, "Connect to Phone B before running shell commands")
            return
        }

        val cmd = (commandOverride ?: _uiState.value.shell.commandInput).trim()
        if (cmd.isEmpty() || _uiState.value.shell.isRunning) return

        _uiState.update {
            it.copy(
                shell = it.shell.copy(
                    commandInput = if (commandOverride == null) "" else it.shell.commandInput,
                    isRunning = true,
                ),
            )
        }

        shellJob = viewModelScope.launch {
            try {
                val rawOutput = withContext(Dispatchers.IO) {
                    client.executeShellCommand(cmd, timeoutMs = 30_000L)
                }.trimEnd()

                val entry = ShellEntry(
                    id = idCounter.getAndIncrement(),
                    timestamp = nowTimestamp(),
                    command = cmd,
                    output = rawOutput.ifEmpty { "(completed with no output)" },
                    isError = false,
                )
                _uiState.update { state ->
                    state.copy(
                        shell = state.shell.copy(
                            entries = (state.shell.entries + entry).takeLast(MAX_SHELL_ENTRIES),
                            isRunning = false,
                        ),
                    )
                }
            } catch (_: CancellationException) {
                _uiState.update { it.copy(shell = it.shell.copy(isRunning = false)) }
            } catch (e: AdbDisconnectedException) {
                _uiState.update { it.copy(shell = it.shell.copy(isRunning = false)) }
                handleUnexpectedDisconnect(e.message ?: "Connection lost during shell command")
            } catch (e: Exception) {
                val entry = ShellEntry(
                    id = idCounter.getAndIncrement(),
                    timestamp = nowTimestamp(),
                    command = cmd,
                    output = e.message ?: "Shell command failed",
                    isError = true,
                )
                _uiState.update { state ->
                    state.copy(
                        shell = state.shell.copy(
                            entries = (state.shell.entries + entry).takeLast(MAX_SHELL_ENTRIES),
                            isRunning = false,
                        ),
                    )
                }
            }
        }
    }

    fun clearShellHistory() {
        _uiState.update { it.copy(shell = it.shell.copy(entries = emptyList())) }
    }

    fun formatShellForClipboard(): String {
        return _uiState.value.shell.entries.joinToString("\n\n") { entry ->
            "$ ${entry.command}\n${entry.output}"
        }
    }

    // endregion

    // region Debug Log & Teardown

    fun clearLogs() {
        _uiState.update { it.copy(logs = emptyList()) }
    }

    fun formatLogsForClipboard(): String {
        return _uiState.value.logs.joinToString("\n") { entry ->
            "${entry.timestamp} [${entry.level.name}/${entry.tag}] ${entry.message}"
        }
    }

    private fun handleUnexpectedDisconnect(reason: String) {
        val current = _uiState.value.connectionState
        val label = (current as? ConnectionUiState.Connected)?.session?.banner?.displayTitle
        appendLog(AdbLogLevel.ERROR, TAG_ADB, reason)
        teardownActiveSession()
        _uiState.update {
            it.copy(
                connectionState = ConnectionUiState.Unplugged(
                    lastDeviceLabel = label,
                    duringTransfer = false,
                ),
                isBatchInstalling = false,
                remoteApps = it.remoteApps.copy(isLoading = false, busyPackage = null),
                debloater = it.debloater.copy(isLoading = false, isRunningAction = false),
                adCleaner = it.adCleaner.copy(
                    isDetectingForeground = false,
                    isScanningOverlays = false,
                    isUpdatingDns = false,
                    busyPackage = null,
                ),
                shell = it.shell.copy(isRunning = false),
            )
        }
    }

    private fun appendLog(level: AdbLogLevel, tag: String, message: String) {
        val entry = DebugLogEntry(
            id = idCounter.getAndIncrement(),
            timestamp = nowTimestamp(),
            level = level,
            tag = tag,
            message = message,
        )
        _uiState.update { state ->
            val updated = (state.logs + entry).takeLast(MAX_LOG_ENTRIES)
            state.copy(logs = updated)
        }
    }

    private fun nowTimestamp(): String = synchronized(timeFormat) { timeFormat.format(Date()) }

    private fun teardownActiveSession() {
        batchInstallJob?.cancel()
        batchInstallJob = null
        remoteAppsJob?.cancel()
        remoteAppsJob = null
        debloatJob?.cancel()
        debloatJob = null
        adCleanerJob?.cancel()
        adCleanerJob = null
        shellJob?.cancel()
        shellJob = null
        connectJob?.cancel()
        connectJob = null
        val client = activeClient
        activeClient = null
        activeUsbDevice = null
        if (client != null) {
            runCatching { client.close() }
        }
    }

    override fun onCleared() {
        super.onCleared()
        runCatching { appContext.unregisterReceiver(selfPairReplyReceiver) }
        selfPairingNotifications.cancel()
        pairingJob?.cancel()
        nsdDiscovery.stop()
        teardownActiveSession()
    }

    companion object {
        private const val MAX_LOG_ENTRIES = 300
        private const val MAX_SHELL_ENTRIES = 100
        private const val TAG_KEY = "KEY"
        private const val TAG_USB = "USB"
        private const val TAG_WIFI = "WIFI"
        private const val TAG_SELF = "SELF"
        private const val TAG_QR = "QR"
        private const val TAG_ADB = "ADB"
        private const val TAG_APK = "APK"
        private const val TAG_CLONE = "CLONE"
        private const val TAG_APPS = "APPS"
        private const val TAG_DEBLOAT = "DEBLOAT"
        private const val TAG_CLEANER = "CLEANER"
        private const val TAG_SHELL = "SHELL"
    }
}
