package com.tracepad.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** TracepadTheme gives every screen Tracepad's light or dark colors, Roboto type and the agreed shapes. */
@RunWith(AndroidJUnit4::class)
class TracepadThemeTest {
    @get:Rule
    val compose = createComposeRule()

    private lateinit var colors: ColorScheme
    private lateinit var extra: TracepadExtraColors
    private lateinit var type: Typography
    private lateinit var shapes: Shapes

    @Before
    fun render() {
        compose.setContent {
            TracepadTheme {
                colors = MaterialTheme.colorScheme
                extra = TracepadTheme.extra
                type = MaterialTheme.typography
                shapes = MaterialTheme.shapes
            }
        }
        compose.waitForIdle()
    }

    private fun hex(value: Long) = Color(value)

    @Test
    fun lightColorsAreTheBrandColors() {
        assertEquals(TracepadLightColors, colors)
        assertEquals(TracepadLightExtraColors, extra)
        assertEquals(hex(0xFF080D18), colors.primary)
        assertEquals(hex(0xFFF7F4EC), colors.onPrimary)
        assertEquals(hex(0xFF14213D), colors.secondary)
        assertEquals(hex(0xFFF7F4EC), colors.onSecondary)
        assertEquals(hex(0xFFFDEBC8), colors.primaryContainer)
        assertEquals(hex(0xFFFDEBC8), colors.secondaryContainer)
        assertEquals(hex(0xFF080D18), colors.onPrimaryContainer)
        assertEquals(hex(0xFF080D18), colors.onSecondaryContainer)
        assertEquals(hex(0xFFF5A524), colors.tertiary)
        assertEquals(hex(0xFF080D18), colors.onTertiary)
        assertEquals(hex(0xFFFFFFFF), colors.background)
        assertEquals(hex(0xFFFFFFFF), colors.surface)
        assertEquals(hex(0xFF080D18), colors.onBackground)
        assertEquals(hex(0xFF080D18), colors.onSurface)
        assertEquals(hex(0xFF5A6478), colors.onSurfaceVariant)
        assertEquals(hex(0xFFF7F4EC), colors.surfaceVariant)
        assertEquals(hex(0xFFFFFFFF), colors.surfaceContainerLowest)
        assertEquals(hex(0xFFFFFFFF), colors.surfaceContainerLow)
        assertEquals(hex(0xFFF7F4EC), colors.surfaceContainer)
        assertEquals(hex(0xFFF7F4EC), colors.surfaceContainerHigh)
        assertEquals(hex(0xFFEFEBDF), colors.surfaceContainerHighest)
        assertEquals(hex(0xFF8A93A6), colors.outline)
        assertEquals(hex(0xFFE4E0D6), colors.outlineVariant)
        assertEquals(hex(0xFF080D18), colors.inverseSurface)
        assertEquals(hex(0xFFF7F4EC), colors.inverseOnSurface)
        assertEquals(hex(0xFFF5A524), colors.inversePrimary)
        assertEquals(hex(0xFFC5221F), colors.error)
        assertEquals(hex(0xFFFCE8E6), colors.errorContainer)
        assertEquals(hex(0xFFA50E0E), colors.onErrorContainer)
        assertEquals(hex(0xFF000000), colors.scrim)
    }

    @Test
    fun lightExtraColors() {
        assertEquals(hex(0xFFE4E0D6), extra.cardBorder)
        assertEquals(hex(0xFF080D18).copy(alpha = 0.08f), extra.chipFill)
        assertEquals(hex(0xFF080D18).copy(alpha = 0.06f), extra.buttonFill)
        assertEquals(hex(0xFF8A5300), extra.accentText)
        assertEquals(hex(0xFFDAD5C8), extra.emptyIcon)
        assertEquals(hex(0xFF8A93A6), extra.savingDot)
        assertEquals(hex(0xFF0B8043), extra.addedText)
        assertEquals(hex(0xFFE6F4EA), extra.addedFill)
        assertEquals(hex(0xFFC5221F), extra.removedText)
        assertEquals(hex(0xFFFCE8E6), extra.removedFill)
        assertNull(extra.markBorder)
    }

