package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LocalStatusColors

private val QUICK_SHELL_COMMANDS = listOf(
    "getprop ro.build.version.release",
    "pm list packages -3",
    "wm size",
    "dumpsys battery",
    "df -h /data",
    "ip -f inet addr show wlan0",
)

@Composable
fun ShellTabContent(
    isConnected: Boolean,
    shellState: ShellUiState,
    onCommandInputChange: (String) -> Unit,
    onRunCommand: (String?) -> Unit,
    onCopyHistory: () -> Unit,
    onClearHistory: () -> Unit,
    onSetupThisPhone: () -> Unit = {},
    onConnectOtherPhone: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val statusColors = LocalStatusColors.current
    val listState = rememberLazyListState()

    if (!isConnected && shellState.entries.isEmpty()) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .padding(top = 4.dp),
            contentAlignment = Alignment.TopCenter,
        ) {
            DisconnectedEmptyState(
                icon = Icons.Rounded.Terminal,
                title = stringResource(R.string.empty_shell_title),
                subtitle = stringResource(R.string.empty_shell_subtitle),
                onSetupThisPhone = onSetupThisPhone,
                onConnectOtherPhone = onConnectOtherPhone,
            )
        }
        return
    }

    LaunchedEffect(shellState.entries.size) {
        if (shellState.entries.isNotEmpty()) {
            listState.animateScrollToItem(shellState.entries.lastIndex)
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .imePadding(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (!isConnected) {
            DisconnectedActionBanner(
                title = stringResource(R.string.empty_shell_title),
                subtitle = stringResource(R.string.shell_disconnected_hint),
                onConnectClick = onConnectOtherPhone,
            )
        }

        // Quick command presets
        LazyRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(QUICK_SHELL_COMMANDS) { preset ->
                AssistChip(
                    onClick = { onRunCommand(preset) },
                    enabled = isConnected && !shellState.isRunning,
                    label = {
                        Text(
                            text = preset,
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = JetBrainsMonoFontFamily,
                        )
                    },
                )
            }
        }

        // Terminal output pane
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .testTag("adb_shell_console"),
            shape = RoundedCornerShape(16.dp),
            color = statusColors.consoleBackground,
            border = BorderStroke(1.dp, statusColors.consoleBorder),
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(statusColors.consoleHeader)
                        .padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Terminal,
                        contentDescription = null,
                        tint = statusColors.consoleTx,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = stringResource(R.string.section_adb_shell),
                        style = MaterialTheme.typography.titleSmall,
                        color = statusColors.consoleText,
                        modifier = Modifier
                            .weight(1f)
                            .padding(start = 8.dp),
                    )
                    if (shellState.isRunning) {
                        CircularProgressIndicator(
                            modifier = Modifier
                                .padding(end = 8.dp)
                                .size(16.dp),
                            strokeWidth = 2.dp,
                            color = statusColors.consoleTx,
                        )
                    }
                    IconButton(
                        onClick = onCopyHistory,
                        enabled = shellState.entries.isNotEmpty(),
                        modifier = Modifier.testTag("copy_shell_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ContentCopy,
                            contentDescription = stringResource(R.string.cd_copy_result),
                            tint = if (shellState.entries.isNotEmpty()) {
                                statusColors.consoleText
                            } else {
                                statusColors.consoleTimestamp
                            },
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    IconButton(
                        onClick = onClearHistory,
                        enabled = shellState.entries.isNotEmpty(),
                        modifier = Modifier.testTag("clear_shell_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteOutline,
                            contentDescription = stringResource(R.string.cd_clear_log),
                            tint = if (shellState.entries.isNotEmpty()) {
                                statusColors.consoleText
                            } else {
                                statusColors.consoleTimestamp
                            },
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }

                HorizontalDivider(color = statusColors.consoleBorder)

                if (shellState.entries.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(16.dp),
                        contentAlignment = Alignment.TopStart,
                    ) {
                        Text(
                            text = stringResource(
                                if (isConnected) R.string.shell_empty_hint else R.string.shell_disconnected_hint,
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = JetBrainsMonoFontFamily,
                            color = statusColors.consoleTimestamp,
                        )
                    }
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        items(shellState.entries, key = { it.id }) { entry ->
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = "$ ${entry.command}",
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 12.sp,
                                    color = statusColors.consoleTx,
                                )
                                Text(
                                    text = entry.output,
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontSize = 11.5.sp,
                                    lineHeight = 16.sp,
                                    color = if (entry.isError) statusColors.consoleError else statusColors.consoleText,
                                )
                            }
                        }
                    }
                }
            }
        }

        // Command input bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = shellState.commandInput,
                onValueChange = onCommandInputChange,
                placeholder = { Text(stringResource(R.string.shell_input_placeholder)) },
                singleLine = true,
                enabled = isConnected && !shellState.isRunning,
                textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = JetBrainsMonoFontFamily),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { onRunCommand(null) }),
                modifier = Modifier
                    .weight(1f)
                    .testTag("shell_command_input"),
            )

            FilledIconButton(
                onClick = { onRunCommand(null) },
                enabled = isConnected && !shellState.isRunning && shellState.commandInput.isNotBlank(),
                modifier = Modifier.testTag("shell_send_button"),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.Send,
                    contentDescription = stringResource(R.string.cd_run_shell),
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}
