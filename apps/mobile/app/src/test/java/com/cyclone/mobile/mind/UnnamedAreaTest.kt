package com.cyclone.mobile.mind

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UnnamedAreaTest {
    @Test fun aListIsNamedAllTheWayDown() = assertFalse(UnnamedArea.tells(2400, (0 until 12).map { it * 200 to it * 200 + 150 }, emptyList()))
    @Test fun aFormWithRoomBelowTheMiddleIsNotAPicture() = assertFalse(UnnamedArea.tells(2400, listOf(100 to 250, 500 to 650, 900 to 1050, 1700 to 1850, 2250 to 2400), emptyList()))
    @Test fun aBoardBetweenItsTitleAndABarIsUnnamed() = assertTrue(UnnamedArea.tells(2400, listOf(0 to 200, 2200 to 2400), listOf(300)))
    @Test fun aFrameAroundTheBoardDoesNotNameIt() = assertTrue(UnnamedArea.tells(2400, listOf(0 to 200, 400 to 2100, 2200 to 2400), emptyList()))
    @Test fun aPageWithoutAnyNameIsAllPicture() = assertEquals(1.0, UnnamedArea.share(2400, emptyList(), emptyList()), 1e-9)
    @Test fun anUnknownHeightSaysNothing() = assertFalse(UnnamedArea.tells(0, emptyList(), emptyList()))

    @Test fun theStretchIsTheTallestPartWithoutANameAndItsShareFollows() {
        assertEquals(348 to 2200, UnnamedArea.stretch(2400, listOf(0 to 200, 2200 to 2400), listOf(300)))
        assertEquals((2200 - 348) / 2400.0, UnnamedArea.share(2400, listOf(0 to 200, 2200 to 2400), listOf(300)), 1e-9)
        assertEquals(null, UnnamedArea.stretch(0, emptyList(), emptyList()))
    }

    @Test fun aFingerLandsNearTheMiddleWhicheverWayItGoes() {
        fun box(direction: String) = UnnamedArea.finger(direction, 0, 500, 1000, 1500).toList()
        assertEquals("up starts just under the middle", 1120, box("up")[3])
        assertEquals("down starts just above it", 880, box("down")[1])
        assertEquals(740, box("left")[2]); assertEquals(260, box("right")[0])
        listOf("up", "down", "left", "right").forEach { way ->
            val (left, top, right, bottom) = box(way)
            assertTrue(way, left >= 0 && top >= 500 && right <= 1000 && bottom <= 1500 && right - left > 500 && bottom - top > 500)
        }
    }

    @Test fun onePatchOnTheBoardIsAChangeAndAStripBelowItIsNot() {
        fun shades(vararg changed: Pair<Int, Int>) = PictureShades(4, 10, IntArray(40) { 100 }.also { a -> changed.forEach { (at, light) -> a[at] = light } })
        val before = shades()
        assertEquals(true, shades().sameBand(before, 0.2, 0.7))
        assertEquals("the picture's own noise is no change", true, shades(13 to 108).sameBand(before, 0.2, 0.7))
        assertEquals(false, shades(13 to 160).sameBand(before, 0.2, 0.7))
        assertEquals("an advert under the board moved", true, shades(37 to 250).sameBand(before, 0.2, 0.7))
        assertEquals("another size can't be compared", null, PictureShades(5, 8, IntArray(40)).sameBand(before, 0.2, 0.7))
    }
}
