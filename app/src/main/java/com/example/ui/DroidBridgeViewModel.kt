package com.example.ui

import android.app.Application
import android.content.Context
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.adb.AdbClient
import com.example.adb.AdbDisconnectedException
import com.example.adb.AdbKeyManager
import com.example.adb.AdbLogLevel
import com.example.adb.AdbLogger
import com.example.adb.AdbUnauthorizedException
import com.example.adb.RemotePackageFilter
import com.example.adb.RemotePackageManager
import com.example.adb.SplitApkPart
import com.example.adb.TcpAdbTransport
import com.example.usb.ApkDocumentHelper
import com.example.usb.LocalAppExtractor
import com.example.usb.LocalInstalledApp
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
    private var batchInstallJob: Job? = null
    private var remoteAppsJob: Job? = null
    private var shellJob: Job? = null
    private var localAppsLoaded = false

    private val adbLogger = AdbLogger { level, tag, message ->
        appendLog(level, tag, message)
    }

    init {
        initializeKeyAndScan()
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
    ) {
        val host = (hostOverride ?: _uiState.value.wirelessState.hostIp).trim()
        val port = portOverride ?: _uiState.value.wirelessState.port.toIntOrNull()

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
                    label = endpoint,
                    wifiTarget = endpoint,
                ),
                wirelessState = it.wirelessState.copy(
                    hostIp = host,
                    port = port.toString(),
                    statusHint = null,
                    isErrorHint = false,
                ),
                remoteApps = it.remoteApps.copy(packages = emptyList(), errorMessage = null),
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
                                        label = endpoint,
                                        wifiTarget = endpoint,
                                        awaitingApproval = true,
                                        detailMessage = "Sent host RSA public key over Wi-Fi. Tap Allow on Phone B.",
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
                        ),
                        wirelessState = it.wirelessState.copy(
                            statusHint = "Connected over Wi-Fi ($endpoint). You can safely unplug USB.",
                            isErrorHint = false,
                        ),
                    )
                }
            } catch (_: CancellationException) {
                appendLog(AdbLogLevel.INFO, TAG_WIFI, "Wi-Fi ADB connection cancelled")
            } catch (e: AdbUnauthorizedException) {
                teardownActiveSession()
                _uiState.update {
                    it.copy(
                        connectionState = ConnectionUiState.Unauthorized(
                            label = endpoint,
                            wifiTarget = endpoint,
                            awaitingApproval = false,
                            detailMessage = e.message ?: "Phone B is unauthorized over Wi-Fi.",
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
        teardownActiveSession()
    }

    companion object {
        private const val MAX_LOG_ENTRIES = 300
        private const val MAX_SHELL_ENTRIES = 100
        private const val TAG_KEY = "KEY"
        private const val TAG_USB = "USB"
        private const val TAG_WIFI = "WIFI"
        private const val TAG_ADB = "ADB"
        private const val TAG_APK = "APK"
        private const val TAG_CLONE = "CLONE"
        private const val TAG_APPS = "APPS"
        private const val TAG_SHELL = "SHELL"
    }
}
