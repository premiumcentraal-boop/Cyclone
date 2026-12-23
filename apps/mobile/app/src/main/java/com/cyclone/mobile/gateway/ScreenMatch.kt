package com.cyclone.mobile.gateway

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * Driver 9.2: finds the screen item a control stands for. The answers are the ones Cyclone always gave; each item's words
 * are cleaned once per look instead of once per control. On a page of 800 items that alone was a third of every look.
 */
internal class ScreenMatch(nodes: JSONArray) {
    private class Item(val node: JSONObject) {
        val resource: String = node.optString("resourceId")
        val text = words(node.optString("text"))
        val description = words(node.optString("contentDescription"))
        val role: String = node.optString("role")
        private val roleName = role.lowercase(Locale.US)
        val worth = when {
            clicks(node) || roleName in PRESSED -> 6
            roleName in PLAIN -> -4
            else -> 0
        }
    }

    private val items = (0 until nodes.length()).mapNotNull { nodes.optJSONObject(it)?.let(::Item) }

    fun best(selector: JSONObject): JSONObject? {
        val resource = selector.optString("resourceId")
        val text = selector.optString("text")
        val description = selector.optString("contentDescription")
        val role = selector.optString("role")
        val wantedText = words(text)
        val wantedDescription = words(description)
        var best: JSONObject? = null
        var bestScore = -1
        for (item in items) {
            var score = item.worth
            if (resource.isNotBlank()) score += if (resource == item.resource) 8 else -5
            if (text.isNotBlank() && (wantedText == item.text || wantedText == item.description)) score += 5
            if (description.isNotBlank() && wantedDescription == item.description) score += 5
            if (role.isNotBlank() && role.equals(item.role, ignoreCase = true)) score += 2
            if (score > bestScore) { bestScore = score; best = item.node }
        }
        return best?.takeIf { bestScore > 0 }
    }

    companion object {
        private val PRESSED = setOf("button", "tab", "row", "textbox", "switch", "checkbox")
        private val PLAIN = setOf("text", "generic")

        private fun clicks(node: JSONObject): Boolean {
            if (node.optBoolean("clickable")) return true
            val actions = node.optJSONArray("actions") ?: return false
            return (0 until actions.length()).any { actions.optString(it) == "ACTION_CLICK" }
        }

        /** Lower case, only a-z and 0-9, one space between words. */
        fun words(value: String): String {
            val lower = value.lowercase(Locale.US)
            val out = StringBuilder(lower.length)
            var gap = false
            for (c in lower) {
                if (c in 'a'..'z' || c in '0'..'9') {
                    if (gap && out.isNotEmpty()) out.append(' ')
                    gap = false
                    out.append(c)
                } else gap = true
            }
            return out.toString()
        }

        /** The same object with its own first level; what lies deeper is shared and must not be changed. */
        fun shallow(source: JSONObject): JSONObject = JSONObject().also { out ->
            val keys = source.keys()
            while (keys.hasNext()) { val key = keys.next(); out.put(key, source.opt(key)) }
        }
    }
}
