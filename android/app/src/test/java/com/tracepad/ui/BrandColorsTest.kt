package com.tracepad.ui

import android.content.Context
import androidx.compose.ui.graphics.toArgb
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tracepad.R
import com.tracepad.reminders.REMINDER_ACCENT
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * The brand colors live in two places, res/values/brand_colors.xml and TracepadBrand. This keeps them equal,
 * and keeps every other resource pointing at them instead of spelling a color out.
 */
@RunWith(AndroidJUnit4::class)
class BrandColorsTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val resDir = listOf("src/main/res", "app/src/main/res").map(::File).first { it.isDirectory }

    @Test
    fun theBrandColorsAreThePrimaryAndSecondaryNavy() {
        assertEquals(0xFF080D18.toInt(), TracepadBrand.Navy.toArgb())
        assertEquals(0xFF14213D.toInt(), TracepadBrand.NavySecondary.toArgb())
        assertEquals(TracepadBrand.Navy, TracepadLightColors.primary)
        assertEquals(TracepadBrand.NavySecondary, TracepadLightColors.secondary)
        assertEquals(TracepadBrand.Navy, TracepadDarkColors.background)
    }

    @Test
    fun theComposeBrandColorsMatchTheResources() {
        assertEquals(context.getColor(R.color.brand_navy), TracepadBrand.Navy.toArgb())
        assertEquals(context.getColor(R.color.brand_navy_secondary), TracepadBrand.NavySecondary.toArgb())
        assertEquals(context.getColor(R.color.brand_cream), TracepadBrand.Cream.toArgb())
        assertEquals(context.getColor(R.color.brand_amber), TracepadBrand.Amber.toArgb())
        assertEquals(context.getColor(R.color.brand_page_light), TracepadBrand.PageLight.toArgb())
        assertEquals(context.getColor(R.color.brand_page_dark), TracepadBrand.PageDark.toArgb())
        assertEquals(context.getColor(R.color.brand_page_light), TracepadLightColors.background.toArgb())
        assertEquals(context.getColor(R.color.brand_page_dark), TracepadDarkColors.background.toArgb())
        assertEquals(context.getColor(R.color.brand_navy), context.getColor(R.color.ic_launcher_background))
        assertEquals(context.getColor(R.color.brand_amber), REMINDER_ACCENT)
    }

    @Test
    fun noResourceSpellsOutAColorOutsideBrandColors() {
        // The tint masks (monochrome icon, notification icon, wordmark) are plain white or black on purpose.
        val masks = setOf("#FFFFFFFF", "#FF000000")
        val hex = Regex("""#[0-9A-Fa-f]{6,8}\b""")
        val found = resDir.walkTopDown()
            .filter { it.isFile && it.extension == "xml" && it.name != "brand_colors.xml" }
            .flatMap { file ->
                file.readLines().mapIndexedNotNull { i, line ->
                    if (line.trim().startsWith("<!--")) return@mapIndexedNotNull null
                    val colors = hex.findAll(line).map { it.value.uppercase() }.filter { it !in masks }.toList()
                    if (colors.isEmpty()) null else "${file.relativeTo(resDir)}:${i + 1}: ${line.trim()}"
                }
            }
            .toList()
        assertEquals(emptyList<String>(), found)
    }
}
