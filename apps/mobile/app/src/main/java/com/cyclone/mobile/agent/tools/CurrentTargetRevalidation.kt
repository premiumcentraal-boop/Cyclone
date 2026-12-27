package com.cyclone.mobile.agent.tools

import com.cyclone.mobile.gateway.GatewayElement
import com.cyclone.mobile.gateway.GatewayObservation

enum class TargetDrift { MATCHED, MOVED_SAME_IDENTITY, OCCLUDED, DISAPPEARED, AMBIGUOUS, STALE_FRAME, SCOPE_MISMATCH }
/** [by] names what lies over the target, so a refusal says what is in the way. */
data class TargetRevalidation(val status: TargetDrift, val elementId: String? = null, val by: String? = null)

/** What a tool needs of its target: a free point to press, only the area (what lies inside it is part of it), some room for a thumb in that area, or just the node. */
enum class TouchNeed {
    POINT, AREA, ROOM, NODE;
    companion object {
        fun of(tool: String): TouchNeed = when (tool) {
            "phone.type", "phone.replace_text" -> NODE
            "phone.scroll" -> ROOM
            "phone.swipe", "phone.pinch", "phone.draw", "phone.draw_path" -> AREA
            else -> POINT
        }
    }
}

/**
 * Identity-based re-resolution; the old rectangle never authorizes a new target.
 *
 * One Android accessibility node can be projected as both a semantic control and a raw node.
 * WebViews can also expose nested semantic wrappers for the same logical control. Those duplicate
 * representations must not make an otherwise unique target ambiguous. Distinct sibling targets
 * remain fail-closed.
 */
