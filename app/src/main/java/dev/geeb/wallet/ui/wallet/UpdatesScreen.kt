package dev.geeb.wallet.ui.wallet

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.geeb.wallet.R
import dev.geeb.wallet.ui.components.WalletMark
import dev.geeb.wallet.update.AppVersion
import dev.geeb.wallet.update.ReleaseInfo
import dev.geeb.wallet.update.UpdateFailureReason
import dev.geeb.wallet.update.UpdateUiState
import dev.geeb.wallet.update.activeRelease
import dev.geeb.wallet.update.formatDownloadSize
import dev.geeb.wallet.update.hasAvailableUpdate

/**
 * Short status label for the Settings Updates row matching [UpdateUiState].
 */
@Composable
fun settingsUpdateStatusText(updateState: UpdateUiState): String = when (updateState) {
    UpdateUiState.Idle -> stringResource(R.string.updates_row_idle)
    UpdateUiState.Checking -> stringResource(R.string.updates_status_checking)
    is UpdateUiState.UpToDate -> stringResource(R.string.updates_status_up_to_date)
    is UpdateUiState.UpdateAvailable -> stringResource(
        R.string.updates_row_available,
        updateState.release.versionName,
    )
    is UpdateUiState.Downloading -> stringResource(R.string.updates_row_downloading)
    is UpdateUiState.DownloadFailed -> stringResource(R.string.updates_row_download_failed)
    is UpdateUiState.ReadyToInstall -> stringResource(
        R.string.updates_row_ready,
        updateState.release.versionName,
    )
    is UpdateUiState.Failed -> stringResource(R.string.updates_row_failed)
}

/**
 * Reusable Settings entry row for Updates so either Settings layout can embed it cleanly.
 */
@Composable
fun SettingsUpdatesEntry(
    installedVersion: AppVersion,
    updateState: UpdateUiState,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val statusText = settingsUpdateStatusText(updateState)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp)
            .testTag("settings_updates_row"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.settings_updates_title),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = statusText,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (updateState.hasAvailableUpdate) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary)
                        .testTag("settings_updates_dot"),
                )
            }
            Text(
                text = stringResource(R.string.settings_updates_version, installedVersion.versionName),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("settings_updates_version"),
            )
        }
    }
}

/**
 * Focused Updates screen. Shows installed version, short status,
 * manual actions, progress, and separate notes for installed and available versions.
 */
