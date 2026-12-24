package com.cyclone.mobile

import com.cyclone.mobile.fastpath.MutationGrounding
import com.cyclone.mobile.gesture.GestureBounds
import com.cyclone.mobile.gesture.GesturePoint
import com.cyclone.mobile.gesture.HandGestureRequest
import com.cyclone.mobile.gesture.HandGestures
import com.cyclone.mobile.gesture.Handedness
import com.cyclone.mobile.gesture.HandsStyle
import com.cyclone.mobile.gesture.SeededGestureRng
import com.cyclone.mobile.gesture.TouchGestureKind
import com.cyclone.mobile.policy.GateClass
import com.cyclone.mobile.policy.GateClassifier
import com.cyclone.mobile.record.RecordPrivacy
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot

/** The drawing pad: a line over the live screen, judged along its whole length before a finger moves. */
class DrawnPathTest {
    private val tool = HandGestureRequest.DRAW_PATH
    private val viewport = GestureBounds(0f, 0f, 1080f, 2400f)
    private val app = UiWindowSnapshot(1, "App", 1, 0, true, true, UiBounds(0, 0, 1080, 2400))
    private val statusBar = UiWindowSnapshot(2, "", 3, 9, false, false, UiBounds(0, 0, 1080, 110))
    private val keyboard = UiWindowSnapshot(3, "Keyboard", 2, 5, false, false, UiBounds(0, 1500, 1080, 2400))

    private fun node(id: String, bounds: UiBounds, text: String = "", className: String = "android.widget.FrameLayout", clickable: Boolean = false,
                     editable: Boolean = false, password: Boolean = false, range: String? = null, actions: List<String> = emptyList(), path: String = "w1/0/$id") =
        UiNodeSnapshot(id = id, path = path, parentId = null, childIds = emptyList(), depth = path.count { it == '/' }, windowId = 1, className = className,
            role = "", text = text, contentDescription = "", resourceId = id, bounds = bounds, clickable = clickable, longClickable = false,
            editable = editable, scrollable = false, enabled = true, selected = false, checked = false, checkable = false, focused = false,
            focusable = false, visibleToUser = true, actions = actions, password = password, range = range)

    private val page = node("0", UiBounds(0, 0, 1080, 2400), path = "w1/0")
    private val map = node("1", UiBounds(0, 200, 1080, 2300), "Map", clickable = true, className = "android.view.TextureView")
    private val file = node("2", UiBounds(60, 300, 1020, 420), "Holiday.pdf", clickable = true)
    private val trash = node("3", UiBounds(800, 2000, 1040, 2160), "Trash", clickable = true)
    private val delete = node("4", UiBounds(400, 1000, 700, 1100), "Delete", clickable = true)
    private val secret = node("5", UiBounds(400, 1200, 700, 1300), editable = true, password = true)

    private fun shot(vararg nodes: UiNodeSnapshot, windows: List<UiWindowSnapshot> = listOf(app, statusBar), pkg: String = "com.example") =
        UiSnapshot(pkg, null, 1080, 2400, 0L, "fp", "agent", windows, listOf(page) + nodes)

    private fun points(vararg xy: Pair<Double, Double>) = JSONArray(xy.map { JSONArray(listOf(it.first, it.second)) })
    private fun draw(vararg xy: Pair<Double, Double>) = JSONObject().put("points", points(*xy))
    private fun plan(params: JSONObject, snapshot: UiSnapshot, style: HandsStyle = HandsStyle.NATURAL, seed: Long = 7, label: String? = null) =
        HandGestureTools.plan(tool, params, snapshot, viewport, style, Handedness.RIGHT, SeededGestureRng(seed),
            resolveTo = { sel -> snapshot.nodes.firstOrNull { it.id == sel.elementId } }, appLabel = label)
    private fun ready(plan: HandGestureTools.Plan) = (plan as HandGestureTools.Plan.Ready).prepared
    private fun refused(plan: HandGestureTools.Plan) = (plan as HandGestureTools.Plan.Refused).message
    private fun gate(plan: HandGestureTools.Plan) = ready(plan).gateLabels.let { if (it.isEmpty()) null else GateClassifier.classify(tool, it) }

