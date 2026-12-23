package com.cyclone.mobile

import com.cyclone.mobile.gesture.DrawCanvas
import com.cyclone.mobile.gesture.GesturePoint
import com.cyclone.mobile.gesture.HandGestures
import com.cyclone.mobile.policy.GateClassifier
import com.cyclone.mobile.ui.overlay.ClickGateIntercept
import kotlin.math.abs
import kotlin.math.ceil

/**
 * The drawing pad's safety check: everything under a drawn line, a finger wide, on the live screen, before a finger moves.
 *
 * A drawn line can end anywhere, so its start says too little. This looks at every control along it. It refuses lines
 * over password fields, unlock patterns, the keyboard, system bars and Cyclone itself, and hands the approval check the
 * words of everything that deletes, pays, sends, grants or signs. When in doubt it asks or refuses.
 */
internal object DrawnPathCheck {
    sealed class Verdict {
        data class Refused(val message: String) : Verdict()
        /** [gateLabels] is empty when nothing on the line needs the owner. */
        data class Clear(val gateLabels: List<String>, val startNodeId: String?, val signs: Boolean) : Verdict()
    }

    private const val STEP_PX = 8f
    private const val APPLICATION_WINDOW = 1
    private const val KEYBOARD_WINDOW = 2

    /** A press-sized control: a line that stays on it is a press, and presses have their own command and rules. */
    private const val BUTTON_SHARE_OF_SCREEN = 0.12

    /** Android's own "swipe this away" (AccessibilityNodeInfo.ACTION_DISMISS), which has no name in a snapshot. */
    private const val ACTION_DISMISS = "ACTION_1048576"

    private val SECRET = Regex("(?i)(password|passcode|passwd|secret|\\botp\\b|one.?time|verification.?code|cvv|cvc|card.?number|\\bpin\\b|api.?key|token|wachtwoord|pincode)")
    private val PATTERN_VIEW = Regex("(?i)lock_?pattern|unlock_?pattern|pattern_?(view|lock|entry|input)")
    private val PATTERN_WORDS = Regex("(?i)\\b(draw|enter|confirm|your|set|unlock|teken|voer)\\b.{0,24}\\b(pattern|patroon|ontgrendelingspatroon)\\b")
    private val SIGNING = Regex("(?i)\\bsignature\\b|sign (here|below)|\\bhandtekening\\b|onderteken|teken hier")