@Composable
fun UpdatesScreen(
    installedVersion: AppVersion,
    updateState: UpdateUiState,
    onCheckForUpdates: () -> Unit,
    onDownloadUpdate: () -> Unit = {},
    onInstallUpdate: () -> Unit = {},
    onAllowInstallSource: () -> Unit = {},
    autoCheckEnabled: Boolean = true,
    autoDownloadOnWifiEnabled: Boolean = false,
    onAutoCheckEnabledChange: ((Boolean) -> Unit)? = null,
    onAutoDownloadOnWifiEnabledChange: ((Boolean) -> Unit)? = null,
    preferencesSaveError: Boolean = false,
    isVerifyingInstall: Boolean = false,
    showNotificationRationale: Boolean = false,
    onAllowNotifications: (() -> Unit)? = null,
    onDismissNotificationRationale: (() -> Unit)? = null,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onClose)

    Surface(
        color = MaterialTheme.colorScheme.background,
        modifier = modifier
            .fillMaxSize()
            .pointerInput(Unit) {}
            .testTag("updates_screen"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                TextButton(
                    onClick = onClose,
                    modifier = Modifier.testTag("updates_back"),
                ) {
                    Text(text = stringResource(R.string.action_back))
                }
                Text(
                    text = stringResource(R.string.settings_updates_title),
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Spacer(Modifier.padding(horizontal = 32.dp))
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp)
                    .padding(top = 16.dp, bottom = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                WalletMark(
                    modifier = Modifier
                        .size(72.dp)
                        .testTag("updates_app_icon"),
                )

                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = stringResource(R.string.app_name),
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                    Text(
                        text = stringResource(
                            R.string.updates_installed_version,
                            installedVersion.versionName,
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag("updates_installed_version"),
                    )
                }

                val statusRes = when (updateState) {
                    UpdateUiState.Idle -> R.string.updates_status_idle
                    UpdateUiState.Checking -> R.string.updates_status_checking
                    is UpdateUiState.UpToDate -> R.string.updates_status_up_to_date
                    is UpdateUiState.UpdateAvailable -> R.string.updates_status_available
                    is UpdateUiState.Downloading -> R.string.updates_status_downloading
                    is UpdateUiState.DownloadFailed -> updateState.reason.messageRes()
                    is UpdateUiState.ReadyToInstall -> updateState.installNotice?.messageRes()
                        ?: R.string.updates_status_ready
                    is UpdateUiState.Failed -> updateState.reason.messageRes()
                }
                val isError = updateState is UpdateUiState.Failed ||
                    updateState is UpdateUiState.DownloadFailed ||
                    (updateState is UpdateUiState.ReadyToInstall && updateState.installNotice != null)
                Surface(
                    color = if (isError) {
                        MaterialTheme.colorScheme.errorContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerLow
                    },
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = stringResource(statusRes),
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (isError) {
                            MaterialTheme.colorScheme.onErrorContainer
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp)
                            .testTag("updates_status"),
                    )
                }

                val activeRelease = updateState.activeRelease
                if (activeRelease != null) {
                    ReleaseDetailsCard(
                        release = activeRelease,
                        downloadingState = updateState as? UpdateUiState.Downloading,
                    )
                }

                Spacer(Modifier.height(4.dp))

                when (updateState) {
                    UpdateUiState.Checking -> {
                        Button(
                            onClick = {},
                            enabled = false,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("updates_check_button"),
                        ) {
                            CircularProgressIndicator(
                                strokeWidth = 2.dp,
                                modifier = Modifier
                                    .size(16.dp)
                                    .padding(end = 4.dp),
                            )
                            Text(text = stringResource(R.string.updates_action_checking))
                        }
                    }
                    is UpdateUiState.Failed -> {
                        Button(
                            onClick = onCheckForUpdates,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary,
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("updates_retry_button"),
                        ) {
                            Text(text = stringResource(R.string.updates_action_retry))
                        }
                    }
                    is UpdateUiState.UpdateAvailable -> {
                        Button(
                            onClick = onDownloadUpdate,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary,
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("updates_download_button"),
                        ) {
                            Text(text = stringResource(R.string.updates_action_download))
                        }
                        TextButton(
                            onClick = onCheckForUpdates,
                            modifier = Modifier.testTag("updates_check_button"),
                        ) {
                            Text(text = stringResource(R.string.updates_action_check_again))
                        }
                    }
                    is UpdateUiState.Downloading -> {
                        Button(
                            onClick = {},
                            enabled = false,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("updates_download_button"),
                        ) {
                            Text(text = stringResource(R.string.updates_action_downloading))
                        }
                    }
                    is UpdateUiState.DownloadFailed -> {
                        Button(
                            onClick = onDownloadUpdate,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary,
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("updates_retry_download_button"),
                        ) {
                            Text(text = stringResource(R.string.updates_action_retry_download))
                        }
                        TextButton(
                            onClick = onCheckForUpdates,
                            modifier = Modifier.testTag("updates_check_button"),
                        ) {
                            Text(text = stringResource(R.string.updates_action_check_again))
                        }
                    }
                    is UpdateUiState.ReadyToInstall -> {
                        if (updateState.installNotice == UpdateFailureReason.INSTALL_PERMISSION_DENIED) {
                            Button(
                                onClick = onAllowInstallSource,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.primary,
                                    contentColor = MaterialTheme.colorScheme.onPrimary,
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("updates_permission_button"),
                            ) {
                                Text(text = stringResource(R.string.updates_action_allow_source))
                            }
                            TextButton(
                                onClick = onInstallUpdate,
                                enabled = !isVerifyingInstall,
                                modifier = Modifier.testTag("updates_install_button"),
                            ) {
                                Text(text = stringResource(R.string.updates_action_install))
                            }
                        } else {
                            Button(
                                onClick = onInstallUpdate,
                                enabled = !isVerifyingInstall,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.primary,
                                    contentColor = MaterialTheme.colorScheme.onPrimary,
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("updates_install_button"),
                            ) {
                                if (isVerifyingInstall) {
                                    CircularProgressIndicator(
                                        strokeWidth = 2.dp,
                                        modifier = Modifier
                                            .size(16.dp)
                                            .padding(end = 4.dp),
                                    )
                                }
                                Text(text = stringResource(R.string.updates_action_install))
                            }
                        }
                    }
                    UpdateUiState.Idle,
                    is UpdateUiState.UpToDate,
                    -> {
                        Button(
                            onClick = onCheckForUpdates,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary,
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("updates_check_button"),
                        ) {
                            Text(text = stringResource(R.string.updates_action_check))
                        }
                    }
                }

                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    shape = MaterialTheme.shapes.large,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                        WhatsNew(
                            title = stringResource(R.string.updates_installed_whats_new, installedVersion.versionName),
                            summary = stringResource(R.string.updates_installed_notes),
                            versionCode = installedVersion.versionCode,
                            tag = "updates_installed_whats_new",
                        )
                    }
                }

                if (onAutoCheckEnabledChange != null || onAutoDownloadOnWifiEnabledChange != null) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        shape = RoundedCornerShape(20.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("updates_preferences_group"),
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            UpdatePreferenceSwitchRow(
                                title = stringResource(R.string.updates_auto_check_title),
                                subtitle = stringResource(R.string.updates_auto_check_subtitle),
                                checked = autoCheckEnabled,
                                enabled = onAutoCheckEnabledChange != null,
                                testTag = "updates_auto_check_toggle",
                                onCheckedChange = { onAutoCheckEnabledChange?.invoke(it) },
                            )
                            HorizontalDivider(
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
                                modifier = Modifier.padding(horizontal = 16.dp),
                            )
                            val wifiSubtitle = if (!autoCheckEnabled && autoDownloadOnWifiEnabled) {
                                stringResource(R.string.updates_auto_wifi_saved_hint)
                            } else {
                                stringResource(R.string.updates_auto_wifi_subtitle)
                            }
                            UpdatePreferenceSwitchRow(
                                title = stringResource(R.string.updates_auto_wifi_title),
                                subtitle = wifiSubtitle,
                                checked = autoCheckEnabled && autoDownloadOnWifiEnabled,
                                enabled = autoCheckEnabled && onAutoDownloadOnWifiEnabledChange != null,
                                testTag = "updates_auto_wifi_toggle",
                                onCheckedChange = { onAutoDownloadOnWifiEnabledChange?.invoke(it) },
                            )
                        }
                    }
                    if (preferencesSaveError) {
                        Text(
                            text = stringResource(R.string.updates_error_preferences_save),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            textAlign = TextAlign.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp)
                                .testTag("updates_preferences_save_error"),
                        )
                    }
                }

                Text(
                    text = stringResource(R.string.updates_privacy_note),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 8.dp),
                )
            }
        }
    }

    if (showNotificationRationale) {
        AlertDialog(
            onDismissRequest = { onDismissNotificationRationale?.invoke() },
            title = {
                Text(text = stringResource(R.string.updates_notification_rationale_title))
            },
            text = {
                Text(text = stringResource(R.string.updates_notification_rationale_body))
            },
            confirmButton = {
                TextButton(
                    onClick = { onAllowNotifications?.invoke() },
                    modifier = Modifier.testTag("updates_notification_allow"),
                ) {
                    Text(text = stringResource(R.string.updates_notification_allow))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { onDismissNotificationRationale?.invoke() },
                    modifier = Modifier.testTag("updates_notification_not_now"),
                ) {
                    Text(text = stringResource(R.string.updates_notification_not_now))
                }
            },
            modifier = Modifier.testTag("updates_notification_rationale_dialog"),
        )
    }
}

