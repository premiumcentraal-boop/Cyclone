package com.cyclone.mobile.record

import com.cyclone.mobile.gateway.GatewayPrivacy
import com.cyclone.mobile.mind.mission.MindRedaction
import com.cyclone.mobile.mind.pilot.Pilot
import org.json.JSONArray
import org.json.JSONObject

/** What a run record may hold. Pure, so every rule here is tested. */
internal object RecordPrivacy {
    /** Typed words, clipboard and the like: a record says how long they were, never what they were. */
    private val typed = setOf("text", "value", "clip", "clipboard", "content", "secret", "password", "message", "body")
    private fun writes(tool: String) = tool.contains("clipboard") ||
        tool in setOf("phone.type", "phone.replace_text", "phone.submit_text", "phone.share", "phone.launch_intent")
    /** Their results are other people's words, or a screen that is recorded by itself. */
    private val noResult = setOf("phone.get_clipboard", "phone.get_notifications", "phone.observe", "phone.find", "phone.wait_for", "phone.screenshot")

    fun params(tool: String, params: JSONObject): JSONObject {
        val safe = GatewayPrivacy.redactActionParams(tool, params)
        val out = scrub(safe) as JSONObject
        if (writes(tool)) typed.forEach { key ->
            if (params.has(key)) out.put(key, "<${params.optString(key).length} characters>")
        }
        listOf("pngBase64", "imageDataUrl", "currentObservationId").forEach { out.remove(it) }
        return out
    }

    /** What came back from an action: where it landed and how it was checked. Never the words of a typing action. */
    fun payload(tool: String, payload: Any?): Any {
        val json = (payload as? JSONObject)?.takeIf { tool !in noResult } ?: return JSONObject.NULL
        val out = JSONObject()
        json.keys().forEach { key ->
            val value = json.opt(key)
            if (key in setOf("pngBase64", "snapshot", "nodes", "filePath") || writes(tool) && key in typed) return@forEach
            if (value is String && value.length > 2_000) return@forEach
            out.put(key, scrub(GatewayPrivacy.sanitizeDeep(value ?: JSONObject.NULL)))
        }
        return if (out.toString().length > 20_000) JSONObject().put("tooLarge", true) else out
    }

    /** Every string in [value], with anything that looks like a secret or a code taken out. */
    fun scrub(value: Any?): Any = when (value) {
        is String -> MindRedaction.scrubText(value)
        is JSONObject -> JSONObject().also { out -> value.keys().forEach { out.put(it, scrub(value.opt(it))) } }
        is JSONArray -> JSONArray().also { out -> for (i in 0 until value.length()) out.put(scrub(value.opt(i))) }
        null -> JSONObject.NULL
        else -> value
    }

    /** The parts of a screen's nodes that say something; blanks and "no" are left out. */
    fun compact(nodes: JSONArray): JSONArray = JSONArray().also { out ->
        for (i in 0 until nodes.length()) {
            val node = nodes.optJSONObject(i) ?: continue
            val small = JSONObject()
            node.keys().forEach { key ->
                val value = node.opt(key)
                if (value != null && value != JSONObject.NULL && value != false && value != "" && !(value is JSONArray && value.length() == 0)) small.put(key, value)
            }
            out.put(small)
        }
    }

    /** A password field, or an app Cyclone keeps off (banks, payments, authenticators): nothing of it is recorded. */
    fun isPrivate(packageName: String, label: String?, nodes: JSONArray): Boolean = Pilot.keepOff(packageName, label) ||
        (0 until nodes.length()).any { nodes.optJSONObject(it)?.optBoolean("password") == true }

    /** Words on screen that had to be scrubbed can still be read in a picture, so that picture isn't kept. */
    fun showsSecret(nodes: JSONArray): Boolean = (0 until nodes.length()).any { i ->
        val node = nodes.optJSONObject(i) ?: return@any false
        val words = node.optString("text") + "\n" + node.optString("contentDescription")
        MindRedaction.scrubText(words) != words
    } || (0 until nodes.length()).joinToString(" ") { nodes.optJSONObject(it)?.optString("text").orEmpty() }.let { MindRedaction.scrub(it) != it }
}
