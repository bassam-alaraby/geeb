package dev.geeb.wallet.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.geeb.wallet.R
import dev.geeb.wallet.model.CardFront
import dev.geeb.wallet.model.CardPaymentDetails
import dev.geeb.wallet.model.isExpired
import dev.geeb.wallet.security.CardCopyField
import java.time.YearMonth

/**
 * Renders a blank card back matching the card's color palette with no text, actions, or payment
 * semantics. Shown while rotating back into the stack after immediate dismissal lock.
 */
@Composable
fun BlankCardBackView(
    card: CardFront,
    modifier: Modifier = Modifier,
) {
    val palette = cardPaletteFor(card.colorArgb)
    val stripeColor = if (palette.isDarkCard) Color.Black.copy(alpha = 0.42f) else Color.Black.copy(alpha = 0.20f)
    val shape = RoundedCornerShape(CardCornerRadius)

    Box(
        modifier = modifier
            .aspectRatio(CARD_ASPECT_RATIO)
            .clip(shape)
            .background(brush = palette.backgroundBrush)
            .border(width = 1.dp, color = palette.borderColor, shape = shape)
            .testTag("blank_card_back")
            .clearAndSetSemantics {},
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Spacer(Modifier.height(10.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(24.dp)
                    .background(stripeColor),
            )
        }
    }
}

/**
 * Displays decrypted card back payment details.
 * Must only be composed after authentication succeeds and the flip passes halfway.
 */
