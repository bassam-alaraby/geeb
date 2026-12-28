package dev.geeb.wallet.ui.wallet

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.geeb.wallet.R
import dev.geeb.wallet.data.RenameTagResult
import dev.geeb.wallet.model.CardFront
import dev.geeb.wallet.model.collectUniqueTags
import dev.geeb.wallet.model.countCardsWithTag
import dev.geeb.wallet.model.tagKey

/**
 * Wallet settings screen. Currently hosts shared tag management (rename and delete)
 * without touching encrypted payment details.
 */
@Composable
fun SettingsScreen(
    ownerCards: List<CardFront>,
    onRenameTag: (oldName: String, newName: String) -> RenameTagResult,
    onDeleteTag: (tagName: String) -> Boolean,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tags = remember(ownerCards) { collectUniqueTags(ownerCards) }
    var renameTarget by remember { mutableStateOf<String?>(null) }
    var renameDraft by remember { mutableStateOf("") }
    var renameErrorRes by remember { mutableStateOf<Int?>(null) }
    var deleteTarget by remember { mutableStateOf<String?>(null) }
    var actionErrorRes by remember { mutableStateOf<Int?>(null) }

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
                                                renameTarget = tag
                                                renameDraft = tag
                                                renameErrorRes = null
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
                                    HorizontalDivider(
                                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
                                        modifier = Modifier.padding(horizontal = 16.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    renameTarget?.let { currentTag ->
        AlertDialog(
            onDismissRequest = {
                renameTarget = null
                renameErrorRes = null
            },
            title = {
                Text(text = stringResource(R.string.rename_tag_dialog_title))
            },
            text = {
                OutlinedTextField(
                    value = renameDraft,
                    onValueChange = {
                        renameDraft = it
                        renameErrorRes = null
                    },
                    label = { Text(stringResource(R.string.rename_tag_field_label)) },
                    singleLine = true,
                    isError = renameErrorRes != null,
                    supportingText = renameErrorRes?.let { errorRes ->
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
                            onRenameTag(currentTag, renameDraft)
                        } catch (_: Throwable) {
                            renameErrorRes = R.string.error_tag_save_failed
                            return@TextButton
                        }
                        when (result) {
                            is RenameTagResult.Renamed -> {
                                renameTarget = null
                                renameErrorRes = null
                            }

                            RenameTagResult.InvalidName -> {
                                renameErrorRes = R.string.error_tag_name_required
                            }

                            RenameTagResult.DuplicateName -> {
                                renameErrorRes = R.string.error_tag_name_duplicate
                            }

                            RenameTagResult.NotFound -> {
                                renameErrorRes = R.string.error_tag_missing
                            }
                        }
                    },
                    modifier = Modifier.testTag("rename_tag_confirm"),
                ) {
                    Text(text = stringResource(R.string.action_rename))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        renameTarget = null
                        renameErrorRes = null
                    },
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
