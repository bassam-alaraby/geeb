package dev.geeb.wallet.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.geeb.wallet.R
import dev.geeb.wallet.model.CardFront
import dev.geeb.wallet.model.CardFrontVisibility
import dev.geeb.wallet.model.CardNetwork

const val CARD_ASPECT_RATIO = 1.586f
val CardCornerRadius = 18.dp
val CardColorArgbSemanticsKey = SemanticsPropertyKey<Long>("CardColorArgb")

/**
 * Renders only non-sensitive card front fields using a generic layout without bank artwork.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CardFrontView(
    card: CardFront,
    visibility: CardFrontVisibility,
    modifier: Modifier = Modifier,
) {
    val palette = cardPaletteFor(card.colorArgb)
    val isDarkCard = palette.isDarkCard
    val contentColor = palette.contentColor
    val mutedContentColor = palette.mutedContentColor
    val pillBackground = palette.pillBackground
    val borderColor = palette.borderColor

    val shape = RoundedCornerShape(CardCornerRadius)

    val accessibleDescription = buildCardFrontAccessibilityDescription(
        card = card,
        visibility = visibility,
        tagsTemplate = stringResource(R.string.card_accessibility_tags),
    )

    Box(
        modifier = modifier
            .aspectRatio(CARD_ASPECT_RATIO)
            .clip(shape)
            .background(brush = palette.backgroundBrush)
            .border(width = 1.dp, color = borderColor, shape = shape)
            .padding(horizontal = 20.dp, vertical = 18.dp)
            .semantics(mergeDescendants = true) {
                contentDescription = accessibleDescription
                this[CardColorArgbSemanticsKey] = normalizeCardColorArgb(card.colorArgb)
            },
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top,
            ) {
                if (visibility.showCardLabel) {
                    Text(
                        text = card.label,
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontSize = 18.sp,
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = (-0.2).sp,
                        ),
                        color = contentColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .padding(end = 12.dp)
                            .testTag("card_front_label"),
                    )
                } else {
                    Spacer(Modifier.size(1.dp))
                }

                if (visibility.showNetworkLogo) {
                    GenericNetworkMark(
                        network = card.network,
                        tint = contentColor,
                        mutedTint = mutedContentColor,
                        modifier = Modifier.testTag("card_front_network"),
                    )
                }
            }

            if (visibility.showChip) {
                GenericCardChip(
                    isDarkCard = isDarkCard,
                    modifier = Modifier
                        .size(width = 44.dp, height = 31.dp)
                        .testTag("card_front_chip")
                        .clearAndSetSemantics {},
                )
            } else {
                Spacer(Modifier.height(1.dp))
            }

            Column(
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                val visibleHolder = visibleCardholderName(card, visibility)
                if (visibleHolder != null) {
                    Text(
                        text = visibleHolder,
                        style = MaterialTheme.typography.labelLarge.copy(
                            letterSpacing = 0.4.sp,
                        ),
                        color = mutedContentColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("card_front_cardholder"),
                    )
                }

                val tags = visibleTags(card, visibility)
                if (tags.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.testTag("card_front_tags"),
                    ) {
                        tags.forEach { tag ->
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = pillBackground,
                            ) {
                                Text(
                                    text = tag,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = contentColor,
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                                )
                            }
                        }
                    }
                } else {
                    Spacer(Modifier.height(1.dp))
                }
            }
        }
    }
}

private fun visibleCardholderName(
    card: CardFront,
    visibility: CardFrontVisibility,
): String? = card.cardholderName?.takeIf { visibility.showCardholderName && it.isNotBlank() }

private fun visibleTags(
    card: CardFront,
    visibility: CardFrontVisibility,
): List<String> = if (visibility.showTags) card.tags else emptyList()

private fun buildCardFrontAccessibilityDescription(
    card: CardFront,
    visibility: CardFrontVisibility,
    tagsTemplate: String,
): String {
    val parts = mutableListOf<String>()
    if (visibility.showCardLabel) {
        parts += card.label
    }
    if (visibility.showNetworkLogo) {
        parts += card.network.displayName
    }
    visibleCardholderName(card, visibility)?.let { parts += it }
    val tags = visibleTags(card, visibility)
    if (tags.isNotEmpty()) {
        parts += tagsTemplate.format(tags.joinToString(", "))
    }
    return parts.joinToString(", ")
}

@Composable
private fun GenericCardChip(
    isDarkCard: Boolean,
    modifier: Modifier = Modifier,
) {
    val chipFillStart = if (isDarkCard) Color(0xFFD8CFA8) else Color(0xFFCBC19A)
    val chipFillEnd = if (isDarkCard) Color(0xFFB5AA7F) else Color(0xFFADA277)
    val lineColor = if (isDarkCard) Color(0xFF6B623F) else Color(0xFF5D5536)

    Canvas(modifier = modifier) {
        val corner = CornerRadius(5.dp.toPx(), 5.dp.toPx())
        drawRoundRect(
            brush = Brush.linearGradient(listOf(chipFillStart, chipFillEnd)),
            cornerRadius = corner,
        )
        val stroke = Stroke(width = 1.dp.toPx())
        drawRoundRect(
            color = lineColor.copy(alpha = 0.65f),
            cornerRadius = corner,
            style = stroke,
        )
        val w = size.width
        val h = size.height
        val pad = 1.dp.toPx()
        // Simple generic EMV contact divider lines
        drawLine(lineColor, Offset(w * 0.34f, pad), Offset(w * 0.34f, h - pad), strokeWidth = 1.dp.toPx())
        drawLine(lineColor, Offset(w * 0.66f, pad), Offset(w * 0.66f, h - pad), strokeWidth = 1.dp.toPx())
        drawLine(lineColor, Offset(pad, h * 0.5f), Offset(w * 0.34f, h * 0.5f), strokeWidth = 1.dp.toPx())
        drawLine(lineColor, Offset(w * 0.66f, h * 0.5f), Offset(w - pad, h * 0.5f), strokeWidth = 1.dp.toPx())
        drawRoundRect(
            color = lineColor,
            topLeft = Offset(w * 0.34f, h * 0.28f),
            size = Size(w * 0.32f, h * 0.44f),
            cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx()),
            style = stroke,
        )
    }
}

@Composable
private fun GenericNetworkMark(
    network: CardNetwork,
    tint: Color,
    mutedTint: Color,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        when (network) {
            CardNetwork.MASTERCARD -> {
                Canvas(modifier = Modifier.size(width = 24.dp, height = 16.dp)) {
                    val r = size.height / 2f
                    drawCircle(color = tint.copy(alpha = 0.85f), radius = r, center = Offset(r, r))
                    drawCircle(color = tint.copy(alpha = 0.45f), radius = r, center = Offset(size.width - r, r))
                }
                Text(
                    text = network.displayName,
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = tint,
                )
            }

            CardNetwork.VISA -> {
                Text(
                    text = network.displayName.uppercase(),
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontSize = 15.sp,
                        fontWeight = FontWeight.ExtraBold,
                        fontStyle = FontStyle.Italic,
                        letterSpacing = 0.8.sp,
                    ),
                    color = tint,
                )
            }

            CardNetwork.MEEZA -> {
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = tint.copy(alpha = 0.16f),
                ) {
                    Text(
                        text = network.displayName,
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.4.sp,
                        ),
                        color = tint,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
            }

            CardNetwork.AMERICAN_EXPRESS -> {
                Box(
                    modifier = Modifier
                        .border(width = 1.dp, color = tint.copy(alpha = 0.65f), shape = RoundedCornerShape(4.dp))
                        .background(color = tint.copy(alpha = 0.14f), shape = RoundedCornerShape(4.dp))
                        .padding(horizontal = 7.dp, vertical = 3.dp),
                ) {
                    Text(
                        text = stringResource(R.string.card_network_mark_amex),
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = 0.8.sp,
                        ),
                        color = tint,
                    )
                }
            }

            CardNetwork.UNION_PAY -> {
                Canvas(modifier = Modifier.size(width = 20.dp, height = 14.dp)) {
                    val barWidth = size.width * 0.36f
                    val corner = CornerRadius(2.dp.toPx(), 2.dp.toPx())
                    drawRoundRect(
                        color = tint.copy(alpha = 0.90f),
                        topLeft = Offset(0f, 0f),
                        size = Size(barWidth, size.height),
                        cornerRadius = corner,
                    )
                    drawRoundRect(
                        color = tint.copy(alpha = 0.60f),
                        topLeft = Offset(size.width * 0.30f, 0f),
                        size = Size(barWidth, size.height),
                        cornerRadius = corner,
                    )
                    drawRoundRect(
                        color = tint.copy(alpha = 0.35f),
                        topLeft = Offset(size.width * 0.60f, 0f),
                        size = Size(barWidth, size.height),
                        cornerRadius = corner,
                    )
                }
                Text(
                    text = network.displayName,
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = tint,
                )
            }

            CardNetwork.DISCOVER -> {
                Text(
                    text = network.displayName.uppercase(),
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.9.sp,
                    ),
                    color = tint,
                )
                Canvas(modifier = Modifier.size(10.dp)) {
                    drawCircle(color = tint.copy(alpha = 0.82f))
                }
            }

            CardNetwork.JCB -> {
                Canvas(modifier = Modifier.size(width = 18.dp, height = 14.dp)) {
                    val pillW = size.width * 0.28f
                    val gap = (size.width - pillW * 3f) / 2f
                    val corner = CornerRadius(1.5.dp.toPx(), 1.5.dp.toPx())
                    listOf(0.90f, 0.62f, 0.38f).forEachIndexed { index, alpha ->
                        drawRoundRect(
                            color = tint.copy(alpha = alpha),
                            topLeft = Offset(index * (pillW + gap), 0f),
                            size = Size(pillW, size.height),
                            cornerRadius = corner,
                        )
                    }
                }
                Text(
                    text = network.displayName,
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = 0.6.sp,
                    ),
                    color = tint,
                )
            }

            CardNetwork.OTHER -> {
                Box(
                    modifier = Modifier
                        .border(width = 1.dp, color = tint.copy(alpha = 0.40f), shape = RoundedCornerShape(6.dp))
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = network.displayName,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = FontWeight.Medium,
                            letterSpacing = 0.3.sp,
                        ),
                        color = mutedTint,
                    )
                }
            }
        }
    }
}
