package com.tracepad

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.VectorDrawable
import android.view.ContextThemeWrapper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode

/** The launcher icon from Tracepad-icons/icon.svg, its themed layer, and the Android 12+ launch screen. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LauncherIconTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    private val navy = 0xFF14213D.toInt()
    private val cream = 0xFFF7F4EC.toInt()
    private val amber = 0xFFF5A524.toInt()

    @Test
    fun theAppUsesTheLauncherIconAndKeepsItsName() {
        val info = context.applicationInfo
        assertEquals(R.mipmap.ic_launcher, info.icon)
        // roundIconRes is hidden on ApplicationInfo.
        val round = info.javaClass.getField("roundIconRes").getInt(info)
        assertEquals(R.mipmap.ic_launcher_round, round)
        assertEquals("Tracepad", context.packageManager.getApplicationLabel(info).toString())
    }

    @Test
    fun bothIconsAreAdaptiveWithANavyTileAForegroundAndAMonochromeLayer() {
        for (id in listOf(R.mipmap.ic_launcher, R.mipmap.ic_launcher_round)) {
            val icon = context.getDrawable(id) as AdaptiveIconDrawable
            assertEquals(navy, (icon.background as ColorDrawable).color)
            assertTrue(icon.foreground is VectorDrawable)
            assertTrue(icon.monochrome is VectorDrawable)
        }
        assertEquals(navy, context.getColor(R.color.ic_launcher_background))
    }

    @Test
    fun theForegroundDrawsIconSvgInsideTheSafeZone() {
        val pixels = render(R.drawable.ic_launcher_foreground)
        assertEquals(Color.TRANSPARENT, pixels.at(2.0, 2.0)) // the tile is the background layer's job
        assertEquals(amber, pixels.at(22.0, 21.0)) // first dot
        assertEquals(amber, pixels.at(22.0, 26.5)) // the line between the dots
        assertEquals(amber, pixels.at(22.0, 32.0)) // second dot
        assertEquals(cream, pixels.at(22.0, 43.0)) // the hollow dot's center
        assertEquals(amber, pixels.at(22.0, 47.0)) // the hollow dot's ring
        assertEquals(navy, pixels.at(36.0, 21.0)) // first line
        assertEquals(navy, pixels.at(35.0, 32.0)) // second line
        assertEquals(navy, pixels.at(33.5, 43.0)) // third line
        assertEquals(cream, pixels.at(40.0, 27.0)) // blank page
        assertEquals(cream, pixels.at(16.0, 51.0)) // near the page's bottom-left corner
        assertEquals(cream, pixels.at(40.0, 43.0)) // past the short third line
        assertEquals(Color.TRANSPARENT, pixels.at(55.0, 32.0)) // right of the page
    }

    @Test
    fun theMonochromeLayerIsTheWhitePageWithTheTimelineAndLinesCutOut() {
        val pixels = render(R.drawable.ic_launcher_monochrome)
        val white = Color.WHITE
        assertEquals(Color.TRANSPARENT, pixels.at(2.0, 2.0))
        assertEquals(white, pixels.at(40.0, 27.0)) // page
        assertEquals(white, pixels.at(16.0, 51.0))
        assertEquals(Color.TRANSPARENT, pixels.at(22.0, 21.0)) // first dot
        assertEquals(Color.TRANSPARENT, pixels.at(22.0, 26.5)) // line
        assertEquals(Color.TRANSPARENT, pixels.at(22.0, 32.0)) // second dot
        assertEquals(Color.TRANSPARENT, pixels.at(22.0, 37.0)) // line into the ring
        assertEquals(white, pixels.at(22.0, 43.0)) // the hollow dot's center stays filled
        assertEquals(Color.TRANSPARENT, pixels.at(22.0, 47.0)) // ring
        assertEquals(Color.TRANSPARENT, pixels.at(36.0, 21.0)) // lines
        assertEquals(Color.TRANSPARENT, pixels.at(35.0, 32.0))
        assertEquals(Color.TRANSPARENT, pixels.at(33.5, 43.0))
        assertEquals(white, pixels.at(40.0, 43.0)) // past the short third line
        assertEquals(Color.TRANSPARENT, pixels.at(55.0, 32.0)) // right of the page
    }

    @Test
    fun theLaunchScreenShowsTheIconOnNavyAndTheWindowStaysWhite() {
        val theme = ContextThemeWrapper(context, R.style.Theme_Tracepad).theme
        val attrs = theme.obtainStyledAttributes(
            intArrayOf(
                android.R.attr.windowSplashScreenBackground,
                android.R.attr.windowSplashScreenAnimatedIcon,
                android.R.attr.windowBackground,
            ),
        )
        try {
            assertEquals(navy, attrs.getColor(0, 0))
            assertEquals(R.drawable.ic_launcher_foreground, attrs.getResourceId(1, 0))
            assertEquals(Color.WHITE, attrs.getColor(2, 0))
        } finally {
            attrs.recycle()
        }
    }

    /** Draws a 108dp layer at 1px per viewport unit. */
    private fun render(id: Int): Bitmap {
        val drawable: Drawable = context.getDrawable(id)!!
        val bitmap = Bitmap.createBitmap(108, 108, Bitmap.Config.ARGB_8888)
        drawable.setBounds(0, 0, 108, 108)
        drawable.draw(Canvas(bitmap))
        return bitmap
    }

    /** The pixel at a point in icon.svg's 64-unit viewBox, mapped at 72/64 with an 18-unit inset. */
    private fun Bitmap.at(x: Double, y: Double): Int = getPixel((18 + x * 1.125).toInt(), (18 + y * 1.125).toInt())
}