    fun check(tool: String, line: List<GesturePoint>, snapshot: UiSnapshot, appLabel: String? = null): Verdict {
        val own = snapshot.packageName.orEmpty()
        if (own.isBlank()) return Verdict.Refused("Cyclone can't tell which app is in front. Observe again.")
        if (own == "com.cyclone.mobile" || own.startsWith("com.cyclone.mobile.")) return Verdict.Refused("Cyclone doesn't draw on its own screens.")
        if (com.cyclone.mobile.mind.pilot.Pilot.keepOff(own, appLabel)) return Verdict.Refused("Cyclone doesn't draw in banking, payment and password apps.")
        val shown = snapshot.nodes.filter { it.visibleToUser }
        if (shown.any { PATTERN_VIEW.containsMatchIn("${it.className} ${it.resourceId}") || PATTERN_WORDS.containsMatchIn("${it.text} ${it.contentDescription}") }) {
            return Verdict.Refused("This screen asks for an unlock pattern. Only the owner draws that.")
        }

        val nodes = snapshot.nodes
        val seen = HashSet<String>()
        val gated = LinkedHashSet<String>()
        var first: List<String>? = null
        fun judge(labels: List<String>) {
            if (labels.isEmpty() || GateClassifier.classify(tool, labels) == null) return
            if (first == null) first = labels
            gated += labels
        }

        val start = line.first()
        val end = line.last()
        var signs = false
        val sideways = line.firstOrNull { it.distanceTo(start) >= 60f }.let { it ?: end }.let { abs(it.x - start.x) > abs(it.y - start.y) }
        val startTouch = touch(snapshot, start)
        startTouch?.let { at ->
            judge(ClickGateIntercept.labelsOf(nodes, at))
            // Swiping a row away does what the row offers, and the row says so only in its actions.
            if (sideways) at.under.flatMap { it.actions }.filterNot { it.startsWith("ACTION_") }.distinct().forEach { judge(listOf(it)) }
            signs = at.under.any { DrawCanvas.refusal(it, nodes) == null && DrawCanvas.signs(it, null) }
        }
        if (startTouch?.control == null && shown.any { SIGNING.containsMatchIn("${it.text} ${it.contentDescription}") }) signs = true
        if (signs) judge(listOf("grant consent by signature"))

        var onlyControl = startTouch?.control
        val reach = HandGestures.PATH_REACH_PX
        val around = listOf(0f to 0f, reach to 0f, -reach to 0f, 0f to reach, 0f to -reach)
        for ((x, y) in samples(line)) {
            for ((dx, dy) in around) {
                val centre = dx == 0f && dy == 0f
                val place = GesturePoint((x + dx).coerceIn(0f, snapshot.screenWidth - 1f), (y + dy).coerceIn(0f, snapshot.screenHeight - 1f))
                if (centre) {
                    val window = ClickGateIntercept.windowAt(place.x.toInt(), place.y.toInt(), snapshot.windows)
                    if (window?.type == KEYBOARD_WINDOW) return Verdict.Refused("The line runs over the keyboard. Use phone.type for text, or close the keyboard first.")
                    if (window?.type != APPLICATION_WINDOW) return Verdict.Refused("The line runs over a system bar, a panel or a card on top of the app. Keep it inside the app.")
                }
                val at = touch(snapshot, place)
                if (at == null) { if (centre) onlyControl = null; continue }
                if (at.under.any(::secret)) return Verdict.Refused("The line runs over a password or code field. Those stay with the owner.")
                if (centre && at.control?.path != onlyControl?.path) onlyControl = null
                // In between, a finger passes over; only a control there can react. Its start and its end are judged on every word.
                val control = at.control ?: continue
                if (seen.add("${control.windowId}|${control.path}|${at.top.path}")) judge(ClickGateIntercept.labelsOf(nodes, at))
            }
        }
        touch(snapshot, end)?.let { at ->
            val words = ClickGateIntercept.labelsOf(nodes, at)
            judge(words)
            words.firstOrNull()?.let { judge(listOf("move to $it")) }
        }

        onlyControl?.let { control ->
            val share = control.bounds.width.toDouble() * control.bounds.height / (snapshot.screenWidth.toDouble() * snapshot.screenHeight).coerceAtLeast(1.0)
            val slides = control.range != null || control.className.endsWith("SeekBar") || control.scrollable || control.role.contains("slider", true)
            if (share < BUTTON_SHARE_OF_SCREEN && !slides && !(sideways && row(control, nodes)) && DrawCanvas.refusal(control, nodes) != null) {
                return Verdict.Refused("This line stays on one button, so it would press it. Use phone.click or phone.long_press.")
            }
        }
        val words = gated.toList()
        // Together the words must still ask; if one harmless-looking first word hides that, the first asking control speaks.
        val labels = if (words.isEmpty() || GateClassifier.classify(tool, words) != null) words else first!!
        return Verdict.Clear(labels, startTouch?.let { (it.control ?: it.top).id }, signs)
    }

    private fun touch(snapshot: UiSnapshot, at: GesturePoint) =
        ClickGateIntercept.touchAt(snapshot.nodes, at.x.toInt(), at.y.toInt(), snapshot.windows)

    /** A row of a list can be swiped away, a button can't: a row offers actions of its own or holds several texts. */
    private fun row(control: UiNodeSnapshot, nodes: List<UiNodeSnapshot>): Boolean =
        control.actions.any { !it.startsWith("ACTION_") || it == ACTION_DISMISS } ||
            nodes.filter { it.path.startsWith(control.path + "/") && it.visibleToUser }.map { it.text.ifBlank { it.contentDescription } }
                .filter(String::isNotBlank).distinct().size >= 2

    private fun secret(node: UiNodeSnapshot): Boolean = node.password ||
        node.editable && SECRET.containsMatchIn("${node.resourceId.replace('_', ' ')} ${node.text} ${node.contentDescription}")

    /** Places along [line], close enough together that no control fits between two. */
    fun samples(line: List<GesturePoint>): Sequence<GesturePoint> = sequence {
        yield(line.first())
        for ((a, b) in line.zipWithNext()) {
            val steps = ceil(a.distanceTo(b) / STEP_PX).toInt().coerceAtLeast(1)
            for (i in 1..steps) yield(GesturePoint(a.x + (b.x - a.x) * i / steps, a.y + (b.y - a.y) * i / steps))
        }
    }
}