internal object CurrentTargetRevalidation {
    fun resolve(before: GatewayObservation, after: GatewayObservation, id: String,
        requiresTouchClearance: Boolean = true, need: TouchNeed = if (requiresTouchClearance) TouchNeed.POINT else TouchNeed.NODE): TargetRevalidation {
        if (before.execution.sessionId != after.execution.sessionId || before.execution.displayId != after.execution.displayId ||
            before.payload.optLong("executionGeneration") != after.payload.optLong("executionGeneration") || before.page.packageName != after.page.packageName ||
            before.payload.optString("activity") != after.payload.optString("activity")) return TargetRevalidation(TargetDrift.SCOPE_MISMATCH)

        val old = before.elements[id] ?: return TargetRevalidation(TargetDrift.STALE_FRAME)
        val resource = old.evidence.optString("resourceId")
        val editable = isEditable(old)
        // A text box's label is its hint or its current text, which changes as it gains focus or content (plan 21).
        // An editable keeps its identity through its resource id or its raw path.
        val editableIdentity = editable && (resource.isNotBlank() || rawPath(old).isNotBlank())
        // Without words to know it by, a control is the same one only when it is the same node on a screen that did not change.
        val nameless = (old.label.isBlank() || old.label == "<redacted>") && !editableIdentity
        if (nameless && !sameScreen(before, after)) return TargetRevalidation(TargetDrift.AMBIGUOUS)

        val byLabel = if (nameless) after.elements.values.filter { underlyingNodeId(it).isNotBlank() && underlyingNodeId(it) == underlyingNodeId(old) && it.role == old.role }
        else after.elements.values.filter {
            it.role == old.role && it.label == old.label && it.semanticName == old.semanticName &&
                (resource.isBlank() || it.evidence.optString("resourceId") == resource)
        }
        val matches = if (!editableIdentity) byLabel else (byLabel + after.elements.values.filter { candidate ->
            candidate.role == old.role && isEditable(candidate) && !candidate.evidence.optBoolean("password") &&
                if (resource.isNotBlank()) candidate.evidence.optString("resourceId") == resource
                else rawPath(candidate).isNotBlank() && rawPath(candidate) == rawPath(old)
        }).distinctBy { it.id }
        if (matches.isEmpty()) return TargetRevalidation(TargetDrift.DISAPPEARED)

        val target = uniqueLogicalTarget(old, matches)
            ?: return TargetRevalidation(TargetDrift.AMBIGUOUS)

        if (!target.evidence.optBoolean("enabled", true) || !target.evidence.optBoolean("visibleToUser", true))
            return TargetRevalidation(TargetDrift.OCCLUDED)

        val rect = target.evidence.optJSONObject("bounds") ?: return TargetRevalidation(TargetDrift.AMBIGUOUS)
        if (rect.optInt("right") <= rect.optInt("left") || rect.optInt("bottom") <= rect.optInt("top"))
            return TargetRevalidation(TargetDrift.OCCLUDED)

        val layers by lazy { Layers(after) }
        val inTheWay = after.elements.values.firstOrNull { other ->
            if (other.id == target.id || !other.evidence.optBoolean("visibleToUser", true) ||
                !other.evidence.optBoolean("enabled", true) || !other.evidence.optBoolean("clickable")) return@firstOrNull false
            if (sameLogicalControl(target, other)) return@firstOrNull false
            // Alpha 91: Cyclone's own chrome is never a competing control for something in the app.
            if (isCycloneChrome(other)) return@firstOrNull false
            // A composer's text box sits inside a clickable input container (and may hold clickable spans): a node
            // nested with an editable target is the same logical control, not a competing one. Siblings stay closed.
            if (isEditable(target) && nestedWith(target, other)) return@firstOrNull false
            // Alpha 91: a settings row and the switch, checkbox or radio inside it do the same thing; and a nested node
            // that doesn't even cover the point Cyclone would press can't take the press. Refusing these made every
            // ordinary Settings toggle "ambiguous" and pushed the Mind onto coordinate taps.
            if (nestedWith(target, other) && (need == TouchNeed.AREA || need == TouchNeed.ROOM || isCheckable(target) || isCheckable(other) ||
                    !coversPress(other, rect) || sameArea(other, rect))) return@firstOrNull false
            // Driver 9.7: a row and its own title line are one thing too. The row says "Title, address", the line inside it
            // "Title", both can be pressed, and the press goes to the row itself. Half of all refused taps were this.
            if (containsAsAncestor(target, other, boundsOf(other)) && titleOf(other, target)) return@firstOrNull false
            // Alpha 108: a clickable ancestor that wholly contains a clickable target can't take the press: Android gives it to
            // the innermost clickable view under the finger, which is the target. Android 16 Settings makes its page container
            // (`content_parent`) clickable over the whole page, so every ordinary row (Screen timeout, Font size) was refused
            // as ambiguous and the Mind fell back to coordinate taps that missed. Inner buttons (descendants of the target)
            // and overlapping siblings still fail closed.
            if (target.evidence.optBoolean("clickable") && containsAsAncestor(other, target, rect)) return@firstOrNull false
            // Driver 9.2: only what lies over the place that is pressed can take the press. Neighbours whose edges touch (a
            // download bar under a toolbar, chips three pixels apart) refused a quarter of all presses on real pages.
            // What Android paints underneath can't take it either.
            // A list is scrolled wherever there is room beside what floats over it (a playing preview, a round button): the thumb
            // is never put down on that ([NaturalScroll]). Only what leaves next to nothing free stands in the way.
            if (need == TouchNeed.ROOM && !coversNearlyAll(other, rect)) return@firstOrNull false
            coversPress(other, rect) && !layers.below(other, target)
        }
        // ACTION_SET_TEXT addresses the uniquely rebound editable node, not a point under the finger.
        // A floating selection toolbar can intercept a tap, but cannot receive this text replacement.
        if (inTheWay != null && (need != TouchNeed.NODE || !isEditable(target)))
            return TargetRevalidation(TargetDrift.AMBIGUOUS, by = inTheWay.label.takeIf { it.isNotBlank() && it != "<redacted>" } ?: inTheWay.role)

        return TargetRevalidation(
            if (old.evidence.optJSONObject("bounds")?.toString() == rect.toString()) TargetDrift.MATCHED
            else TargetDrift.MOVED_SAME_IDENTITY,
            target.id,
        )
    }

    private fun uniqueLogicalTarget(old: GatewayElement, matches: List<GatewayElement>): GatewayElement? {
        if (matches.size == 1) return matches.single()

        val oldNodeId = underlyingNodeId(old)
        if (oldNodeId.isNotBlank()) {
            val exactNode = matches.filter { underlyingNodeId(it) == oldNodeId }
            if (exactNode.isNotEmpty() && exactNode.all { sameLogicalControl(exactNode.first(), it) }) {
                return preferredRepresentation(exactNode)
            }
        }

        val oldPath = rawPath(old)
        if (oldPath.isNotBlank()) {
            val exactPath = matches.filter { rawPath(it) == oldPath }
            if (exactPath.isNotEmpty() && exactPath.all { sameLogicalControl(exactPath.first(), it) }) {
                return preferredRepresentation(exactPath)
            }
        }

        val groups = mutableListOf<MutableList<GatewayElement>>()
        matches.forEach { candidate ->
            val group = groups.firstOrNull { sameLogicalControl(it.first(), candidate) }
            if (group == null) groups += mutableListOf(candidate) else group += candidate
        }
        if (groups.size != 1) {
            // Representations of one text box (semantic, supplement, raw) share its node or path even when their labels
            // differ; distinct fields with the same id stay ambiguous.
            if (isEditable(old)) {
                val nodes = matches.map { underlyingNodeId(it).ifBlank { rawPath(it) } }.filter { it.isNotBlank() }.toSet()
                if (nodes.size == 1 && matches.all { underlyingNodeId(it).ifBlank { rawPath(it) }.isNotBlank() }) return preferredRepresentation(matches)
            }
            return null
        }
        return preferredRepresentation(groups.single())
    }

