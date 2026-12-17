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
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.InstallMobile
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import com.example.adb.InstallPhase
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LocalStatusColors
import com.example.usb.ApkDocumentHelper
import com.example.usb.LocalInstalledApp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SideloadTabContent(
    isConnected: Boolean,
    queue: List<SideloadQueueItem>,
    isBatchInstalling: Boolean,
    apkSelectionError: String?,
    localApps: LocalAppsUiState,
    onPickApks: () -> Unit,
    onStartQueue: () -> Unit,
    onCancelQueue: () -> Unit,
    onRemoveQueueItem: (Long) -> Unit,
    onClearDone: () -> Unit,
    onRetryFailed: () -> Unit,
    onCopyOutput: (String) -> Unit,
    onLocalAppsSearchChange: (String) -> Unit,
    onToggleLocalSystemApps: (Boolean) -> Unit,
    onRefreshLocalApps: () -> Unit,
    onEnqueueLocalApp: (LocalInstalledApp, Boolean) -> Unit,
    onConnectClick: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    var subTab by rememberSaveable { mutableIntStateOf(0) } // 0 = APK Queue, 1 = Clone Phone A Apps

    Column(
        modifier = modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (!isConnected) {
            DisconnectedActionBanner(
                title = stringResource(R.string.sideload_disconnected_banner_title),
                subtitle = stringResource(R.string.sideload_disconnected_banner_body),
                onConnectClick = onConnectClick,
            )
        }

        SingleChoiceSegmentedButtonRow(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("sideload_subtab_switcher"),
        ) {
            SegmentedButton(
                selected = subTab == 0,
                onClick = { subTab = 0 },
                shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                modifier = Modifier.testTag("subtab_apk_queue"),
            ) {
                val label = if (queue.isEmpty()) {
                    stringResource(R.string.subtab_apk_queue)
                } else {
                    "${stringResource(R.string.subtab_apk_queue)} (${queue.size})"
                }
                Text(text = label, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            SegmentedButton(
                selected = subTab == 1,
                onClick = { subTab = 1 },
                shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                modifier = Modifier.testTag("subtab_clone_apps"),
            ) {
                Text(
                    text = stringResource(R.string.subtab_clone_apps),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        if (subTab == 0) {
            BatchQueueSection(
                isConnected = isConnected,
                queue = queue,
                isBatchInstalling = isBatchInstalling,
                apkSelectionError = apkSelectionError,
                onPickApks = onPickApks,
                onStartQueue = onStartQueue,
                onCancelQueue = onCancelQueue,
                onRemoveQueueItem = onRemoveQueueItem,
                onClearDone = onClearDone,
                onRetryFailed = onRetryFailed,
                onCopyOutput = onCopyOutput,
                modifier = Modifier.weight(1f),
            )
        } else {
            CloneLocalAppsSection(
                isConnected = isConnected,
                localApps = localApps,
                onSearchChange = onLocalAppsSearchChange,
                onToggleSystemApps = onToggleLocalSystemApps,
                onRefresh = onRefreshLocalApps,
                onQueueApp = { app -> onEnqueueLocalApp(app, false) },
                onSendAppNow = { app ->
                    onEnqueueLocalApp(app, true)
                    subTab = 0
                },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun BatchQueueSection(
    isConnected: Boolean,
    queue: List<SideloadQueueItem>,
    isBatchInstalling: Boolean,
    apkSelectionError: String?,
    onPickApks: () -> Unit,
    onStartQueue: () -> Unit,
    onCancelQueue: () -> Unit,
    onRemoveQueueItem: (Long) -> Unit,
    onClearDone: () -> Unit,
    onRetryFailed: () -> Unit,
    onCopyOutput: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val statusColors = LocalStatusColors.current
    val pendingCount = queue.count { it.status is QueueItemStatus.Pending }
    val hasFailed = queue.any { it.status is QueueItemStatus.Failed }
    val hasFinished = queue.any {
        it.status is QueueItemStatus.Succeeded || it.status is QueueItemStatus.Failed
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            OutlinedButton(
                onClick = onPickApks,
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .testTag("pick_apk_button"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.FolderOpen,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = stringResource(R.string.action_pick_apks),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            if (isBatchInstalling) {
                OutlinedButton(
                    onClick = onCancelQueue,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("cancel_install_button"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Stop,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(text = stringResource(R.string.action_stop_queue))
                }
            } else {
                Button(
                    onClick = onStartQueue,
                    enabled = isConnected && pendingCount > 0,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("install_apk_button"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.InstallMobile,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.action_install_queue, pendingCount),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        if (!isConnected && queue.isNotEmpty()) {
            Text(
                text = stringResource(R.string.apk_connect_first_hint),
                style = MaterialTheme.typography.bodySmall,
                color = statusColors.warning,
            )
        }

        if (apkSelectionError != null) {
            Text(
                text = apkSelectionError,
                style = MaterialTheme.typography.bodySmall,
                color = statusColors.error,
            )
        }

        if (hasFailed || hasFinished) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (hasFailed && !isBatchInstalling) {
                    TextButton(
                        onClick = onRetryFailed,
                        modifier = Modifier.testTag("retry_failed_queue_button"),
                    ) {
                        Text(text = stringResource(R.string.action_retry_failed))
                    }
                }
                if (hasFinished && !isBatchInstalling) {
                    TextButton(
                        onClick = onClearDone,
                        modifier = Modifier.testTag("clear_done_queue_button"),
                    ) {
                        Text(text = stringResource(R.string.action_clear_done))
                    }
                }
            }
        }

        if (queue.isEmpty()) {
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
                        imageVector = Icons.Rounded.InstallMobile,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(28.dp),
                    )
                    Text(
                        text = stringResource(R.string.queue_empty_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = stringResource(R.string.queue_empty_body),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(bottom = 16.dp),
            ) {
                items(queue, key = { it.id }) { item ->
                    QueueItemCard(
                        item = item,
                        onRemove = { onRemoveQueueItem(item.id) },
                        onCopyOutput = onCopyOutput,
                    )
                }
            }
        }
    }
}

@Composable
private fun QueueItemCard(
    item: SideloadQueueItem,
    onRemove: () -> Unit,
    onCopyOutput: (String) -> Unit,
) {
    val statusColors = LocalStatusColors.current

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = when (item.status) {
                        is QueueItemStatus.Succeeded -> Icons.Rounded.CheckCircle
                        is QueueItemStatus.Failed -> Icons.Rounded.ErrorOutline
                        else -> Icons.Rounded.Android
                    },
                    contentDescription = null,
                    tint = when (item.status) {
                        is QueueItemStatus.Succeeded -> statusColors.success
                        is QueueItemStatus.Failed -> statusColors.error
                        else -> MaterialTheme.colorScheme.primary
                    },
                    modifier = Modifier.size(24.dp),
                )
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.displayName,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "${item.subtitle}  •  ${
                            stringResource(
                                R.string.apk_exact_size_format,
                                ApkDocumentHelper.formatBytes(item.sizeBytes),
                                item.sizeBytes,
                            )
                        }",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = JetBrainsMonoFontFamily,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                if (item.status !is QueueItemStatus.Installing) {
                    IconButton(onClick = onRemove) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = stringResource(R.string.cd_remove_queue_item),
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }

            when (val status = item.status) {
                QueueItemStatus.Pending -> {
                    Text(
                        text = stringResource(R.string.queue_status_pending),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                is QueueItemStatus.Installing -> {
                    val p = status.progress
                    val fraction = if (p.totalBytes > 0L) {
                        (p.bytesSent.toFloat() / p.totalBytes.toFloat()).coerceIn(0f, 1f)
                    } else {
                        0f
                    }
                    val phaseLabel = when (p.phase) {
                        InstallPhase.OPENING_STREAM -> stringResource(R.string.install_phase_opening)
                        InstallPhase.STREAMING_APK -> stringResource(R.string.install_phase_streaming)
                        InstallPhase.VERIFYING_ON_DEVICE -> stringResource(R.string.install_phase_verifying)
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = phaseLabel,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        if (p.phase == InstallPhase.STREAMING_APK) {
                            LinearProgressIndicator(
                                progress = { fraction },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp)
                                    .testTag("install_progress_bar"),
                            )
                        } else {
                            LinearProgressIndicator(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp)
                                    .testTag("install_progress_bar"),
                            )
                        }
                        val pct = (fraction * 100f).toInt()
                        val speed = if (p.bytesPerSecond > 0L) {
                            "  •  ${ApkDocumentHelper.formatBytes(p.bytesPerSecond)}/s"
                        } else {
                            ""
                        }
                        Text(
                            text = "${ApkDocumentHelper.formatBytes(p.bytesSent)} / ${
                                ApkDocumentHelper.formatBytes(p.totalBytes)
                            }  •  $pct%$speed",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = JetBrainsMonoFontFamily,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                is QueueItemStatus.Succeeded -> {
                    OutputConsoleSnippet(
                        output = status.outcome.rawOutput,
                        accentColor = statusColors.success,
                        subtitle = "${stringResource(R.string.install_result_success)} • ${
                            String.format(java.util.Locale.US, "%.1fs", status.outcome.durationMs / 1000.0)
                        }",
                        onCopy = { onCopyOutput(status.outcome.rawOutput) },
                    )
                }

                is QueueItemStatus.Failed -> {
                    OutputConsoleSnippet(
                        output = status.rawOutput,
                        accentColor = statusColors.error,
                        subtitle = stringResource(R.string.install_result_failed),
                        onCopy = { onCopyOutput(status.rawOutput) },
                    )
                }
            }
        }
    }
}

@Composable
private fun OutputConsoleSnippet(
    output: String,
    accentColor: androidx.compose.ui.graphics.Color,
    subtitle: String,
    onCopy: () -> Unit,
) {
    val statusColors = LocalStatusColors.current
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = statusColors.consoleBackground,
        border = BorderStroke(1.dp, accentColor.copy(alpha = 0.4f)),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 10.dp, top = 4.dp, bottom = 4.dp, end = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = accentColor,
                )
                Text(
                    text = output,
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = JetBrainsMonoFontFamily,
                    color = statusColors.consoleText,
                )
            }
            IconButton(onClick = onCopy) {
                Icon(
                    imageVector = Icons.Rounded.ContentCopy,
                    contentDescription = stringResource(R.string.cd_copy_result),
                    tint = statusColors.consoleText,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

@Composable
private fun CloneLocalAppsSection(
    isConnected: Boolean,
    localApps: LocalAppsUiState,
    onSearchChange: (String) -> Unit,
    onToggleSystemApps: (Boolean) -> Unit,
    onRefresh: () -> Unit,
    onQueueApp: (LocalInstalledApp) -> Unit,
    onSendAppNow: (LocalInstalledApp) -> Unit,
    modifier: Modifier = Modifier,
) {
    val filteredApps = remember(localApps.apps, localApps.searchQuery, localApps.showSystemApps) {
        val q = localApps.searchQuery.trim()
        localApps.apps.filter { app ->
            (localApps.showSystemApps || !app.isSystemApp) &&
                (q.isEmpty() || app.appName.contains(q, ignoreCase = true) ||
                    app.packageName.contains(q, ignoreCase = true))
        }
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = localApps.searchQuery,
                onValueChange = onSearchChange,
                placeholder = { Text(stringResource(R.string.search_local_apps_placeholder)) },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.Search,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                },
                trailingIcon = {
                    if (localApps.searchQuery.isNotEmpty()) {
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
                    .testTag("local_apps_search_input"),
            )
            IconButton(
                onClick = onRefresh,
                modifier = Modifier.testTag("refresh_local_apps_button"),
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
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FilterChip(
                selected = localApps.showSystemApps,
                onClick = { onToggleSystemApps(!localApps.showSystemApps) },
                label = { Text(stringResource(R.string.filter_include_system)) },
                modifier = Modifier.testTag("local_system_apps_chip"),
            )
            Text(
                text = "${filteredApps.size} apps",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        when {
            localApps.isLoading -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator()
                }
            }

            filteredApps.isEmpty() -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(R.string.local_apps_empty),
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
                    items(filteredApps, key = { it.packageName }) { app ->
                        LocalAppRow(
                            app = app,
                            isConnected = isConnected,
                            onQueue = { onQueueApp(app) },
                            onSendNow = { onSendAppNow(app) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LocalAppRow(
    app: LocalInstalledApp,
    isConnected: Boolean,
    onQueue: () -> Unit,
    onSendNow: () -> Unit,
) {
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
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Android,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(24.dp),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = app.appName,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = app.packageName,
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = JetBrainsMonoFontFamily,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val meta = buildString {
                        append(ApkDocumentHelper.formatBytes(app.totalSizeBytes))
                        if (app.versionName.isNotBlank()) {
                            append("  •  v")
                            append(app.versionName)
                        }
                        if (app.isSplitApk) {
                            append("  •  ")
                            append(app.apkFiles.size)
                            append(" splits")
                        }
                    }
                    Text(
                        text = meta,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(
                    onClick = onQueue,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(text = stringResource(R.string.action_add_queue))
                }
                Button(
                    onClick = onSendNow,
                    enabled = isConnected,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.Send,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(text = stringResource(R.string.action_send_now))
                }
            }
        }
    }
}