@Composable
private fun UpdatePreferenceSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean,
    testTag: String,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(
                value = checked,
                enabled = enabled,
                role = Role.Switch,
                onValueChange = onCheckedChange,
            )
            .padding(horizontal = 16.dp, vertical = 14.dp)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = if (enabled) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f)
                },
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(
                    alpha = if (enabled) 1f else 0.7f,
                ),
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = null,
            enabled = enabled,
        )
    }
}

@Composable
private fun ReleaseDetailsCard(
    release: ReleaseInfo,
    downloadingState: UpdateUiState.Downloading?,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = MaterialTheme.shapes.large,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("updates_available_card"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(R.string.updates_new_version, release.versionName),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.testTag("updates_new_version"),
            )
            Text(
                text = stringResource(
                    R.string.updates_download_size,
                    formatDownloadSize(release.sizeBytes),
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("updates_download_size"),
            )
            if (downloadingState != null) {
                val total = downloadingState.totalBytes
                val downloaded = downloadingState.bytesDownloaded
                val fraction = if (total > 0L) {
                    (downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                } else {
                    0f
                }
                val percent = (fraction * 100f).toInt().coerceIn(0, 100)
                if (total > 0L) {
                    LinearProgressIndicator(
                        progress = { fraction },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("updates_download_progress"),
                    )
                } else {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("updates_download_progress"),
                    )
                }
                Text(
                    text = stringResource(
                        R.string.updates_download_progress,
                        formatDownloadSize(downloaded),
                        formatDownloadSize(total),
                        percent,
                    ),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("updates_download_progress_text"),
                )
            }
            val summary = release.summary
            if (!summary.isNullOrBlank()) {
                HorizontalDivider(
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
                )
                WhatsNew(
                    title = stringResource(R.string.updates_whats_new_title),
                    summary = summary,
                    versionCode = release.versionCode,
                    tag = "updates_whats_new",
                )
            }
        }
    }
}

