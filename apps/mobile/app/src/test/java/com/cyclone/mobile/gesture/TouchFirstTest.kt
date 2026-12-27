package com.cyclone.mobile.gesture

import com.cyclone.mobile.UiBounds
import com.cyclone.mobile.UiNodeSnapshot
import com.cyclone.mobile.UiSnapshot
import com.cyclone.mobile.UiWindowSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Plan 52 run 2: a finger instead of ACTION_CLICK / ACTION_SCROLL, only when it is as safe. */
class TouchFirstTest {
    private fun node(
        path: String,
        bounds: UiBounds,
        depth: Int = path.count { it == '/' },
        window: Int = 1,
        clickable: Boolean = false,
        scrollable: Boolean = false,
        visible: Boolean = true,
        order: Int = 0,
    ) = UiNodeSnapshot(
        id = path, path = path, parentId = null, childIds = emptyList(), depth = depth, windowId = window,
        className = "android.view.View", role = "", text = "", contentDescription = "", resourceId = "",
        bounds = bounds, clickable = clickable, longClickable = false, editable = false, scrollable = scrollable,
        enabled = true, selected = false, checked = false, checkable = false, focused = false, focusable = false,
        visibleToUser = visible, order = order,
    )

    private val appWindow = UiWindowSnapshot(1, "App", 1, 0, true, true, UiBounds(0, 0, 1080, 2400))
    private val root = node("w1/0", UiBounds(0, 0, 1080, 2400))
    private val button = node("w1/0/3", UiBounds(100, 1000, 500, 1120), clickable = true)

    private fun snapshot(vararg nodes: UiNodeSnapshot, windows: List<UiWindowSnapshot> = listOf(appWindow)) =
        UiSnapshot("com.example", null, 1080, 2400, 0L, "fp", "agent", windows, listOf(root) + nodes)

    @Test fun aPlainVisibleButtonIsPressedWithAFinger() {
        assertEquals(TouchFirst.Verdict.TOUCH, TouchFirst.decide(snapshot(button), button, HandsStyle.NATURAL, HumanizePreference.AUTO))
    }

    @Test fun preciseHandsAndHumanizeOffKeepTheSemanticClick() {
        assertEquals(TouchFirst.Verdict.STYLE_PRECISE, TouchFirst.decide(snapshot(button), button, HandsStyle.PRECISE, HumanizePreference.AUTO))
        assertEquals(TouchFirst.Verdict.CALLER_OFF, TouchFirst.decide(snapshot(button), button, HandsStyle.NATURAL, HumanizePreference.OFF))
    }

    @Test fun smallHiddenOffScreenOrUnclickableTargetsKeepTheSemanticClick() {
        val small = node("w1/0/4", UiBounds(10, 10, 30, 30), clickable = true)
        assertEquals(TouchFirst.Verdict.TOO_SMALL, TouchFirst.decide(snapshot(small), small, HandsStyle.NATURAL, HumanizePreference.AUTO))
        val hidden = node("w1/0/5", UiBounds(100, 100, 400, 200), clickable = true, visible = false)
        assertEquals(TouchFirst.Verdict.NOT_VISIBLE, TouchFirst.decide(snapshot(hidden), hidden, HandsStyle.NATURAL, HumanizePreference.AUTO))
        val below = node("w1/0/6", UiBounds(100, 2350, 400, 2500), clickable = true)
        assertEquals(TouchFirst.Verdict.OFF_SCREEN, TouchFirst.decide(snapshot(below), below, HandsStyle.NATURAL, HumanizePreference.AUTO))
        val label = node("w1/0/7", UiBounds(100, 600, 500, 700))
        assertEquals(TouchFirst.Verdict.NOT_CLICKABLE, TouchFirst.decide(snapshot(label), label, HandsStyle.NATURAL, HumanizePreference.AUTO))
    }

    @Test fun somethingOnTopKeepsTheSemanticClick() {
        val badge = node("w1/0/9", UiBounds(250, 1040, 350, 1100), depth = 5)
        assertEquals(TouchFirst.Verdict.COVERED_BY_APP, TouchFirst.decide(snapshot(button, badge), button, HandsStyle.NATURAL, HumanizePreference.AUTO))
        val keyboard = UiWindowSnapshot(2, "Keyboard", 2, 5, false, false, UiBounds(0, 1050, 1080, 2400))
        assertEquals(TouchFirst.Verdict.COVERED_BY_WINDOW,
            TouchFirst.decide(snapshot(button, windows = listOf(appWindow, keyboard)), button, HandsStyle.NATURAL, HumanizePreference.AUTO))
        // Cyclone's own overlay (type 4) never counts: touches pass through it.
        val overlay = UiWindowSnapshot(3, "Cyclone", 4, 9, false, false, UiBounds(0, 0, 1080, 2400))
        assertEquals(TouchFirst.Verdict.TOUCH,
            TouchFirst.decide(snapshot(button, windows = listOf(appWindow, overlay)), button, HandsStyle.NATURAL, HumanizePreference.AUTO))
    }

