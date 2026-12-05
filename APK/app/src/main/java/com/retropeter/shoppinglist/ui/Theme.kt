package com.retropeter.shoppinglist.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// Same look as the iOS app: brand green (#297A57) on iOS-style grouped
// backgrounds (light gray / black) with white / dark gray cards. Fixed colors,
// no wallpaper-based dynamic color.
private val LightColors = lightColorScheme(
    primary = Color(0xFF297A57),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFE5F2E9),
    onPrimaryContainer = Color(0xFF0F3D29),
    secondary = Color(0xFF52625A),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFDCE9E1),
    onSecondaryContainer = Color(0xFF17221C),
    tertiary = Color(0xFF007AFF),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFD6E8FF),
    onTertiaryContainer = Color(0xFF001D3D),
    error = Color(0xFFFF3B30),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFE5E3),
    onErrorContainer = Color(0xFF5C0A04),
    background = Color(0xFFF2F2F7),
    onBackground = Color(0xFF000000),
    surface = Color(0xFFF2F2F7),
    onSurface = Color(0xFF000000),
    surfaceVariant = Color(0xFFE5E5EA),
    onSurfaceVariant = Color(0xFF6D6D72),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFFFFFF),
    surfaceContainer = Color(0xFFFFFFFF),
    surfaceContainerHigh = Color(0xFFFFFFFF),
    surfaceContainerHighest = Color(0xFFE5E5EA),
    outline = Color(0xFF8E8E93),
    outlineVariant = Color(0xFFC6C6C8),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF2F8A63),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFF1B3A2D),
    onPrimaryContainer = Color(0xFFBFE6D3),
    secondary = Color(0xFFA9BCB1),
    onSecondary = Color(0xFF1B2A22),
    secondaryContainer = Color(0xFF2C3A32),
    onSecondaryContainer = Color(0xFFDCE9E1),
    tertiary = Color(0xFF0A84FF),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFF0B3A6B),
    onTertiaryContainer = Color(0xFFD6E8FF),
    error = Color(0xFFFF453A),
    onError = Color(0xFF000000),
    errorContainer = Color(0xFF5C0A04),
    onErrorContainer = Color(0xFFFFDAD6),
    background = Color(0xFF000000),
    onBackground = Color(0xFFFFFFFF),
    surface = Color(0xFF000000),
    onSurface = Color(0xFFFFFFFF),
    surfaceVariant = Color(0xFF2C2C2E),
    onSurfaceVariant = Color(0xFFAEAEB2),
    surfaceContainerLowest = Color(0xFF000000),
    surfaceContainerLow = Color(0xFF1C1C1E),
    surfaceContainer = Color(0xFF1C1C1E),
    surfaceContainerHigh = Color(0xFF2C2C2E),
    surfaceContainerHighest = Color(0xFF3A3A3C),
    outline = Color(0xFF636366),
    outlineVariant = Color(0xFF38383A),
)

@Composable
fun ShoppingListTheme(content: @Composable () -> Unit) {
    val colors = if (isSystemInDarkTheme()) DarkColors else LightColors
    MaterialTheme(colorScheme = colors, content = content)
}