@Composable
fun CardBackView(
    card: CardFront,
    details: CardPaymentDetails,
    onCopyField: ((CardCopyField) -> Unit)? = null,
    onDeleteClick: (() -> Unit)? = null,
    onMenuExpandedChange: ((Boolean) -> Unit)? = null,
    onEditClick: (() -> Unit)? = null,
    isExpired: Boolean = details.isExpired(YearMonth.now()),
    modifier: Modifier = Modifier,
) {
    val palette = cardPaletteFor(card.colorArgb)
    val contentColor = palette.contentColor
    val mutedContentColor = palette.mutedContentColor
    val borderColor = palette.borderColor
    val stripeColor = if (palette.isDarkCard) Color.Black.copy(alpha = 0.42f) else Color.Black.copy(alpha = 0.20f)
    val shape = RoundedCornerShape(CardCornerRadius)
    val hapticFeedback = LocalHapticFeedback.current
    val hasMenuActions = onDeleteClick != null || onEditClick != null

    var menuExpanded by remember(card.id) { mutableStateOf(false) }
    fun updateMenuExpanded(expanded: Boolean) {
        menuExpanded = expanded
        onMenuExpandedChange?.invoke(expanded)
    }

    DisposableEffect(Unit) {
        onDispose {
            onMenuExpandedChange?.invoke(false)
        }
    }

    val formattedNumber = details.formattedNumber()
    val formattedExpiry = details.formattedExpiry()
    val cardholderName = details.cardholderName?.takeIf { it.isNotBlank() }
    val cvv = details.cvv?.takeIf { it.isNotBlank() }
    val accessibleDescription = buildList {
        add(
            stringResource(
                R.string.card_back_accessibility_description,
                card.label,
                formattedNumber,
                formattedExpiry,
            ),
        )
        cardholderName?.let {
            add(stringResource(R.string.card_back_accessibility_cardholder, it))
        }
        cvv?.let {
            add(stringResource(R.string.card_back_accessibility_cvv, it))
        }
        if (isExpired) {
            add(stringResource(R.string.card_back_accessibility_expired))
        }
    }.joinToString(separator = " ")

    val copyNumberLabel = stringResource(R.string.copy_action_number)
    val copyExpiryLabel = stringResource(R.string.copy_action_expiry)
    val copyCardholderLabel = stringResource(R.string.copy_action_cardholder)
    val copyCvvLabel = stringResource(R.string.copy_action_cvv)

    fun Modifier.copyableField(
        field: CardCopyField,
        testTag: String,
        actionLabel: String,
    ): Modifier {
        val callback = onCopyField ?: return this
        return this
            .clip(RoundedCornerShape(6.dp))
            .testTag(testTag)
            .clickable(
                role = Role.Button,
                onClickLabel = actionLabel,
            ) {
                hapticFeedback.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                callback(field)
            }
            .padding(horizontal = 4.dp, vertical = 1.dp)
    }

    Box(
        modifier = modifier.aspectRatio(CARD_ASPECT_RATIO),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clip(shape)
                .background(brush = palette.backgroundBrush)
                .border(width = 1.dp, color = borderColor, shape = shape)
                .testTag("revealed_card_back")
                .semantics(mergeDescendants = true) {
                    contentDescription = accessibleDescription
                },
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                Spacer(Modifier.height(10.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(24.dp)
                        .background(stripeColor),
                )
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 20.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = card.label,
                        style = MaterialTheme.typography.labelLarge,
                        color = mutedContentColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = if (hasMenuActions) Modifier.padding(end = 40.dp) else Modifier,
                    )

                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .copyableField(
                                    field = CardCopyField.NUMBER,
                                    testTag = "copy_card_number",
                                    actionLabel = copyNumberLabel,
                                ),
                        ) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = stringResource(R.string.card_back_number_label),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = mutedContentColor,
                                )
                                if (onCopyField != null) {
                                    CopyGlyph(color = mutedContentColor.copy(alpha = 0.8f))
                                }
                            }
                            Text(
                                text = formattedNumber,
                                style = MaterialTheme.typography.titleMedium.copy(
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 18.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    letterSpacing = 0.8.sp,
                                    fontFeatureSettings = "tnum",
                                ),
                                color = contentColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.testTag("card_back_number"),
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.Bottom,
                        ) {
                            Column(
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                                modifier = Modifier.copyableField(
                                    field = CardCopyField.EXPIRY,
                                    testTag = "copy_card_expiry",
                                    actionLabel = copyExpiryLabel,
                                ),
                            ) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = stringResource(R.string.card_back_expiry_label),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = mutedContentColor,
                                    )
                                    if (onCopyField != null) {
                                        CopyGlyph(color = mutedContentColor.copy(alpha = 0.8f))
                                    }
                                }
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = formattedExpiry,
                                        style = MaterialTheme.typography.titleMedium.copy(
                                            fontFamily = FontFamily.Monospace,
                                            fontWeight = FontWeight.SemiBold,
                                            fontFeatureSettings = "tnum",
                                        ),
                                        color = contentColor,
                                        modifier = Modifier.testTag("card_back_expiry"),
                                    )
                                    if (isExpired) {
                                        Surface(
                                            shape = RoundedCornerShape(4.dp),
                                            color = MaterialTheme.colorScheme.errorContainer,
                                            contentColor = MaterialTheme.colorScheme.onErrorContainer,
                                        ) {
                                            Text(
                                                text = stringResource(R.string.card_expired_badge),
                                                style = MaterialTheme.typography.labelSmall,
                                                modifier = Modifier
                                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                                                    .testTag("card_back_expired_badge"),
                                            )
                                        }
                                    }
                                }
                            }

                            if (cvv != null) {
                                Column(
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                    horizontalAlignment = Alignment.End,
                                    modifier = Modifier.copyableField(
                                        field = CardCopyField.CVV,
                                        testTag = "copy_card_cvv",
                                        actionLabel = copyCvvLabel,
                                    ),
                                ) {
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        if (onCopyField != null) {
                                            CopyGlyph(color = mutedContentColor.copy(alpha = 0.8f))
                                        }
                                        Text(
                                            text = stringResource(R.string.card_back_cvv_label),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = mutedContentColor,
                                        )
                                    }
                                    Text(
                                        text = cvv,
                                        style = MaterialTheme.typography.titleMedium.copy(
                                            fontFamily = FontFamily.Monospace,
                                            fontWeight = FontWeight.SemiBold,
                                            fontFeatureSettings = "tnum",
                                        ),
                                        color = contentColor,
                                        modifier = Modifier.testTag("card_back_cvv"),
                                    )
                                }
                            }
                        }

                        if (cardholderName != null) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .copyableField(
                                        field = CardCopyField.CARDHOLDER_NAME,
                                        testTag = "copy_cardholder_name",
                                        actionLabel = copyCardholderLabel,
                                    ),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = stringResource(R.string.card_back_cardholder_label),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = mutedContentColor,
                                )
                                Text(
                                    text = cardholderName,
                                    style = MaterialTheme.typography.bodyMedium.copy(
                                        fontWeight = FontWeight.Medium,
                                    ),
                                    color = contentColor,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("card_back_cardholder_name"),
                                )
                                if (onCopyField != null) {
                                    CopyGlyph(color = mutedContentColor.copy(alpha = 0.8f))
                                }
                            }
                        }
                    }
                }
            }
        }

        if (hasMenuActions) {
            val moreOptionsLabel = stringResource(R.string.card_back_more_options)
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 34.dp, end = 8.dp),
            ) {
                IconButton(
                    onClick = { updateMenuExpanded(true) },
                    modifier = Modifier
                        .size(40.dp)
                        .testTag("card_back_overflow_menu")
                        .semantics { contentDescription = moreOptionsLabel },
                ) {
                    OverflowDotsIcon(
                        color = contentColor,
                        modifier = Modifier.size(18.dp),
                    )
                }

                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { updateMenuExpanded(false) },
                ) {
                    if (onEditClick != null) {
                        DropdownMenuItem(
                            text = { Text(text = stringResource(R.string.action_edit)) },
                            onClick = {
                                updateMenuExpanded(false)
                                onEditClick()
                            },
                            modifier = Modifier.testTag("card_back_menu_edit"),
                        )
                    }
                    if (onDeleteClick != null) {
                        DropdownMenuItem(
                            text = { Text(text = stringResource(R.string.action_delete)) },
                            onClick = {
                                updateMenuExpanded(false)
                                onDeleteClick()
                            },
                            modifier = Modifier.testTag("card_back_menu_delete"),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun OverflowDotsIcon(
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

@Composable
private fun CopyGlyph(
    color: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(
        modifier = modifier
            .size(11.dp)
            .clearAndSetSemantics {},
    ) {
        val stroke = 1.1.dp.toPx()
        val radius = CornerRadius(1.5.dp.toPx(), 1.5.dp.toPx())
        val sheetWidth = size.width * 0.62f
        val sheetHeight = size.height * 0.66f
        // Back sheet corner outline
        drawRoundRect(
            color = color.copy(alpha = color.alpha * 0.7f),
            topLeft = Offset(0f, 0f),
            size = Size(sheetWidth, sheetHeight),
            cornerRadius = radius,
            style = Stroke(width = stroke),
        )
        // Front sheet
        drawRoundRect(
            color = color,
            topLeft = Offset(size.width - sheetWidth, size.height - sheetHeight),
            size = Size(sheetWidth, sheetHeight),
            cornerRadius = radius,
            style = Stroke(width = stroke),
        )
    }
}