    @Test fun `a request is shares of the screen, bounded, and never pixels`() {
        fun problem(json: JSONObject) = HandGestureRequest.parse(tool, json).second
        val good = HandGestureRequest.parse(tool, draw(0.2 to 0.5, 0.8 to 0.5).put("speed", "fast")).first as HandGestureRequest.DrawnPath
        assertEquals(TouchGestureKind.PATH, good.kind)
        assertNotNull(problem(JSONObject()))
        assertNotNull(problem(draw(0.2 to 0.5)))
        assertNotNull(problem(draw(200.0 to 500.0, 800.0 to 500.0)))
        assertNotNull(problem(JSONObject().put("points", JSONArray(List(65) { JSONArray(listOf(0.5, 0.5)) }))))
        assertNotNull(problem(draw(0.2 to 0.5, 0.8 to 0.5).put("x1", 3)))
        assertNotNull(problem(draw(0.2 to 0.5, 0.8 to 0.5).put("speed", "warp")))
        assertNotNull(problem(draw(0.2 to 0.5, 0.8 to 0.5).put("holdMs", 5000)))
        assertNotNull(problem(draw(0.2 to 0.5, 0.8 to 0.5).put("durationMs", 60000)))
        assertNotNull(problem(draw(0.2 to 0.5, 0.8 to 0.5).put("ending", "smash")))
        assertNotNull("points stay refused elsewhere", HandGestureRequest.parse("phone.drag", draw(0.2 to 0.5, 0.8 to 0.5).put("direction", "up")).second)
    }

    @Test fun `the finger follows the line, never leaves the width that was checked, and is done in time`() {
        val xy = arrayOf(0.2 to 0.3, 0.8 to 0.3, 0.8 to 0.6, 0.2 to 0.6, 0.5 to 0.8)
        val line = HandGestures.pathOnScreen(xy.map { GesturePoint(it.first.toFloat(), it.second.toFloat()) }, viewport, viewport)!!
        fun off(p: GesturePoint) = line.zipWithNext().minOf { (a, b) ->
            val l2 = (b.x - a.x) * (b.x - a.x) + (b.y - a.y) * (b.y - a.y)
            val t = (((p.x - a.x) * (b.x - a.x) + (p.y - a.y) * (b.y - a.y)) / l2).coerceIn(0f, 1f)
            hypot(p.x - (a.x + t * (b.x - a.x)), p.y - (a.y + t * (b.y - a.y)))
        }
        for (seed in 1L..40L) for (style in HandsStyle.entries) for (speed in listOf("slow", "normal", "fast")) {
            val g = ready(plan(draw(*xy).put("speed", speed).put("holdMs", 1200).put("ending", "rest"), shot(map), style, seed)).gesture
            val motion = g.strokes.single().motion
            assertTrue(motion.points.all { off(it.point) < HandGestures.PATH_REACH_PX })
            assertTrue(motion.start.distanceTo(line.first()) < 1f && motion.end.distanceTo(line.last()) < 1f)
            assertTrue("${g.durationMs}", g.durationMs <= 4_500L)
            assertEquals("it waits on one spot", 1f, motion.start.distanceTo(motion.points[1].point), 0.001f)
            assertEquals(1200L, motion.points[1].tMs)
        }
        val slow = ready(plan(draw(*xy).put("speed", "slow"), shot(map))).gesture.durationMs
        val fast = ready(plan(draw(*xy).put("speed", "fast"), shot(map))).gesture.durationMs
        assertTrue("$slow $fast", slow > fast * 2)
        assertEquals(700L, ready(plan(draw(*xy).put("durationMs", 700), shot(map), HandsStyle.PRECISE)).gesture.durationMs)
    }

    /** Android shows whole pixels (rounded or cut) and ends a piece at its last visible change. */
    @Test fun `a wait lasts as long as it says`() {
        val path = HandGestures.waiting(GesturePoint(324f, 720.4f), GesturePoint(325f, 720.4f))
        val lengths = path.zipWithNext().map { (a, b) -> a.distanceTo(b) }
        assertEquals(GesturePoint(325f, 720.4f), path.last())
        for (pixel in listOf<(Float) -> Int>({ Math.round(it) }, { it.toInt() })) {
            assertTrue(path.dropLast(1).all { pixel(it.x) == 324 && pixel(it.y) == pixel(720.4f) })
            assertEquals(325, pixel(path.last().x))
        }
        assertTrue("the visible step comes at the very end", lengths.last() / lengths.sum() < 0.03f)
    }

