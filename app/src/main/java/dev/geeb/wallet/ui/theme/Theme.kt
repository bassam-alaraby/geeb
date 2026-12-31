package dev.geeb.wallet.ui.theme

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import dev.geeb.wallet.model.AppThemeMode
import dev.geeb.wallet.ui.motion.THEME_COLOR_DURATION_MS
import dev.geeb.wallet.ui.motion.rememberReduceMotion

private val LightColorScheme = lightColorScheme(
    primary = Color(0xFF1B5E3F),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFD2E8DC),
    onPrimaryContainer = Color(0xFF0B2E1E),
    secondary = Color(0xFF3E6350),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFCFE6D8),
    onSecondaryContainer = Color(0xFF122B1E),
    background = Color(0xFFF6F8F6),
    onBackground = Color(0xFF161D19),
    surface = Color(0xFFF6F8F6),
    onSurface = Color(0xFF161D19),
    surfaceVariant = Color(0xFFE3EAE5),
    onSurfaceVariant = Color(0xFF425048),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFEFF3F0),
    surfaceContainer = Color(0xFFE9EEEA),
    surfaceContainerHigh = Color(0xFFE1E8E3),
    outline = Color(0xFF6B7970),
    outlineVariant = Color(0xFFC5D0C8),
)

private val DarkColorScheme = darkColorScheme(
    primary = Color(0xFF76C79A),
    onPrimary = Color(0xFF072817),
    primaryContainer = Color(0xFF1B5E3F),
    onPrimaryContainer = Color(0xFFD2E8DC),
    secondary = Color(0xFF9AC4AD),
    onSecondary = Color(0xFF102A1D),
    secondaryContainer = Color(0xFF274535),
    onSecondaryContainer = Color(0xFFD0E7DA),
    background = Color(0xFF0F1411),
    onBackground = Color(0xFFE3EAE5),
    surface = Color(0xFF0F1411),
    onSurface = Color(0xFFE3EAE5),
    surfaceVariant = Color(0xFF253029),
    onSurfaceVariant = Color(0xFFA8B7AE),
    surfaceContainerLowest = Color(0xFF0A0E0C),
    surfaceContainerLow = Color(0xFF161D19),
    surfaceContainer = Color(0xFF1C2420),
    surfaceContainerHigh = Color(0xFF232D28),
    outline = Color(0xFF738279),
    outlineVariant = Color(0xFF313E36),
)

private val GeebTypography = Typography(
    headlineSmall = TextStyle(
        fontSize = 24.sp,
        lineHeight = 30.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = (-0.25).sp,
    ),
    titleLarge = TextStyle(
        fontSize = 20.sp,
        lineHeight = 26.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = (-0.15).sp,
    ),
    titleMedium = TextStyle(
        fontSize = 17.sp,
        lineHeight = 22.sp,
        fontWeight = FontWeight.SemiBold,
    ),
    bodyMedium = TextStyle(
        fontSize = 15.sp,
        lineHeight = 21.sp,
        fontWeight = FontWeight.Normal,
    ),
    labelLarge = TextStyle(
        fontSize = 14.sp,
        lineHeight = 20.sp,
        fontWeight = FontWeight.Medium,
    ),
    labelMedium = TextStyle(
        fontSize = 12.sp,
        lineHeight = 16.sp,
        fontWeight = FontWeight.Medium,
        letterSpacing = 0.2.sp,
    ),
    labelSmall = TextStyle(
        fontSize = 11.sp,
        lineHeight = 14.sp,
        fontWeight = FontWeight.Medium,
        letterSpacing = 0.3.sp,
    ),
)

@Composable
fun GeebTheme(
    themeMode: AppThemeMode = AppThemeMode.SYSTEM,
    darkTheme: Boolean = themeMode.isDark(isSystemInDarkTheme()),
    content: @Composable () -> Unit,
) {
    val targetScheme = if (darkTheme) DarkColorScheme else LightColorScheme
    val reduceMotion = rememberReduceMotion()
    val colorSpec: AnimationSpec<Color> = if (reduceMotion) {
        snap()
    } else {
        tween(durationMillis = THEME_COLOR_DURATION_MS, easing = FastOutSlowInEasing)
    }
    val colorScheme = animateColorScheme(target = targetScheme, animationSpec = colorSpec)

    MaterialTheme(
        colorScheme = colorScheme,
        typography = GeebTypography,
        content = content,
    )
}

@Composable
private fun animateColorScheme(
    target: ColorScheme,
    animationSpec: AnimationSpec<Color>,
): ColorScheme = target.copy(
    primary = animateColorAsState(target.primary, animationSpec, label = "theme_primary").value,
    onPrimary = animateColorAsState(target.onPrimary, animationSpec, label = "theme_onPrimary").value,
    primaryContainer = animateColorAsState(target.primaryContainer, animationSpec, label = "theme_primaryContainer").value,
    onPrimaryContainer = animateColorAsState(target.onPrimaryContainer, animationSpec, label = "theme_onPrimaryContainer").value,
    secondary = animateColorAsState(target.secondary, animationSpec, label = "theme_secondary").value,
    onSecondary = animateColorAsState(target.onSecondary, animationSpec, label = "theme_onSecondary").value,
    secondaryContainer = animateColorAsState(target.secondaryContainer, animationSpec, label = "theme_secondaryContainer").value,
    onSecondaryContainer = animateColorAsState(target.onSecondaryContainer, animationSpec, label = "theme_onSecondaryContainer").value,
    background = animateColorAsState(target.background, animationSpec, label = "theme_background").value,
    onBackground = animateColorAsState(target.onBackground, animationSpec, label = "theme_onBackground").value,
    surface = animateColorAsState(target.surface, animationSpec, label = "theme_surface").value,
    onSurface = animateColorAsState(target.onSurface, animationSpec, label = "theme_onSurface").value,
    surfaceVariant = animateColorAsState(target.surfaceVariant, animationSpec, label = "theme_surfaceVariant").value,
    onSurfaceVariant = animateColorAsState(target.onSurfaceVariant, animationSpec, label = "theme_onSurfaceVariant").value,
    surfaceContainerLowest = animateColorAsState(target.surfaceContainerLowest, animationSpec, label = "theme_surfaceContainerLowest").value,
    surfaceContainerLow = animateColorAsState(target.surfaceContainerLow, animationSpec, label = "theme_surfaceContainerLow").value,
    surfaceContainer = animateColorAsState(target.surfaceContainer, animationSpec, label = "theme_surfaceContainer").value,
    surfaceContainerHigh = animateColorAsState(target.surfaceContainerHigh, animationSpec, label = "theme_surfaceContainerHigh").value,
    outline = animateColorAsState(target.outline, animationSpec, label = "theme_outline").value,
    outlineVariant = animateColorAsState(target.outlineVariant, animationSpec, label = "theme_outlineVariant").value,
)
