package dev.geeb.wallet.ui.components

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import dev.geeb.wallet.R
import dev.geeb.wallet.model.DEFAULT_CARD_COLOR_ARGB
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private const val WCAG_AA_CONTRAST = 4.5f
private val PreferredLightInk = Color(0xFFF6F9F7)
private val PreferredDarkInk = Color(0xFF101613)
private val HexColorPattern = Regex("""^#?([0-9A-Fa-f]{6})$""")

internal data class CardColorPreset(
    val key: String,
    val labelRes: Int,
    val colorArgb: Long,
)

internal val CARD_COLOR_PRESETS: List<CardColorPreset> = listOf(
    CardColorPreset(key = "forest", labelRes = R.string.card_color_preset_forest, colorArgb = DEFAULT_CARD_COLOR_ARGB),
    CardColorPreset(key = "navy", labelRes = R.string.card_color_preset_navy, colorArgb = 0xFF1F3B52L),
    CardColorPreset(key = "teal", labelRes = R.string.card_color_preset_teal, colorArgb = 0xFF1A5E63L),
    CardColorPreset(key = "plum", labelRes = R.string.card_color_preset_plum, colorArgb = 0xFF5A2E42L),
    CardColorPreset(key = "burgundy", labelRes = R.string.card_color_preset_burgundy, colorArgb = 0xFF7A2832L),
    CardColorPreset(key = "amber", labelRes = R.string.card_color_preset_amber, colorArgb = 0xFFB87324L),
    CardColorPreset(key = "graphite", labelRes = R.string.card_color_preset_graphite, colorArgb = 0xFF333B42L),
    CardColorPreset(key = "sage", labelRes = R.string.card_color_preset_sage, colorArgb = 0xFFC9D8CFL),
)

internal data class CardHsv(
    val hue: Float,
    val saturation: Float,
    val value: Float,
)

internal data class CardPalette(
    val isDarkCard: Boolean,
    val contentColor: Color,
    val mutedContentColor: Color,
    val pillBackground: Color,
    val borderColor: Color,
    val backgroundBrush: Brush,
    val gradientColors: List<Color>,
)

internal fun normalizeCardColorArgb(colorArgb: Long): Long =
    (colorArgb and 0x00FFFFFFL) or 0xFF000000L

internal fun formatHexColor(colorArgb: Long): String {
    val rgb = normalizeCardColorArgb(colorArgb) and 0x00FFFFFFL
    return String.format(Locale.ROOT, "#%06X", rgb)
}

internal fun parseHexColorInput(raw: String): Long? {
    val match = HexColorPattern.matchEntire(raw.trim()) ?: return null
    val rgb = match.groupValues[1].toLong(16)
    return normalizeCardColorArgb(rgb)
}

internal fun rgbToHsv(colorArgb: Long): CardHsv {
    val normalized = normalizeCardColorArgb(colorArgb)
    val r = ((normalized shr 16) and 0xFFL) / 255f
    val g = ((normalized shr 8) and 0xFFL) / 255f
    val b = (normalized and 0xFFL) / 255f

    val max = maxOf(r, g, b)
    val min = minOf(r, g, b)
    val delta = max - min

    val hue = when {
        delta == 0f -> 0f
        max == r -> 60f * (((g - b) / delta) % 6f)
        max == g -> 60f * (((b - r) / delta) + 2f)
        else -> 60f * (((r - g) / delta) + 4f)
    }.let { if (it < 0f) it + 360f else it }

    val saturation = if (max == 0f) 0f else delta / max
    return CardHsv(
        hue = hue.coerceIn(0f, 360f),
        saturation = saturation.coerceIn(0f, 1f),
        value = max.coerceIn(0f, 1f),
    )
}

internal fun hsvToColorArgb(
    hue: Float,
    saturation: Float,
    value: Float,
): Long {
    val h = ((hue % 360f) + 360f) % 360f
    val s = saturation.coerceIn(0f, 1f)
    val v = value.coerceIn(0f, 1f)

    val c = v * s
    val x = c * (1f - abs((h / 60f) % 2f - 1f))
    val m = v - c

    val (r1, g1, b1) = when {
        h < 60f -> Triple(c, x, 0f)
        h < 120f -> Triple(x, c, 0f)
        h < 180f -> Triple(0f, c, x)
        h < 240f -> Triple(0f, x, c)
        h < 300f -> Triple(x, 0f, c)
        else -> Triple(c, 0f, x)
    }

    val r = ((r1 + m) * 255f).roundToInt().coerceIn(0, 255)
    val g = ((g1 + m) * 255f).roundToInt().coerceIn(0, 255)
    val b = ((b1 + m) * 255f).roundToInt().coerceIn(0, 255)
    return 0xFF000000L or (r.toLong() shl 16) or (g.toLong() shl 8) or b.toLong()
}