    @Test fun `a finger that waits first never stands perfectly still, because Android skips such a wait`() {
        for (style in HandsStyle.entries) {
            val motion = ready(plan(draw(0.3 to 0.3, 0.7 to 0.3).put("holdMs", 1200).put("durationMs", 200), shot(map), style)).gesture.strokes.single().motion
            assertTrue("$style: ${motion.durationMs}", motion.durationMs in 1_390L..1_600L)
            val waiting = motion.points.filter { it.tMs <= 1_200L }
            assertTrue("$style moves", waiting.zipWithNext().all { (a, b) -> a.x != b.x || a.y != b.y })
            assertTrue("$style stays", waiting.all { kotlin.math.abs(it.x - waiting[0].x) <= 1f && it.y == waiting[0].y })
            assertEquals(1_200L, waiting.last().tMs)
        }
    }

    @Test fun `a harmless line over a map asks nobody and the result holds the line`() {
        val p = ready(plan(draw(0.3 to 0.5, 0.7 to 0.6), shot(map)))
        assertTrue(p.gateLabels.isEmpty())
        assertEquals(listOf(300, 500, 700, 600), p.gesture.facts["line"])
    }

    @Test fun `points can be measured inside a control`() {
        val seek = node("6", UiBounds(100, 600, 980, 700), "Volume", "android.widget.SeekBar", range = "3/10", clickable = true)
        val p = ready(plan(draw(0.1 to 0.5, 0.9 to 0.5).put("elementId", "6"), shot(seek)))
        assertEquals(188f, p.gesture.strokes.single().motion.start.x, 2f)
        assertEquals(650f, p.gesture.strokes.single().motion.start.y, 2f)
    }

    @Test fun `delete anywhere on the line asks the owner, at its start, on the way and at its end`() {
        assertEquals(GateClass.DELETE, gate(plan(draw(0.5 to 0.43, 0.5 to 0.8), shot(map, delete))))
        assertEquals(GateClass.DELETE, gate(plan(draw(0.5 to 0.2, 0.5 to 0.8), shot(map, delete))))
        assertEquals("beside it, within a finger", GateClass.DELETE, gate(plan(draw(0.66 to 0.2, 0.66 to 0.8), shot(map, delete))))
        assertEquals("dropped on the bin", GateClass.DELETE, gate(plan(draw(0.5 to 0.15, 0.85 to 0.866).put("holdMs", 700), shot(file, trash))))
        assertNull(gate(plan(draw(0.2 to 0.2, 0.2 to 0.8), shot(map, delete))))
        // The question must be the same when the agent asks again after the owner's yes, whatever the hand does.
        val words = (1L..30L).map { ready(plan(draw(0.5 to 0.2, 0.5 to 0.8), shot(map, delete), seed = it)).gateLabels }.toSet()
        assertEquals(1, words.size)
    }

    @Test fun `a harmless control before it does not hide a consequential one`() {
        val block = node("7", UiBounds(400, 700, 700, 800), "Block", clickable = true)
        val pay = node("8", UiBounds(400, 1300, 700, 1400), "Pay now", clickable = true)
        val send = node("9", UiBounds(400, 1500, 700, 1600), "Send", clickable = true)
        assertNotNull(gate(plan(draw(0.5 to 0.2, 0.5 to 0.8), shot(map, block, pay, send))))
        assertEquals(GateClass.PAY, gate(plan(draw(0.5 to 0.2, 0.5 to 0.6), shot(map, block, pay))))
        assertEquals(GateClass.SEND, gate(plan(draw(0.5 to 0.2, 0.5 to 0.8), shot(map, block, send))))
    }

    @Test fun `swiping a row sideways does what the row offers`() {
        val mail = node("10", UiBounds(0, 500, 1080, 700), "Lunch on Friday?", clickable = true, actions = listOf("ACTION_CLICK", "Delete"))
        val rest = node("11", UiBounds(0, 700, 1080, 2300), "List")
        assertEquals(GateClass.DELETE, gate(plan(draw(0.2 to 0.25, 0.9 to 0.25), shot(mail, rest))))
        assertNull(gate(plan(draw(0.5 to 0.25, 0.5 to 0.7), shot(mail, rest))))
    }

