package dev.geeb.wallet.ui.wallet

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.geeb.wallet.R
import dev.geeb.wallet.data.RenameTagResult
import dev.geeb.wallet.model.AppThemeMode
import dev.geeb.wallet.model.CardFront
import dev.geeb.wallet.model.CardFrontVisibility
import dev.geeb.wallet.model.collectUniqueTags
import dev.geeb.wallet.model.countCardsWithTag
import dev.geeb.wallet.model.tagKey
import dev.geeb.wallet.security.VisibilityStatusNotice
import dev.geeb.wallet.update.AppVersion
import dev.geeb.wallet.update.UpdateUiState

private data class RenameDialogState(
    val target: String,
    val draft: String,
    val errorRes: Int? = null,
)

/**
 * Wallet settings screen. Hosts auth-gated card front visibility settings and shared tag
 * management (rename and delete).
 */
@Composable
fun SettingsScreen(
    ownerCards: List<CardFront>,
    onRenameTag: (oldName: String, newName: String) -> RenameTagResult,
    onDeleteTag: (tagName: String) -> Boolean,
    onClose: () -> Unit,
    visibility: CardFrontVisibility = CardFrontVisibility(),
    onRequestVisibilityChange: ((
        requested: CardFrontVisibility,
        onResult: (VisibilityStatusNotice?) -> Unit,
    ) -> Unit)? = null,
    themeMode: AppThemeMode = AppThemeMode.SYSTEM,
    onThemeModeChange: ((AppThemeMode) -> Unit)? = null,
    onOpenSupport: (() -> Unit)? = null,
    installedVersion: AppVersion? = null,
    updateState: UpdateUiState = UpdateUiState.Idle,
    onCheckForUpdates: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val tags = remember(ownerCards) { collectUniqueTags(ownerCards) }
    var renameDialog by remember { mutableStateOf<RenameDialogState?>(null) }
    var deleteTarget by remember { mutableStateOf<String?>(null) }
    var actionErrorRes by remember { mutableStateOf<Int?>(null) }
    var visibilityNotice by remember { mutableStateOf<VisibilityStatusNotice?>(null) }
    var isUpdatingVisibility by remember { mutableStateOf(false) }
    var isUpdatesOpen by remember { mutableStateOf(false) }

    if (isUpdatesOpen && installedVersion != null && onCheckForUpdates != null) {
        UpdatesScreen(
            installedVersion = installedVersion,
            updateState = updateState,
            onCheckForUpdates = onCheckForUpdates,
            onClose = { isUpdatesOpen = false },
            modifier = modifier,
        )
        return
    }

    BackHandler(onBack = onClose)

    Surface(
        color = MaterialTheme.colorScheme.background,
        modifier = modifier
            .fillMaxSize()
            .testTag("settings_screen"),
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
                    modifier = Modifier.testTag("settings_back"),
                ) {
                    Text(text = stringResource(R.string.action_back))
                }
                Text(
                    text = stringResource(R.string.settings_title),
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
                    .padding(top = 8.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (onRequestVisibilityChange != null) {
                    CardVisibilitySection(
                        visibility = visibility,
                        isUpdating = isUpdatingVisibility,
                        notice = visibilityNotice,
                        onToggle = { requested ->
                            if (isUpdatingVisibility) return@CardVisibilitySection
                            visibilityNotice = null
                            isUpdatingVisibility = true
                            onRequestVisibilityChange(requested) { notice ->
                                isUpdatingVisibility = false
                                visibilityNotice = notice
                            }
                        },
                    )
                    SettingsSectionDivider()
                }

                Text(
                    text = stringResource(R.string.settings_tags_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Text(
                    text = stringResource(R.string.settings_tags_description),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                actionErrorRes?.let { errorRes ->
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_error_banner"),
                    ) {
                        Text(
                            text = stringResource(errorRes),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        )
                    }
                }

                if (tags.isEmpty()) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_tags_empty"),
                    ) {
                        Text(
                            text = stringResource(R.string.settings_tags_empty),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 18.dp),
                        )
                    }
                } else {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        shape = MaterialTheme.shapes.large,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            tags.forEachIndexed { index, tag ->
                                val key = tagKey(tag)
                                val count = countCardsWithTag(ownerCards, tag)
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 12.dp)
                                        .testTag("settings_tag_row_$key"),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = tag,
                                            style = MaterialTheme.typography.titleMedium,
                                            color = MaterialTheme.colorScheme.onSurface,
                                        )
                                        Text(
                                            text = pluralStringResource(
                                                R.plurals.settings_tag_card_count,
                                                count,
                                                count,
                                            ),
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        TextButton(
                                            onClick = {
                                                actionErrorRes = null
                                                renameDialog = RenameDialogState(target = tag, draft = tag)
                                            },
                                            modifier = Modifier.testTag("rename_tag_$key"),
                                        ) {
                                            Text(text = stringResource(R.string.action_rename))
                                        }
                                        TextButton(
                                            onClick = {
                                                actionErrorRes = null
                                                deleteTarget = tag
                                            },
                                            colors = ButtonDefaults.textButtonColors(
                                                contentColor = MaterialTheme.colorScheme.error,
                                            ),
                                            modifier = Modifier.testTag("delete_tag_$key"),
                                        ) {
                                            Text(text = stringResource(R.string.action_delete))
                                        }
                                    }
                                }
                                if (index < tags.lastIndex) {
                                    SettingsDivider(modifier = Modifier.padding(horizontal = 16.dp))
                                }
                            }
                        }
                    }
                }

                if (onThemeModeChange != null) {
                    SettingsSectionDivider()
                    ThemeSettingsSection(
                        selectedMode = themeMode,
                        onSelectMode = onThemeModeChange,
                    )
                }

                if (onOpenSupport != null) {
                    SettingsSectionDivider()
                    SupportSettingsSection(onOpenSupport = onOpenSupport)
                }

                if (installedVersion != null && onCheckForUpdates != null) {
                    SettingsSectionDivider()
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        shape = MaterialTheme.shapes.large,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_updates_section"),
                    ) {
                        SettingsUpdatesEntry(
                            installedVersion = installedVersion,
                            updateState = updateState,
                            onClick = { isUpdatesOpen = true },
                        )
                    }
                }
            }
        }
    }

    renameDialog?.let { dialog ->
        AlertDialog(
            onDismissRequest = { renameDialog = null },
            title = {
                Text(text = stringResource(R.string.rename_tag_dialog_title))
            },
            text = {
                OutlinedTextField(
                    value = dialog.draft,
                    onValueChange = { value ->
                        renameDialog = dialog.copy(draft = value, errorRes = null)
                    },
                    label = { Text(stringResource(R.string.rename_tag_field_label)) },
                    singleLine = true,
                    isError = dialog.errorRes != null,
                    supportingText = dialog.errorRes?.let { errorRes ->
                        { Text(stringResource(errorRes)) }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("rename_tag_input"),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val result = try {
                            onRenameTag(dialog.target, dialog.draft)
                        } catch (_: Throwable) {
                            renameDialog = dialog.copy(errorRes = R.string.error_tag_save_failed)
                            return@TextButton
                        }
                        renameDialog = when (result) {
                            is RenameTagResult.Renamed -> null
                            RenameTagResult.InvalidName -> dialog.copy(errorRes = R.string.error_tag_name_required)
                            RenameTagResult.DuplicateName -> dialog.copy(errorRes = R.string.error_tag_name_duplicate)
                            RenameTagResult.NotFound -> dialog.copy(errorRes = R.string.error_tag_missing)
                        }
                    },
                    modifier = Modifier.testTag("rename_tag_confirm"),
                ) {
                    Text(text = stringResource(R.string.action_rename))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { renameDialog = null },
                    modifier = Modifier.testTag("rename_tag_cancel"),
                ) {
                    Text(text = stringResource(R.string.action_cancel))
                }
            },
            modifier = Modifier.testTag("rename_tag_dialog"),
        )
    }

    deleteTarget?.let { targetTag ->
        val count = countCardsWithTag(ownerCards, targetTag)
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = {
                Text(text = stringResource(R.string.delete_tag_dialog_title, targetTag))
            },
            text = {
                Text(
                    text = pluralStringResource(
                        R.plurals.delete_tag_dialog_body,
                        count,
                        targetTag,
                        count,
                    ),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        try {
                            onDeleteTag(targetTag)
                            deleteTarget = null
                        } catch (_: Throwable) {
                            deleteTarget = null
                            actionErrorRes = R.string.error_tag_save_failed
                        }
                    },
                    colors = ButtonDefaults.textButtonColors(
                        contentColor = MaterialTheme.colorScheme.error,
                    ),
                    modifier = Modifier.testTag("delete_tag_confirm"),
                ) {
                    Text(text = stringResource(R.string.action_delete))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { deleteTarget = null },
                    modifier = Modifier.testTag("delete_tag_cancel"),
                ) {
                    Text(text = stringResource(R.string.action_cancel))
                }
            },
            modifier = Modifier.testTag("delete_tag_dialog"),
        )
    }
}

