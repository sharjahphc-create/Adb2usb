package com.example.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.InstallMobile
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.adb.AdbLogLevel
import com.example.adb.RemotePackageFilter
import com.example.ui.theme.DroidBridgeTheme
import com.example.usb.DiscoveredWirelessService
import com.example.usb.LocalInstalledApp
import com.example.usb.UsbAdbDevice
import kotlinx.coroutines.launch

private data class NavDestination(
    val tab: DroidBridgeTab,
    val labelRes: Int,
    val icon: ImageVector,
    val testTag: String,
)

private val NAV_DESTINATIONS = listOf(
    NavDestination(DroidBridgeTab.BRIDGE, R.string.tab_bridge, Icons.Rounded.Usb, "nav_tab_bridge"),
    NavDestination(DroidBridgeTab.SIDELOAD, R.string.tab_sideload, Icons.Rounded.InstallMobile, "nav_tab_sideload"),
    NavDestination(DroidBridgeTab.APPS, R.string.tab_apps, Icons.Rounded.Apps, "nav_tab_apps"),
    NavDestination(DroidBridgeTab.SHELL, R.string.tab_shell, Icons.Rounded.Terminal, "nav_tab_shell"),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DroidBridgeScreen(
    uiState: DroidBridgeUiState,
    onSelectTab: (DroidBridgeTab) -> Unit,
    onScanUsb: () -> Unit,
    onRequestPermission: (UsbAdbDevice) -> Unit,
    onConnectUsb: (UsbAdbDevice) -> Unit,
    onCancelConnect: () -> Unit,
    onDisconnect: () -> Unit,
    onWirelessIpChange: (String) -> Unit,
    onWirelessPortChange: (String) -> Unit,
    onPairingIpChange: (String) -> Unit,
    onPairingPortChange: (String) -> Unit,
    onPairingCodeChange: (String) -> Unit,
    onQrCodeScanned: (String) -> Unit,
    onSubmitManualPairing: () -> Unit,
    onConnectDiscoveredWireless: (DiscoveredWirelessService) -> Unit,
    onRefreshWirelessDiscovery: () -> Unit,
    onSwitchUsbToWifi: () -> Unit,
    onConnectWifi: (String?) -> Unit,
    onPickApks: () -> Unit,
    onStartQueue: () -> Unit,
    onCancelQueue: () -> Unit,
    onRemoveQueueItem: (Long) -> Unit,
    onClearDoneQueue: () -> Unit,
    onRetryFailedQueue: () -> Unit,
    onLocalAppsSearchChange: (String) -> Unit,
    onToggleLocalSystemApps: (Boolean) -> Unit,
    onRefreshLocalApps: () -> Unit,
    onEnqueueLocalApp: (LocalInstalledApp, Boolean) -> Unit,
    onRemoteFilterChange: (RemotePackageFilter) -> Unit,
    onRemoteSearchChange: (String) -> Unit,
    onRefreshRemotePackages: () -> Unit,
    onLaunchRemoteApp: (String) -> Unit,
    onForceStopRemoteApp: (String) -> Unit,
    onClearRemoteAppData: (String) -> Unit,
    onUninstallRemoteApp: (String, Boolean) -> Unit,
    selfPairingActions: SelfPairingActions = SelfPairingActions(),
    debloaterActions: DebloaterActions = DebloaterActions(),
    adCleanerActions: AdCleanerActions = AdCleanerActions(),
    onShellInputChange: (String) -> Unit,
    onRunShellCommand: (String?) -> Unit,
    onClearShellHistory: () -> Unit,
    formatShellForClipboard: () -> String,
    onClearLogs: () -> Unit,
    formatLogsForClipboard: () -> String,
    modifier: Modifier = Modifier,
) {
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    var logExpanded by rememberSaveable { mutableStateOf(false) }
    var showQrScanner by rememberSaveable { mutableStateOf(false) }
    var showSelfPairGuide by rememberSaveable { mutableStateOf(false) }

    val logCopiedMsg = stringResource(R.string.log_copied_toast)
    val resultCopiedMsg = stringResource(R.string.result_copied_toast)
    val shellCopiedMsg = stringResource(R.string.shell_copied_toast)

    val copyLogsAction: () -> Unit = {
        val text = formatLogsForClipboard()
        if (text.isNotEmpty()) {
            clipboard.setText(AnnotatedString(text))
            scope.launch { snackbarHostState.showSnackbar(logCopiedMsg) }
        }
    }

    val copyResultAction: (String) -> Unit = { raw ->
        clipboard.setText(AnnotatedString(raw))
        scope.launch { snackbarHostState.showSnackbar(resultCopiedMsg) }
    }

    val copyShellAction: () -> Unit = {
        val text = formatShellForClipboard()
        if (text.isNotEmpty()) {
            clipboard.setText(AnnotatedString(text))
            scope.launch { snackbarHostState.showSnackbar(shellCopiedMsg) }
        }
    }

    val pendingQueueCount = uiState.sideloadQueue.count {
        it.status is QueueItemStatus.Pending || it.status is QueueItemStatus.Installing
    }
    val isConnected = uiState.connectionState is ConnectionUiState.Connected

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val isWideLayout = maxWidth >= 840.dp

        Scaffold(
            modifier = Modifier.fillMaxSize(),
            contentWindowInsets = WindowInsets.safeDrawing,
            containerColor = MaterialTheme.colorScheme.background,
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            topBar = {
                TopAppBar(
                    title = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.app_name),
                                style = MaterialTheme.typography.headlineSmall,
                            )
                            if (uiState.activeTab != DroidBridgeTab.BRIDGE) {
                                ConnectionStatusChip(connectionState = uiState.connectionState)
                            }
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background,
                        titleContentColor = MaterialTheme.colorScheme.onBackground,
                    ),
                    actions = {
                        IconButton(
                            onClick = onScanUsb,
                            modifier = Modifier.testTag("top_scan_usb_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = stringResource(R.string.cd_scan_usb),
                                modifier = Modifier.size(22.dp),
                            )
                        }
                    },
                )
            },
            bottomBar = {
                if (!isWideLayout) {
                    NavigationBar {
                        NAV_DESTINATIONS.forEach { dest ->
                            NavigationBarItem(
                                selected = uiState.activeTab == dest.tab,
                                onClick = { onSelectTab(dest.tab) },
                                icon = {
                                    NavTabIcon(
                                        icon = dest.icon,
                                        badgeCount = if (dest.tab == DroidBridgeTab.SIDELOAD) pendingQueueCount else 0,
                                    )
                                },
                                label = { Text(stringResource(dest.labelRes)) },
                                modifier = Modifier.testTag(dest.testTag),
                            )
                        }
                    }
                }
            },
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            ) {
                if (isWideLayout) {
                    NavigationRail {
                        NAV_DESTINATIONS.forEach { dest ->
                            NavigationRailItem(
                                selected = uiState.activeTab == dest.tab,
                                onClick = { onSelectTab(dest.tab) },
                                icon = {
                                    NavTabIcon(
                                        icon = dest.icon,
                                        badgeCount = if (dest.tab == DroidBridgeTab.SIDELOAD) pendingQueueCount else 0,
                                    )
                                },
                                label = { Text(stringResource(dest.labelRes)) },
                                modifier = Modifier.testTag(dest.testTag),
                            )
                        }
                    }
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .padding(horizontal = 16.dp),
                ) {
                    when (uiState.activeTab) {
                        DroidBridgeTab.BRIDGE -> {
                            BridgeTabContent(
                                isWideLayout = isWideLayout,
                                uiState = uiState,
                                logExpanded = logExpanded,
                                onToggleLogExpand = { logExpanded = !logExpanded },
                                onRequestPermission = onRequestPermission,
                                onConnectUsb = onConnectUsb,
                                onReconnectWifi = { target -> onConnectWifi(target) },
                                onCancelConnect = onCancelConnect,
                                onDisconnect = onDisconnect,
                                onScanUsb = onScanUsb,
                                onWirelessIpChange = onWirelessIpChange,
                                onWirelessPortChange = onWirelessPortChange,
                                onPairingIpChange = onPairingIpChange,
                                onPairingPortChange = onPairingPortChange,
                                onPairingCodeChange = onPairingCodeChange,
                                onOpenQrScanner = { showQrScanner = true },
                                onSubmitManualPairing = onSubmitManualPairing,
                                onConnectDiscoveredWireless = onConnectDiscoveredWireless,
                                onRefreshWirelessDiscovery = onRefreshWirelessDiscovery,
                                onSwitchUsbToWifi = onSwitchUsbToWifi,
                                onConnectWifi = { onConnectWifi(null) },
                                onOpenSelfPairGuide = { showSelfPairGuide = true },
                                onStartSelfConnect = selfPairingActions.onConnectThisPhone,
                                onOpenAppsTab = { onSelectTab(DroidBridgeTab.APPS) },
                                onCopyLogs = copyLogsAction,
                                onClearLogs = onClearLogs,
                            )
                        }

                        DroidBridgeTab.SIDELOAD -> {
                            SideloadTabContent(
                                isConnected = isConnected,
                                queue = uiState.sideloadQueue,
                                isBatchInstalling = uiState.isBatchInstalling,
                                apkSelectionError = uiState.apkSelectionError,
                                localApps = uiState.localApps,
                                onPickApks = onPickApks,
                                onStartQueue = onStartQueue,
                                onCancelQueue = onCancelQueue,
                                onRemoveQueueItem = onRemoveQueueItem,
                                onClearDone = onClearDoneQueue,
                                onRetryFailed = onRetryFailedQueue,
                                onCopyOutput = copyResultAction,
                                onLocalAppsSearchChange = onLocalAppsSearchChange,
                                onToggleLocalSystemApps = onToggleLocalSystemApps,
                                onRefreshLocalApps = onRefreshLocalApps,
                                onEnqueueLocalApp = onEnqueueLocalApp,
                                modifier = Modifier
                                    .widthIn(max = 720.dp)
                                    .align(Alignment.TopCenter),
                            )
                        }

                        DroidBridgeTab.APPS -> {
                            RemoteAppsTabContent(
                                isConnected = isConnected,
                                remoteApps = uiState.remoteApps,
                                debloater = uiState.debloater,
                                adCleaner = uiState.adCleaner,
                                onFilterChange = onRemoteFilterChange,
                                onSearchChange = onRemoteSearchChange,
                                onRefresh = onRefreshRemotePackages,
                                onLaunch = onLaunchRemoteApp,
                                onForceStop = onForceStopRemoteApp,
                                onClearData = onClearRemoteAppData,
                                onUninstall = onUninstallRemoteApp,
                                debloaterActions = debloaterActions,
                                adCleanerActions = adCleanerActions,
                                modifier = Modifier
                                    .widthIn(max = 720.dp)
                                    .align(Alignment.TopCenter),
                            )
                        }

                        DroidBridgeTab.SHELL -> {
                            ShellTabContent(
                                isConnected = isConnected,
                                shellState = uiState.shell,
                                onCommandInputChange = onShellInputChange,
                                onRunCommand = onRunShellCommand,
                                onCopyHistory = copyShellAction,
                                onClearHistory = onClearShellHistory,
                                modifier = Modifier
                                    .widthIn(max = 840.dp)
                                    .align(Alignment.TopCenter),
                            )
                        }
                    }
                }
            }
        }
    }

    if (showQrScanner) {
        QrScannerDialog(
            onQrScanned = { raw ->
                showQrScanner = false
                onQrCodeScanned(raw)
            },
            onDismiss = { showQrScanner = false },
        )
    }

    if (showSelfPairGuide) {
        SelfPairingGuideDialog(
            connectionState = uiState.connectionState,
            selfPairing = uiState.selfPairing,
            actions = selfPairingActions,
            onOpenAppsTab = { onSelectTab(DroidBridgeTab.APPS) },
            onDismiss = { showSelfPairGuide = false },
        )
    }
}