    private fun isCheckable(element: GatewayElement): Boolean =
        element.evidence.optBoolean("checkable") ||
            element.role.lowercase() in setOf("switch", "checkbox", "check_box", "radio", "radio_button", "radiobutton", "toggle", "toggle_button")

    private fun isCycloneChrome(element: GatewayElement): Boolean =
        element.evidence.optString("resourceId").startsWith("com.cyclone.mobile:id/overlay_chrome") || rawPath(element).startsWith("overlay/")

    /** A press lands in the inner part of a control (the same part TouchFirst looks at), never on its edge. */
    private fun coversPress(element: GatewayElement, target: org.json.JSONObject): Boolean {
        val b = element.evidence.optJSONObject("bounds") ?: return true
        val w = target.optInt("right") - target.optInt("left")
        val h = target.optInt("bottom") - target.optInt("top")
        return b.optInt("left") < target.optInt("right") - w * 3 / 10 && b.optInt("right") > target.optInt("left") + w * 3 / 10 &&
            b.optInt("top") < target.optInt("bottom") - h * 3 / 10 && b.optInt("bottom") > target.optInt("top") + h * 3 / 10
    }

    private fun coversNearlyAll(element: GatewayElement, target: org.json.JSONObject): Boolean {
        val b = element.evidence.optJSONObject("bounds") ?: return true
        val w = (minOf(b.optInt("right"), target.optInt("right")) - maxOf(b.optInt("left"), target.optInt("left"))).coerceAtLeast(0).toLong()
        val h = (minOf(b.optInt("bottom"), target.optInt("bottom")) - maxOf(b.optInt("top"), target.optInt("top"))).coerceAtLeast(0)
        val whole = (target.optInt("right") - target.optInt("left")).toLong() * (target.optInt("bottom") - target.optInt("top"))
        return w * h * 10 >= whole * 7
    }

    private fun boundsOf(element: GatewayElement): org.json.JSONObject = element.evidence.optJSONObject("bounds") ?: org.json.JSONObject()

    /** [line] says what [row] begins with. A button in a row ("Delete" in "Note 1") says something of its own. */
    private fun titleOf(line: GatewayElement, row: GatewayElement): Boolean {
        val a = line.label.trim().replace(SPACES, " ")
        val b = row.label.trim().replace(SPACES, " ")
        return a.length >= 3 && a != "<redacted>" && !isCheckable(line) && !isEditable(line) && b.startsWith(a, ignoreCase = true) &&
            (b.length == a.length || !b[a.length].isLetterOrDigit())
    }
    private val SPACES = Regex("\\s+")

    /** A link and the box drawn around it: one inside the other and nearly as large. */
    private fun sameArea(element: GatewayElement, target: org.json.JSONObject): Boolean {
        val b = element.evidence.optJSONObject("bounds") ?: return false
        fun area(l: Int, t: Int, r: Int, d: Int) = (r - l).coerceAtLeast(0).toLong() * (d - t).coerceAtLeast(0)
        val mine = area(target.optInt("left"), target.optInt("top"), target.optInt("right"), target.optInt("bottom"))
        val theirs = area(b.optInt("left"), b.optInt("top"), b.optInt("right"), b.optInt("bottom"))
        val shared = area(maxOf(b.optInt("left"), target.optInt("left")), maxOf(b.optInt("top"), target.optInt("top")),
            minOf(b.optInt("right"), target.optInt("right")), minOf(b.optInt("bottom"), target.optInt("bottom")))
        return shared * 10 >= maxOf(mine, theirs) * 8
    }

    private fun sameScreen(before: GatewayObservation, after: GatewayObservation): Boolean =
        before.payload.optString("accessibilityFingerprint").let { it.isNotBlank() && it == after.payload.optString("accessibilityFingerprint") }

