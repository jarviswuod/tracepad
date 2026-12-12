package com.tracepad.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp

// The logo's colors: navy #14213D, cream #F7F4EC and amber #F5A524.
private val Navy = Color(0xFF14213D)
private val Cream = Color(0xFFF7F4EC)
private val Amber = Color(0xFFF5A524)

/** Tracepad's light colors: white pages, navy text, amber accents. No dynamic color. */
val TracepadLightColors = lightColorScheme(
    primary = Navy,
    onPrimary = Cream,
    // The selected side-menu item and the create button.
    primaryContainer = Color(0xFFFDEBC8),
    onPrimaryContainer = Navy,
    secondaryContainer = Color(0xFFFDEBC8),
    onSecondaryContainer = Navy,
    tertiary = Amber,
    onTertiary = Navy,
    background = Color(0xFFFFFFFF),
    onBackground = Navy,
    surface = Color(0xFFFFFFFF),
    onSurface = Navy,
    surfaceVariant = Cream,
    onSurfaceVariant = Color(0xFF5A6478),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFFFFFF),
    surfaceContainer = Cream,
    surfaceContainerHigh = Cream,
    surfaceContainerHighest = Color(0xFFEFEBDF),
    outline = Color(0xFF8A93A6),
    outlineVariant = Color(0xFFE4E0D6),
    inverseSurface = Navy,
    inverseOnSurface = Cream,
    inversePrimary = Amber,
    error = Color(0xFFC5221F),
    errorContainer = Color(0xFFFCE8E6),
    onErrorContainer = Color(0xFFA50E0E),
    scrim = Color(0xFF000000),
)

/** Tracepad's dark colors: a deep navy page, cream text, amber accents. */
val TracepadDarkColors = darkColorScheme(
    primary = Amber,
    onPrimary = Navy,
    primaryContainer = Color(0xFF4F3E27),
    onPrimaryContainer = Cream,
    secondaryContainer = Color(0xFF4F3E27),
    onSecondaryContainer = Cream,
    tertiary = Amber,
    onTertiary = Navy,
    background = Color(0xFF0E1628),
    onBackground = Cream,
    surface = Color(0xFF0E1628),
    onSurface = Cream,
    surfaceVariant = Color(0xFF1F2C4A),
    onSurfaceVariant = Color(0xFFB4BBC9),
    surfaceContainerLowest = Color(0xFF0E1628),
    surfaceContainerLow = Color(0xFF131D32),
    surfaceContainer = Color(0xFF18243F),
    surfaceContainerHigh = Color(0xFF1F2C4A),
    surfaceContainerHighest = Color(0xFF283658),
    outline = Color(0xFF6B7590),
    outlineVariant = Color(0xFF33405E),
    inverseSurface = Cream,
    inverseOnSurface = Navy,
    inversePrimary = Color(0xFF8A5300),
    error = Color(0xFFF28B82),
    errorContainer = Color(0xFF5C2B29),
    onErrorContainer = Cream,
    scrim = Color(0xFF000000),
)

/** Colors the Material scheme has no role for. Read them as [TracepadTheme.extra]. */
@Immutable
data class TracepadExtraColors(
    /** The edge of a default (white) card and of the conflict screen's panes. */
    val cardBorder: Color,
    /** A label chip on a card, the editor and a read-only note. */
    val chipFill: Color,
    /** The editor's round bar buttons and its More pill. */
    val buttonFill: Color,
    /** The "Archived" mark on a search result. */
    val accentText: Color,
    /** The big icon on an empty page. */
    val emptyIcon: Color,
    /** The editor's saving dot. */
    val savingDot: Color,
    /** Added words in a compare. */
    val addedText: Color,
    val addedFill: Color,
    /** Removed words in a compare. */
    val removedText: Color,
    val removedFill: Color,
    /** The edge drawn around the logo's navy tile, so it stands out on a dark page. Null in light. */
    val markBorder: Color?,
)

val TracepadLightExtraColors = TracepadExtraColors(
    cardBorder = Color(0xFFE4E0D6),
    chipFill = Navy.copy(alpha = 0.08f),
    buttonFill = Navy.copy(alpha = 0.06f),
    accentText = Color(0xFF8A5300),
    emptyIcon = Color(0xFFDAD5C8),
    savingDot = Color(0xFF8A93A6),
    addedText = Color(0xFF0B8043),
    addedFill = Color(0xFFE6F4EA),
    removedText = Color(0xFFC5221F),
    removedFill = Color(0xFFFCE8E6),
    markBorder = null,
)

val TracepadDarkExtraColors = TracepadExtraColors(
    cardBorder = Color(0xFF33405E),
    chipFill = Cream.copy(alpha = 0.12f),
    buttonFill = Cream.copy(alpha = 0.10f),
    accentText = Amber,
    emptyIcon = Color(0xFF33405E),
    savingDot = Color(0xFF8A93A6),
    addedText = Color(0xFF81C995),
    addedFill = Color(0xFF81C995).copy(alpha = 0.16f),
    removedText = Color(0xFFF28B82),
    removedFill = Color(0xFFF28B82).copy(alpha = 0.16f),
    markBorder = Cream.copy(alpha = 0.12f),
)

private val LocalTracepadExtraColors = staticCompositionLocalOf { TracepadLightExtraColors }

/** Whether the current theme is the dark one. */
private val LocalTracepadDark = staticCompositionLocalOf { false }

object TracepadTheme {
    val extra: TracepadExtraColors
        @Composable @ReadOnlyComposable get() = LocalTracepadExtraColors.current

    val isDark: Boolean
        @Composable @ReadOnlyComposable get() = LocalTracepadDark.current
}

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

/** The app's theme in Tracepad's colors, light or [dark]. It follows the phone's dark mode. No dynamic color. */
@Composable
fun TracepadTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    CompositionLocalProvider(
        LocalTracepadExtraColors provides if (dark) TracepadDarkExtraColors else TracepadLightExtraColors,
        LocalTracepadDark provides dark,
    ) {
        MaterialTheme(
            colorScheme = if (dark) TracepadDarkColors else TracepadLightColors,
            typography = TracepadTypography,
            shapes = TracepadShapes,
            content = content,
        )
    }
}
