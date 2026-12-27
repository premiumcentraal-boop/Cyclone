package com.cyclone.mobile

import com.cyclone.mobile.ui.overlay.OverlayImeLift
import org.junit.Assert.*
import org.junit.Test

class AndroidAsksTest {
    private fun window(id: Int, type: Int, title: String, top: Int, bottom: Int, used: Boolean = true) =
        UiWindowSnapshot(id, title, type, id, used, used, UiBounds(28, top, 1052, bottom))
    private val question = window(14, 1, "Allow Camera to take pictures and record video?", 738, 1726)

    @Test fun androidsOwnQuestionIsKnownByItsWindowAlone() {
        // As measured on Android 15 and 16: one window in use, nothing of it readable, the title is the question.
        assertEquals("Allow Camera to take pictures and record video?", AndroidAsks.find(listOf(question), true, 1080, 2400)?.title)
        assertNull("a page that can be read is a page", AndroidAsks.find(listOf(question), false, 1080, 2400))
        assertNull("an app that is still starting fills the screen",
            AndroidAsks.find(listOf(UiWindowSnapshot(3, "Videos", 1, 0, true, true, UiBounds(0, 0, 1080, 2400))), true, 1080, 2400))
        assertNull("without a title nothing can be said of it", AndroidAsks.find(listOf(window(4, 1, "", 738, 1726)), true, 1080, 2400))
        assertNull("not in use", AndroidAsks.find(listOf(window(5, 1, "Tips", 738, 1726, used = false)), true, 1080, 2400))
        assertNull("a panel of the system is no question", AndroidAsks.find(listOf(window(6, 3, "Shade", 738, 1726)), true, 1080, 2400))
    }

    @Test fun aWindowThatIsUnreadableForAMomentIsNoQuestion() {
        val found = AndroidAsks.find(listOf(question), true, 1080, 2400)
        AndroidAsks.look(null, "app.notes", 0)
        assertNull("the first look", AndroidAsks.look(found, null, 1_000))
        assertNull(AndroidAsks.shown)
        assertNull("it could be read after all", AndroidAsks.look(null, "app.notes", 1_200))
        assertNull("the count starts again", AndroidAsks.look(found, null, 1_700))
        assertEquals("app.notes", AndroidAsks.look(found, null, 2_300)?.behind)
        assertNotNull(AndroidAsks.shown)
        AndroidAsks.look(null, null, 3_000)
    }

    @Test fun theOwnerIsDoneOnlyWhenTheAppItWasAboutIsBack() {
        val asked = AndroidAsks.Question(14, question.title, question.bounds, behind = "app.launcher")
        assertTrue("the app the question names", AndroidAsks.answered(asked, "app.camera", "Camera"))
        assertTrue("where it came from", AndroidAsks.answered(asked, "app.launcher", "Start"))
        assertFalse("a picker took its place", AndroidAsks.answered(asked, "system.picker", "Media picker"))
        assertFalse("a second question can't be read", AndroidAsks.answered(asked, null, null))
        assertFalse("part of a word is no name", AndroidAsks.answered(asked, "app.cam", "Cam"))
    }

    @Test fun onlyWaysOutWorkWhileItStandsThere() {
        listOf("phone.back", "phone.home", "phone.open_app").forEach { assertTrue(it, AndroidAsks.mayGoOn(it)) }
        listOf("phone.tap_point", "phone.click", "phone.type", "phone.scroll", "phone.swipe").forEach { assertFalse(it, AndroidAsks.mayGoOn(it)) }
        val words = AndroidAsks.words("Allow A to use B?")
        assertTrue("Allow A to use B?" in words && "only the owner may say yes" in words && "press back" in words && "owner_takeover" in words)
    }

    @Test fun theCardLeavesTheButtonsOfTheQuestionFree() {
        fun y(top: Int, bottom: Int, card: Int = 400) = OverlayImeLift.clearOf(130, card, 2400, top, bottom, 20, 100)
        assertEquals("not in each other's way", 130, y(700, 1800))
        assertEquals("over it, with the gap between them", 2400 - 700 + 20, y(700, 2100))
        assertEquals("little room: at the top edge, over its first words only", 2400 - 100 - 700, y(650, 1803, card = 700))
        assertEquals("a card that would reach its buttons stays where it was", 130, y(650, 1803, card = 1200))
        assertEquals("not laid out yet", 130, y(700, 2100, card = 0))
    }
}