    @Test fun `password and code fields, the keyboard, system bars and unlock patterns are refused`() {
        assertTrue(refused(plan(draw(0.5 to 0.2, 0.5 to 0.8), shot(map, secret))).contains("password"))
        val code = node("otp", UiBounds(400, 1200, 700, 1300), editable = true)
        assertTrue(refused(plan(draw(0.5 to 0.2, 0.5 to 0.8), shot(map, code))).contains("password"))
        assertTrue(refused(plan(draw(0.2 to 0.7, 0.8 to 0.7), shot(map, windows = listOf(app, keyboard)))).contains("keyboard"))
        assertTrue(refused(plan(draw(0.5 to 0.5, 0.5 to 0.01), shot(map))).contains("system bar"))
        assertTrue("no window known", refused(plan(draw(0.5 to 0.5, 0.5 to 0.3), shot(map, windows = emptyList()))).isNotBlank())
        assertTrue(refused(plan(draw(0.01 to 0.5, 0.6 to 0.5), shot(map))).contains("edge"))
        val grid = node("lockPattern", UiBounds(100, 1000, 980, 1900), className = "com.android.internal.widget.LockPatternView")
        assertTrue(refused(plan(draw(0.2 to 0.5, 0.8 to 0.7), shot(grid))).contains("pattern"))
        assertTrue(refused(plan(draw(0.2 to 0.5, 0.8 to 0.7), shot(map, node("12", UiBounds(0, 210, 1080, 300), "Teken je patroon")))).contains("pattern"))
    }

    @Test fun `cyclone itself and money apps are refused`() {
        assertTrue(refused(plan(draw(0.3 to 0.5, 0.7 to 0.5), shot(map, pkg = "com.cyclone.mobile"))).contains("own screens"))
        assertTrue(refused(plan(draw(0.3 to 0.5, 0.7 to 0.5), shot(map, pkg = "com.paypal.android"))).contains("banking"))
        assertTrue(refused(plan(draw(0.3 to 0.5, 0.7 to 0.5), shot(map), label = "Rabobank")).contains("banking"))
    }

    @Test fun `a line that stays on one button is a press and is refused, a slider is not`() {
        val login = node("13", UiBounds(100, 1000, 980, 1140), "Continue", clickable = true)
        assertTrue(refused(plan(draw(0.3 to 0.445, 0.7 to 0.445), shot(login))).contains("phone.click"))
        val seek = node("14", UiBounds(100, 1000, 980, 1140), "Volume", "android.widget.SeekBar", clickable = true)
        ready(plan(draw(0.3 to 0.445, 0.7 to 0.445), shot(seek)))
        val chat = arrayOf(node("16", UiBounds(0, 1000, 1080, 1200), clickable = true), node("17", UiBounds(200, 1010, 700, 1080), "Sam", path = "w1/0/16/0"),
            node("18", UiBounds(200, 1100, 700, 1180), "See you there", path = "w1/0/16/1"))
        ready(plan(draw(0.8 to 0.46, 0.2 to 0.46), shot(*chat)))
        assertTrue("up and down on a row is still a press", refused(plan(draw(0.5 to 0.43, 0.5 to 0.49), shot(*chat))).contains("phone.click"))
    }

    @Test fun `every signature asks and leaves no line behind`() {
        val pad = node("signature_pad", UiBounds(60, 1200, 1020, 1700), className = "android.view.View")
        val p = ready(plan(draw(0.2 to 0.55, 0.8 to 0.65), shot(pad)))
        assertEquals(GateClass.GRANT, GateClassifier.classify(tool, p.gateLabels))
        assertNull(p.gesture.facts["line"])
        val hint = node("15", UiBounds(0, 1100, 1080, 1180), "Sign here")
        assertEquals(GateClass.GRANT, gate(plan(draw(0.2 to 0.55, 0.8 to 0.65), shot(hint))))
        val signed = JSONObject().put("humanGesture", JSONObject().put("signature", true))
        assertEquals("<2 places>", RecordPrivacy.drawn(draw(0.2 to 0.5, 0.8 to 0.6), signed, null).get("points"))
        assertEquals("<2 places>", RecordPrivacy.drawn(draw(0.2 to 0.5, 0.8 to 0.6), null, "POLICY_DENIED").get("points"))
        assertEquals("<2 places>", RecordPrivacy.drawn(draw(0.2 to 0.5, 0.8 to 0.6), null, "CAPABILITY_UNAVAILABLE").get("points"))
        assertEquals(2, RecordPrivacy.drawn(draw(0.2 to 0.5, 0.8 to 0.6), JSONObject(), null).getJSONArray("points").length())
    }

