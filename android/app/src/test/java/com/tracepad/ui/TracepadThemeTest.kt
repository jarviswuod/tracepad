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
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** TracepadTheme gives every screen Keep's light colors, Roboto type and the agreed shapes. */
@RunWith(AndroidJUnit4::class)
class TracepadThemeTest {
    @get:Rule
    val compose = createComposeRule()

    private lateinit var colors: ColorScheme
    private lateinit var type: Typography
    private lateinit var shapes: Shapes

    @Before
    fun render() {
        compose.setContent {
            TracepadTheme {
                colors = MaterialTheme.colorScheme
                type = MaterialTheme.typography
                shapes = MaterialTheme.shapes
            }
        }
        compose.waitForIdle()
    }

    private fun hex(value: Long) = Color(value)

    @Test
    fun colorsMatchTheWebGreys() {
        assertEquals(hex(0xFFFFFFFF), colors.background)
        assertEquals(hex(0xFFFFFFFF), colors.surface)
        assertEquals(hex(0xFF202124), colors.onBackground)
        assertEquals(hex(0xFF202124), colors.onSurface)
        assertEquals(hex(0xFF5F6368), colors.onSurfaceVariant)
        assertEquals(hex(0xFFFFFFFF), colors.surfaceContainerLowest)
        assertEquals(hex(0xFFFFFFFF), colors.surfaceContainerLow)
        assertEquals(hex(0xFFF1F3F4), colors.surfaceContainer)
        assertEquals(hex(0xFFF1F3F4), colors.surfaceContainerHigh)
        assertEquals(hex(0xFFE8EAED), colors.surfaceContainerHighest)
        assertEquals(hex(0xFFF1F3F4), colors.surfaceVariant)
        assertEquals(hex(0xFF1A73E8), colors.primary)
        assertEquals(hex(0xFFFFFFFF), colors.onPrimary)
        assertEquals(hex(0xFFFEEFC3), colors.primaryContainer)
        assertEquals(hex(0xFFFEEFC3), colors.secondaryContainer)
        assertEquals(hex(0xFF202124), colors.onPrimaryContainer)
        assertEquals(hex(0xFF202124), colors.onSecondaryContainer)
        assertEquals(hex(0xFF80868B), colors.outline)
        assertEquals(hex(0xFFE0E0E0), colors.outlineVariant)
        assertEquals(hex(0xFF323232), colors.inverseSurface)
        assertEquals(hex(0xFFFFFFFF), colors.inverseOnSurface)
        assertEquals(hex(0xFF8AB4F8), colors.inversePrimary)
        assertEquals(hex(0xFFD93025), colors.error)
        assertEquals(hex(0xFF000000), colors.scrim)
    }

    @Test
    @Config(qualifiers = "night")
    fun darkModeStillGetsTheLightColors() {
        assertEquals(TracepadColorScheme, colors)
        assertEquals(hex(0xFFFFFFFF), colors.surface)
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
