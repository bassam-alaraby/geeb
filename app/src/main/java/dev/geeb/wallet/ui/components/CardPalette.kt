package dev.geeb.wallet.ui.components

import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.geometry.Offset

internal data class CardPalette(
    val isDarkCard: Boolean,
    val contentColor: Color,
    val mutedContentColor: Color,
    val pillBackground: Color,
    val borderColor: Color,
    val backgroundBrush: Brush,
)

internal fun cardPaletteFor(colorArgb: Long): CardPalette {
    val baseColor = Color(colorArgb)
    val isDarkCard = baseColor.luminance() < 0.45f
    val contentColor = if (isDarkCard) Color(0xFFF4F7F5) else Color(0xFF151C18)
    val topHighlight = lerp(baseColor, Color.White, if (isDarkCard) 0.12f else 0.22f)
    val bottomShade = lerp(baseColor, Color.Black, if (isDarkCard) 0.24f else 0.08f)
    return CardPalette(
        isDarkCard = isDarkCard,
        contentColor = contentColor,
        mutedContentColor = contentColor.copy(alpha = if (isDarkCard) 0.78f else 0.72f),
        pillBackground = if (isDarkCard) Color.White.copy(alpha = 0.16f) else Color.Black.copy(alpha = 0.10f),
        borderColor = if (isDarkCard) Color.White.copy(alpha = 0.16f) else Color.Black.copy(alpha = 0.12f),
        backgroundBrush = Brush.linearGradient(
            colors = listOf(topHighlight, baseColor, bottomShade),
            start = Offset.Zero,
            end = Offset(Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY),
        ),
    )
}