@Composable
private fun CardVisibilitySection(
    visibility: CardFrontVisibility,
    isUpdating: Boolean,
    notice: VisibilityStatusNotice?,
    onToggle: (CardFrontVisibility) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("settings_visibility_section"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = stringResource(R.string.settings_visibility_title),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onBackground,
        )
        Text(
            text = stringResource(R.string.settings_visibility_description),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        notice?.let { currentNotice ->
            Surface(
                color = MaterialTheme.colorScheme.errorContainer,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("settings_visibility_notice"),
            ) {
                Text(
                    text = stringResource(currentNotice.messageRes()),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                )
            }
        }

        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            shape = MaterialTheme.shapes.large,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                VisibilityToggleRow(
                    label = stringResource(R.string.visibility_field_card_label),
                    checked = visibility.showCardLabel,
                    enabled = !isUpdating,
                    testTag = "visibility_toggle_card_label",
                    onCheckedChange = { checked -> onToggle(visibility.copy(showCardLabel = checked)) },
                )
                SettingsDivider(modifier = Modifier.padding(horizontal = 16.dp))
                VisibilityToggleRow(
                    label = stringResource(R.string.visibility_field_network_logo),
                    checked = visibility.showNetworkLogo,
                    enabled = !isUpdating,
                    testTag = "visibility_toggle_network_logo",
                    onCheckedChange = { checked -> onToggle(visibility.copy(showNetworkLogo = checked)) },
                )
                SettingsDivider(modifier = Modifier.padding(horizontal = 16.dp))
                VisibilityToggleRow(
                    label = stringResource(R.string.visibility_field_chip),
                    checked = visibility.showChip,
                    enabled = !isUpdating,
                    testTag = "visibility_toggle_chip",
                    onCheckedChange = { checked -> onToggle(visibility.copy(showChip = checked)) },
                )
                SettingsDivider(modifier = Modifier.padding(horizontal = 16.dp))
                VisibilityToggleRow(
                    label = stringResource(R.string.visibility_field_tags),
                    checked = visibility.showTags,
                    enabled = !isUpdating,
                    testTag = "visibility_toggle_tags",
                    onCheckedChange = { checked -> onToggle(visibility.copy(showTags = checked)) },
                )
                SettingsDivider(modifier = Modifier.padding(horizontal = 16.dp))
                VisibilityToggleRow(
                    label = stringResource(R.string.visibility_field_cardholder_name),
                    supportingText = stringResource(R.string.visibility_field_cardholder_hint),
                    checked = visibility.showCardholderName,
                    enabled = !isUpdating,
                    testTag = "visibility_toggle_cardholder_name",
                    onCheckedChange = { checked -> onToggle(visibility.copy(showCardholderName = checked)) },
                )
            }
        }
    }
}

