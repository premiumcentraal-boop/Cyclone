package com.cyclone.mobile.ui.overlay.water

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiquidGlassTest {
    @Test fun filmIsNearlyClearOverDarkAppsAndDenseOverWhitePages() {
        assertEquals(LiquidFilm.CLEAR, LiquidFilm.alpha(0f), 1e-6f)
        assertEquals(LiquidFilm.CLEAR, LiquidFilm.alpha(.2f), 1e-6f)
        assertEquals(LiquidFilm.DENSE, LiquidFilm.alpha(.95f), 1e-6f)
        assertEquals(LiquidFilm.DENSE, LiquidFilm.alpha(1f), 1e-6f)
    }

    @Test fun filmRisesSmoothlyWithBrightness() {
        var last = 0f
        for (i in 0..100) {
            val a = LiquidFilm.alpha(i / 100f)
            assertTrue(a >= last)
            last = a
        }
    }

    @Test fun unknownPictureGetsTheMiddleFilm() {
        assertEquals(LiquidFilm.UNKNOWN, LiquidFilm.alpha(null), 0f)
        assertEquals(LiquidFilm.UNKNOWN, LiquidFilm.alpha(Float.NaN), 0f)
    }

    /** White type on the densest film over a white page keeps at least 4.5:1 (WCAG AA for the label size). */
    @Test fun whiteTypeStaysReadableOverAWhitePage() {
        val a = LiquidFilm.alpha(1f)
        // The film colour is about 0x0a0d12 (near black); under the type it is a*1.12 of it over white.
        val under = (1f - (a * 1.12f).coerceAtMost(1f))
        val linear = Math.pow(under.toDouble(), 2.2)
        val contrast = (1.0 + .05) / (linear + .05)
        assertTrue("contrast $contrast", contrast >= 4.5)
    }

    @Test fun brightnessGridAveragesTheCellsUnderTheGlass() {
        // Left half black, right half white.
        val w = 120; val h = 240
        val px = IntArray(w * h) { if (it % w < w / 2) 0xff000000.toInt() else 0xffffffff.toInt() }
        val grid = GlassSource.Brightness.of(px, w, h)
        assertEquals(0f, grid.mean(0f, 0f, .4f, 1f)!!, 1e-3f)
        assertEquals(1f, grid.mean(.55f, .2f, .4f, .5f)!!, 1e-3f)
        assertEquals(.5f, grid.mean(0f, 0f, .999f, .999f)!!, .05f)
        assertNull(grid.mean(1.2f, 0f, .2f, .2f))
    }
}
