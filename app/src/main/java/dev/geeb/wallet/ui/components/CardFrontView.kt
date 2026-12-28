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
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.stringResource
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
    val baseColor = Color(card.colorArgb)
    val isDarkCard = baseColor.luminance() < 0.45f
    val contentColor = if (isDarkCard) Color(0xFFF4F7F5) else Color(0xFF151C18)
    val mutedContentColor = contentColor.copy(alpha = if (isDarkCard) 0.78f else 0.72f)
    val pillBackground = if (isDarkCard) Color.White.copy(alpha = 0.16f) else Color.Black.copy(alpha = 0.10f)
    val borderColor = if (isDarkCard) Color.White.copy(alpha = 0.16f) else Color.Black.copy(alpha = 0.12f)

    val topHighlight = lerp(baseColor, Color.White, if (isDarkCard) 0.12f else 0.22f)
    val bottomShade = lerp(baseColor, Color.Black, if (isDarkCard) 0.24f else 0.08f)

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
            .background(
                brush = Brush.linearGradient(
                    colors = listOf(topHighlight, baseColor, bottomShade),
                    start = Offset.Zero,
                    end = Offset(Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY),
                ),
            )
            .border(width = 1.dp, color = borderColor, shape = shape)
            .padding(horizontal = 20.dp, vertical = 18.dp)
            .semantics(mergeDescendants = true) {
                contentDescription = accessibleDescription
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
                            .padding(end = 12.dp),
                    )
                } else {
                    Spacer(Modifier.size(1.dp))
                }

                if (visibility.showNetworkLogo) {
                    GenericNetworkMark(
                        network = card.network,
                        tint = contentColor,
                    )
                }
            }

            if (visibility.showChip) {
                GenericCardChip(
                    isDarkCard = isDarkCard,
                    modifier = Modifier
                        .size(width = 44.dp, height = 31.dp)
                        .clearAndSetSemantics {},
                )
            } else {
                Spacer(Modifier.height(1.dp))
            }

            Column(
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (visibility.showCardholderName && !card.cardholderName.isNullOrBlank()) {
                    Text(
                        text = card.cardholderName,
                        style = MaterialTheme.typography.labelLarge.copy(
                            letterSpacing = 0.4.sp,
                        ),
                        color = mutedContentColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                if (visibility.showTags && card.tags.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        card.tags.forEach { tag ->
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
    if (visibility.showCardholderName && !card.cardholderName.isNullOrBlank()) {
        parts += card.cardholderName
    }
    if (visibility.showTags && card.tags.isNotEmpty()) {
        parts += tagsTemplate.format(card.tags.joinToString(", "))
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
) {
    Row(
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

            else -> {
                Text(
                    text = network.displayName,
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = tint,
                )
            }
        }
    }
}

/**
 * Simple text-free wallet glyph with two cards peeking out, matching the Geeb launcher icon.
 */
@Composable
fun WalletMark(
    modifier: Modifier = Modifier,
    walletColor: Color = MaterialTheme.colorScheme.primary,
    frontCardColor: Color = MaterialTheme.colorScheme.surfaceContainerLowest,
    backCardColor: Color = MaterialTheme.colorScheme.primaryContainer,
    claspColor: Color = lerp(walletColor, Color.Black, 0.24f),
) {
    Canvas(modifier = modifier) {
        val scaleX = size.width / 108f
        val scaleY = size.height / 108f
        val s = minOf(scaleX, scaleY)
        val offsetX = (size.width - 108f * s) / 2f
        val offsetY = (size.height - 108f * s) / 2f

        fun pt(x: Float, y: Float) = Offset(offsetX + x * s, offsetY + y * s)
        fun sz(w: Float, h: Float) = Size(w * s, h * s)
        fun cr(r: Float) = CornerRadius(r * s, r * s)

        // Back card peeking upper right
        rotate(degrees = 9f, pivot = pt(56f, 50f)) {
            drawRoundRect(
                color = backCardColor,
                topLeft = pt(35f, 24f),
                size = sz(42f, 34f),
                cornerRadius = cr(5f),
            )
        }

        // Front card peeking upper left
        rotate(degrees = -6f, pivot = pt(49f, 52f)) {
            drawRoundRect(
                color = frontCardColor,
                topLeft = pt(27f, 29f),
                size = sz(42f, 34f),
                cornerRadius = cr(5f),
            )
            drawRoundRect(
                color = claspColor.copy(alpha = 0.25f),
                topLeft = pt(27f, 29f),
                size = sz(42f, 34f),
                cornerRadius = cr(5f),
                style = Stroke(width = 1.6f * s),
            )
        }

        // Wallet body
        drawRoundRect(
            color = walletColor,
            topLeft = pt(20f, 44f),
            size = sz(68f, 42f),
            cornerRadius = cr(8f),
        )

        // Clasp strap on right edge
        drawRoundRect(
            color = claspColor,
            topLeft = pt(64f, 57f),
            size = sz(24f, 16f),
            cornerRadius = cr(8f),
        )

        // Snap button dot
        drawCircle(
            color = frontCardColor,
            radius = 3.2f * s,
            center = pt(72f, 65f),
        )
    }
}
