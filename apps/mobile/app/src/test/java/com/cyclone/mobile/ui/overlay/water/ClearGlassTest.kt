package com.cyclone.mobile.ui.overlay.water

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ClearGlassTest {
    @Test fun theRimStretchesThePageAndNeverMirrorsIt() {
        val edge = 72f
        var last = ClearGlass.bend(0f, edge)
        assertTrue(last > 0f)
        for (depth in 1..144) {
            // Where the glass looks: it only ever moves further in as you move further in.
            val now = depth + ClearGlass.bend(depth.toFloat(), edge)
            assertTrue("folds at $depth", now > last)
            last = now
        }
        assertEquals(0f, ClearGlass.bend(edge, edge), 1e-4f)
    }

    @Test fun aHomeScreensMissingWallpaperGetsItsColour() {
        val px = intArrayOf(0xff102030.toInt(), 0, 0x80ffffff.toInt())
        ClearGlass.fill(px, 0xff4060a0.toInt())
        assertEquals(0xff102030.toInt(), px[0])
        assertEquals(0xff4060a0.toInt(), px[1])
        assertEquals(255, px[2] ushr 24)
        assertTrue((px[2] shr 16 and 255) in 0x9e..0xa1)
    }

    private fun chroma(c: Int) = listOf(c shr 16 and 255, c shr 8 and 255, c and 255).let { it.max() - it.min() } / 255f

    /** The owner's home screen on 26 December 2026: a dark violet wallpaper, and the bar was electric blue. */
    @Test fun aDarkWallpaperWithOneStrikingColourGivesQuietGlass() {
        val striking = listOf(0xff3c14c8.toInt(), 0xff6a5a90.toInt(), 0xff20202a.toInt())
        val c = ClearGlass.wallpaper(striking, dark = true)!!
        assertEquals(255, c ushr 24)
        assertTrue("as dark as the wallpaper: ${Integer.toHexString(c)}", (c shr 8 and 255) < 60 && (c and 255) < 80)
        assertTrue("its hue, not its strength", chroma(c) in .04f.. .12f && (c and 255) > (c shr 8 and 255))
        val light = ClearGlass.wallpaper(striking, dark = false)!!
        assertTrue("a light one stays light", (light shr 8 and 255) > 140)
        assertEquals(null, ClearGlass.wallpaper(emptyList(), null))
    }

    @Test fun noColourBehindTheGlassPassesItsCeiling() {
        for (ceiling in listOf(ClearGlass.COLOUR_LINE, ClearGlass.COLOUR_CARD)) {
            assertEquals("a quiet colour comes through", .06f, ClearGlass.calm(.05f, 1.2f, ceiling), .002f)
            var last = 0f
            for (i in 1..100) { val c = ClearGlass.calm(i / 100f, 1.2f, ceiling); assertTrue(c > last); last = c }
            assertTrue(last <= ceiling)
        }
    }

    @Test fun theOutlineIsOneContinuousCurve() {
        val side = Squircle.point(0.0); val corner = Squircle.point(Math.PI / 4)
        assertEquals(1f, side.first, 1e-4f); assertEquals(0f, side.second, 1e-4f)
        assertEquals("fuller than a circle", true, corner.first > .7072f)
        assertEquals(1.0, 2 * Math.pow(corner.first.toDouble(), Squircle.CURVE), 1e-3)
        val source = java.io.File("src/main/java/com/cyclone/mobile/ui/overlay/water/ClearGlass.kt").readText()
        assertTrue("the glass program draws the same curve", source.contains("const float CURVE = ${Squircle.CURVE};"))
    }

    @Test fun onlyARunWithAMindThatWorksHasAMicrophone() {
        assertEquals("mission-7", com.cyclone.mobile.ui.overlay.RunTalk.target("mission-7", false))
        for ((id, paused) in listOf("mission-7" to true, "mission-" to false, "session-1" to false, null to false))
            assertEquals(null, com.cyclone.mobile.ui.overlay.RunTalk.target(id, paused))
    }

    @Test fun darkTonesKeepTheirOwnAndWhiteIsHeldBack() {
        for (ceiling in listOf(ClearGlass.CEILING_LINE, ClearGlass.CEILING_CARD)) {
            assertEquals(.1f, ClearGlass.held(.1f, ceiling), .002f)
            var last = 0f
            for (i in 1..100) { val h = ClearGlass.held(i / 100f, ceiling); assertTrue(h > last); last = h }
            assertTrue(last <= ceiling)
        }
    }

    /** White type over a white page, on the lighter side of the slab, keeps 4.5:1. */
    @Test fun whiteTypeStaysReadableOverAWhitePage() {
        for (ceiling in listOf(ClearGlass.CEILING_LINE, ClearGlass.CEILING_CARD)) {
            val under = ClearGlass.held(1f, ceiling * 1.05f).toDouble()
            val contrast = 1.05 / (Math.pow(under, 2.2) + .05)
            assertTrue("contrast $contrast", contrast >= 4.5)
        }
    }
}