    @Test
    @Config(qualifiers = "night")
    fun darkModeGetsTheDarkColors() {
        assertEquals(TracepadDarkColors, colors)
        assertEquals(TracepadDarkExtraColors, extra)
        assertEquals(hex(0xFFF5A524), colors.primary)
        assertEquals(hex(0xFF080D18), colors.onPrimary)
        assertEquals(hex(0xFF14213D), colors.secondary)
        assertEquals(hex(0xFFF7F4EC), colors.onSecondary)
        assertEquals(hex(0xFF4F3E27), colors.primaryContainer)
        assertEquals(hex(0xFF4F3E27), colors.secondaryContainer)
        assertEquals(hex(0xFFF7F4EC), colors.onPrimaryContainer)
        assertEquals(hex(0xFFF7F4EC), colors.onSecondaryContainer)
        assertEquals(hex(0xFFF5A524), colors.tertiary)
        assertEquals(hex(0xFF080D18), colors.onTertiary)
        assertEquals(hex(0xFF080D18), colors.background)
        assertEquals(hex(0xFF080D18), colors.surface)
        assertEquals(hex(0xFFF7F4EC), colors.onBackground)
        assertEquals(hex(0xFFF7F4EC), colors.onSurface)
        assertEquals(hex(0xFFB4BBC9), colors.onSurfaceVariant)
        assertEquals(hex(0xFF14213D), colors.surfaceVariant)
        assertEquals(hex(0xFF080D18), colors.surfaceContainerLowest)
        assertEquals(hex(0xFF0D1424), colors.surfaceContainerLow)
        assertEquals(hex(0xFF111A30), colors.surfaceContainer)
        assertEquals(hex(0xFF14213D), colors.surfaceContainerHigh)
        assertEquals(hex(0xFF1F2C4A), colors.surfaceContainerHighest)
        assertEquals(hex(0xFF6B7590), colors.outline)
        assertEquals(hex(0xFF33405E), colors.outlineVariant)
        assertEquals(hex(0xFFF7F4EC), colors.inverseSurface)
        assertEquals(hex(0xFF080D18), colors.inverseOnSurface)
        assertEquals(hex(0xFF8A5300), colors.inversePrimary)
        assertEquals(hex(0xFFF28B82), colors.error)
        assertEquals(hex(0xFF5C2B29), colors.errorContainer)
        assertEquals(hex(0xFFF7F4EC), colors.onErrorContainer)
        assertEquals(hex(0xFF000000), colors.scrim)
    }

    @Test
    @Config(qualifiers = "night")
    fun darkExtraColors() {
        assertEquals(hex(0xFF33405E), extra.cardBorder)
        assertEquals(hex(0xFFF7F4EC).copy(alpha = 0.12f), extra.chipFill)
        assertEquals(hex(0xFFF7F4EC).copy(alpha = 0.10f), extra.buttonFill)
        assertEquals(hex(0xFFF5A524), extra.accentText)
        assertEquals(hex(0xFF33405E), extra.emptyIcon)
        assertEquals(hex(0xFF8A93A6), extra.savingDot)
        assertEquals(hex(0xFF81C995), extra.addedText)
        assertEquals(hex(0xFF81C995).copy(alpha = 0.16f), extra.addedFill)
        assertEquals(hex(0xFFF28B82), extra.removedText)
        assertEquals(hex(0xFFF28B82).copy(alpha = 0.16f), extra.removedFill)
        assertEquals(hex(0xFFF7F4EC).copy(alpha = 0.12f), extra.markBorder)
    }

    @Test
    fun typeIsTheMaterialDefaultScaleInRoboto() {
        val styles = listOf(
            type.displayLarge, type.displayMedium, type.displaySmall,
            type.headlineLarge, type.headlineMedium, type.headlineSmall,
            type.titleLarge, type.titleMedium, type.titleSmall,
            type.bodyLarge, type.bodyMedium, type.bodySmall,
            type.labelLarge, type.labelMedium, type.labelSmall,
        )
        styles.forEach { assertEquals(FontFamily.Default, it.fontFamily) }

        assertEquals(22.sp, type.titleLarge.fontSize)
        assertEquals(16.sp, type.titleMedium.fontSize)
        assertEquals(FontWeight.Medium, type.titleMedium.fontWeight)
        assertEquals(16.sp, type.bodyLarge.fontSize)
        assertEquals(24.sp, type.bodyLarge.lineHeight)
        assertEquals(14.sp, type.bodyMedium.fontSize)
        assertEquals(20.sp, type.bodyMedium.lineHeight)
        assertEquals(14.sp, type.labelLarge.fontSize)
        assertEquals(FontWeight.Medium, type.labelLarge.fontWeight)
        assertEquals(11.sp, type.labelSmall.fontSize)
        assertEquals(FontWeight.Medium, type.labelSmall.fontWeight)

        // Sizes and spacing are Material's own, untouched.
        val defaults = Typography()
        assertEquals(defaults.bodyLarge.copy(fontFamily = FontFamily.Default), type.bodyLarge)
        assertEquals(defaults.displayLarge.copy(fontFamily = FontFamily.Default), type.displayLarge)
    }

    @Test
    fun shapes() {
        assertEquals(RoundedCornerShape(4.dp), shapes.extraSmall)
        assertEquals(RoundedCornerShape(8.dp), shapes.small)
        assertEquals(RoundedCornerShape(12.dp), shapes.medium)
        assertEquals(RoundedCornerShape(16.dp), shapes.large)
        assertEquals(RoundedCornerShape(28.dp), shapes.extraLarge)
    }

    @Test
    fun noteColorsAreUnchanged() {
        assertEquals(
            listOf(null, "#f28b82", "#fff475", "#ccff90", "#aecbfa", "#e8eaed"),
            NOTE_COLORS.map { it.value },
        )
    }
}
