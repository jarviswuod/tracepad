package com.tracepad.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tracepad.R
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode

/** The in-app logo: the full mark from icon.svg and the cropped, tintable wordmark from logo-horizontal.svg. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LogoDrawablesTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val navy = 0xFF14213D.toInt()
    private val cream = 0xFFF7F4EC.toInt()
    private val amber = 0xFFF5A524.toInt()
    private val black = 0xFF000000.toInt()

    @Test
    fun theMarkIsIconSvgInFullWithItsNavyTile() {
        val pixels = render(R.drawable.ic_logo_mark, 64, 64)
        assertEquals(Color.TRANSPARENT, pixels.getPixel(0, 0)) // outside the 14-unit corner
        assertEquals(navy, pixels.getPixel(5, 32)) // the tile, left of the page
        assertEquals(navy, pixels.getPixel(58, 32)) // the tile, right of the page
        assertEquals(navy, pixels.getPixel(32, 4)) // the tile, above the page
        assertEquals(navy, pixels.getPixel(32, 59)) // the tile, below the page
        assertEquals(amber, pixels.getPixel(22, 21)) // first dot
        assertEquals(amber, pixels.getPixel(22, 26)) // the line between the dots
        assertEquals(amber, pixels.getPixel(22, 32)) // second dot
        assertEquals(cream, pixels.getPixel(22, 43)) // the hollow dot's center
        assertEquals(amber, pixels.getPixel(22, 47)) // the hollow dot's ring
        assertEquals(navy, pixels.getPixel(36, 21)) // first line
        assertEquals(navy, pixels.getPixel(35, 32)) // second line
        assertEquals(navy, pixels.getPixel(33, 43)) // third line
        assertEquals(cream, pixels.getPixel(40, 27)) // blank page
        assertEquals(cream, pixels.getPixel(41, 43)) // past the short third line
    }

    @Test
    fun theWordmarkIsTheBlackLettersCroppedTo180By36() {
        val drawable = context.getDrawable(R.drawable.ic_logo_wordmark)!!
        assertEquals(5f, drawable.intrinsicWidth.toFloat() / drawable.intrinsicHeight, 0.01f)
        val pixels = render(R.drawable.ic_logo_wordmark, 180, 36)
        assertEquals(black, pixels.getPixel(1, 2)) // the T's bar starts at the left edge
        assertEquals(black, pixels.getPixel(10, 15)) // the T's stem
        assertEquals(Color.TRANSPARENT, pixels.getPixel(3, 15)) // under the T's bar
        assertEquals(black, pixels.getPixel(113, 34)) // the p's descender reaches the bottom edge
        assertEquals(black, pixels.getPixel(177, 3)) // the d's ascender reaches the right edge
        assertEquals(Color.TRANSPARENT, pixels.getPixel(60, 3)) // above the lowercase letters
    }

    /** Draws a drawable at 1px per viewport unit. */
    private fun render(id: Int, width: Int, height: Int): Bitmap {
        val drawable = context.getDrawable(id)!!
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        drawable.setBounds(0, 0, width, height)
        drawable.draw(Canvas(bitmap))
        return bitmap
    }
}
