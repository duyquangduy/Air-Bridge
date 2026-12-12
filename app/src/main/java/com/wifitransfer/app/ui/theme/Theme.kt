package com.wifitransfer.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.wifitransfer.app.data.settings.ThemeMode

// Bảng màu WiFi Transfer 2.0 (UI/UX v2.0)
val WftDarkBackground = Color(0xFF0A0F1C)
val WftDarkCard = Color(0xFF121B2B)
val WftDarkCardSecondary = Color(0xFF172235)
val WftDarkBorder = Color(0xFF25334A)
val WftTextSecondaryDark = Color(0xFFA2B0C4)

val WftLightBackground = Color(0xFFF5F7FB)
val WftLightCard = Color(0xFFFFFFFF)
val WftLightCardSecondary = Color(0xFFEEF2F8)
val WftLightBorder = Color(0xFFD8E0EC)
val WftLightText = Color(0xFF14263D)
val WftTextSecondaryLight = Color(0xFF5A6B82)

val WftPrimary = Color(0xFF2864E8)
val WftSuccess = Color(0xFF3DDC9B)
val WftReceiveCardDark = Color(0xFF0D3329)
val WftReceiveCardLight = Color(0xFFE6F8F0)
val WftError = Color(0xFFFF858E)
val WftErrorLight = Color(0xFFDC2626)

private val DarkColorScheme = darkColorScheme(
    primary = WftPrimary,
    onPrimary = Color.White,
    secondary = WftSuccess,
    onSecondary = Color(0xFF062117),
    error = WftError,
    onError = Color(0xFF2B0A0D),
    background = WftDarkBackground,
    onBackground = Color(0xFFF1F5F9),
    surface = WftDarkCard,
    onSurface = Color(0xFFF1F5F9),
    surfaceVariant = WftDarkCardSecondary,
    onSurfaceVariant = WftTextSecondaryDark,
    outline = WftDarkBorder,
)

private val LightColorScheme = lightColorScheme(
    primary = WftPrimary,
    onPrimary = Color.White,
    secondary = Color(0xFF16A34A),
    onSecondary = Color.White,
    error = WftErrorLight,
    onError = Color.White,
    background = WftLightBackground,
    onBackground = WftLightText,
    surface = WftLightCard,
    onSurface = WftLightText,
    surfaceVariant = WftLightCardSecondary,
    onSurfaceVariant = WftTextSecondaryLight,
    outline = WftLightBorder,
)

private val WftShapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(20.dp),
)

@Composable
fun WiFiTransferTheme(
    themeMode: ThemeMode,
    content: @Composable () -> Unit,
) {
    val useDark = when (themeMode) {
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }
    MaterialTheme(
        colorScheme = if (useDark) DarkColorScheme else LightColorScheme,
        shapes = WftShapes,
        typography = Typography(),
        content = content,
    )
}
