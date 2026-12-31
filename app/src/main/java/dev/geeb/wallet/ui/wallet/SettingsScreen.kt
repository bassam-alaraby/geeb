package dev.geeb.wallet.ui.wallet

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.geeb.wallet.R
import dev.geeb.wallet.data.RenameTagResult
import dev.geeb.wallet.model.AppThemeMode
import dev.geeb.wallet.model.CardFront
import dev.geeb.wallet.model.CardFrontVisibility
import dev.geeb.wallet.model.CardNetwork
import dev.geeb.wallet.model.DEFAULT_CARD_COLOR_ARGB
import dev.geeb.wallet.model.collectUniqueTags
import dev.geeb.wallet.model.countCardsWithTag
import dev.geeb.wallet.model.tagKey
import dev.geeb.wallet.security.VisibilityStatusNotice
import dev.geeb.wallet.ui.components.CardFrontView

private const val SETTINGS_NAV_DURATION_MS = 200
private val SettingsGroupShape = RoundedCornerShape(20.dp)
private val SelectorTrackShape = RoundedCornerShape(14.dp)
private val SelectorOptionShape = RoundedCornerShape(10.dp)

private enum class SettingsDestination {
    ROOT,
    CARD_VISIBILITY,
    MANAGE_TAGS,
}

private data class RenameDialogState(
    val target: String,
    val draft: String,
    val errorRes: Int? = null,
)