    /** The Pixel run of 26 December 2026: the finger meant for a video pressed "Create" on the bar painted over it. */
    @Test fun aRowBehindABarIsNotPressedWithAFingerHoweverDeepItIsNested() {
        val page = node("w1/0/0", UiBounds(0, 0, 1080, 2400), order = 1)
        val row = node("w1/0/0/2/1/4/0", UiBounds(0, 2043, 1080, 2400), clickable = true, order = 1)
        val bar = node("w1/0/1", UiBounds(0, 2175, 1080, 2400), order = 16)
        val create = node("w1/0/1/0/2", UiBounds(540, 2175, 810, 2325), clickable = true, order = 3)
        fun verdict(target: UiNodeSnapshot, vararg nodes: UiNodeSnapshot) = TouchFirst.decide(snapshot(*nodes), target, HandsStyle.NATURAL, HumanizePreference.AUTO)
        assertEquals(TouchFirst.Verdict.COVERED_BY_APP, verdict(row, page, row, bar, create))
        assertEquals("the bar's own button lies on top", TouchFirst.Verdict.TOUCH, verdict(create, page, row, bar, create))
        val unknown = create.copy(order = 0)
        assertEquals("not known what is on top: no finger", TouchFirst.Verdict.COVERED_BY_APP,
            verdict(row.copy(order = 0), page.copy(order = 0), row.copy(order = 0), bar.copy(order = 0), unknown))
        assertEquals("a row above the bar", TouchFirst.Verdict.TOUCH, node("w1/0/0/2/1/3/0", UiBounds(0, 1600, 1080, 1950), clickable = true, order = 1).let { verdict(it, page, it, bar, create) })
    }

    @Test fun aRowWithItsOwnButtonInsideKeepsTheSemanticClick() {
        val row = node("w1/0/2", UiBounds(0, 1300, 1080, 1500), clickable = true)
        val inner = node("w1/0/2/1", UiBounds(400, 1320, 700, 1480), clickable = true)
        assertEquals(TouchFirst.Verdict.CHILD_CONTROL, TouchFirst.decide(snapshot(row, inner), row, HandsStyle.NATURAL, HumanizePreference.AUTO))
        val text = node("w1/0/2/1", UiBounds(400, 1320, 700, 1480))
        assertEquals(TouchFirst.Verdict.TOUCH, TouchFirst.decide(snapshot(row, text), row, HandsStyle.NATURAL, HumanizePreference.AUTO))
    }

    @Test fun aLargeListIsScrolledByThumbButNotFromANestedCarousel() {
        val list = node("w1/0/1", UiBounds(0, 200, 1080, 2200), scrollable = true)
        val screen = GestureBounds(0f, 0f, 1080f, 2400f)
        val planned = NaturalScroll.plan(snapshot(list), list, true, HandsStyle.NATURAL, HumanizePreference.AUTO, screen,
            Handedness.RIGHT, SeededGestureRng(4L))
        assertNotNull(planned)
        assertTrue("forward means the finger moves up", planned!!.swipe.end.y < planned.swipe.start.y)
        assertNull(NaturalScroll.plan(snapshot(list), list, true, HandsStyle.PRECISE, HumanizePreference.AUTO, screen,
            Handedness.RIGHT, SeededGestureRng(4L)))
        // A carousel across the whole lower part of the list: starts there are refused, so a start must land above it.
        val carousel = node("w1/0/1/5", UiBounds(0, 900, 1080, 2200), scrollable = true)
        repeat(50) { seed ->
            NaturalScroll.plan(snapshot(list, carousel), list, true, HandsStyle.NATURAL, HumanizePreference.AUTO, screen,
                Handedness.RIGHT, SeededGestureRng(seed.toLong()))?.let { assertTrue(it.swipe.start.y < 900f) }
        }
        val sideways = node("w1/0/8", UiBounds(0, 1000, 1080, 1300), scrollable = true)
        assertNull("a short wide strip is a carousel: semantic", NaturalScroll.plan(snapshot(sideways), sideways, true,
            HandsStyle.NATURAL, HumanizePreference.AUTO, screen, Handedness.RIGHT, SeededGestureRng(1L)))
    }

    @Test fun theThumbIsNotPutDownOnWhatFloatsOverTheList() {
        val list = node("0/1", UiBounds(0, 300, 1080, 2200), scrollable = true)
        val screen = GestureBounds(0f, 0f, 1080f, 2400f)
        val preview = node("0/0", UiBounds(0, 1300, 1080, 2000), clickable = true)
        val row = node("0/1/3", UiBounds(0, 1100, 1080, 2100), clickable = true)
        repeat(60) { seed ->
            val planned = NaturalScroll.plan(snapshot(list, preview, row), list, true, HandsStyle.NATURAL, HumanizePreference.AUTO, screen,
                Handedness.RIGHT, SeededGestureRng(seed.toLong()))
            if (planned != null) assertFalse("started on the preview", preview.bounds.contains(planned.swipe.start.x.toInt(), planned.swipe.start.y.toInt()))
        }
        val layer = node("0/2", UiBounds(0, 0, 1080, 2400), clickable = true)
        assertNotNull("a layer over everything can't be stepped round", NaturalScroll.plan(snapshot(list, layer), list, true, HandsStyle.NATURAL,
            HumanizePreference.AUTO, screen, Handedness.RIGHT, SeededGestureRng(4L)))
        assertTrue("there is room above it", (0 until 60).any { NaturalScroll.plan(snapshot(list, node("0/0", UiBounds(0, 1300, 1080, 1700), clickable = true)), list, true,
            HandsStyle.NATURAL, HumanizePreference.AUTO, screen, Handedness.RIGHT, SeededGestureRng(it.toLong())) != null })
    }
}
