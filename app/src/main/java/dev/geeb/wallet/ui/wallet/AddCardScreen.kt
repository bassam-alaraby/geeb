package dev.geeb.wallet.ui.wallet

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import dev.geeb.wallet.R
import dev.geeb.wallet.data.WalletStorageException
import dev.geeb.wallet.model.CardFront
import dev.geeb.wallet.model.CardFrontVisibility
import dev.geeb.wallet.model.CardNetwork
import dev.geeb.wallet.model.CardValidationError
import dev.geeb.wallet.model.CardValidationResult
import dev.geeb.wallet.model.DEFAULT_CARD_COLOR_ARGB
import dev.geeb.wallet.model.NewCardInput
import dev.geeb.wallet.model.detectCardNetwork
import dev.geeb.wallet.model.normalizeTagList
import dev.geeb.wallet.model.parseTagDraft
import dev.geeb.wallet.model.tagKey
import dev.geeb.wallet.model.validateNewCardInput
import dev.geeb.wallet.ui.components.CARD_COLOR_PRESETS
import dev.geeb.wallet.ui.components.CardFrontView
import dev.geeb.wallet.ui.components.CardHsv
import dev.geeb.wallet.ui.components.cardPaletteFor
import dev.geeb.wallet.ui.components.formatHexColor
import dev.geeb.wallet.ui.components.hsvToColorArgb
import dev.geeb.wallet.ui.components.normalizeCardColorArgb
import dev.geeb.wallet.ui.components.parseHexColorInput
import dev.geeb.wallet.ui.components.rgbToHsv
import kotlin.math.roundToInt

private const val MAX_NUMBER_DIGITS = 19
private const val MAX_EXPIRY_DIGITS = 4
private const val MAX_CVV_DIGITS = 4

