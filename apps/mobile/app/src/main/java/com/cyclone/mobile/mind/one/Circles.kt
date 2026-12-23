package com.cyclone.mobile.mind.one

import com.cyclone.mobile.mind.MindToolCall
import com.cyclone.mobile.mind.MindToolResult
import org.json.JSONObject

/**
 * Driver 9.3: at the wheel nobody looks over the mind's shoulder. The same call that brings the very same answer again and again
 * is said out loud, once every few times. It never stops a call: repeating a move is right when each one does something, and then
 * the answers differ.
 */
class Circles {
    private var last = ""
    private var same = 0

    fun watch(call: MindToolCall, arguments: JSONObject, result: MindToolResult): MindToolResult {
        if (result.ending != null) return result
        val now = "${call.name}|$arguments|${result.ok}|${result.text}"
        same = if (now == last) same + 1 else 1
        last = now
        if (same < NOTE_AT || same % NOTE_AT != 0) return result
        com.cyclone.mobile.record.StepClock.say("circles", "${call.name} brought the same answer $same times")
        return result.copy(text = result.text + "\n\nNote: this same call brought exactly this $same times. Try something else: another control, " +
            "a point of the picture, another way there, or say what can't be done.")
    }

    companion object { const val NOTE_AT = 3 }
}
