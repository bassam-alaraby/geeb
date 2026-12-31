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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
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
import dev.geeb.wallet.update.UpdateFailureReason
import dev.geeb.wallet.update.UpdateUiState
import dev.geeb.wallet.update.formatDownloadSize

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
            if (updateState is UpdateUiState.UpdateAvailable) {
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
 * Focused Updates discovery screen. Shows installed version, short status,
 * manual Check for updates / Retry action, newer release details and collapsed What's new.
 */
@Composable
fun UpdatesScreen(
    installedVersion: AppVersion,
    updateState: UpdateUiState,
    onCheckForUpdates: () -> Unit,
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
                    is UpdateUiState.Failed -> updateState.reason.messageRes()
                }
                val isError = updateState is UpdateUiState.Failed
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

                if (updateState is UpdateUiState.UpdateAvailable) {
                    val release = updateState.release
                    var isWhatsNewExpanded by remember(release.versionCode) { mutableStateOf(false) }
                    val expandedLabel = stringResource(R.string.updates_whats_new_expanded)
                    val collapsedLabel = stringResource(R.string.updates_whats_new_collapsed)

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
                            val summary = release.summary
                            if (!summary.isNullOrBlank()) {
                                HorizontalDivider(
                                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
                                )
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable(role = Role.Button) {
                                            isWhatsNewExpanded = !isWhatsNewExpanded
                                        }
                                        .semantics {
                                            stateDescription = if (isWhatsNewExpanded) {
                                                expandedLabel
                                            } else {
                                                collapsedLabel
                                            }
                                        }
                                        .padding(vertical = 4.dp)
                                        .testTag("updates_whats_new_toggle"),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(
                                        text = stringResource(R.string.updates_whats_new_title),
                                        style = MaterialTheme.typography.titleMedium,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                    Text(
                                        text = if (isWhatsNewExpanded) "−" else "+",
                                        style = MaterialTheme.typography.titleMedium,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                }
                                if (isWhatsNewExpanded) {
                                    Text(
                                        text = summary,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.testTag("updates_whats_new_body"),
                                    )
                                }
                            }
                        }
                    }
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
                    UpdateUiState.Idle,
                    is UpdateUiState.UpToDate,
                    is UpdateUiState.UpdateAvailable,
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
}

private fun UpdateFailureReason.messageRes(): Int = when (this) {
    UpdateFailureReason.OFFLINE -> R.string.updates_error_offline
    UpdateFailureReason.RATE_LIMITED -> R.string.updates_error_rate_limited
    UpdateFailureReason.MALFORMED -> R.string.updates_error_malformed
    UpdateFailureReason.INCOMPLETE -> R.string.updates_error_incomplete
}