/**
 * Manual card entry screen with live front preview.
 * Keeps entered sensitive values strictly in ephemeral remember state (never rememberSaveable).
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AddCardScreen(
    onSaveCard: (NewCardInput) -> Unit,
    onClose: () -> Unit,
    initialInput: NewCardInput? = null,
    existingTags: List<String> = emptyList(),
    visibility: CardFrontVisibility = CardFrontVisibility(),
    modifier: Modifier = Modifier,
) {
    var label by remember(initialInput) { mutableStateOf(initialInput?.label.orEmpty()) }
    var numberDigits by remember(initialInput) { mutableStateOf(initialInput?.number.orEmpty()) }
    var expiryDigits by remember(initialInput) {
        mutableStateOf(
            initialInput?.let { "%02d%02d".format(it.expiryMonth, it.expiryYear) }.orEmpty(),
        )
    }
    var cardholderName by remember(initialInput) { mutableStateOf(initialInput?.cardholderName.orEmpty()) }
    var cvvDigits by remember(initialInput) { mutableStateOf(initialInput?.cvv.orEmpty()) }
    var tagDraft by remember { mutableStateOf("") }
    var selectedTags by remember(initialInput) { mutableStateOf(initialInput?.tags.orEmpty()) }
    var createdTags by remember { mutableStateOf<List<String>>(emptyList()) }
    var selectedNetwork by remember(initialInput) {
        mutableStateOf(initialInput?.network ?: CardNetwork.OTHER)
    }
    var isNetworkManuallyOverridden by remember(initialInput) {
        val detectedNetwork = initialInput?.let { detectCardNetwork(it.number) }
        mutableStateOf(
            initialInput != null && detectedNetwork != null && detectedNetwork != initialInput.network,
        )
    }
    var networkMenuExpanded by remember { mutableStateOf(false) }
    var validationErrors by remember { mutableStateOf<Set<CardValidationError>>(emptySet()) }
    var saveErrorRes by remember { mutableStateOf<Int?>(null) }
    val initialColorArgb = remember(initialInput) {
        normalizeCardColorArgb(initialInput?.colorArgb ?: DEFAULT_CARD_COLOR_ARGB)
    }
    val initialIsCustomColor = remember(initialColorArgb) {
        CARD_COLOR_PRESETS.none { it.colorArgb == initialColorArgb }
    }
    var cardColorArgb by remember(initialInput) { mutableStateOf(initialColorArgb) }
    var cardHsv by remember(initialInput) { mutableStateOf(rgbToHsv(initialColorArgb)) }
    var hexDraft by remember(initialInput) { mutableStateOf(formatHexColor(initialColorArgb)) }
    var isHexInvalid by remember(initialInput) { mutableStateOf(false) }
    var isCustomPickerExpanded by remember(initialInput) { mutableStateOf(initialIsCustomColor) }

    fun applyColor(colorArgb: Long, syncHex: Boolean = true) {
        val normalized = normalizeCardColorArgb(colorArgb)
        cardColorArgb = normalized
        cardHsv = rgbToHsv(normalized)
        if (syncHex) {
            hexDraft = formatHexColor(normalized)
            isHexInvalid = false
            if (saveErrorRes == R.string.error_card_color_save_invalid) {
                saveErrorRes = null
            }
        }
    }

    fun applyHsv(next: CardHsv) {
        cardHsv = next
        val normalized = hsvToColorArgb(next.hue, next.saturation, next.value)
        cardColorArgb = normalized
        hexDraft = formatHexColor(normalized)
        isHexInvalid = false
        if (saveErrorRes == R.string.error_card_color_save_invalid) {
            saveErrorRes = null
        }
    }

    fun onHexDraftChange(raw: String) {
        val trimmed = raw.take(8)
        hexDraft = trimmed
        val parsed = parseHexColorInput(trimmed)
        if (parsed != null) {
            isHexInvalid = false
            if (saveErrorRes == R.string.error_card_color_save_invalid) {
                saveErrorRes = null
            }
            applyColor(parsed, syncHex = false)
        } else {
            isHexInvalid = true
        }
    }

    val availableTagOptions = remember(existingTags, createdTags) {
        normalizeTagList(existingTags + createdTags)
    }
    val parsedDraftTags = remember(tagDraft, availableTagOptions) {
        parseTagDraft(tagDraft, existingTags = availableTagOptions)
    }

    fun toggleTag(tag: String) {
        val key = tagKey(tag)
        val alreadySelected = selectedTags.any { tagKey(it) == key }
        selectedTags = if (alreadySelected) {
            selectedTags.filterNot { tagKey(it) == key }
        } else {
            normalizeTagList(selectedTags + tag, existingTags = availableTagOptions)
        }
    }

    fun addDraftTag() {
        if (parsedDraftTags.isEmpty()) {
            tagDraft = ""
            return
        }
        val nextAvailable = normalizeTagList(availableTagOptions + parsedDraftTags)
        val existingKeys = availableTagOptions.mapTo(mutableSetOf(), ::tagKey)
        val newTags = parsedDraftTags.filter { tagKey(it) !in existingKeys }
        if (newTags.isNotEmpty()) {
            createdTags = normalizeTagList(createdTags + newTags, existingTags = existingTags)
        }
        selectedTags = normalizeTagList(selectedTags + parsedDraftTags, existingTags = nextAvailable)
        tagDraft = ""
    }

    val formattedExpiryInput = formatExpiryInput(expiryDigits)
    val suggestedNetwork = detectCardNetwork(numberDigits)
    val effectiveTags = remember(selectedTags, parsedDraftTags, availableTagOptions) {
        normalizeTagList(
            rawTags = selectedTags + parsedDraftTags,
            existingTags = availableTagOptions,
        )
    }

    fun submit() {
        saveErrorRes = null
        val result = validateNewCardInput(
            rawLabel = label,
            rawNumber = numberDigits,
            rawExpiry = formattedExpiryInput,
            rawCardholderName = cardholderName,
            rawCvv = cvvDigits,
            network = selectedNetwork,
            rawTags = effectiveTags,
            colorArgb = cardColorArgb,
        )
        when (result) {
            is CardValidationResult.Invalid -> {
                validationErrors = result.errors
            }

            is CardValidationResult.Valid -> {
                validationErrors = emptySet()
                if (isHexInvalid) {
                    saveErrorRes = R.string.error_card_color_save_invalid
                    return
                }
                try {
                    onSaveCard(result.input)
                    label = ""
                    numberDigits = ""
                    expiryDigits = ""
                    cardholderName = ""
                    cvvDigits = ""
                    tagDraft = ""
                    selectedTags = emptyList()
                    createdTags = emptyList()
                    selectedNetwork = CardNetwork.OTHER
                    isNetworkManuallyOverridden = false
                    networkMenuExpanded = false
                    applyColor(DEFAULT_CARD_COLOR_ARGB)
                    isCustomPickerExpanded = false
                } catch (_: WalletStorageException.SecureAuthUnavailable) {
                    saveErrorRes = R.string.error_secure_auth_required
                } catch (_: Throwable) {
                    saveErrorRes = R.string.error_storage_unavailable
                }
            }
        }
    }

    BackHandler(onBack = onClose)

    val previewCard = CardFront(
        id = "preview",
        label = label.trim().ifEmpty { stringResource(R.string.add_card_preview_fallback) },
        network = selectedNetwork,
        colorArgb = cardColorArgb,
        cardholderName = cardholderName.trim().ifEmpty { null },
        tags = effectiveTags,
    )

    Surface(
        color = MaterialTheme.colorScheme.background,
        modifier = modifier.fillMaxSize(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .imePadding(),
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
                    modifier = Modifier.testTag("add_card_cancel"),
                ) {
                    Text(text = stringResource(R.string.action_cancel))
                }
                Text(
                    text = stringResource(
                        if (initialInput != null) R.string.edit_card_title else R.string.add_card_title,
                    ),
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
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                CardFrontView(
                    card = previewCard,
                    visibility = visibility,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("add_card_preview"),
                )

                OutlinedTextField(
                    value = label,
                    onValueChange = {
                        label = it
                        if (CardValidationError.LABEL_REQUIRED in validationErrors) {
                            validationErrors = validationErrors - CardValidationError.LABEL_REQUIRED
                        }
                    },
                    label = { Text(stringResource(R.string.field_card_label)) },
                    placeholder = { Text(stringResource(R.string.field_card_label_placeholder)) },
                    isError = CardValidationError.LABEL_REQUIRED in validationErrors,
                    supportingText = if (CardValidationError.LABEL_REQUIRED in validationErrors) {
                        { Text(stringResource(R.string.error_label_required)) }
                    } else {
                        null
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Words,
                        autoCorrectEnabled = false,
                        imeAction = ImeAction.Next,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("input_card_label"),
                )

                CardColorPickerSection(
                    selectedColorArgb = cardColorArgb,
                    hsv = cardHsv,
                    hexDraft = hexDraft,
                    isHexInvalid = isHexInvalid,
                    isCustomExpanded = isCustomPickerExpanded,
                    onSelectPreset = { presetColor ->
                        applyColor(presetColor)
                        isCustomPickerExpanded = false
                    },
                    onToggleCustom = {
                        if (isCustomPickerExpanded) {
                            hexDraft = formatHexColor(cardColorArgb)
                            isHexInvalid = false
                            if (saveErrorRes == R.string.error_card_color_save_invalid) {
                                saveErrorRes = null
                            }
                        }
                        isCustomPickerExpanded = !isCustomPickerExpanded
                    },
                    onHsvChange = ::applyHsv,
                    onHexChange = ::onHexDraftChange,
                )

                OutlinedTextField(
                    value = numberDigits,
                    onValueChange = { raw ->
                        val digitsOnly = raw.filter { it in '0'..'9' }.take(MAX_NUMBER_DIGITS)
                        numberDigits = digitsOnly
                        if (!isNetworkManuallyOverridden) {
                            selectedNetwork = detectCardNetwork(digitsOnly) ?: CardNetwork.OTHER
                        }
                        if (CardValidationError.NUMBER_INVALID in validationErrors) {
                            validationErrors = validationErrors - CardValidationError.NUMBER_INVALID
                        }
                    },
                    label = { Text(stringResource(R.string.field_card_number)) },
                    isError = CardValidationError.NUMBER_INVALID in validationErrors,
                    supportingText = {
                        when {
                            CardValidationError.NUMBER_INVALID in validationErrors -> {
                                Text(stringResource(R.string.error_number_invalid))
                            }
                            numberDigits.isEmpty() -> {
                                Text(stringResource(R.string.field_card_number_helper))
                            }
                            numberDigits.length >= MAX_NUMBER_DIGITS -> {
                                Text(stringResource(R.string.field_card_number_max, numberDigits.length))
                            }
                            else -> {
                                Text(stringResource(R.string.field_card_number_count, numberDigits.length))
                            }
                        }
                    },
                    singleLine = true,
                    visualTransformation = CardNumberGroupingTransformation,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Number,
                        autoCorrectEnabled = false,
                        imeAction = ImeAction.Next,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("input_card_number"),
                )

                ExposedDropdownMenuBox(
                    expanded = networkMenuExpanded,
                    onExpandedChange = { networkMenuExpanded = it },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    OutlinedTextField(
                        value = selectedNetwork.displayName,
                        onValueChange = {},
                        readOnly = true,
                        singleLine = true,
                        label = { Text(stringResource(R.string.field_card_network)) },
                        supportingText = {
                            Text(
                                text = stringResource(
                                    when {
                                        isNetworkManuallyOverridden -> R.string.field_card_network_manual
                                        suggestedNetwork != null -> R.string.field_card_network_suggested
                                        else -> R.string.field_card_network_helper
                                    },
                                ),
                            )
                        },
                        trailingIcon = {
                            ExposedDropdownMenuDefaults.TrailingIcon(expanded = networkMenuExpanded)
                        },
                        colors = ExposedDropdownMenuDefaults.outlinedTextFieldColors(),
                        modifier = Modifier
                            .fillMaxWidth()
                            .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable)
                            .testTag("input_card_network"),
                    )
                    ExposedDropdownMenu(
                        expanded = networkMenuExpanded,
                        onDismissRequest = { networkMenuExpanded = false },
                        modifier = Modifier.testTag("card_network_menu"),
                    ) {
                        CardNetwork.entries.forEach { network ->
                            DropdownMenuItem(
                                text = { Text(network.displayName) },
                                onClick = {
                                    selectedNetwork = network
                                    isNetworkManuallyOverridden = true
                                    networkMenuExpanded = false
                                },
                                contentPadding = ExposedDropdownMenuDefaults.ItemContentPadding,
                                modifier = Modifier.testTag("card_network_option_${network.name}"),
                            )
                        }
                    }
                }

                OutlinedTextField(
                    value = expiryDigits,
                    onValueChange = { raw ->
                        val digitsOnly = raw.filter { it in '0'..'9' }.take(MAX_EXPIRY_DIGITS)
                        expiryDigits = digitsOnly
                        if (CardValidationError.EXPIRY_INVALID in validationErrors) {
                            validationErrors = validationErrors - CardValidationError.EXPIRY_INVALID
                        }
                    },
                    label = { Text(stringResource(R.string.field_expiry_date)) },
                    placeholder = { Text(stringResource(R.string.field_expiry_placeholder)) },
                    isError = CardValidationError.EXPIRY_INVALID in validationErrors,
                    supportingText = if (CardValidationError.EXPIRY_INVALID in validationErrors) {
                        { Text(stringResource(R.string.error_expiry_invalid)) }
                    } else {
                        null
                    },
                    singleLine = true,
                    visualTransformation = ExpirySlashTransformation,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Number,
                        autoCorrectEnabled = false,
                        imeAction = ImeAction.Next,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("input_card_expiry"),
                )

                OutlinedTextField(
                    value = cardholderName,
                    onValueChange = { cardholderName = it },
                    label = { Text(stringResource(R.string.field_cardholder_name)) },
                    placeholder = { Text(stringResource(R.string.field_cardholder_name_placeholder)) },
                    supportingText = { Text(stringResource(R.string.field_cardholder_name_helper)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Words,
                        autoCorrectEnabled = false,
                        imeAction = ImeAction.Next,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("input_cardholder_name"),
                )

                OutlinedTextField(
                    value = cvvDigits,
                    onValueChange = { raw ->
                        cvvDigits = raw.filter { it in '0'..'9' }.take(MAX_CVV_DIGITS)
                        if (CardValidationError.CVV_INVALID in validationErrors) {
                            validationErrors = validationErrors - CardValidationError.CVV_INVALID
                        }
                    },
                    label = { Text(stringResource(R.string.field_cvv)) },
                    isError = CardValidationError.CVV_INVALID in validationErrors,
                    supportingText = {
                        Text(
                            text = stringResource(
                                if (CardValidationError.CVV_INVALID in validationErrors) {
                                    R.string.error_cvv_invalid
                                } else {
                                    R.string.field_cvv_helper
                                },
                            ),
                        )
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Number,
                        autoCorrectEnabled = false,
                        imeAction = ImeAction.Next,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("input_card_cvv"),
                )

                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        OutlinedTextField(
                            value = tagDraft,
                            onValueChange = { tagDraft = it },
                            label = { Text(stringResource(R.string.field_tags)) },
                            placeholder = { Text(stringResource(R.string.field_tags_placeholder)) },
                            supportingText = { Text(stringResource(R.string.field_tags_helper)) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(
                                capitalization = KeyboardCapitalization.Words,
                                autoCorrectEnabled = false,
                                imeAction = ImeAction.Done,
                            ),
                            keyboardActions = KeyboardActions(
                                onDone = { addDraftTag() },
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("input_card_tag"),
                        )
                        OutlinedButton(
                            onClick = ::addDraftTag,
                            enabled = parsedDraftTags.isNotEmpty(),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 15.dp),
                            modifier = Modifier
                                .padding(top = 8.dp)
                                .testTag("add_tag_button"),
                        ) {
                            Text(text = stringResource(R.string.action_add_tag))
                        }
                    }

                    if (availableTagOptions.isNotEmpty()) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("tag_chip_row"),
                        ) {
                            availableTagOptions.forEach { tag ->
                                val key = tagKey(tag)
                                val selected = selectedTags.any { tagKey(it) == key }
                                FilterChip(
                                    selected = selected,
                                    onClick = { toggleTag(tag) },
                                    label = { Text(text = tag) },
                                    modifier = Modifier.testTag("card_tag_chip_$key"),
                                )
                            }
                        }
                    }
                }

                saveErrorRes?.let { messageRes ->
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("add_card_error"),
                    ) {
                        Text(
                            text = stringResource(messageRes),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        )
                    }
                }

                Text(
                    text = stringResource(R.string.add_card_security_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Surface(
                color = MaterialTheme.colorScheme.background,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Button(
                    onClick = ::submit,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                    ),
                    contentPadding = PaddingValues(vertical = 14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 12.dp)
                        .testTag("add_card_save"),
                ) {
                    Text(text = stringResource(R.string.action_save_card))
                }
            }
        }
    }
}

private fun formatExpiryInput(digits: String): String =
    when {
        digits.length <= 2 -> digits
        else -> "${digits.substring(0, 2)}/${digits.substring(2)}"
    }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CardColorPickerSection(
    selectedColorArgb: Long,
    hsv: CardHsv,
    hexDraft: String,
    isHexInvalid: Boolean,
    isCustomExpanded: Boolean,
    onSelectPreset: (Long) -> Unit,
    onToggleCustom: () -> Unit,
    onHsvChange: (CardHsv) -> Unit,
    onHexChange: (String) -> Unit,
) {
    val activePreset = CARD_COLOR_PRESETS.firstOrNull { it.colorArgb == selectedColorArgb }
    val activeColorSummary = if (activePreset != null) {
        val presetName = stringResource(activePreset.labelRes)
        if (activePreset.colorArgb == DEFAULT_CARD_COLOR_ARGB) {
            "$presetName · ${stringResource(R.string.card_color_default_badge)}"
        } else {
            presetName
        }
    } else {
        "${stringResource(R.string.card_color_custom)} · ${formatHexColor(selectedColorArgb)}"
    }

    Column(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("card_color_picker"),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = stringResource(R.string.field_card_color),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onBackground,
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(12.dp)
                        .clip(CircleShape)
                        .background(Color(selectedColorArgb))
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape)
                        .clearAndSetSemantics {},
                )
                Text(
                    text = activeColorSummary,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("card_color_summary"),
                )
            }
        }

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .fillMaxWidth()
                .selectableGroup()
                .testTag("card_color_preset_row"),
        ) {
            CARD_COLOR_PRESETS.forEach { preset ->
                val isSelected = selectedColorArgb == preset.colorArgb && !isCustomExpanded
                val presetName = stringResource(preset.labelRes)
                val accessibilityLabel = if (isSelected) {
                    stringResource(R.string.card_color_selected_description, presetName)
                } else {
                    presetName
                }
                val swatchCheckColor = cardPaletteFor(preset.colorArgb).contentColor
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .clickable { onSelectPreset(preset.colorArgb) }
                        .testTag("card_color_preset_${preset.key}")
                        .semantics {
                            role = Role.RadioButton
                            selected = isSelected
                            contentDescription = accessibilityLabel
                        },
                ) {
                    if (isSelected) {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .border(2.dp, MaterialTheme.colorScheme.primary, CircleShape),
                        )
                    }
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(Color(preset.colorArgb))
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape),
                    ) {
                        if (isSelected) {
                            SwatchCheckIcon(
                                color = swatchCheckColor,
                                modifier = Modifier
                                    .size(16.dp)
                                    .clearAndSetSemantics {},
                            )
                        }
                    }
                }
            }

            FilterChip(
                selected = activePreset == null || isCustomExpanded,
                onClick = onToggleCustom,
                leadingIcon = {
                    Box(
                        modifier = Modifier
                            .size(14.dp)
                            .clip(CircleShape)
                            .background(
                                brush = Brush.sweepGradient(
                                    colors = listOf(
                                        Color(0xFFE53935),
                                        Color(0xFFFDD835),
                                        Color(0xFF43A047),
                                        Color(0xFF1E88E5),
                                        Color(0xFF8E24AA),
                                        Color(0xFFE53935),
                                    ),
                                ),
                            )
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape)
                            .clearAndSetSemantics {},
                    )
                },
                label = { Text(text = stringResource(R.string.card_color_custom)) },
                modifier = Modifier.testTag("card_color_custom_toggle"),
            )
        }

        if (isCustomExpanded) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(
                        width = 1.dp,
                        color = MaterialTheme.colorScheme.outlineVariant,
                        shape = RoundedCornerShape(14.dp),
                    )
                    .testTag("card_color_custom_panel"),
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.padding(14.dp),
                ) {
                    OutlinedTextField(
                        value = hexDraft,
                        onValueChange = onHexChange,
                        label = { Text(stringResource(R.string.card_color_hex_label)) },
                        placeholder = { Text(stringResource(R.string.card_color_hex_placeholder)) },
                        leadingIcon = {
                            Box(
                                modifier = Modifier
                                    .size(22.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(Color(selectedColorArgb))
                                    .border(
                                        width = 1.dp,
                                        color = MaterialTheme.colorScheme.outlineVariant,
                                        shape = RoundedCornerShape(6.dp),
                                    )
                                    .clearAndSetSemantics {},
                            )
                        },
                        isError = isHexInvalid,
                        supportingText = if (isHexInvalid) {
                            { Text(stringResource(R.string.error_card_color_hex_invalid)) }
                        } else {
                            null
                        },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.Characters,
                            autoCorrectEnabled = false,
                            imeAction = ImeAction.Done,
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("input_card_color_hex"),
                    )

                    ColorChannelSlider(
                        label = stringResource(R.string.card_color_hue_label),
                        valueText = "${hsv.hue.roundToInt()}°",
                        value = hsv.hue,
                        valueRange = 0f..360f,
                        gradientColors = listOf(
                            Color(hsvToColorArgb(0f, 1f, 1f)),
                            Color(hsvToColorArgb(60f, 1f, 1f)),
                            Color(hsvToColorArgb(120f, 1f, 1f)),
                            Color(hsvToColorArgb(180f, 1f, 1f)),
                            Color(hsvToColorArgb(240f, 1f, 1f)),
                            Color(hsvToColorArgb(300f, 1f, 1f)),
                            Color(hsvToColorArgb(360f, 1f, 1f)),
                        ),
                        testTag = "slider_card_color_hue",
                        onValueChange = { onHsvChange(hsv.copy(hue = it)) },
                    )

                    ColorChannelSlider(
                        label = stringResource(R.string.card_color_saturation_label),
                        valueText = "${(hsv.saturation * 100f).roundToInt()}%",
                        value = hsv.saturation,
                        valueRange = 0f..1f,
                        gradientColors = listOf(
                            Color(hsvToColorArgb(hsv.hue, 0f, hsv.value)),
                            Color(hsvToColorArgb(hsv.hue, 1f, hsv.value)),
                        ),
                        testTag = "slider_card_color_saturation",
                        onValueChange = { onHsvChange(hsv.copy(saturation = it)) },
                    )

                    ColorChannelSlider(
                        label = stringResource(R.string.card_color_brightness_label),
                        valueText = "${(hsv.value * 100f).roundToInt()}%",
                        value = hsv.value,
                        valueRange = 0f..1f,
                        gradientColors = listOf(
                            Color(hsvToColorArgb(hsv.hue, hsv.saturation, 0f)),
                            Color(hsvToColorArgb(hsv.hue, hsv.saturation, 1f)),
                        ),
                        testTag = "slider_card_color_brightness",
                        onValueChange = { onHsvChange(hsv.copy(value = it)) },
                    )
                }
            }
        }
    }
}

@Composable
private fun ColorChannelSlider(
    label: String,
    valueText: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    gradientColors: List<Color>,
    testTag: String,
    onValueChange: (Float) -> Unit,
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(2.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = valueText,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(8.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(Brush.horizontalGradient(gradientColors))
                .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(4.dp))
                .clearAndSetSemantics {},
        )
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = valueRange,
            modifier = Modifier
                .fillMaxWidth()
                .testTag(testTag)
                .semantics { contentDescription = label },
        )
    }
}

@Composable
private fun SwatchCheckIcon(
    color: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val path = Path().apply {
            moveTo(size.width * 0.2f, size.height * 0.54f)
            lineTo(size.width * 0.42f, size.height * 0.76f)
            lineTo(size.width * 0.82f, size.height * 0.26f)
        }
        drawPath(
            path = path,
            color = color,
            style = Stroke(
                width = 2.dp.toPx(),
                cap = StrokeCap.Round,
                join = StrokeJoin.Round,
            ),
        )
    }
}

private object CardNumberGroupingTransformation : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        val raw = text.text
        val out = StringBuilder()
        for (i in raw.indices) {
            if (i > 0 && i % 4 == 0) out.append(' ')
            out.append(raw[i])
        }
        val offsetMapping = object : OffsetMapping {
            override fun originalToTransformed(offset: Int): Int {
                if (offset <= 0) return 0
                val clamped = offset.coerceAtMost(raw.length)
                val spacesBefore = (clamped - 1) / 4
                return clamped + spacesBefore
            }

            override fun transformedToOriginal(offset: Int): Int {
                if (offset <= 0) return 0
                val spaces = (0 until offset.coerceAtMost(out.length)).count { out[it] == ' ' }
                return (offset - spaces).coerceIn(0, raw.length)
            }
        }
        return TransformedText(AnnotatedString(out.toString()), offsetMapping)
    }
}

private object ExpirySlashTransformation : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        val raw = text.text
        val formatted = formatExpiryInput(raw)
        val offsetMapping = object : OffsetMapping {
            override fun originalToTransformed(offset: Int): Int =
                when {
                    offset <= 2 -> offset.coerceIn(0, raw.length)
                    else -> (offset + 1).coerceAtMost(formatted.length)
                }

            override fun transformedToOriginal(offset: Int): Int =
                when {
                    offset <= 2 -> offset.coerceIn(0, raw.length)
                    else -> (offset - 1).coerceIn(0, raw.length)
                }
        }
        return TransformedText(AnnotatedString(formatted), offsetMapping)
    }
}
