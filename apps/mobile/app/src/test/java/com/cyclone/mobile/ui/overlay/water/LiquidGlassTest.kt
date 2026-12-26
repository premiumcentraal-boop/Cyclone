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

    private fun contrastOfWhiteOn(film: Float, tint: androidx.compose.ui.graphics.Color, page: Float): Double {
        val a = (film * 1.12f).coerceAtMost(1f)
        fun lin(c: Float) = Math.pow(c.toDouble(), 2.2)
        val r = page * (1 - a) + tint.red * a; val g = page * (1 - a) + tint.green * a; val b = page * (1 - a) + tint.blue * a
        val l = .2126 * lin(r) + .7152 * lin(g) + .0722 * lin(b)
        return 1.05 / (l + .05)
    }

    @Test fun adaptiveLookIsClearerOverDarkAppsThanTheFirstLook() {
        val dark = LiquidLook.of(GlassSource.Tone(.08f, .08f, .08f, .08f))
        assertTrue(dark.film < LiquidLook.first(.08f).film)
        assertEquals(LiquidLook.GRAPHITE, dark.tint)
    }

    @Test fun adaptiveLookKeepsWhiteTypeReadableOverAWhitePage() {
        val white = LiquidLook.of(GlassSource.Tone(1f, 1f, 1f, 1f))
        assertEquals(LiquidLook.GRAPHITE, white.tint)
        val c = contrastOfWhiteOn(white.film, white.tint, 1f)
        assertTrue("contrast $c", c >= 4.5)
    }

    @Test fun adaptiveLookTakesTheBackgroundColourAndTurnsALoudOneDown() {
        val blue = LiquidLook.of(GlassSource.Tone(.55f, .35f, .55f, .95f))
        assertTrue(blue.tint.blue > blue.tint.red && blue.tint.blue > blue.tint.green)
        assertTrue("a loud page is never made louder", blue.saturation < 1f)
        assertTrue("a quiet one keeps its life", LiquidLook.of(GlassSource.Tone(.3f, .32f, .3f, .34f)).saturation > 1.1f)
        assertTrue(blue.lift > 0f)
        // White type still reads on a bright blue page under the tinted film.
        assertTrue(contrastOfWhiteOn(blue.film, blue.tint, .8f) >= 3.0)
    }

    @Test fun noMeasureGivesTheMiddleLook() {
        assertEquals(LiquidLook.UNKNOWN, LiquidLook.of(null).film, 0f)
        assertEquals(LiquidLook.GRAPHITE, LiquidLook.of(null).tint)
    }

    @Test fun firstLookIsKept() {
        val f = LiquidLook.first(1f)
        assertEquals(LiquidFilm.DENSE, f.film, 0f); assertEquals(LiquidLook.SATURATION, f.saturation, 0f); assertEquals(0f, f.lift, 0f)
    }

    @Test fun toneAveragesColour() {
        val w = 120; val h = 240
        val px = IntArray(w * h) { 0xff3366ff.toInt() }
        val t = GlassSource.Brightness.of(px, w, h).tone(.2f, .2f, .3f, .3f)!!
        assertEquals(0x33 / 255f, t.red, 1e-3f); assertEquals(0x66 / 255f, t.green, 1e-3f); assertEquals(1f, t.blue, 1e-3f)
        assertEquals(1f - 0x33 / 255f, t.chroma, 1e-3f)
    }

    @Test fun aWhiteFieldUnderPartOfTheGlassThickensTheFilm() {
        val even = LiquidLook.of(GlassSource.Tone(.4f, .4f, .4f, .4f, peak = .4f))
        val split = LiquidLook.of(GlassSource.Tone(.4f, .4f, .4f, .4f, peak = .97f))
        assertTrue(split.film > even.film + .1f)
    }
}