@Composable
private fun WhatsNew(title: String, summary: String, versionCode: Long, tag: String) {
    var expanded by remember(versionCode) { mutableStateOf(false) }
    val state = stringResource(
        if (expanded) R.string.updates_whats_new_expanded else R.string.updates_whats_new_collapsed,
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button) { expanded = !expanded }
            .semantics { stateDescription = state }
            .heightIn(min = 48.dp)
            .testTag("${tag}_toggle"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = if (expanded) "−" else "+",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.primary,
        )
    }
    if (expanded) {
        Text(
            text = summary,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .padding(bottom = 12.dp)
                .testTag("${tag}_body"),
        )
    }
}

private fun UpdateFailureReason.messageRes(): Int = when (this) {
    UpdateFailureReason.OFFLINE -> R.string.updates_error_offline
    UpdateFailureReason.RATE_LIMITED -> R.string.updates_error_rate_limited
    UpdateFailureReason.MALFORMED -> R.string.updates_error_malformed
    UpdateFailureReason.INCOMPLETE -> R.string.updates_error_incomplete
    UpdateFailureReason.DOWNLOAD_INTERRUPTED -> R.string.updates_error_download_interrupted
    UpdateFailureReason.INSUFFICIENT_STORAGE -> R.string.updates_error_insufficient_storage
    UpdateFailureReason.VERIFICATION_SIZE_MISMATCH -> R.string.updates_error_size_mismatch
    UpdateFailureReason.VERIFICATION_DIGEST_MISMATCH -> R.string.updates_error_digest_mismatch
    UpdateFailureReason.VERIFICATION_INVALID_APK -> R.string.updates_error_invalid_apk
    UpdateFailureReason.VERIFICATION_PACKAGE_MISMATCH -> R.string.updates_error_package_mismatch
    UpdateFailureReason.VERIFICATION_VERSION_MISMATCH -> R.string.updates_error_version_mismatch
    UpdateFailureReason.VERIFICATION_SIGNER_MISMATCH -> R.string.updates_error_signer_mismatch
    UpdateFailureReason.INSTALL_PERMISSION_DENIED -> R.string.updates_error_install_permission
    UpdateFailureReason.INSTALL_CANCELLED -> R.string.updates_error_install_cancelled
    UpdateFailureReason.INSTALL_FAILED -> R.string.updates_error_install_failed
}
