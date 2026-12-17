package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.StopCircle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.adb.PrivateDnsPreset
import com.example.adb.RemotePackageEntry
import com.example.adb.RemotePackageFilter
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LocalStatusColors

data class DebloaterActions(
    val onFilterChange: (DebloatFilter) -> Unit = {},
    val onSearchChange: (String) -> Unit = {},
    val onRefresh: () -> Unit = {},
    val onToggleSelect: (String) -> Unit = {},
    val onSelectRecommended: () -> Unit = {},
    val onClearSelection: () -> Unit = {},
    val onDisableSelected: (List<String>) -> Unit = {},
    val onRemoveSelected: (List<String>) -> Unit = {},
    val onRestorePackage: (String) -> Unit = {},
)

data class AdCleanerActions(
    val onLoadDnsStatus: () -> Unit = {},
    val onDetectForeground: () -> Unit = {},
    val onScanOverlays: () -> Unit = {},
    val onRevokeOverlay: (String) -> Unit = {},
    val onForceStop: (String) -> Unit = {},
    val onUninstallApp: (String) -> Unit = {},
    val onApplyDnsPreset: (PrivateDnsPreset) -> Unit = {},
)

@Composable
fun RemoteAppsTabContent(
    isConnected: Boolean,
    remoteApps: RemoteAppsUiState,
    debloater: DebloaterUiState,
    adCleaner: AdCleanerUiState,
    onFilterChange: (RemotePackageFilter) -> Unit,
    onSearchChange: (String) -> Unit,
    onRefresh: () -> Unit,
    onLaunch: (String) -> Unit,
    onForceStop: (String) -> Unit,
    onClearData: (String) -> Unit,
    onUninstall: (String, Boolean) -> Unit,
    debloaterActions: DebloaterActions,
    adCleanerActions: AdCleanerActions,
    modifier: Modifier = Modifier,
) {
    val statusColors = LocalStatusColors.current
    var pendingUninstall by remember { mutableStateOf<RemotePackageEntry?>(null) }
    var pendingClearData by remember { mutableStateOf<RemotePackageEntry?>(null) }
    var activeSubTab by rememberSaveable { mutableIntStateOf(0) }

    if (!isConnected) {
        Box(
            modifier = modifier.fillMaxSize(),
            contentAlignment = Alignment.TopCenter,
        ) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLowest,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Apps,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(28.dp),
                    )
                    Text(
                        text = stringResource(R.string.remote_apps_disconnected_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = stringResource(R.string.remote_apps_disconnected_body),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        return
    }

    LaunchedEffect(activeSubTab, isConnected) {
        if (!isConnected) return@LaunchedEffect
        if (activeSubTab == 1 && debloater.packages.isEmpty() && !debloater.isLoading) {
            debloaterActions.onRefresh()
        } else if (activeSubTab == 2 && adCleaner.privateDnsStatus == null && !adCleaner.isUpdatingDns) {
            adCleanerActions.onLoadDnsStatus()
        }
    }

    val filtered = remember(remoteApps.packages, remoteApps.searchQuery) {
        val q = remoteApps.searchQuery.trim()
        if (q.isEmpty()) {
            remoteApps.packages
        } else {
            remoteApps.packages.filter { it.packageName.contains(q, ignoreCase = true) }
        }
    }

    Column(
        modifier = modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        val subTabLabels = listOf(
            stringResource(R.string.subtab_packages),
            stringResource(R.string.subtab_debloater),
            stringResource(R.string.subtab_ad_cleaner),
        )
        SingleChoiceSegmentedButtonRow(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("apps_subtab_switcher"),
        ) {
            subTabLabels.forEachIndexed { index, label ->
                SegmentedButton(
                    selected = activeSubTab == index,
                    onClick = { activeSubTab = index },
                    shape = SegmentedButtonDefaults.itemShape(index = index, count = subTabLabels.size),
                    modifier = Modifier.testTag("apps_subtab_$index"),
                ) {
                    Text(text = label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }

        when (activeSubTab) {
            1 -> {
                DebloaterPanel(
                    debloater = debloater,
                    onFilterChange = debloaterActions.onFilterChange,
                    onSearchChange = debloaterActions.onSearchChange,
                    onRefresh = debloaterActions.onRefresh,
                    onToggleSelect = debloaterActions.onToggleSelect,
                    onSelectRecommended = debloaterActions.onSelectRecommended,
                    onClearSelection = debloaterActions.onClearSelection,
                    onDisableSelected = debloaterActions.onDisableSelected,
                    onRemoveSelected = debloaterActions.onRemoveSelected,
                    onRestorePackage = debloaterActions.onRestorePackage,
                    modifier = Modifier.weight(1f),
                )
            }

            2 -> {
                AdCleanerPanel(
                    adCleaner = adCleaner,
                    onDetectForeground = adCleanerActions.onDetectForeground,
                    onScanOverlays = adCleanerActions.onScanOverlays,
                    onRevokeOverlay = adCleanerActions.onRevokeOverlay,
                    onForceStop = adCleanerActions.onForceStop,
                    onUninstallApp = adCleanerActions.onUninstallApp,
                    onApplyDnsPreset = adCleanerActions.onApplyDnsPreset,
                    modifier = Modifier.weight(1f),
                )
            }

            else -> {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = remoteApps.searchQuery,
                onValueChange = onSearchChange,
                placeholder = { Text(stringResource(R.string.search_remote_apps_placeholder)) },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.Search,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                },
                trailingIcon = {
                    if (remoteApps.searchQuery.isNotEmpty()) {
                        IconButton(onClick = { onSearchChange("") }) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = stringResource(R.string.cd_clear_search),
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                },
                singleLine = true,
                modifier = Modifier
                    .weight(1f)
                    .testTag("remote_apps_search_input"),
            )
            IconButton(
                onClick = onRefresh,
                enabled = !remoteApps.isLoading,
                modifier = Modifier.testTag("refresh_remote_apps_button"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Refresh,
                    contentDescription = stringResource(R.string.cd_refresh_list),
                    modifier = Modifier.size(22.dp),
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FilterChip(
                selected = remoteApps.filter == RemotePackageFilter.USER_APPS,
                onClick = { onFilterChange(RemotePackageFilter.USER_APPS) },
                label = { Text(stringResource(R.string.filter_user_apps)) },
                modifier = Modifier.testTag("filter_remote_user"),
            )
            FilterChip(
                selected = remoteApps.filter == RemotePackageFilter.SYSTEM_APPS,
                onClick = { onFilterChange(RemotePackageFilter.SYSTEM_APPS) },
                label = { Text(stringResource(R.string.filter_system_apps)) },
                modifier = Modifier.testTag("filter_remote_system"),
            )
            FilterChip(
                selected = remoteApps.filter == RemotePackageFilter.ALL_APPS,
                onClick = { onFilterChange(RemotePackageFilter.ALL_APPS) },
                label = { Text(stringResource(R.string.filter_all_apps)) },
                modifier = Modifier.testTag("filter_remote_all"),
            )
            Spacer(modifier = Modifier.weight(1f))
            Text(
                text = "${filtered.size}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        remoteApps.lastActionResult?.let { result ->
            val accent = if (result.succeeded) statusColors.success else statusColors.error
            val bg = if (result.succeeded) statusColors.successContainer else statusColors.errorContainer
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = bg,
                border = BorderStroke(1.dp, accent.copy(alpha = 0.35f)),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = if (result.succeeded) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(18.dp),
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "${result.actionLabel}: ${result.packageName}",
                            style = MaterialTheme.typography.labelMedium,
                            color = accent,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = result.rawOutput,
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = JetBrainsMonoFontFamily,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }

        if (remoteApps.errorMessage != null) {
            Text(
                text = remoteApps.errorMessage,
                style = MaterialTheme.typography.bodySmall,
                color = statusColors.error,
            )
        }

        when {
            remoteApps.isLoading -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator()
                }
            }

            filtered.isEmpty() -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(R.string.remote_apps_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            else -> {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(bottom = 16.dp),
                ) {
                    items(filtered, key = { it.packageName }) { pkg ->
                        RemotePackageCard(
                            entry = pkg,
                            isBusy = remoteApps.busyPackage == pkg.packageName,
                            anyBusy = remoteApps.busyPackage != null,
                            onLaunch = { onLaunch(pkg.packageName) },
                            onForceStop = { onForceStop(pkg.packageName) },
                            onClearData = { pendingClearData = pkg },
                            onUninstall = { pendingUninstall = pkg },
                        )
                    }
                }
            }
        }
            }
        }
    }

    pendingUninstall?.let { pkg ->
        val isSystem = !pkg.isUserApp
        AlertDialog(
            onDismissRequest = { pendingUninstall = null },
            title = { Text(stringResource(R.string.dialog_uninstall_title)) },
            text = {
                Text(
                    text = stringResource(
                        if (isSystem) R.string.dialog_uninstall_system_body else R.string.dialog_uninstall_user_body,
                        pkg.packageName,
                    ),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingUninstall = null
                        onUninstall(pkg.packageName, isSystem)
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = statusColors.error),
                ) {
                    Text(stringResource(R.string.action_uninstall))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingUninstall = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }

    pendingClearData?.let { pkg ->
        AlertDialog(
            onDismissRequest = { pendingClearData = null },
            title = { Text(stringResource(R.string.dialog_clear_data_title)) },
            text = {
                Text(text = stringResource(R.string.dialog_clear_data_body, pkg.packageName))
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingClearData = null
                        onClearData(pkg.packageName)
                    },
                ) {
                    Text(stringResource(R.string.action_clear_data))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingClearData = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }
}

@Composable
private fun RemotePackageCard(
    entry: RemotePackageEntry,
    isBusy: Boolean,
    anyBusy: Boolean,
    onLaunch: () -> Unit,
    onForceStop: () -> Unit,
    onClearData: () -> Unit,
    onUninstall: () -> Unit,
) {
    val statusColors = LocalStatusColors.current

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = entry.packageName,
                        style = MaterialTheme.typography.titleSmall,
                        fontFamily = JetBrainsMonoFontFamily,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (entry.apkPath.isNotEmpty()) {
                        Text(
                            text = entry.apkPath,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (isBusy) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                IconButton(
                    onClick = onLaunch,
                    enabled = !anyBusy,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = stringResource(R.string.action_launch_app),
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                }
                IconButton(
                    onClick = onForceStop,
                    enabled = !anyBusy,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.StopCircle,
                        contentDescription = stringResource(R.string.action_force_stop),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                }
                IconButton(
                    onClick = onClearData,
                    enabled = !anyBusy,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.CleaningServices,
                        contentDescription = stringResource(R.string.action_clear_data),
                        tint = statusColors.warning,
                        modifier = Modifier.size(19.dp),
                    )
                }
                Spacer(modifier = Modifier.weight(1f))
                OutlinedButton(
                    onClick = onUninstall,
                    enabled = !anyBusy,
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = statusColors.error),
                    modifier = Modifier.height(48.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(text = stringResource(R.string.action_uninstall))
                }
            }
        }
    }
}
