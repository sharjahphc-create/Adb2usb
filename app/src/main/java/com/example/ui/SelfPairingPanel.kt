package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ui.theme.LocalStatusColors

data class SelfPairingActions(
    val onStartListeningOnly: () -> Unit = {},
    val onStartListeningAndOpenSettings: () -> Unit = {},
    val onStopListening: () -> Unit = {},
    val onOpenAboutPhone: () -> Unit = {},
    val onOpenDevOptions: () -> Unit = {},
    val onConnectThisPhone: () -> Unit = {},
    val onPortChange: (String) -> Unit = {},
    val onCodeChange: (String) -> Unit = {},
    val onSubmitManualSelfPair: () -> Unit = {},
)

/**
 * Clean, Shizuku-inspired "Start via Wireless Debugging" card on the Bridge tab.
 * Keeps the main screen uncluttered with crisp Pairing / Start actions while opening
 * [SelfPairingGuideDialog] for the full live step-by-step walkthrough.
 */
@Composable
fun SelfPairingPanel(
    connectionState: ConnectionUiState,
    selfPairing: SelfPairingUiState,
    onOpenPairingGuide: () -> Unit,
    onStartSelfConnect: () -> Unit,
    onOpenAppsTab: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val statusColors = LocalStatusColors.current
    val isConnectedToSelf = connectionState is ConnectionUiState.Connected && connectionState.isSelfDevice
    val isBusy = selfPairing.isPairing || connectionState is ConnectionUiState.Connecting
    val localConnectSvc = selfPairing.detectedLocalConnectService

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        border = BorderStroke(
            width = 1.dp,
            color = if (isConnectedToSelf) {
                statusColors.success.copy(alpha = 0.55f)
            } else {
                MaterialTheme.colorScheme.outlineVariant
            },
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Smartphone,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    text = stringResource(R.string.section_self_pair),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                ) {
                    Text(
                        text = stringResource(R.string.badge_no_cable_needed),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }

            if (isConnectedToSelf) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = statusColors.successContainer,
                    border = BorderStroke(1.dp, statusColors.success.copy(alpha = 0.35f)),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = null,
                            tint = statusColors.success,
                            modifier = Modifier.size(20.dp),
                        )
                        Text(
                            text = stringResource(R.string.self_pair_connected_banner),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
                Button(
                    onClick = onOpenAppsTab,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("self_connected_open_apps_button"),
                ) {
                    Text(stringResource(R.string.action_open_apps_cleaner))
                }
                return@Column
            }

            Text(
                text = stringResource(R.string.self_pair_card_subtitle),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (localConnectSvc != null) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f),
                ) {
                    Text(
                        text = stringResource(R.string.self_pair_detected_ready, localConnectSvc.endpoint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
            }

            // Shizuku-style side-by-side Pairing & Start buttons
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(
                    onClick = onOpenPairingGuide,
                    enabled = !isBusy,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("start_self_pair_button"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.QrCode2,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(stringResource(R.string.action_shizuku_pairing))
                }

                Button(
                    onClick = {
                        if (localConnectSvc != null) {
                            onStartSelfConnect()
                        } else {
                            onOpenPairingGuide()
                        }
                    },
                    enabled = !isBusy,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("connect_this_phone_button"),
                ) {
                    if (selfPairing.isPairing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.PlayArrow,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(stringResource(R.string.action_shizuku_start))
                }
            }

            TextButton(
                onClick = onOpenPairingGuide,
                modifier = Modifier
                    .height(48.dp)
                    .testTag("open_self_pair_guide_link"),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.MenuBook,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(stringResource(R.string.action_step_by_step_guide))
            }

            if (!selfPairing.statusMessage.isNullOrBlank()) {
                Text(
                    text = selfPairing.statusMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (selfPairing.isError) statusColors.error else MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}