@Composable
private fun ThemeSettingsSection(
    selectedMode: AppThemeMode,
    onSelectMode: (AppThemeMode) -> Unit,
) {
    val options = listOf(
        Triple(AppThemeMode.SYSTEM, R.string.theme_mode_system, R.string.theme_mode_system_description),
        Triple(AppThemeMode.LIGHT, R.string.theme_mode_light, R.string.theme_mode_light_description),
        Triple(AppThemeMode.DARK, R.string.theme_mode_dark, R.string.theme_mode_dark_description),
    )

    Column(
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("settings_theme_section"),
    ) {
        Text(
            text = stringResource(R.string.settings_theme_title),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onBackground,
        )
        Text(
            text = stringResource(R.string.settings_theme_description),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            shape = MaterialTheme.shapes.large,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .selectableGroup(),
            ) {
                options.forEachIndexed { index, (mode, titleRes, descriptionRes) ->
                    val isSelected = mode == selectedMode
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .selectable(
                                selected = isSelected,
                                role = Role.RadioButton,
                                onClick = { onSelectMode(mode) },
                            )
                            .padding(horizontal = 16.dp, vertical = 14.dp)
                            .testTag("theme_option_${mode.storageValue}"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        RadioButton(
                            selected = isSelected,
                            onClick = null,
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(titleRes),
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = stringResource(descriptionRes),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    if (index < options.lastIndex) {
                        SettingsDivider(modifier = Modifier.padding(horizontal = 16.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun SupportSettingsSection(
    onOpenSupport: () -> Unit,
) {
    val supportLabel = stringResource(R.string.action_support_paypal)
    Column(
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("settings_support_section"),
    ) {
        Text(
            text = stringResource(R.string.settings_support_title),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onBackground,
        )
        Text(
            text = stringResource(R.string.settings_support_description),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Button(
            onClick = onOpenSupport,
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
            ),
            modifier = Modifier
                .testTag("support_on_paypal_button")
                .semantics { contentDescription = supportLabel },
        ) {
            Text(text = supportLabel)
        }
    }
}

@Composable
private fun VisibilityToggleRow(
    label: String,
    checked: Boolean,
    enabled: Boolean,
    testTag: String,
    onCheckedChange: (Boolean) -> Unit,
    supportingText: String? = null,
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
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            if (supportingText != null) {
                Text(
                    text = supportingText,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Switch(
            checked = checked,
            onCheckedChange = null,
            enabled = enabled,
        )
    }
}

@Composable
private fun SettingsSectionDivider() {
    Spacer(Modifier.height(8.dp))
    SettingsDivider()
    Spacer(Modifier.height(4.dp))
}

@Composable
private fun SettingsDivider(modifier: Modifier = Modifier) {
    HorizontalDivider(
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
        modifier = modifier,
    )
}

private fun VisibilityStatusNotice.messageRes(): Int = when (this) {
    VisibilityStatusNotice.AUTH_CANCELLED -> R.string.visibility_notice_cancelled
    VisibilityStatusNotice.AUTH_FAILED -> R.string.visibility_notice_failed
    VisibilityStatusNotice.SECURE_AUTH_UNAVAILABLE -> R.string.visibility_notice_auth_unavailable
    VisibilityStatusNotice.KEY_INVALIDATED -> R.string.visibility_notice_key_invalidated
    VisibilityStatusNotice.KEY_UNAVAILABLE -> R.string.visibility_notice_key_unavailable
    VisibilityStatusNotice.DATA_ERROR -> R.string.visibility_notice_data_error
}
