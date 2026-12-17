package com.example.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Article
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.InstallMobile
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.text.style.TextOverflow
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

private const val BRIDGE_MODE_THIS_PHONE = 0
private const val BRIDGE_MODE_OTHER_PHONE = 1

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
    var showDebugLogSheet by rememberSaveable { mutableStateOf(false) }
    var showQrScanner by rememberSaveable { mutableStateOf(false) }
    var showSelfPairGuide by rememberSaveable { mutableStateOf(false) }
    var bridgeMode by rememberSaveable { mutableIntStateOf(BRIDGE_MODE_THIS_PHONE) }

    // Gently focus "Another Phone" when an OTG USB device is plugged in or connected.
    LaunchedEffect(uiState.connectionState) {
        when (val state = uiState.connectionState) {
            is ConnectionUiState.PermissionRequired,
            is ConnectionUiState.ReadyToConnect,
            -> bridgeMode = BRIDGE_MODE_OTHER_PHONE
            is ConnectionUiState.Connected -> {
                bridgeMode = if (state.isSelfDevice) {
                    BRIDGE_MODE_THIS_PHONE
                } else {
                    BRIDGE_MODE_OTHER_PHONE
                }
            }
            else -> Unit
        }
    }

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

    val openOtherPhoneSetupAction: () -> Unit = {
        bridgeMode = BRIDGE_MODE_OTHER_PHONE
        onSelectTab(DroidBridgeTab.BRIDGE)
    }

    val pendingQueueCount = uiState.sideloadQueue.count {
        it.status is QueueItemStatus.Pending || it.status is QueueItemStatus.Installing
    }
    val hasLogIssues = remember(uiState.logs) {
        uiState.logs.any { it.level == AdbLogLevel.ERROR || it.level == AdbLogLevel.WARN }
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
                        if (!isWideLayout) {
                            IconButton(
                                onClick = { showDebugLogSheet = true },
                                modifier = Modifier.testTag("top_debug_log_button"),
                            ) {
                                if (hasLogIssues) {
                                    BadgedBox(badge = { Badge() }) {
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Rounded.Article,
                                            contentDescription = stringResource(R.string.cd_open_debug_log),
                                            modifier = Modifier.size(22.dp),
                                        )
                                    }
                                } else {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Rounded.Article,
                                        contentDescription = stringResource(R.string.cd_open_debug_log),
                                        modifier = Modifier.size(22.dp),
                                    )
                                }
                            }
                        }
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
                    NavigationBar(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    ) {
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
                    NavigationRail(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    ) {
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
                                bridgeMode = bridgeMode,
                                onBridgeModeChange = { bridgeMode = it },
                                uiState = uiState,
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
                                onOpenShellTab = { onSelectTab(DroidBridgeTab.SHELL) },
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
                                onConnectClick = openOtherPhoneSetupAction,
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
                                onSetupThisPhone = { showSelfPairGuide = true },
                                onConnectOtherPhone = openOtherPhoneSetupAction,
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
                                onSetupThisPhone = { showSelfPairGuide = true },
                                onConnectOtherPhone = openOtherPhoneSetupAction,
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

    if (showDebugLogSheet) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showDebugLogSheet = false },
            sheetState = sheetState,
            containerColor = MaterialTheme.colorScheme.surface,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
            ) {
                DebugLogPanel(
                    logs = uiState.logs,
                    isExpanded = true,
                    showExpandToggle = false,
                    onToggleExpand = {},
                    onCopyLogs = copyLogsAction,
                    onClearLogs = onClearLogs,
                    fixedHeight = 420.dp,
                )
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BridgeTabContent(
    isWideLayout: Boolean,
    bridgeMode: Int,
    onBridgeModeChange: (Int) -> Unit,
    uiState: DroidBridgeUiState,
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
    onOpenShellTab: () -> Unit,
    onCopyLogs: () -> Unit,
    onClearLogs: () -> Unit,
) {
    val bridgeBody: @Composable (Modifier) -> Unit = { columnModifier ->
        Column(
            modifier = columnModifier
                .verticalScroll(rememberScrollState())
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            BridgeHeroHeader(
                connectionState = uiState.connectionState,
                rsaKeyFingerprint = uiState.rsaKeyFingerprint,
                onRequestPermission = onRequestPermission,
                onConnectUsb = onConnectUsb,
                onReconnectWifi = onReconnectWifi,
                onCancelConnect = onCancelConnect,
                onDisconnect = onDisconnect,
                onScanUsb = onScanUsb,
                onOpenAppsTab = onOpenAppsTab,
            )

            SingleChoiceSegmentedButtonRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("bridge_mode_switcher"),
            ) {
                SegmentedButton(
                    selected = bridgeMode == BRIDGE_MODE_THIS_PHONE,
                    onClick = { onBridgeModeChange(BRIDGE_MODE_THIS_PHONE) },
                    shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                    icon = {},
                    modifier = Modifier.testTag("bridge_mode_this_phone_button"),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Smartphone,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.bridge_mode_this_phone),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                SegmentedButton(
                    selected = bridgeMode == BRIDGE_MODE_OTHER_PHONE,
                    onClick = { onBridgeModeChange(BRIDGE_MODE_OTHER_PHONE) },
                    shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                    icon = {},
                    modifier = Modifier.testTag("bridge_mode_other_phone_button"),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Usb,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.bridge_mode_other_phone),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            if (bridgeMode == BRIDGE_MODE_THIS_PHONE) {
                SelfPairingPanel(
                    connectionState = uiState.connectionState,
                    selfPairing = uiState.selfPairing,
                    onOpenPairingGuide = onOpenSelfPairGuide,
                    onStartSelfConnect = onStartSelfConnect,
                    onOpenAppsTab = onOpenAppsTab,
                    onOpenShellTab = onOpenShellTab,
                )
            } else {
                UsbOtgPanel(
                    connectionState = uiState.connectionState,
                    onRequestPermission = onRequestPermission,
                    onConnectUsb = onConnectUsb,
                    onScanUsb = onScanUsb,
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
        }
    }

    if (isWideLayout) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(bottom = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            bridgeBody(Modifier.weight(1f))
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
            bridgeBody(
                Modifier
                    .fillMaxWidth()
                    .widthIn(max = 600.dp)
                    .align(Alignment.TopCenter),
            )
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
