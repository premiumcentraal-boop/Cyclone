package com.cyclone.mobile.record

import com.cyclone.mobile.gateway.GatewayPrivacy
import com.cyclone.mobile.mind.mission.MindRedaction
import com.cyclone.mobile.mind.pilot.Pilot
import org.json.JSONArray
import org.json.JSONObject

/** What a run record may hold. Pure, so every rule here is tested. */
internal object RecordPrivacy {
    /** Typed words, clipboard and the like: a record says how long they were, never what they were. */
    private val typed = setOf("text", "value", "clip", "clipboard", "content", "secret", "password", "message", "body", "title", "notes", "location", "query")
    private fun writes(tool: String) = tool.contains("clipboard") ||
        tool in setOf("phone.type", "phone.replace_text", "phone.submit_text", "phone.share", "phone.launch_intent", "phone.reply_notification",
            "phone.direct_calendar_add")
    /** Their results are other people's words, or a screen that is recorded by itself. */
    private val noResult = setOf("phone.get_clipboard", "phone.get_notifications", "phone.observe", "phone.find", "phone.wait_for", "phone.screenshot",
        "phone.direct_calendar_find", "phone.direct_calendar_add", "phone.direct_contacts_find", "phone.reply_notification")

    fun params(tool: String, params: JSONObject): JSONObject {
        val safe = GatewayPrivacy.redactActionParams(tool, params)
        val out = scrub(safe) as JSONObject
        if (writes(tool) || tool in noResult && tool.startsWith("phone.direct_")) typed.forEach { key ->
            if (params.has(key)) out.put(key, "<${params.optString(key).length} characters>")
        }
        listOf("pngBase64", "imageDataUrl", "currentObservationId").forEach { out.remove(it) }
        return out
    }

    /** A line that signed something or was not drawn (refused, or waiting for the owner): a record says how many places it had, not where. */
    fun drawn(params: JSONObject, payload: Any?, errorCode: String?): JSONObject {
        val signed = (payload as? JSONObject)?.optJSONObject("humanGesture")?.optBoolean("signature") == true
        val points = params.optJSONArray("points")
        if (points != null && (signed || errorCode != null)) params.put("points", "<${points.length()} places>")
        return params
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

    /** The words an action wrote, so that they can be taken out of everything else this run says about itself. */
    fun written(tool: String, params: JSONObject): List<String> =
        if (writes(tool)) typed.mapNotNull { params.opt(it) as? String }.filter { it.trim().length >= 4 }.map { it.trim() } else emptyList()

    /** [value] without the words this run typed. */
    fun without(value: Any?, words: Collection<String>): Any = when (value) {
        is String -> words.sortedByDescending { it.length }.fold(value) { text, word -> text.replace(word, "<${word.length} characters>") }
        is JSONObject -> JSONObject().also { out -> value.keys().forEach { out.put(it, without(value.opt(it), words)) } }
        is JSONArray -> JSONArray().also { out -> for (i in 0 until value.length()) out.put(without(value.opt(i), words)) }
        null -> JSONObject.NULL
        else -> value
    }

    // -- a mission's own trace. What isn't known to be harmless is counted, not kept: the action and the screen are recorded by themselves.

    private val writingCalls = setOf("type_text", "reply_notification", "calendar_add", "remember", "port_send")
    /** Tools whose one-line result only says what was pressed or which screen came. */
    private val plainResults = setOf("screen_read", "screen_look", "screen_find", "tap", "tap_sequence", "tap_point", "long_press", "swipe", "double_tap",
        "drag", "zoom", "draw", "press_enter", "scroll", "back", "home", "wait", "open_app", "open_settings", "set_timer", "set_alarm", "go_to",
        "plan_update", "task_finish", "task_give_up")
    private val plainArguments = setOf("ref", "refs", "to_ref", "direction", "distance", "speed", "style", "amount", "shape", "page", "app", "screen", "ability",
        "port", "id")

    private fun counted(text: String) = "<${text.length} characters>"

    /** The words a call to [tool] is about to write. */
    fun writtenByCall(tool: String?, arguments: String?): List<String> = if (tool !in writingCalls) emptyList() else runCatching {
        val json = JSONObject(arguments.orEmpty())
        (typed + "fact").mapNotNull { json.opt(it) as? String }.map { it.trim() }.filter { it.length >= 4 }
    }.getOrDefault(emptyList())

    /** A trace line as (text, detail). [hidden]: a private screen is in front. */
    fun trace(kind: String, code: String?, text: String, detail: String?, ok: Boolean?, hidden: Boolean): Pair<String, String?> = when (kind) {
        "MIND_ACTION" -> text to detail?.let { arguments(code, it, hidden) }
        "MIND_RESULT" -> (if (hidden || ok != false && code !in plainResults) counted(text) else text) to detail?.let(::counted)
        "MIND_TURN" -> (if (hidden || writingCalls.any { detail.orEmpty().contains(it) }) counted(text) else text) to detail
        else -> if (hidden) counted(text) to detail?.let(::counted) else text to detail
    }

    private fun arguments(tool: String?, raw: String, hidden: Boolean): String {
        val json = runCatching { JSONObject(raw) }.getOrNull() ?: return counted(raw)
        val out = JSONObject()
        json.keys().forEach { key ->
            val value = json.opt(key)
            val plain = !hidden && (key in plainArguments || key == "query" && tool in setOf("screen_find", "apps_list") || tool == "plan_update")
            out.put(key, when {
                value is Number || value is Boolean -> value
                plain && !(value is String && Pilot.keepOff(value, value)) -> value
                else -> counted(value?.toString().orEmpty())
            })
        }
        return out.toString()
    }

    /** Every string in [value], with anything that looks like a secret or a code taken out. */
    fun scrub(value: Any?): Any = when (value) {
        is String -> MindRedaction.scrubText(value)
        is JSONObject -> JSONObject().also { out -> value.keys().forEach { out.put(it, scrub(value.opt(it))) } }
        is JSONArray -> JSONArray().also { out -> for (i in 0 until value.length()) out.put(scrub(value.opt(i))) }
        null -> JSONObject.NULL
        else -> value
    }

    /** Only what can't quote anybody: numbers, yes and no, and what kind of line it is. */
    fun numbers(value: JSONObject): JSONObject = JSONObject().also { out ->
        value.keys().forEach { key ->
            when (val v = value.opt(key)) {
                is Number, is Boolean -> out.put(key, v)
                is JSONObject -> out.put(key, numbers(v))
                is String -> if (key in setOf("name", "inside", "model", "effort", "finish")) out.put(key, v)
            }
        }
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

    const val NOT_KNOWN = "it was not known which app was in front"

    /** The text under [key]; empty when there is none, also where Android would write the word "null". */
    fun said(json: JSONObject, key: String): String = if (json.isNull(key)) "" else json.optString(key).takeIf { it != "null" }.orEmpty()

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
