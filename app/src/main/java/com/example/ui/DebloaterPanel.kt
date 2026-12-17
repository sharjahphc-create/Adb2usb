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
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.adb.DebloatItemStatus
import com.example.adb.DebloatPackageEntry
import com.example.adb.DebloatSafety
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LocalStatusColors

private enum class PendingDebloatMode { DISABLE, REMOVE }

@Composable
fun DebloaterPanel(
    debloater: DebloaterUiState,
    onFilterChange: (DebloatFilter) -> Unit,
    onSearchChange: (String) -> Unit,
    onRefresh: () -> Unit,
    onToggleSelect: (String) -> Unit,
    onSelectRecommended: () -> Unit,
    onClearSelection: () -> Unit,
    onDisableSelected: (List<String>) -> Unit,
    onRemoveSelected: (List<String>) -> Unit,
    onRestorePackage: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val statusColors = LocalStatusColors.current
    var confirmDialog by remember { mutableStateOf<Pair<PendingDebloatMode, List<String>>?>(null) }

    val recommendedCount = remember(debloater.packages) {
        debloater.packages.count { it.status == DebloatItemStatus.ACTIVE && it.isRecommendedBloat }
    }
    val restorableCount = remember(debloater.packages) {
        debloater.packages.count { it.status != DebloatItemStatus.ACTIVE }
    }

    val visibleEntries = remember(debloater.packages, debloater.filter, debloater.searchQuery) {
        val base = when (debloater.filter) {
            DebloatFilter.RECOMMENDED -> debloater.packages.filter {
                it.status == DebloatItemStatus.ACTIVE && it.isRecommendedBloat
            }
            DebloatFilter.ALL_SYSTEM -> debloater.packages.filter {
                it.status == DebloatItemStatus.ACTIVE
            }
            DebloatFilter.RESTORE -> debloater.packages.filter {
                it.status != DebloatItemStatus.ACTIVE
            }
        }
        val q = debloater.searchQuery.trim()
        if (q.isEmpty()) {
            base
        } else {
            base.filter { entry ->
                entry.packageName.contains(q, ignoreCase = true) ||
                    (entry.classification.label?.contains(q, ignoreCase = true) == true) ||
                    (entry.classification.vendor?.contains(q, ignoreCase = true) == true)
            }
        }
    }

    Column(
        modifier = modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Summary banner
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Shield,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    text = stringResource(R.string.debloat_summary_banner, recommendedCount, restorableCount),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
            }
        }

        // Search + Refresh row
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = debloater.searchQuery,
                onValueChange = onSearchChange,
                placeholder = { Text(stringResource(R.string.debloat_search_placeholder)) },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.Search,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                },
                trailingIcon = {
                    if (debloater.searchQuery.isNotEmpty()) {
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
                    .testTag("debloat_search_input"),
            )
            IconButton(
                onClick = onRefresh,
                enabled = !debloater.isLoading && !debloater.isRunningAction,
                modifier = Modifier.testTag("refresh_debloat_button"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Refresh,
                    contentDescription = stringResource(R.string.cd_refresh_list),
                    modifier = Modifier.size(22.dp),
                )
            }
        }

        // Filter chips
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FilterChip(
                selected = debloater.filter == DebloatFilter.RECOMMENDED,
                onClick = { onFilterChange(DebloatFilter.RECOMMENDED) },
                label = { Text(stringResource(R.string.debloat_filter_recommended)) },
                modifier = Modifier.testTag("debloat_filter_recommended"),
            )
            FilterChip(
                selected = debloater.filter == DebloatFilter.ALL_SYSTEM,
                onClick = { onFilterChange(DebloatFilter.ALL_SYSTEM) },
                label = { Text(stringResource(R.string.debloat_filter_all)) },
                modifier = Modifier.testTag("debloat_filter_all"),
            )
            FilterChip(
                selected = debloater.filter == DebloatFilter.RESTORE,
                onClick = { onFilterChange(DebloatFilter.RESTORE) },
                label = { Text(stringResource(R.string.debloat_filter_restore, restorableCount)) },
                modifier = Modifier.testTag("debloat_filter_restore"),
            )
        }

        // Quick selection & Batch action bar (active filters only)
        if (debloater.filter != DebloatFilter.RESTORE && (recommendedCount > 0 || debloater.selectedPackages.isNotEmpty())) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (debloater.selectedPackages.isEmpty()) {
                    OutlinedButton(
                        onClick = onSelectRecommended,
                        enabled = !debloater.isRunningAction && recommendedCount > 0,
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("debloat_select_recommended_button"),
                    ) {
                        Text(stringResource(R.string.action_select_recommended))
                    }
                } else {
                    val count = debloater.selectedPackages.size
                    Button(
                        onClick = {
                            confirmDialog = PendingDebloatMode.DISABLE to debloater.selectedPackages.toList()
                        },
                        enabled = !debloater.isRunningAction,
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("debloat_batch_disable_button"),
                    ) {
                        Text(stringResource(R.string.action_batch_disable, count))
                    }
                    OutlinedButton(
                        onClick = {
                            confirmDialog = PendingDebloatMode.REMOVE to debloater.selectedPackages.toList()
                        },
                        enabled = !debloater.isRunningAction,
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = statusColors.error),
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("debloat_batch_remove_button"),
                    ) {
                        Text(stringResource(R.string.action_batch_remove, count))
                    }
                    TextButton(
                        onClick = onClearSelection,
                        enabled = !debloater.isRunningAction,
                        modifier = Modifier.height(48.dp),
                    ) {
                        Text(stringResource(R.string.action_clear_selection))
                    }
                }
            }
        }

        // Status feedback banner
        debloater.statusMessage?.let { msg ->
            val accent = if (debloater.isError) statusColors.error else statusColors.success
            val bg = if (debloater.isError) statusColors.errorContainer else statusColors.successContainer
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
                        imageVector = if (debloater.isError) Icons.Rounded.ErrorOutline else Icons.Rounded.CheckCircle,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        when {
            debloater.isLoading -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator()
                }
            }

            visibleEntries.isEmpty() -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center,
                ) {
                    val emptyText = when (debloater.filter) {
                        DebloatFilter.RECOMMENDED -> stringResource(R.string.debloat_empty_recommended)
                        DebloatFilter.RESTORE -> stringResource(R.string.debloat_empty_restore)
                        DebloatFilter.ALL_SYSTEM -> stringResource(R.string.debloat_empty_generic)
                    }
                    Text(
                        text = emptyText,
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
                    items(visibleEntries, key = { it.packageName }) { entry ->
                        DebloatPackageCard(
                            entry = entry,
                            isSelected = entry.packageName in debloater.selectedPackages,
                            isBusy = debloater.isRunningAction,
                            onToggleSelect = { onToggleSelect(entry.packageName) },
                            onDisableSingle = {
                                confirmDialog = PendingDebloatMode.DISABLE to listOf(entry.packageName)
                            },
                            onRemoveSingle = {
                                confirmDialog = PendingDebloatMode.REMOVE to listOf(entry.packageName)
                            },
                            onRestoreSingle = { onRestorePackage(entry.packageName) },
                        )
                    }
                }
            }
        }
    }

    confirmDialog?.let { (mode, targets) ->
        AlertDialog(
            onDismissRequest = { confirmDialog = null },
            title = { Text(stringResource(R.string.dialog_debloat_batch_title)) },
            text = {
                Text(
                    text = stringResource(
                        if (mode == PendingDebloatMode.DISABLE) {
                            R.string.dialog_debloat_disable_body
                        } else {
                            R.string.dialog_debloat_remove_body
                        },
                        targets.size,
                    ),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmDialog = null
                        if (mode == PendingDebloatMode.DISABLE) {
                            onDisableSelected(targets)
                        } else {
                            onRemoveSelected(targets)
                        }
                    },
                    colors = if (mode == PendingDebloatMode.REMOVE) {
                        ButtonDefaults.textButtonColors(contentColor = statusColors.error)
                    } else {
                        ButtonDefaults.textButtonColors()
                    },
                ) {
                    Text(
                        stringResource(
                            if (mode == PendingDebloatMode.DISABLE) R.string.action_disable else R.string.action_remove_user0,
                        ),
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDialog = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }
}

@Composable
private fun DebloatPackageCard(
    entry: DebloatPackageEntry,
    isSelected: Boolean,
    isBusy: Boolean,
    onToggleSelect: () -> Unit,
    onDisableSingle: () -> Unit,
    onRemoveSingle: () -> Unit,
    onRestoreSingle: () -> Unit,
) {
    val statusColors = LocalStatusColors.current
    val (badgeLabel, badgeFg, badgeBg) = when (entry.classification.safety) {
        DebloatSafety.OEM_ADS -> Triple(
            stringResource(R.string.debloat_badge_oem_ad),
            statusColors.error,
            statusColors.errorContainer,
        )
        DebloatSafety.SAFE_BLOAT -> Triple(
            stringResource(R.string.debloat_badge_safe),
            statusColors.success,
            statusColors.successContainer,
        )
        DebloatSafety.PROTECTED -> Triple(
            stringResource(R.string.debloat_badge_protected),
            MaterialTheme.colorScheme.primary,
            MaterialTheme.colorScheme.primaryContainer,
        )
        else -> Triple(
            stringResource(R.string.debloat_badge_caution),
            statusColors.warning,
            statusColors.warningContainer,
        )
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        border = BorderStroke(
            width = 1.dp,
            color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (entry.status == DebloatItemStatus.ACTIVE && !entry.isProtected) {
                    Checkbox(
                        checked = isSelected,
                        onCheckedChange = { onToggleSelect() },
                        enabled = !isBusy,
                    )
                } else if (entry.isProtected) {
                    Box(
                        modifier = Modifier.size(48.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Shield,
                            contentDescription = stringResource(R.string.cd_protected_package),
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }

                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = entry.classification.label ?: entry.packageName,
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = badgeBg,
                        ) {
                            Text(
                                text = badgeLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = badgeFg,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                    }

                    Text(
                        text = buildString {
                            append(entry.packageName)
                            if (!entry.classification.vendor.isNullOrBlank()) {
                                append(" • ")
                                append(entry.classification.vendor)
                            }
                        },
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = JetBrainsMonoFontFamily,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            entry.classification.description?.let { desc ->
                Text(
                    text = desc,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (entry.status != DebloatItemStatus.ACTIVE) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = stringResource(
                            if (entry.status == DebloatItemStatus.DISABLED) {
                                R.string.debloat_status_disabled
                            } else {
                                R.string.debloat_status_removed
                            },
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        color = statusColors.warning,
                    )
                    Button(
                        onClick = onRestoreSingle,
                        enabled = !isBusy,
                        modifier = Modifier.height(48.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Restore,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(stringResource(R.string.action_restore))
                    }
                }
            } else if (!entry.isProtected) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedButton(
                        onClick = onDisableSingle,
                        enabled = !isBusy,
                        modifier = Modifier.height(48.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Block,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(stringResource(R.string.action_disable))
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    OutlinedButton(
                        onClick = onRemoveSingle,
                        enabled = !isBusy,
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = statusColors.error),
                        modifier = Modifier.height(48.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteOutline,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(stringResource(R.string.action_remove_user0))
                    }
                }
            }
        }
    }
}
