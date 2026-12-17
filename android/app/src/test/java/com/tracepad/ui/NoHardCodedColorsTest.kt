package com.tracepad.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Every color under ui/ comes from the theme: only TracepadTheme.kt and NoteColors.kt spell one out. */
class NoHardCodedColorsTest {
    private val uiDir = listOf("src/main/java/com/tracepad/ui", "app/src/main/java/com/tracepad/ui")
        .map(::File).first { it.isDirectory }

    private val allowed = setOf("TracepadTheme.kt", "NoteColors.kt")

    private fun offenders(pattern: Regex): List<String> = uiDir.walkTopDown()
        .filter { it.isFile && it.extension == "kt" && it.name !in allowed }
        .flatMap { file ->
            file.readLines().mapIndexedNotNull { i, line ->
                if (pattern.containsMatchIn(line)) "${file.relativeTo(uiDir)}:${i + 1}: ${line.trim()}" else null
            }
        }
        .toList()

    @Test
    fun theUiFolderIsFound() {
        assertTrue(File(uiDir, "TracepadTheme.kt").isFile)
    }

    @Test
    fun noColorLiteralOutsideTheThemeFiles() {
        assertEquals(emptyList<String>(), offenders(Regex("""Color\(0x""")))
    }

    @Test
    fun noBlackOrWhiteOutsideTheThemeFiles() {
        // Icons.kt fills its vector paths with black; Icon tints them, so they never show as black.
        val found = offenders(Regex("""Color\.(Black|White)""")).filterNot { it.startsWith("Icons.kt:") }
        assertEquals(emptyList<String>(), found)
    }
}