    /** What Android paints above what. Only a known order says something is underneath; everything else may be on top. */
    private class Layers(look: GatewayObservation) {
        private val order = HashMap<String, Int>()
        private val window = HashMap<String, Int>()
        private val height = HashMap<Int, Int>()
        init {
            val nodes = look.payload.optJSONObject("rawAccessibility")?.optJSONArray("nodes")
            for (i in 0 until (nodes?.length() ?: 0)) nodes?.optJSONObject(i)?.let { node ->
                val path = node.optString("path").trimEnd('/')
                order[path] = node.optInt("order")
                window[path] = node.optInt("windowId", -1)
            }
            val windows = look.payload.optJSONArray("windows")
            for (i in 0 until (windows?.length() ?: 0)) windows?.optJSONObject(i)?.let { height[it.optInt("id")] = it.optInt("layer") }
        }

        fun below(other: GatewayElement, target: GatewayElement): Boolean {
            val a = rawPath(other)
            val b = rawPath(target)
            val inA = window[a] ?: return false
            val inB = window[b] ?: return false
            if (inA != inB) return (height[inA] ?: return false) < (height[inB] ?: return false)
            val x = a.split('/')
            val y = b.split('/')
            val same = x.zip(y).takeWhile { it.first == it.second }.size
            if (same == 0 || same >= x.size || same >= y.size) return false
            val under = order[x.take(same + 1).joinToString("/")] ?: 0
            val over = order[y.take(same + 1).joinToString("/")] ?: 0
            return under in 1 until over
        }
    }

    /** [ancestor] holds [target]: its raw path is a strict prefix of the target's and its bounds contain the target's. */
    private fun containsAsAncestor(ancestor: GatewayElement, target: GatewayElement, rect: org.json.JSONObject): Boolean {
        val a = rawPath(ancestor)
        val t = rawPath(target)
        if (a.isBlank() || t.isBlank() || !t.startsWith("$a/")) return false
        val b = ancestor.evidence.optJSONObject("bounds") ?: return false
        return b.optInt("left") <= rect.optInt("left") && b.optInt("top") <= rect.optInt("top") &&
            b.optInt("right") >= rect.optInt("right") && b.optInt("bottom") >= rect.optInt("bottom")
    }

    private fun isEditable(element: GatewayElement): Boolean =
        element.evidence.optBoolean("editable") || element.role.lowercase() in setOf("edit_text", "textbox", "edittext", "text_field")

    private fun nestedWith(a: GatewayElement, b: GatewayElement): Boolean {
        val aPath = rawPath(a)
        val bPath = rawPath(b)
        return aPath.isNotBlank() && bPath.isNotBlank() && nestedPath(aPath, bPath)
    }

    private fun preferredRepresentation(elements: List<GatewayElement>): GatewayElement =
        elements.minBy { element ->
            when (element.source) {
                "semantic" -> 0
                "semantic_supplement" -> 1
                else -> 2
            }
        }

    private fun sameLogicalControl(a: GatewayElement, b: GatewayElement): Boolean {
        val aNode = underlyingNodeId(a)
        val bNode = underlyingNodeId(b)
        if (aNode.isNotBlank() && bNode.isNotBlank() && aNode == bNode) return true

        val aPath = rawPath(a)
        val bPath = rawPath(b)
        if (aPath.isBlank() || bPath.isBlank() || !nestedPath(aPath, bPath)) return false

        val sameLabel = a.label.trim().equals(b.label.trim(), ignoreCase = true)
        val sameSemantic = a.semanticName.trim().equals(b.semanticName.trim(), ignoreCase = true)
        val sameRole = a.role.trim().equals(b.role.trim(), ignoreCase = true)
        val aResource = a.evidence.optString("resourceId")
        val bResource = b.evidence.optString("resourceId")
        val resourceCompatible = aResource.isBlank() || bResource.isBlank() || aResource == bResource
        return sameLabel && sameSemantic && sameRole && resourceCompatible
    }

    private fun underlyingNodeId(element: GatewayElement): String =
        element.evidence.optString("rawNodeId").ifBlank {
            if (element.source == "raw_accessibility") element.evidence.optString("id") else ""
        }

    private fun rawPath(element: GatewayElement): String =
        element.evidence.optString("rawPath").ifBlank {
            if (element.source == "raw_accessibility") element.evidence.optString("path") else ""
        }.trim().trimEnd('/')

    private fun nestedPath(a: String, b: String): Boolean =
        a == b || a.startsWith("$b/") || b.startsWith("$a/")
}