@Composable
private fun NavTabIcon(
    icon: ImageVector,
    badgeCount: Int,
) {
    if (badgeCount > 0) {
        BadgedBox(badge = { Badge { Text(badgeCount.toString()) } }) {
            Icon(imageVector = icon, contentDescription = null)
        }
    } else {
        Icon(imageVector = icon, contentDescription = null)
    }
}

@Composable
private fun BridgeTabContent(
    isWideLayout: Boolean,
    uiState: DroidBridgeUiState,
    logExpanded: Boolean,
    onToggleLogExpand: () -> Unit,
    onRequestPermission: (UsbAdbDevice) -> Unit,
    onConnectUsb: (UsbAdbDevice) -> Unit,
    onReconnectWifi: (String) -> Unit,
    onCancelConnect: () -> Unit,
    onDisconnect: () -> Unit,
    onScanUsb: () -> Unit,
    onWirelessIpChange: (String) -> Unit,
    onWirelessPortChange: (String) -> Unit,
    onPairingIpChange: (String) -> Unit,
    onPairingPortChange: (String) -> Unit,
    onPairingCodeChange: (String) -> Unit,
    onOpenQrScanner: () -> Unit,
    onSubmitManualPairing: () -> Unit,
    onConnectDiscoveredWireless: (DiscoveredWirelessService) -> Unit,
    onRefreshWirelessDiscovery: () -> Unit,
    onSwitchUsbToWifi: () -> Unit,
    onConnectWifi: () -> Unit,
    onOpenSelfPairGuide: () -> Unit,
    onStartSelfConnect: () -> Unit,
    onOpenAppsTab: () -> Unit,
    onCopyLogs: () -> Unit,
    onClearLogs: () -> Unit,
) {
    if (isWideLayout) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(bottom = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                ConnectionPanel(
                    connectionState = uiState.connectionState,
                    rsaKeyFingerprint = uiState.rsaKeyFingerprint,
                    onRequestPermission = onRequestPermission,
                    onConnectUsb = onConnectUsb,
                    onReconnectWifi = onReconnectWifi,
                    onCancelConnect = onCancelConnect,
                    onDisconnect = onDisconnect,
                    onScanUsb = onScanUsb,
                )
                SelfPairingPanel(
                    connectionState = uiState.connectionState,
                    selfPairing = uiState.selfPairing,
                    onOpenPairingGuide = onOpenSelfPairGuide,
                    onStartSelfConnect = onStartSelfConnect,
                    onOpenAppsTab = onOpenAppsTab,
                )
                WirelessAdbPanel(
                    connectionState = uiState.connectionState,
                    wirelessState = uiState.wirelessState,
                    onIpChange = onWirelessIpChange,
                    onPortChange = onWirelessPortChange,
                    onPairingIpChange = onPairingIpChange,
                    onPairingPortChange = onPairingPortChange,
                    onPairingCodeChange = onPairingCodeChange,
                    onOpenQrScanner = onOpenQrScanner,
                    onSubmitManualPairing = onSubmitManualPairing,
                    onSwitchUsbToWifi = onSwitchUsbToWifi,
                    onConnectWifi = onConnectWifi,
                    onConnectDiscovered = onConnectDiscoveredWireless,
                    onRefreshDiscovery = onRefreshWirelessDiscovery,
                )
            }
            DebugLogPanel(
                logs = uiState.logs,
                isExpanded = true,
                showExpandToggle = false,
                onToggleExpand = {},
                onCopyLogs = onCopyLogs,
                onClearLogs = onClearLogs,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
            )
        }
    } else {
        Box(modifier = Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 600.dp)
                    .align(Alignment.TopCenter)
                    .verticalScroll(rememberScrollState())
                    .padding(bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                ConnectionPanel(
                    connectionState = uiState.connectionState,
                    rsaKeyFingerprint = uiState.rsaKeyFingerprint,
                    onRequestPermission = onRequestPermission,
                    onConnectUsb = onConnectUsb,
                    onReconnectWifi = onReconnectWifi,
                    onCancelConnect = onCancelConnect,
                    onDisconnect = onDisconnect,
                    onScanUsb = onScanUsb,
                )
                SelfPairingPanel(
                    connectionState = uiState.connectionState,
                    selfPairing = uiState.selfPairing,
                    onOpenPairingGuide = onOpenSelfPairGuide,
                    onStartSelfConnect = onStartSelfConnect,
                    onOpenAppsTab = onOpenAppsTab,
                )
                WirelessAdbPanel(
                    connectionState = uiState.connectionState,
                    wirelessState = uiState.wirelessState,
                    onIpChange = onWirelessIpChange,
                    onPortChange = onWirelessPortChange,
                    onPairingIpChange = onPairingIpChange,
                    onPairingPortChange = onPairingPortChange,
                    onPairingCodeChange = onPairingCodeChange,
                    onOpenQrScanner = onOpenQrScanner,
                    onSubmitManualPairing = onSubmitManualPairing,
                    onSwitchUsbToWifi = onSwitchUsbToWifi,
                    onConnectWifi = onConnectWifi,
                    onConnectDiscovered = onConnectDiscoveredWireless,
                    onRefreshDiscovery = onRefreshWirelessDiscovery,
                )
                DebugLogPanel(
                    logs = uiState.logs,
                    isExpanded = logExpanded,
                    showExpandToggle = true,
                    onToggleExpand = onToggleLogExpand,
                    onCopyLogs = onCopyLogs,
                    onClearLogs = onClearLogs,
                    fixedHeight = if (logExpanded) 380.dp else 210.dp,
                )
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun DroidBridgeScreenPreview() {
    DroidBridgeTheme {
        DroidBridgeScreen(
            uiState = DroidBridgeUiState(
                connectionState = ConnectionUiState.NoDevice(),
                rsaKeyFingerprint = "A4:19:C3:8B:4F:02:91:DD:6A:5E:11:70:33:BC:20:F8",
                logs = listOf(
                    DebugLogEntry(1, "12:00:01.102", AdbLogLevel.INFO, "KEY", "Loaded persisted 2048-bit RSA key"),
                    DebugLogEntry(2, "12:00:01.145", AdbLogLevel.INFO, "USB", "USB bus scan complete: no OTG devices attached"),
                ),
            ),
            onSelectTab = {},
            onScanUsb = {},
            onRequestPermission = {},
            onConnectUsb = {},
            onCancelConnect = {},
            onDisconnect = {},
            onWirelessIpChange = {},
            onWirelessPortChange = {},
            onPairingIpChange = {},
            onPairingPortChange = {},
            onPairingCodeChange = {},
            onQrCodeScanned = {},
            onSubmitManualPairing = {},
            onConnectDiscoveredWireless = {},
            onRefreshWirelessDiscovery = {},
            onSwitchUsbToWifi = {},
            onConnectWifi = {},
            onPickApks = {},
            onStartQueue = {},
            onCancelQueue = {},
            onRemoveQueueItem = {},
            onClearDoneQueue = {},
            onRetryFailedQueue = {},
            onLocalAppsSearchChange = {},
            onToggleLocalSystemApps = {},
            onRefreshLocalApps = {},
            onEnqueueLocalApp = { _, _ -> },
            onRemoteFilterChange = {},
            onRemoteSearchChange = {},
            onRefreshRemotePackages = {},
            onLaunchRemoteApp = {},
            onForceStopRemoteApp = {},
            onClearRemoteAppData = {},
            onUninstallRemoteApp = { _, _ -> },
            onShellInputChange = {},
            onRunShellCommand = {},
            onClearShellHistory = {},
            formatShellForClipboard = { "" },
            onClearLogs = {},
            formatLogsForClipboard = { "" },
        )
    }
}
