package com.example

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.AdCleanerActions
import com.example.ui.DebloaterActions
import com.example.ui.DroidBridgeScreen
import com.example.ui.DroidBridgeViewModel
import com.example.ui.SelfPairingActions
import com.example.ui.theme.DroidBridgeTheme
import com.example.usb.UsbAdbScanner

class MainActivity : ComponentActivity() {

    private val viewModel: DroidBridgeViewModel by viewModels()

    private val openApksLauncher = registerForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        viewModel.onApksPicked(uris)
    }

    private val usbPermissionReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != UsbAdbScanner.ACTION_USB_PERMISSION) return
            val device = IntentCompat.getParcelableExtra(
                intent,
                UsbManager.EXTRA_DEVICE,
                UsbDevice::class.java,
            )
            val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
            viewModel.onUsbPermissionResult(device, granted)
        }
    }

    private val usbSystemReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val device = IntentCompat.getParcelableExtra(
                intent,
                UsbManager.EXTRA_DEVICE,
                UsbDevice::class.java,
            )
            when (intent.action) {
                UsbManager.ACTION_USB_DEVICE_ATTACHED -> viewModel.onUsbDeviceAttached(device)
                UsbManager.ACTION_USB_DEVICE_DETACHED -> viewModel.onUsbDeviceDetached(device)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        registerUsbReceivers()
        handleUsbIntent(intent)

        setContent {
            DroidBridgeTheme {
                val uiState by viewModel.uiState.collectAsStateWithLifecycle()
                DroidBridgeScreen(
                    uiState = uiState,
                    onSelectTab = { viewModel.selectTab(it) },
                    onScanUsb = { viewModel.scanUsbDevices(autoConnectIfPermitted = true) },
                    onRequestPermission = { viewModel.requestUsbPermission(it) },
                    onConnectUsb = { viewModel.connectToUsbDevice(it) },
                    onCancelConnect = { viewModel.cancelConnection() },
                    onDisconnect = { viewModel.disconnect() },
                    onWirelessIpChange = { viewModel.updateWirelessHostIp(it) },
                    onWirelessPortChange = { viewModel.updateWirelessPort(it) },
                    onPairingIpChange = { viewModel.updatePairingHostIp(it) },
                    onPairingPortChange = { viewModel.updatePairingPort(it) },
                    onPairingCodeChange = { viewModel.updatePairingCode(it) },
                    onQrCodeScanned = { viewModel.onQrCodeScanned(it) },
                    onSubmitManualPairing = { viewModel.submitManualPairing() },
                    onConnectDiscoveredWireless = { viewModel.connectToDiscoveredWireless(it) },
                    onRefreshWirelessDiscovery = { viewModel.refreshWirelessDiscovery() },
                    onSwitchUsbToWifi = { viewModel.switchUsbToWirelessAdb() },
                    onConnectWifi = { target ->
                        if (target != null && target.contains(':')) {
                            val parts = target.split(':')
                            viewModel.connectToWifiAdb(parts[0], parts.getOrNull(1)?.toIntOrNull())
                        } else {
                            viewModel.connectToWifiAdb()
                        }
                    },
                    onPickApks = {
                        openApksLauncher.launch(
                            arrayOf(
                                "application/vnd.android.package-archive",
                                "application/octet-stream",
                                "*/*",
                            ),
                        )
                    },
                    onStartQueue = { viewModel.startBatchInstall() },
                    onCancelQueue = { viewModel.cancelBatchInstall() },
                    onRemoveQueueItem = { viewModel.removeQueueItem(it) },
                    onClearDoneQueue = { viewModel.clearCompletedQueueItems() },
                    onRetryFailedQueue = { viewModel.retryFailedQueueItems() },
                    onLocalAppsSearchChange = { viewModel.updateLocalAppsSearch(it) },
                    onToggleLocalSystemApps = { viewModel.toggleLocalSystemApps(it) },
                    onRefreshLocalApps = { viewModel.loadLocalApps() },
                    onEnqueueLocalApp = { app, immediate ->
                        viewModel.enqueueLocalApp(app, immediate)
                    },
                    onRemoteFilterChange = { viewModel.setRemotePackageFilter(it) },
                    onRemoteSearchChange = { viewModel.updateRemoteAppsSearch(it) },
                    onRefreshRemotePackages = { viewModel.refreshRemotePackages() },
                    onLaunchRemoteApp = { viewModel.launchRemotePackage(it) },
                    onForceStopRemoteApp = { viewModel.forceStopRemotePackage(it) },
                    onClearRemoteAppData = { viewModel.clearRemotePackageData(it) },
                    onUninstallRemoteApp = { pkg, userZero ->
                        viewModel.uninstallRemotePackage(pkg, userZero)
                    },
                    selfPairingActions = SelfPairingActions(
                        onStartListeningOnly = {
                            viewModel.startSelfPairingListening(openSettings = false)
                        },
                        onStartListeningAndOpenSettings = {
                            viewModel.startSelfPairingListening(openSettings = true)
                        },
                        onStopListening = { viewModel.stopSelfPairingListening() },
                        onOpenAboutPhone = { viewModel.openAboutPhoneSettings() },
                        onOpenDevOptions = { viewModel.openDeveloperOptions() },
                        onConnectThisPhone = { viewModel.connectToThisDevice() },
                        onPortChange = { viewModel.updateSelfPairingPort(it) },
                        onCodeChange = { viewModel.updateSelfPairingCode(it) },
                        onSubmitManualSelfPair = { viewModel.submitSelfPairing() },
                    ),
                    debloaterActions = DebloaterActions(
                        onFilterChange = { viewModel.setDebloatFilter(it) },
                        onSearchChange = { viewModel.updateDebloatSearch(it) },
                        onRefresh = { viewModel.refreshDebloatPackages() },
                        onToggleSelect = { viewModel.toggleDebloatSelection(it) },
                        onSelectRecommended = { viewModel.selectRecommendedBloat() },
                        onClearSelection = { viewModel.clearDebloatSelection() },
                        onDisableSelected = { viewModel.disableDebloatPackages(it) },
                        onRemoveSelected = { viewModel.removeDebloatPackages(it) },
                        onRestorePackage = { viewModel.restoreDebloatPackage(it) },
                    ),
                    adCleanerActions = AdCleanerActions(
                        onLoadDnsStatus = { viewModel.loadPrivateDnsStatus() },
                        onDetectForeground = { viewModel.detectForegroundPopupApp() },
                        onScanOverlays = { viewModel.scanOverlaySuspects() },
                        onRevokeOverlay = { viewModel.revokeOverlayForPackage(it) },
                        onForceStop = { viewModel.forceStopCleanerPackage(it) },
                        onUninstallApp = { viewModel.uninstallAdwarePackage(it) },
                        onApplyDnsPreset = { viewModel.applyPrivateDnsPreset(it) },
                    ),
                    onShellInputChange = { viewModel.updateShellInput(it) },
                    onRunShellCommand = { viewModel.runShellCommand(it) },
                    onClearShellHistory = { viewModel.clearShellHistory() },
                    formatShellForClipboard = { viewModel.formatShellForClipboard() },
                    onClearLogs = { viewModel.clearLogs() },
                    formatLogsForClipboard = { viewModel.formatLogsForClipboard() },
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshSelfPairingEnvironment()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleUsbIntent(intent)
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(usbPermissionReceiver) }
        runCatching { unregisterReceiver(usbSystemReceiver) }
        super.onDestroy()
    }

    private fun registerUsbReceivers() {
        ContextCompat.registerReceiver(
            this,
            usbPermissionReceiver,
            IntentFilter(UsbAdbScanner.ACTION_USB_PERMISSION),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        val systemFilter = IntentFilter().apply {
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        }
        ContextCompat.registerReceiver(
            this,
            usbSystemReceiver,
            systemFilter,
            ContextCompat.RECEIVER_EXPORTED,
        )
    }

    private fun handleUsbIntent(intent: Intent?) {
        if (intent?.action == UsbManager.ACTION_USB_DEVICE_ATTACHED) {
            val device = IntentCompat.getParcelableExtra(
                intent,
                UsbManager.EXTRA_DEVICE,
                UsbDevice::class.java,
            )
            viewModel.onUsbDeviceAttached(device)
        }
    }
}
