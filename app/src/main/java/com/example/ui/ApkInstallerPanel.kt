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
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.InstallMobile
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import com.example.usb.SelectedApkFile

@Composable
fun ApkInstallerPanel(
    isConnected: Boolean,
    selectedApk: SelectedApkFile?,
    apkSelectionError: String?,
    installState: InstallUiState,
    onPickApk: () -> Unit,
    onInstallApk: () -> Unit,
    onCancelInstall: () -> Unit,
    onCopyResult: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val statusColors = LocalStatusColors.current
    val isInstalling = installState is InstallUiState.InProgress

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                text = stringResource(R.string.section_apk_install),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )

            // Selected APK summary or empty prompt
            if (selectedApk != null) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Android,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(28.dp),
                        )
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = selectedApk.displayName,
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = stringResource(
                                    R.string.apk_exact_size_format,
                                    ApkDocumentHelper.formatBytes(selectedApk.sizeBytes),
                                    selectedApk.sizeBytes,
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = JetBrainsMonoFontFamily,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            } else {
                Text(
                    text = stringResource(R.string.apk_empty_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (apkSelectionError != null) {
                Text(
                    text = apkSelectionError,
                    style = MaterialTheme.typography.bodySmall,
                    color = statusColors.error,
                )
            }

            // Pick & Install buttons
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OutlinedButton(
                    onClick = onPickApk,
                    enabled = !isInstalling,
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
                        text = stringResource(
                            if (selectedApk == null) R.string.action_pick_apk else R.string.action_change_apk,
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                if (isInstalling) {
                    OutlinedButton(
                        onClick = onCancelInstall,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("cancel_install_button"),
                    ) {
                        Text(text = stringResource(R.string.action_cancel))
                    }
                } else {
                    Button(
                        onClick = onInstallApk,
                        enabled = isConnected && selectedApk != null,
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
                            text = stringResource(R.string.action_install_apk),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            if (!isConnected && selectedApk != null && !isInstalling) {
                Text(
                    text = stringResource(R.string.apk_connect_first_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            // Live transfer progress
            when (installState) {
                InstallUiState.Idle -> Unit

                is InstallUiState.InProgress -> {
                    val progress = installState.progress
                    val fraction = if (progress.totalBytes > 0L) {
                        (progress.bytesSent.toFloat() / progress.totalBytes.toFloat()).coerceIn(0f, 1f)
                    } else {
                        0f
                    }
                    val phaseText = when (progress.phase) {
                        InstallPhase.OPENING_STREAM -> stringResource(R.string.install_phase_opening)
                        InstallPhase.STREAMING_APK -> stringResource(R.string.install_phase_streaming)
                        InstallPhase.VERIFYING_ON_DEVICE -> stringResource(R.string.install_phase_verifying)
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = phaseText,
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        if (progress.phase == InstallPhase.STREAMING_APK) {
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
                        val speedSuffix = if (progress.bytesPerSecond > 0L) {
                            "  •  ${ApkDocumentHelper.formatBytes(progress.bytesPerSecond)}/s"
                        } else {
                            ""
                        }
                        Text(
                            text = "${ApkDocumentHelper.formatBytes(progress.bytesSent)} / " +
                                "${ApkDocumentHelper.formatBytes(progress.totalBytes)}  •  $pct%$speedSuffix",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = JetBrainsMonoFontFamily,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                is InstallUiState.Finished -> {
                    val outcome = installState.outcome
                    val accent = if (outcome.succeeded) statusColors.success else statusColors.error
                    val container = if (outcome.succeeded) {
                        statusColors.successContainer
                    } else {
                        statusColors.errorContainer
                    }

                    Surface(
                        modifier = Modifier.testTag("install_result_box"),
                        shape = RoundedCornerShape(12.dp),
                        color = container,
                        border = BorderStroke(1.dp, accent.copy(alpha = 0.4f)),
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
                                Icon(
                                    imageVector = if (outcome.succeeded) {
                                        Icons.Rounded.CheckCircle
                                    } else {
                                        Icons.Rounded.ErrorOutline
                                    },
                                    contentDescription = null,
                                    tint = accent,
                                    modifier = Modifier.size(20.dp),
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = stringResource(
                                            if (outcome.succeeded) {
                                                R.string.install_result_success
                                            } else {
                                                R.string.install_result_failed
                                            },
                                        ),
                                        style = MaterialTheme.typography.titleSmall,
                                        color = accent,
                                    )
                                    Text(
                                        text = "${ApkDocumentHelper.formatBytes(outcome.bytesTransferred)} in ${
                                            String.format(java.util.Locale.US, "%.1fs", outcome.durationMs / 1000.0)
                                        }",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                IconButton(
                                    onClick = { onCopyResult(outcome.rawOutput) },
                                    modifier = Modifier.testTag("copy_install_result_button"),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.ContentCopy,
                                        contentDescription = stringResource(R.string.cd_copy_result),
                                        tint = accent,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }

                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = statusColors.consoleBackground,
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Text(
                                        text = stringResource(R.string.install_command_label),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = statusColors.consoleTimestamp,
                                    )
                                    Text(
                                        text = outcome.rawOutput,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontFamily = JetBrainsMonoFontFamily,
                                        color = statusColors.consoleText,
                                    )
                                }
                            }
                        }
                    }
                }

                is InstallUiState.Failed -> {
                    Surface(
                        modifier = Modifier.testTag("install_error_box"),
                        shape = RoundedCornerShape(12.dp),
                        color = statusColors.errorContainer,
                        border = BorderStroke(1.dp, statusColors.error.copy(alpha = 0.4f)),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ErrorOutline,
                                contentDescription = null,
                                tint = statusColors.error,
                                modifier = Modifier.size(20.dp),
                            )
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = stringResource(R.string.install_result_failed),
                                    style = MaterialTheme.typography.titleSmall,
                                    color = statusColors.error,
                                )
                                Text(
                                    text = installState.message,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
