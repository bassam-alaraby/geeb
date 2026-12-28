package dev.geeb.wallet.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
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
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme

    MaterialTheme(
        colorScheme = colorScheme,
        typography = GeebTypography,
        content = content,
    )
}
