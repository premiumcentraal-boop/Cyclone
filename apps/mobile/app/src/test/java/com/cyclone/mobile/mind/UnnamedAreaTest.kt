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
}