    @Test fun `a clock may tick between picture and line, a control may not move`() {
        fun seen(vararg n: UiNodeSnapshot) = JSONArray(n.map { it.toJson() })
        val later = file.copy(text = "Holiday (2).pdf")
        assertTrue(MutationGrounding.sameLayout(seen(page, file, trash), listOf(page, later, trash)))
        assertFalse(MutationGrounding.sameLayout(seen(page, file, trash), listOf(page, file.copy(bounds = UiBounds(60, 500, 1020, 620)), trash)))
        assertFalse(MutationGrounding.sameLayout(seen(page, file), listOf(page, file, trash)))
        assertFalse(MutationGrounding.sameLayout(null, listOf(page)))
    }

    @Test
    fun `an outside agent gets no picture of a private screen`() {
        fun why(app: String?, label: String?, nodes: String) =
            com.cyclone.mobile.gateway.GatewayCaptureAdapter.agentPictureRefusal(app, label, org.json.JSONArray(nodes))
        org.junit.Assert.assertNull(why("com.example.maps", "Maps", """[{"text":"Amsterdam","visibleToUser":true}]"""))
        assertTrue(why(null, null, "[]") != null)
        assertTrue(why("com.example.mail", "Mail", """[{"text":"","password":true,"visibleToUser":true}]""") != null)
        assertTrue(why("com.google.android.apps.authenticator2", "Authenticator", "[]") != null)
        assertTrue(why("com.paypal.android.p2pmobile", "PayPal", "[]") != null)
    }

    @Test fun `a swipe goes on when the page moved elsewhere, not when what lies under it changed`() {
        fun seen(vararg n: UiNodeSnapshot) = JSONArray(n.map { it.toJson() })
        fun under(before: JSONArray?, vararg now: UiNodeSnapshot) = MutationGrounding.sameUnder(before, now.toList(), 60, 900, 1020, 1100)
        val board = page.copy(bounds = UiBounds(0, 800, 1080, 1300), scrollable = true)
        val ad = file.copy(bounds = UiBounds(0, 100, 500, 220))
        val row = file.copy(bounds = UiBounds(0, 950, 1080, 1050))
        // Something moved or came and went away from the finger's way.
        assertTrue(under(seen(board, ad), board, ad.copy(bounds = UiBounds(80, 100, 580, 220))))
        assertTrue(under(seen(board, ad), board))
        assertTrue(under(seen(board, row), board, row.copy(text = "12:01")))
        // Another row slid under the finger, one left, or a button came up there.
        assertFalse(under(seen(board, row), board, row.copy(bounds = UiBounds(0, 1050, 1080, 1150))))
        assertFalse(under(seen(board, row), board))
        assertFalse(under(seen(board), board, row))
        assertFalse(under(null, board))
    }

    @Test fun `a press goes on while a clock runs, never on a button that moved, changed its words or was covered`() {
        fun seen(vararg n: UiNodeSnapshot) = JSONArray(n.map { it.toJson() })
        val clock = file.copy(bounds = UiBounds(0, 100, 1080, 200), text = "00:01", clickable = false)
        val go = file.copy(bounds = UiBounds(60, 900, 1020, 1050), text = "Continue")
        val label = go.copy(bounds = UiBounds(400, 940, 680, 1010), text = "Continue", clickable = false)
        val target = org.json.JSONObject().put("bounds", go.bounds.toJson())
        fun same(vararg now: UiNodeSnapshot, words: Boolean = true) = MutationGrounding.sameTarget(target, seen(page, clock, go, label), now.toList(), words)
        fun at(vararg now: UiNodeSnapshot) = MutationGrounding.sameAt(seen(page, clock, go, label), now.toList(), 540, 975)
        val later = clock.copy(text = "00:02")
        assertTrue(same(page, later, go, label)); assertTrue(at(page, later, go, label))
        val moved = UiBounds(60, 1000, 1020, 1150)
        for (now in listOf(listOf(page, later, go.copy(bounds = moved), label), listOf(page, later, go.copy(text = "Pay €5"), label),
            listOf(page, later, go, label.copy(text = "Delete")), listOf(page, later, go), listOf(page, later, label), emptyList(),
            // Something new to press lies over it.
            listOf(page, later, go, label, file.copy(bounds = UiBounds(300, 850, 780, 1100), text = "Accept")))) {
            assertFalse("$now", same(*now.toTypedArray())); assertFalse("$now", at(*now.toTypedArray()))
        }
        // A text box: its own words may change, its place may not.
        assertTrue(same(page, later, go.copy(text = "Amster"), label.copy(text = "Amster"), words = false))
        assertFalse(same(page, later, go.copy(bounds = moved), label, words = false))
        assertFalse(MutationGrounding.sameTarget(null, seen(page, go), listOf(page, go), true))
        assertFalse(MutationGrounding.sameTarget(org.json.JSONObject(), seen(page, go), listOf(page, go), true))
        assertFalse(MutationGrounding.sameAt(null, listOf(page, go), 540, 975))
    }

