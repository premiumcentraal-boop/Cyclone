package com.cyclone.mobile

import com.cyclone.mobile.gateway.GatewayObservationStore
import org.json.JSONObject

object ObservationSelectorLookup {
    fun map(elementIdOrRef: String): ElementSelector? {
        val observation = GatewayObservationStore.current() ?: return ElementSelector(elementId = elementIdOrRef)
        val direct = observation.elements[elementIdOrRef]
        val evidence = direct?.evidence ?: observation.elements.values.firstOrNull { element ->
            element.evidence.optString("ref") == elementIdOrRef
        }?.evidence
        if (evidence == null) return ElementSelector(elementId = elementIdOrRef)
        return fromEvidence(evidence, elementIdOrRef)
    }

    fun mapIndex(elementIndex: Int): ElementSelector? {
        if (elementIndex < 1) return null
        val observation = GatewayObservationStore.current() ?: return null
        val match = observation.elements.values.firstOrNull { element ->
            element.evidence.optInt("elementIndex", element.evidence.optInt("element_index", -1)) == elementIndex
        } ?: return null
        return fromEvidence(match.evidence, match.id)
    }

    fun fromEvidence(evidence: JSONObject, elementId: String): ElementSelector {
        val nested = evidence.optJSONObject("selector") ?: JSONObject()
        // What a text box holds is hidden in every observation. The placeholder stands for "not told", not for words on the
        // screen: looking for it finds nothing, and every tap on a box with something in it used to fail that way.
        var hidden = false
        fun pick(vararg keys: String): String? {
            for (key in keys) {
                for (from in listOf(evidence, nested)) {
                    val value = from.optString(key)
                    if (value == HIDDEN) hidden = true else if (value.isNotBlank()) return value
                }
            }
            return null
        }
        val nodeText = pick("text")
        val nodeDesc = pick("contentDescription")
        val label = pick("label")
        // Without its words a control is known by its id, its role and its place.
        val middle = evidence.optJSONObject("bounds")?.takeIf { it.optInt("right") > it.optInt("left") && it.optInt("bottom") > it.optInt("top") }
            ?.let { (it.optInt("left") + it.optInt("right")) / 2 to (it.optInt("top") + it.optInt("bottom")) / 2 }
        return ElementSelector(
            resourceId = pick("resourceId"),
            text = nodeText,
            contentDescription = nodeDesc,
            role = pick("role"),
            descendantText = pick("descendantText"),
            fuzzyText = if (nodeText == null && nodeDesc == null && !hidden) label else null,
            x = middle?.first?.takeIf { hidden },
            y = middle?.second?.takeIf { hidden },
            seenAt = middle,
            requireClickable = if (evidence.optBoolean("clickable") || nested.optBoolean("clickable")) true else null,
            requireEditable = if (evidence.optBoolean("editable") || nested.optBoolean("editable")) true else null,
            elementId = elementId,
            path = pick("path"),
        )
    }

    /**
     * What a box holds is hidden, and a box in a web page has no name of its own. What is left, "a text box", is the browser's
     * address bar just as well, and that one comes first: Enter was judged by it and would have been pressed in it. Its place
     * says which one is meant.
     */
    fun withPlace(selector: JSONObject, evidence: JSONObject): JSONObject {
        val hidden = selector.optString("text") == HIDDEN || selector.optString("contentDescription") == HIDDEN
        if (!hidden || selector.optString("resourceId").isNotBlank() || selector.has("x")) return selector
        val (x, y) = fromEvidence(evidence, "").seenAt ?: return selector
        return selector.put("x", x).put("y", y)
    }

    const val HIDDEN = "<redacted>"
}
