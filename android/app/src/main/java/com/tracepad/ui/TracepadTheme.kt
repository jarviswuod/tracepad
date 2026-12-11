package com.tracepad.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp

/** Keep's light colors, the same greys as web/src/features/board/board.css. Light only, no dynamic color. */
val TracepadColorScheme = lightColorScheme(
    primary = Color(0xFF1A73E8),
    onPrimary = Color(0xFFFFFFFF),
    // Keep's yellow: the selected side-menu item and the create button.
    primaryContainer = Color(0xFFFEEFC3),
    onPrimaryContainer = Color(0xFF202124),
    secondaryContainer = Color(0xFFFEEFC3),
    onSecondaryContainer = Color(0xFF202124),
    background = Color(0xFFFFFFFF),
    onBackground = Color(0xFF202124),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF202124),
    surfaceVariant = Color(0xFFF1F3F4),
    onSurfaceVariant = Color(0xFF5F6368),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFFFFFF),
    surfaceContainer = Color(0xFFF1F3F4),
    surfaceContainerHigh = Color(0xFFF1F3F4),
    surfaceContainerHighest = Color(0xFFE8EAED),
    outline = Color(0xFF80868B),
    outlineVariant = Color(0xFFE0E0E0),
    inverseSurface = Color(0xFF323232),
    inverseOnSurface = Color(0xFFFFFFFF),
    inversePrimary = Color(0xFF8AB4F8),
    error = Color(0xFFD93025),
    scrim = Color(0xFF000000),
)

private fun TextStyle.roboto() = copy(fontFamily = FontFamily.Default)

/** The Material 3 default type scale in Roboto. Keep's Google Sans isn't licensed for us. */
val TracepadTypography: Typography = Typography().run {
    Typography(
        displayLarge = displayLarge.roboto(),
        displayMedium = displayMedium.roboto(),
        displaySmall = displaySmall.roboto(),
        headlineLarge = headlineLarge.roboto(),
        headlineMedium = headlineMedium.roboto(),
        headlineSmall = headlineSmall.roboto(),
        titleLarge = titleLarge.roboto(),
        titleMedium = titleMedium.roboto(),
        titleSmall = titleSmall.roboto(),
        bodyLarge = bodyLarge.roboto(),
        bodyMedium = bodyMedium.roboto(),
        bodySmall = bodySmall.roboto(),
        labelLarge = labelLarge.roboto(),
        labelMedium = labelMedium.roboto(),
        labelSmall = labelSmall.roboto(),
    )
}

val TracepadShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

/** The app's Keep-style theme. Every phone looks the same, whatever its wallpaper or dark mode. */
@Composable
fun TracepadTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = TracepadColorScheme,
        typography = TracepadTypography,
        shapes = TracepadShapes,
        content = content,
    )
}
