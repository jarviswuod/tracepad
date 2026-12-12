package com.tracepad.ui

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import androidx.test.ext.junit.runners.AndroidJUnit4

/** noteSurface draws each stored note color: as stored in light, a darker shade in dark. */
@RunWith(AndroidJUnit4::class)
class NoteColorsTest {
    private fun hex(value: Long) = Color(value)

    @Test
    fun lightDrawsTheStoredColor() {
        assertEquals(hex(0xFFF28B82), noteSurface("#f28b82", dark = false))
        assertEquals(hex(0xFFFFF475), noteSurface("#fff475", dark = false))
        assertEquals(hex(0xFFCCFF90), noteSurface("#ccff90", dark = false))
        assertEquals(hex(0xFFAECBFA), noteSurface("#aecbfa", dark = false))
        assertEquals(hex(0xFFE8EAED), noteSurface("#e8eaed", dark = false))
        assertEquals(hex(0xFFFFFFFF), noteSurface(null, dark = false))
    }

    @Test
    fun darkDrawsTheDarkShade() {
        assertEquals(hex(0xFF5C2B29), noteSurface("#f28b82", dark = true))
        assertEquals(hex(0xFF635D19), noteSurface("#fff475", dark = true))
        assertEquals(hex(0xFF345920), noteSurface("#ccff90", dark = true))
        assertEquals(hex(0xFF1E3A5F), noteSurface("#aecbfa", dark = true))
        assertEquals(hex(0xFF3C3F43), noteSurface("#e8eaed", dark = true))
    }

    @Test
    fun defaultInDarkIsTheDarkSurface() {
        assertEquals(TracepadDarkColors.surface, noteSurface(null, dark = true))
        assertEquals(hex(0xFF0E1628), noteSurface(null, dark = true))
    }

    @Test
    fun everyPaletteColorHasADarkShade() {
        NOTE_COLORS.forEach { color ->
            val light = noteSurface(color.value, dark = false)
            val dark = noteSurface(color.value, dark = true)
            assertTrue(color.name, light != dark)
        }
    }

    @Test
    fun anUppercaseStoredValueGetsTheSameShade() {
        assertEquals(hex(0xFF5C2B29), noteSurface("#F28B82", dark = true))
    }

    @Test
    fun somethingThatIsNotAColorDrawsAsDefault() {
        assertTrue(isDefaultNoteColor(null))
        assertTrue(isDefaultNoteColor("not-a-color"))
        assertFalse(isDefaultNoteColor("#f28b82"))
        assertEquals(TracepadLightColors.surface, noteSurface("not-a-color", dark = false))
        assertEquals(TracepadDarkColors.surface, noteSurface("not-a-color", dark = true))
    }

    @Test
    fun storedValuesAreUnchanged() {
        assertEquals(
            listOf(null, "#f28b82", "#fff475", "#ccff90", "#aecbfa", "#e8eaed"),
            NOTE_COLORS.map { it.value },
        )
    }
}