    @Test fun `text goes on into the box with the cursor while the bar around it changes`() {
        val box = file.copy(bounds = UiBounds(200, 132, 755, 307), resourceId = "app:id/search", editable = true, focused = true, text = "")
        val target = org.json.JSONObject().put("resourceId", "app:id/search").put("bounds", box.bounds.toJson())
        assertTrue(MutationGrounding.sameBox(target, listOf(page, box.copy(bounds = UiBounds(200, 132, 905, 307)), file)))
        for (now in listOf(listOf(page), listOf(box.copy(focused = false)), listOf(box.copy(resourceId = "app:id/other")), listOf(box.copy(password = true)),
            listOf(box, box.copy(id = "two", bounds = UiBounds(0, 900, 500, 990), focused = false)))) assertFalse("$now", MutationGrounding.sameBox(target, now))
        assertFalse("a box without a name is only known by its place", MutationGrounding.sameBox(org.json.JSONObject().put("bounds", box.bounds.toJson()), listOf(box.copy(resourceId = ""))))
        assertFalse(MutationGrounding.sameBox(null, listOf(box)))
        fun seen(vararg n: UiNodeSnapshot) = JSONArray(n.map { it.toJson() })
        // "Type into the box with the cursor" names no box: it is the one that had the cursor in the picture.
        val cursor = MutationGrounding.cursorBox(seen(page, box, file))
        assertTrue(MutationGrounding.sameBox(cursor, listOf(page, box.copy(bounds = UiBounds(200, 132, 905, 307)))))
        assertNull(MutationGrounding.cursorBox(seen(page, box.copy(focused = false))))
        assertNull(MutationGrounding.cursorBox(seen(box, box.copy(id = "two", resourceId = "app:id/other"))))
        assertNull(MutationGrounding.cursorBox(null))
    }

    @Test fun `a sideways swipe never lands on another mail that took the same place`() {
        fun seen(vararg n: UiNodeSnapshot) = JSONArray(n.map { it.toJson() })
        val list = page.copy(bounds = UiBounds(0, 200, 1080, 2000), scrollable = true)
        val row = file.copy(bounds = UiBounds(0, 900, 1080, 1120), text = "")
        // The name stands above the finger's way, not under it: it still belongs to the row.
        val name = file.copy(bounds = UiBounds(200, 910, 600, 950), text = "Bank", clickable = false)
        val clock = file.copy(bounds = UiBounds(0, 60, 200, 120), text = "12:00", clickable = false)
        fun same(vararg now: UiNodeSnapshot, rowsOnly: Boolean = false) =
            MutationGrounding.sameWords(seen(list, row, name, clock), now.toList(), 100, 1000, 900, 1060, rowsOnly)
        for (only in listOf(true, false)) {
            assertTrue(same(list, row, name, clock.copy(text = "12:01"), rowsOnly = only))
            assertFalse(same(list, row, name.copy(text = "Newsletter"), clock, rowsOnly = only))
            assertFalse(same(list, row, clock, rowsOnly = only))
        }
        // A row that doesn't say it can be pressed: the words in the finger's way still count.
        val plain = row.copy(clickable = false); val words = name.copy(bounds = UiBounds(200, 1010, 600, 1050))
        assertFalse(MutationGrounding.sameWords(seen(list, plain, words), listOf(list, plain, words.copy(text = "Other")), 100, 1000, 900, 1060, false))
        assertFalse(MutationGrounding.sameWords(null, listOf(list), 100, 1000, 900, 1060, false))
    }
}