/**
 * Wallet settings screen.
 *
 * Keeps the root screen short and grouped into Appearance, Wallet, and About.
 * Focused sub-screens host fictitious-card visibility preview with batch verification
 * and shared tag management.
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
    onOpenSourceCode: (() -> Unit)? = null,
    installedVersion: String? = null,
    updateStatus: String? = null,
    hasUpdateIndicator: Boolean = false,
    onOpenUpdates: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val tags = remember(ownerCards) { collectUniqueTags(ownerCards) }
    var destination by remember { mutableStateOf(SettingsDestination.ROOT) }
    var renameDialog by remember { mutableStateOf<RenameDialogState?>(null) }
    var deleteTarget by remember { mutableStateOf<String?>(null) }
    var tagActionErrorRes by remember { mutableStateOf<Int?>(null) }

    fun navigateBack() {
        if (destination == SettingsDestination.ROOT) {
            onClose()
        } else {
            destination = SettingsDestination.ROOT
        }
    }

    BackHandler(onBack = ::navigateBack)

    val titleRes = when (destination) {
        SettingsDestination.ROOT -> R.string.settings_title
        SettingsDestination.CARD_VISIBILITY -> R.string.settings_visibility_title
        SettingsDestination.MANAGE_TAGS -> R.string.settings_manage_tags_title
    }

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
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                val backLabel = stringResource(R.string.action_back)
                IconButton(
                    onClick = ::navigateBack,
                    modifier = Modifier
                        .testTag("settings_back")
                        .semantics { contentDescription = backLabel },
                ) {
                    BackArrowIcon(
                        color = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier
                            .size(22.dp)
                            .clearAndSetSemantics {},
                    )
                }
                Text(
                    text = stringResource(titleRes),
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.semantics { heading() },
                )
            }

            AnimatedContent(
                targetState = destination,
                transitionSpec = {
                    val forward = targetState != SettingsDestination.ROOT
                    val enterSlide = if (forward) {
                        slideInHorizontally(tween(SETTINGS_NAV_DURATION_MS)) { it / 8 }
                    } else {
                        slideInHorizontally(tween(SETTINGS_NAV_DURATION_MS)) { -it / 8 }
                    }
                    val exitSlide = if (forward) {
                        slideOutHorizontally(tween(SETTINGS_NAV_DURATION_MS)) { -it / 8 }
                    } else {
                        slideOutHorizontally(tween(SETTINGS_NAV_DURATION_MS)) { it / 8 }
                    }
                    (fadeIn(tween(SETTINGS_NAV_DURATION_MS)) + enterSlide) togetherWith
                        (fadeOut(tween(SETTINGS_NAV_DURATION_MS)) + exitSlide)
                },
                label = "settings_destination",
                modifier = Modifier.weight(1f),
            ) { current ->
                when (current) {
                    SettingsDestination.ROOT -> SettingsRootContent(
                        tagCount = tags.size,
                        showCardVisibility = onRequestVisibilityChange != null,
                        themeMode = themeMode,
                        onThemeModeChange = onThemeModeChange,
                        onOpenVisibility = { destination = SettingsDestination.CARD_VISIBILITY },
                        onOpenTags = {
                            tagActionErrorRes = null
                            destination = SettingsDestination.MANAGE_TAGS
                        },
                        installedVersion = installedVersion,
                        updateStatus = updateStatus,
                        hasUpdateIndicator = hasUpdateIndicator,
                        onOpenUpdates = onOpenUpdates,
                        onOpenSupport = onOpenSupport,
                        onOpenSourceCode = onOpenSourceCode,
                    )

                    SettingsDestination.CARD_VISIBILITY -> CardVisibilitySubScreen(
                        savedVisibility = visibility,
                        onApplyBatch = { requested, onResult ->
                            onRequestVisibilityChange?.invoke(requested, onResult) ?: onResult(null)
                        },
                    )

                    SettingsDestination.MANAGE_TAGS -> ManageTagsSubScreen(
                        ownerCards = ownerCards,
                        tags = tags,
                        actionErrorRes = tagActionErrorRes,
                        onRequestRename = { tag ->
                            tagActionErrorRes = null
                            renameDialog = RenameDialogState(target = tag, draft = tag)
                        },
                        onRequestDelete = { tag ->
                            tagActionErrorRes = null
                            deleteTarget = tag
                        },
                    )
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
                            tagActionErrorRes = R.string.error_tag_save_failed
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
private fun SettingsRootContent(
    tagCount: Int,
    showCardVisibility: Boolean,
    themeMode: AppThemeMode,
    onThemeModeChange: ((AppThemeMode) -> Unit)?,
    onOpenVisibility: () -> Unit,
    onOpenTags: () -> Unit,
    installedVersion: String?,
    updateStatus: String?,
    hasUpdateIndicator: Boolean,
    onOpenUpdates: (() -> Unit)?,
    onOpenSupport: (() -> Unit)?,
    onOpenSourceCode: (() -> Unit)?,
) {
    val showUpdatesRow = onOpenUpdates != null || installedVersion != null
    val hasAboutRows = showUpdatesRow || onOpenSupport != null || onOpenSourceCode != null

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(top = 8.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        if (onThemeModeChange != null) {
            SettingsGroup(
                title = stringResource(R.string.settings_group_appearance),
                testTag = "settings_group_appearance",
            ) {
                InlineThemeSelector(
                    selectedMode = themeMode,
                    onSelectMode = onThemeModeChange,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp)
                        .testTag("settings_theme_section"),
                )
            }
        }

        SettingsGroup(
            title = stringResource(R.string.settings_group_wallet),
            testTag = "settings_group_wallet",
        ) {
            if (showCardVisibility) {
                SettingsActionRow(
                    title = stringResource(R.string.settings_visibility_title),
                    leadingIcon = { tint ->
                        EyeOutlineIcon(color = tint, modifier = Modifier.size(20.dp))
                    },
                    trailing = {
                        ChevronRightIcon(
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                    },
                    onClick = onOpenVisibility,
                    modifier = Modifier.testTag("settings_nav_visibility"),
                )
                SettingsDivider(modifier = Modifier.padding(horizontal = 16.dp))
            }

            val tagsAccessibility = pluralStringResource(
                R.plurals.settings_manage_tags_accessibility,
                tagCount,
                tagCount,
            )
            SettingsActionRow(
                title = stringResource(R.string.settings_manage_tags_title),
                leadingIcon = { tint ->
                    TagOutlineIcon(color = tint, modifier = Modifier.size(20.dp))
                },
                trailing = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = tagCount.toString(),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.testTag("settings_tags_count"),
                        )
                        ChevronRightIcon(
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                },
                onClick = onOpenTags,
                accessibilityDescription = tagsAccessibility,
                modifier = Modifier.testTag("settings_nav_tags"),
            )
        }

        if (hasAboutRows) {
            SettingsGroup(
                title = stringResource(R.string.settings_group_about),
                testTag = "settings_group_about",
            ) {
                var needsDivider = false

                if (showUpdatesRow) {
                    val formattedVersion = installedVersion?.let {
                        stringResource(R.string.settings_updates_version, it)
                    }
                    val updatesAvailableLabel = stringResource(R.string.settings_updates_available_description)
                    val updatesAccessibility = buildList {
                        add(stringResource(R.string.settings_updates_title))
                        formattedVersion?.let(this::add)
                        updateStatus?.takeIf { it.isNotBlank() }?.let(this::add)
                        if (hasUpdateIndicator) add(updatesAvailableLabel)
                    }.joinToString(", ")

                    SettingsActionRow(
                        title = stringResource(R.string.settings_updates_title),
                        subtitle = updateStatus?.takeIf { it.isNotBlank() },
                        leadingIcon = { tint ->
                            UpdateOutlineIcon(color = tint, modifier = Modifier.size(20.dp))
                        },
                        trailing = {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                if (hasUpdateIndicator) {
                                    Box(
                                        modifier = Modifier
                                            .size(8.dp)
                                            .clip(CircleShape)
                                            .background(MaterialTheme.colorScheme.primary)
                                            .testTag("settings_updates_indicator")
                                            .clearAndSetSemantics {},
                                    )
                                }
                                if (formattedVersion != null) {
                                    Text(
                                        text = formattedVersion,
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.testTag("settings_updates_version"),
                                    )
                                }
                                if (onOpenUpdates != null) {
                                    ChevronRightIcon(
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                        },
                        onClick = onOpenUpdates,
                        accessibilityDescription = updatesAccessibility,
                        modifier = Modifier.testTag("settings_updates_row"),
                    )
                    needsDivider = true
                }

                if (onOpenSupport != null) {
                    if (needsDivider) {
                        SettingsDivider(modifier = Modifier.padding(horizontal = 16.dp))
                    }
                    val supportAccessibility = stringResource(R.string.settings_support_accessibility)
                    Box(modifier = Modifier.testTag("settings_support_section")) {
                        SettingsActionRow(
                            title = stringResource(R.string.settings_support_title),
                            subtitle = stringResource(R.string.settings_support_subtitle),
                            leadingIcon = { tint ->
                                HeartOutlineIcon(color = tint, modifier = Modifier.size(20.dp))
                            },
                            trailing = {
                                ExternalLinkIcon(
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp),
                                )
                            },
                            onClick = onOpenSupport,
                            accessibilityDescription = supportAccessibility,
                            modifier = Modifier.testTag("support_on_paypal_button"),
                        )
                    }
                    needsDivider = true
                }

                if (onOpenSourceCode != null) {
                    if (needsDivider) {
                        SettingsDivider(modifier = Modifier.padding(horizontal = 16.dp))
                    }
                    val sourceAccessibility = stringResource(R.string.settings_source_code_accessibility)
                    SettingsActionRow(
                        title = stringResource(R.string.settings_source_code_title),
                        subtitle = stringResource(R.string.settings_source_code_subtitle),
                        leadingIcon = { tint ->
                            CodeOutlineIcon(color = tint, modifier = Modifier.size(20.dp))
                        },
                        trailing = {
                            ExternalLinkIcon(
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp),
                            )
                        },
                        onClick = onOpenSourceCode,
                        accessibilityDescription = sourceAccessibility,
                        modifier = Modifier.testTag("settings_source_code_row"),
                    )
                }
            }
        }
    }
}

@Composable
private fun CardVisibilitySubScreen(
    savedVisibility: CardFrontVisibility,
    onApplyBatch: (
        requested: CardFrontVisibility,
        onResult: (VisibilityStatusNotice?) -> Unit,
    ) -> Unit,
) {
    var draftVisibility by remember(savedVisibility) { mutableStateOf(savedVisibility) }
    var isUpdating by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<VisibilityStatusNotice?>(null) }
    val hasChanges = draftVisibility != savedVisibility

    val previewCard = CardFront(
        id = "visibility-preview",
        label = stringResource(R.string.visibility_preview_label),
        network = CardNetwork.VISA,
        colorArgb = DEFAULT_CARD_COLOR_ARGB,
        cardholderName = stringResource(R.string.visibility_preview_holder),
        tags = listOf(
            stringResource(R.string.visibility_preview_tag_primary),
            stringResource(R.string.visibility_preview_tag_secondary),
        ),
    )

    fun updateDraft(next: CardFrontVisibility) {
        if (isUpdating) return
        notice = null
        draftVisibility = next
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .testTag("settings_visibility_section"),
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(top = 8.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = stringResource(R.string.visibility_preview_caption),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
                CardFrontView(
                    card = previewCard,
                    visibility = draftVisibility,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("visibility_preview_card"),
                )
            }

            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                shape = SettingsGroupShape,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    VisibilityToggleRow(
                        label = stringResource(R.string.visibility_field_card_label),
                        checked = draftVisibility.showCardLabel,
                        enabled = !isUpdating,
                        testTag = "visibility_toggle_card_label",
                        onCheckedChange = { checked ->
                            updateDraft(draftVisibility.copy(showCardLabel = checked))
                        },
                    )
                    SettingsDivider(modifier = Modifier.padding(horizontal = 16.dp))
                    VisibilityToggleRow(
                        label = stringResource(R.string.visibility_field_network_logo),
                        checked = draftVisibility.showNetworkLogo,
                        enabled = !isUpdating,
                        testTag = "visibility_toggle_network_logo",
                        onCheckedChange = { checked ->
                            updateDraft(draftVisibility.copy(showNetworkLogo = checked))
                        },
                    )
                    SettingsDivider(modifier = Modifier.padding(horizontal = 16.dp))
                    VisibilityToggleRow(
                        label = stringResource(R.string.visibility_field_chip),
                        checked = draftVisibility.showChip,
                        enabled = !isUpdating,
                        testTag = "visibility_toggle_chip",
                        onCheckedChange = { checked ->
                            updateDraft(draftVisibility.copy(showChip = checked))
                        },
                    )
                    SettingsDivider(modifier = Modifier.padding(horizontal = 16.dp))
                    VisibilityToggleRow(
                        label = stringResource(R.string.visibility_field_tags),
                        checked = draftVisibility.showTags,
                        enabled = !isUpdating,
                        testTag = "visibility_toggle_tags",
                        onCheckedChange = { checked ->
                            updateDraft(draftVisibility.copy(showTags = checked))
                        },
                    )
                    SettingsDivider(modifier = Modifier.padding(horizontal = 16.dp))
                    VisibilityToggleRow(
                        label = stringResource(R.string.visibility_field_cardholder_name),
                        supportingText = stringResource(R.string.visibility_field_cardholder_hint),
                        checked = draftVisibility.showCardholderName,
                        enabled = !isUpdating,
                        testTag = "visibility_toggle_cardholder_name",
                        onCheckedChange = { checked ->
                            updateDraft(draftVisibility.copy(showCardholderName = checked))
                        },
                    )
                }
            }
        }

        if (notice != null || hasChanges) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.background),
            ) {
                SettingsDivider()
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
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
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            )
                        }
                    }

                    if (hasChanges) {
                        Button(
                            onClick = {
                                if (isUpdating) return@Button
                                notice = null
                                isUpdating = true
                                onApplyBatch(draftVisibility) { resultNotice ->
                                    isUpdating = false
                                    notice = resultNotice
                                }
                            },
                            enabled = !isUpdating,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary,
                            ),
                            contentPadding = PaddingValues(vertical = 14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("visibility_apply_button"),
                        ) {
                            Text(text = stringResource(R.string.action_apply_changes))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ManageTagsSubScreen(
    ownerCards: List<CardFront>,
    tags: List<String>,
    actionErrorRes: Int?,
    onRequestRename: (String) -> Unit,
    onRequestDelete: (String) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(top = 8.dp, bottom = 28.dp)
            .testTag("manage_tags_screen"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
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
                shape = SettingsGroupShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("settings_tags_empty"),
            ) {
                Text(
                    text = stringResource(R.string.settings_tags_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 20.dp),
                )
            }
        } else {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                shape = SettingsGroupShape,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    tags.forEachIndexed { index, tag ->
                        val key = tagKey(tag)
                        val count = countCardsWithTag(ownerCards, tag)
                        var menuExpanded by remember(key) { mutableStateOf(false) }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 16.dp, end = 6.dp, top = 10.dp, bottom = 10.dp)
                                .testTag("settings_tag_row_$key"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Text(
                                    text = tag,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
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

                            Box {
                                val menuLabel = stringResource(R.string.settings_tag_more_options, tag)
                                IconButton(
                                    onClick = { menuExpanded = true },
                                    modifier = Modifier
                                        .testTag("tag_menu_$key")
                                        .semantics { contentDescription = menuLabel },
                                ) {
                                    TagOverflowDotsIcon(
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier
                                            .size(18.dp)
                                            .clearAndSetSemantics {},
                                    )
                                }

                                DropdownMenu(
                                    expanded = menuExpanded,
                                    onDismissRequest = { menuExpanded = false },
                                ) {
                                    DropdownMenuItem(
                                        text = { Text(text = stringResource(R.string.action_rename)) },
                                        onClick = {
                                            menuExpanded = false
                                            onRequestRename(tag)
                                        },
                                        modifier = Modifier.testTag("rename_tag_$key"),
                                    )
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                text = stringResource(R.string.action_delete),
                                                color = MaterialTheme.colorScheme.error,
                                            )
                                        },
                                        onClick = {
                                            menuExpanded = false
                                            onRequestDelete(tag)
                                        },
                                        modifier = Modifier.testTag("delete_tag_$key"),
                                    )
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
    }
}

@Composable
private fun SettingsGroup(
    title: String,
    testTag: String,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(testTag),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .padding(horizontal = 4.dp)
                .semantics { heading() },
        )
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            shape = SettingsGroupShape,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                content = content,
            )
        }
    }
}

@Composable
private fun InlineThemeSelector(
    selectedMode: AppThemeMode,
    onSelectMode: (AppThemeMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    val options = listOf(
        AppThemeMode.SYSTEM to R.string.theme_mode_system,
        AppThemeMode.LIGHT to R.string.theme_mode_light,
        AppThemeMode.DARK to R.string.theme_mode_dark,
    )

    Row(
        modifier = modifier
            .clip(SelectorTrackShape)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .padding(4.dp)
            .selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        options.forEach { (mode, labelRes) ->
            val isSelected = mode == selectedMode
            val containerColor = if (isSelected) {
                MaterialTheme.colorScheme.primary
            } else {
                Color.Transparent
            }
            val contentColor = if (isSelected) {
                MaterialTheme.colorScheme.onPrimary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            }

            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .weight(1f)
                    .defaultMinSize(minHeight = 44.dp)
                    .clip(SelectorOptionShape)
                    .background(containerColor)
                    .selectable(
                        selected = isSelected,
                        role = Role.RadioButton,
                        onClick = { onSelectMode(mode) },
                    )
                    .padding(horizontal = 8.dp, vertical = 10.dp)
                    .testTag("theme_option_${mode.storageValue}"),
            ) {
                Text(
                    text = stringResource(labelRes),
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                    ),
                    color = contentColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

@Composable
private fun SettingsActionRow(
    title: String,
    leadingIcon: @Composable (tint: Color) -> Unit,
    trailing: @Composable () -> Unit,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    accessibilityDescription: String? = null,
) {
    val clickableModifier = if (onClick != null) {
        Modifier.clickable(role = Role.Button, onClick = onClick)
    } else {
        Modifier
    }
    val semanticsModifier = if (accessibilityDescription != null) {
        Modifier.semantics(mergeDescendants = true) {
            contentDescription = accessibilityDescription
        }
    } else {
        Modifier
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 56.dp)
            .then(clickableModifier)
            .then(semanticsModifier)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(24.dp)
                .clearAndSetSemantics {},
        ) {
            leadingIcon(MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        trailing()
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
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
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
private fun SettingsDivider(modifier: Modifier = Modifier) {
    HorizontalDivider(
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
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

@Composable
private fun BackArrowIcon(
    color: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val stroke = 2.dp.toPx()
        val cy = size.height / 2f
        val left = size.width * 0.2f
        val right = size.width * 0.82f
        drawLine(
            color = color,
            start = Offset(right, cy),
            end = Offset(left, cy),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
        val path = Path().apply {
            moveTo(size.width * 0.45f, size.height * 0.24f)
            lineTo(left, cy)
            lineTo(size.width * 0.45f, size.height * 0.76f)
        }
        drawPath(
            path = path,
            color = color,
            style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}

@Composable
private fun ChevronRightIcon(
    color: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.clearAndSetSemantics {}) {
        val stroke = 1.9.dp.toPx()
        val path = Path().apply {
            moveTo(size.width * 0.36f, size.height * 0.22f)
            lineTo(size.width * 0.66f, size.height * 0.50f)
            lineTo(size.width * 0.36f, size.height * 0.78f)
        }
        drawPath(
            path = path,
            color = color,
            style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}

@Composable
private fun ExternalLinkIcon(
    color: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.clearAndSetSemantics {}) {
        val stroke = 1.8.dp.toPx()
        val path = Path().apply {
            moveTo(size.width * 0.34f, size.height * 0.66f)
            lineTo(size.width * 0.76f, size.height * 0.24f)
            moveTo(size.width * 0.46f, size.height * 0.24f)
            lineTo(size.width * 0.76f, size.height * 0.24f)
            lineTo(size.width * 0.76f, size.height * 0.54f)
        }
        drawPath(
            path = path,
            color = color,
            style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
        val box = Path().apply {
            moveTo(size.width * 0.42f, size.height * 0.24f)
            lineTo(size.width * 0.22f, size.height * 0.24f)
            lineTo(size.width * 0.22f, size.height * 0.78f)
            lineTo(size.width * 0.76f, size.height * 0.78f)
            lineTo(size.width * 0.76f, size.height * 0.58f)
        }
        drawPath(
            path = box,
            color = color,
            style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}

@Composable
private fun EyeOutlineIcon(
    color: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val stroke = 1.8.dp.toPx()
        val w = size.width
        val h = size.height
        val path = Path().apply {
            moveTo(w * 0.1f, h * 0.5f)
            cubicTo(w * 0.26f, h * 0.22f, w * 0.74f, h * 0.22f, w * 0.9f, h * 0.5f)
            cubicTo(w * 0.74f, h * 0.78f, w * 0.26f, h * 0.78f, w * 0.1f, h * 0.5f)
        }
        drawPath(
            path = path,
            color = color,
            style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
        drawCircle(
            color = color,
            radius = w * 0.13f,
            center = Offset(w * 0.5f, h * 0.5f),
            style = Stroke(width = stroke),
        )
    }
}

@Composable
private fun TagOutlineIcon(
    color: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val stroke = 1.8.dp.toPx()
        val w = size.width
        val h = size.height
        val path = Path().apply {
            moveTo(w * 0.16f, h * 0.16f)
            lineTo(w * 0.50f, h * 0.16f)
            lineTo(w * 0.86f, h * 0.52f)
            lineTo(w * 0.52f, h * 0.86f)
            lineTo(w * 0.16f, h * 0.50f)
            close()
        }
        drawPath(
            path = path,
            color = color,
            style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
        drawCircle(
            color = color,
            radius = w * 0.065f,
            center = Offset(w * 0.34f, h * 0.34f),
        )
    }
}

@Composable
private fun UpdateOutlineIcon(
    color: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val stroke = 1.8.dp.toPx()
        val w = size.width
        val h = size.height
        drawRoundRect(
            color = color,
            topLeft = Offset(w * 0.16f, h * 0.66f),
            size = Size(w * 0.68f, h * 0.18f),
            cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx()),
            style = Stroke(width = stroke),
        )
        val arrow = Path().apply {
            moveTo(w * 0.5f, h * 0.14f)
            lineTo(w * 0.5f, h * 0.56f)
            moveTo(w * 0.33f, h * 0.40f)
            lineTo(w * 0.5f, h * 0.56f)
            lineTo(w * 0.67f, h * 0.40f)
        }
        drawPath(
            path = arrow,
            color = color,
            style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}

@Composable
private fun HeartOutlineIcon(
    color: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val stroke = 1.8.dp.toPx()
        val w = size.width
        val h = size.height
        val path = Path().apply {
            moveTo(w * 0.5f, h * 0.80f)
            cubicTo(w * 0.16f, h * 0.56f, w * 0.12f, h * 0.24f, w * 0.34f, h * 0.22f)
            cubicTo(w * 0.44f, h * 0.21f, w * 0.5f, h * 0.30f, w * 0.5f, h * 0.34f)
            cubicTo(w * 0.5f, h * 0.30f, w * 0.56f, h * 0.21f, w * 0.66f, h * 0.22f)
            cubicTo(w * 0.88f, h * 0.24f, w * 0.84f, h * 0.56f, w * 0.5f, h * 0.80f)
        }
        drawPath(
            path = path,
            color = color,
            style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}

@Composable
private fun CodeOutlineIcon(
    color: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val stroke = 1.8.dp.toPx()
        val w = size.width
        val h = size.height
        val path = Path().apply {
            moveTo(w * 0.34f, h * 0.30f)
            lineTo(w * 0.14f, h * 0.50f)
            lineTo(w * 0.34f, h * 0.70f)
            moveTo(w * 0.66f, h * 0.30f)
            lineTo(w * 0.86f, h * 0.50f)
            lineTo(w * 0.66f, h * 0.70f)
        }
        drawPath(
            path = path,
            color = color,
            style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}

@Composable
private fun TagOverflowDotsIcon(
    color: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val radius = 1.6.dp.toPx()
        val cx = size.width / 2f
        val cy = size.height / 2f
        val spacing = 5.dp.toPx()
        drawCircle(color = color, radius = radius, center = Offset(cx, cy - spacing))
        drawCircle(color = color, radius = radius, center = Offset(cx, cy))
        drawCircle(color = color, radius = radius, center = Offset(cx, cy + spacing))
    }
}