internal fun compositeOver(foreground: Color, background: Color): Color {
    val fgA = foreground.alpha
    val bgA = background.alpha
    val outA = fgA + bgA * (1f - fgA)
    if (outA <= 0f) return Color.Transparent
    return Color(
        red = (foreground.red * fgA + background.red * bgA * (1f - fgA)) / outA,
        green = (foreground.green * fgA + background.green * bgA * (1f - fgA)) / outA,
        blue = (foreground.blue * fgA + background.blue * bgA * (1f - fgA)) / outA,
        alpha = outA,
    )
}

internal fun contrastRatio(foreground: Color, background: Color): Float {
    val fgLum = foreground.luminance()
    val bgLum = background.luminance()
    val lighter = maxOf(fgLum, bgLum)
    val darker = minOf(fgLum, bgLum)
    return (lighter + 0.05f) / (darker + 0.05f)
}

internal fun cardPaletteFor(colorArgb: Long): CardPalette {
    val baseColor = Color(normalizeCardColorArgb(colorArgb))
    val isDarkCard = contrastRatio(Color.White, baseColor) >= contrastRatio(Color.Black, baseColor)
    val contentColor = if (isDarkCard) {
        if (contrastRatio(PreferredLightInk, baseColor) >= WCAG_AA_CONTRAST) PreferredLightInk else Color.White
    } else {
        if (contrastRatio(PreferredDarkInk, baseColor) >= WCAG_AA_CONTRAST) PreferredDarkInk else Color.Black
    }

    val rawTopHighlight = lerp(baseColor, Color.White, if (isDarkCard) 0.10f else 0.20f)
    val rawBottomShade = lerp(baseColor, Color.Black, if (isDarkCard) 0.22f else 0.08f)
    val topHighlight = ensureContrastStop(rawTopHighlight, baseColor, contentColor)
    val bottomShade = ensureContrastStop(rawBottomShade, baseColor, contentColor)
    val gradientColors = listOf(topHighlight, baseColor, bottomShade)

    val mutedCandidates = if (isDarkCard) {
        listOf(0.82f, 0.88f, 0.94f, 1f)
    } else {
        listOf(0.78f, 0.85f, 0.92f, 1f)
    }
    val mutedContentColor = mutedCandidates
        .map { alpha -> contentColor.copy(alpha = alpha) }
        .firstOrNull { candidate ->
            gradientColors.all { stop ->
                contrastRatio(compositeOver(candidate, stop), stop) >= WCAG_AA_CONTRAST
            }
        }
        ?: contentColor

    val preferredPill = if (isDarkCard) {
        Color.White.copy(alpha = 0.16f)
    } else {
        Color.Black.copy(alpha = 0.10f)
    }
    val pillOverlay = if (isDarkCard) Color.Black else Color.White
    val fallbackCandidates = listOf(
        if (isDarkCard) 0.24f else 0.28f,
        0.45f,
        0.65f,
        0.85f,
        1f,
    ).map { alpha -> pillOverlay.copy(alpha = alpha) }
    val pillBackground = (listOf(preferredPill) + fallbackCandidates)
        .firstOrNull { candidate ->
            gradientColors.all { stop ->
                contrastRatio(contentColor, compositeOver(candidate, stop)) >= WCAG_AA_CONTRAST
            }
        }
        ?: pillOverlay

    val borderColor = if (isDarkCard) {
        Color.White.copy(alpha = 0.18f)
    } else {
        Color.Black.copy(alpha = 0.14f)
    }

    return CardPalette(
        isDarkCard = isDarkCard,
        contentColor = contentColor,
        mutedContentColor = mutedContentColor,
        pillBackground = pillBackground,
        borderColor = borderColor,
        backgroundBrush = Brush.linearGradient(
            colors = gradientColors,
            start = Offset.Zero,
            end = Offset(Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY),
        ),
        gradientColors = gradientColors,
    )
}

private fun ensureContrastStop(
    desiredStop: Color,
    anchor: Color,
    ink: Color,
): Color {
    if (contrastRatio(ink, desiredStop) >= WCAG_AA_CONTRAST) return desiredStop
    var low = 0f
    var high = 1f
    var best = anchor
    repeat(12) {
        val mid = (low + high) / 2f
        val candidate = lerp(anchor, desiredStop, mid)
        if (contrastRatio(ink, candidate) >= WCAG_AA_CONTRAST) {
            best = candidate
            low = mid
        } else {
            high = mid
        }
    }
    return best
}
