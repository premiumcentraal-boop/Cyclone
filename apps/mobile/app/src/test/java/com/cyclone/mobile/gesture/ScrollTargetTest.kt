package com.cyclone.mobile.gesture

import com.cyclone.mobile.UiWindowSnapshot
import com.cyclone.mobile.ElementSelector
import com.cyclone.mobile.UiBounds
import com.cyclone.mobile.UiNodeSnapshot
import com.cyclone.mobile.UiSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which area moves when areas lie inside each other. The first page is Settings, "About phone", as a Pixel reported it. */
class ScrollTargetTest {
    private fun node(path: String, vararg actions: String, bounds: UiBounds = UiBounds(0, 132, 1080, 2325), scrollable: Boolean = true,
        window: Int = 1, className: String = "android.widget.ScrollView", resourceId: String = "", visible: Boolean = true) = UiNodeSnapshot(
        id = "id-$path", path = path, parentId = null, childIds = emptyList(), depth = path.count { it == '/' }, windowId = window,
        className = className, role = "scroll_container", text = "", contentDescription = "", resourceId = resourceId, bounds = bounds,
        clickable = false, longClickable = false, editable = false, scrollable = scrollable, enabled = true, selected = false, checked = false,
        checkable = false, focused = false, focusable = false, visibleToUser = visible, actions = actions.toList(),
    )

    private fun page(vararg nodes: UiNodeSnapshot) = UiSnapshot("com.example", null, 1080, 2400, 0L, "fp", "agent", emptyList(), nodes.toList())

    private val outer = node("0/0", "ACTION_SCROLL_BACKWARD", resourceId = "content_parent")
    private val list = node("0/0/1", "ACTION_SCROLL_FORWARD", bounds = UiBounds(0, 307, 1080, 2325), resourceId = "recycler_view")
    private val row = node("0/0/1/4", scrollable = false)
    private val about = page(outer, list, row)

    private fun choice(page: UiSnapshot, selector: ElementSelector?, forward: Boolean = true) =
        ScrollTarget.choose(page, selector, forward)?.let { it.node.path to it.chosenBy }

    @Test fun theListInsideMovesWhenTheOuterAreaCannot() {
        assertEquals("0/0/1" to "can_move", choice(about, null))
        assertEquals("back up is the outer area's", "0/0" to "can_move", choice(about, null, forward = false))
    }

    @Test fun theNamedAreaIsTheOneThatMoves() {
        val two = page(node("0/1", "ACTION_SCROLL_FORWARD"), node("0/2", "ACTION_SCROLL_FORWARD"))
        assertEquals("0/2" to "named", choice(two, ElementSelector(elementId = "x", path = "0/2")))
    }

    @Test fun aNamedAreaThatCannotMoveGivesWayToTheOneInsideIt() {
        assertEquals("0/0/1" to "inside_named", choice(about, ElementSelector(path = "0/0")))
    }

    @Test fun aNamedListAtItsEndIsNotSwappedForAnother() {
        val end = page(node("0/1"), node("0/2", "ACTION_SCROLL_FORWARD"))
        assertEquals("0/1" to "named", choice(end, ElementSelector(path = "0/1")))
    }

    @Test fun aNamedRowMeansTheListAroundIt() {
        assertEquals("0/0/1" to "around_named", choice(about, ElementSelector(path = "0/0/1/4")))
    }

    @Test fun aBorrowedLabelDoesNotHideTheNamedArea() {
        assertEquals("0/0/1" to "named", choice(about, ElementSelector(path = "0/0/1", fuzzyText = "Device name")))
    }

    @Test fun anUprightPageComesBeforeARowOfCards() {
        val cards = node("0/0", "ACTION_SCROLL_FORWARD", "ACTION_16908347", bounds = UiBounds(63, 401, 1017, 788))
        val feed = node("0/1", "ACTION_SCROLL_FORWARD", "ACTION_16908346")
        assertEquals("0/1" to "can_move", choice(page(cards, feed), null))
        assertEquals("the cards are all there is", "0/0" to "can_move", choice(page(cards), null))
    }

    @Test fun anotherWindowIsNotScrolledInstead() {
        val keyboard = node("w9/0", "ACTION_SCROLL_FORWARD", window = 9)
        assertEquals("0/0" to "first", choice(page(outer, keyboard), null))
    }

    @Test fun anAreaAtItsEndIsLeftAlone() {
        assertTrue(ScrollTarget.atEnd(node("0", "ACTION_SCROLL_FORWARD"), forward = false))
        assertFalse(ScrollTarget.atEnd(node("0", "ACTION_SCROLL_FORWARD"), forward = true))
        assertFalse("it says nothing, so it is tried", ScrollTarget.atEnd(node("0"), forward = true))
    }

    @Test fun nothingToScrollIsNothing() {
        assertNull(choice(page(row), null))
        assertEquals("areas that say nothing: the first, as before", "0/5" to "first", choice(page(node("0/5"), node("0/6")), null))
    }

    private fun window(id: Int, type: Int, bounds: UiBounds, front: Boolean = false) = UiWindowSnapshot(id, "", type, id, front, front, bounds)
    private val drawn = page(node("0", scrollable = false)).copy(windows = listOf(window(1, 1, UiBounds(0, 0, 1080, 2400), true)))

    @Test fun aPageThatDoesNotSayItScrollsCanStillBeMovedByThumb() {
        assertNull(ScrollTarget.choose(drawn, null, true))
        assertEquals(UiBounds(0, 480, 1080, 1920), ScrollTarget.page(drawn, launcher = false, own = "com.cyclone.mobile"))
        // Above an open keyboard, never on it.
        val typing = drawn.copy(windows = drawn.windows + window(9, 2, UiBounds(0, 1500, 1080, 2400)))
        assertTrue(ScrollTarget.page(typing, false, "com.cyclone.mobile")!!.bottom < 1500)
    }

    @Test fun theThumbStaysOffTheHomeScreenAndAndroidsOwnScreens() {
        assertNull(ScrollTarget.page(drawn, launcher = true, own = "com.cyclone.mobile"))
        for (app in listOf("com.cyclone.mobile", "android", "com.android.systemui", "com.google.android.permissioncontroller", null))
            assertNull(ScrollTarget.page(drawn.copy(packageName = app), false, "com.cyclone.mobile"))
        assertNull("no app window in front", ScrollTarget.page(drawn.copy(windows = emptyList()), false, "com.cyclone.mobile"))
        assertNull("nothing readable there", ScrollTarget.page(drawn.copy(nodes = emptyList()), false, "com.cyclone.mobile"))
        assertNull(ScrollTarget.page(drawn.copy(windows = listOf(window(1, 1, UiBounds(0, 0, 1080, 300), true))), false, "com.cyclone.mobile"))
    }
}
