package com.cyclone.mobile.record

import org.json.JSONObject

/**
 * Where the time of one move goes: thinking, waiting like a person, looking, reading, pressing, settling. Each part is
 * timed where it happens and lands in the run record as one "step" line, so a slow run can be read back without guessing.
 *
 * A move runs on one thread; parts timed inside a tool also count for the crew step around it. A part inside the same
 * part is counted once. Without an open record this only reads a clock.
 */
internal object StepClock {
    private class Part { var ms = 0L; var n = 0 }
    private class Open(val name: String, val parent: Open?, val startedAt: Long) {
        val parts = LinkedHashMap<String, Part>()
        val running = HashSet<String>()
        val said = LinkedHashMap<String, Any>()
    }

    private val here = ThreadLocal<Open?>()
    /** Where a line goes; tests put their own here. */
    @Volatile internal var write: (String, JSONObject) -> Unit = { kind, body -> RunRecords.note(kind, body) }
    @Volatile internal var now: () -> Long = { System.nanoTime() / 1_000_000 }

    fun <T> step(name: String, block: () -> T): T {
        val open = Open(name, here.get(), now())
        here.set(open)
        try { return block() } catch (error: Throwable) {
            open.said["threw"] = error.javaClass.simpleName
            throw error
        } finally {
            here.set(open.parent)
            val total = now() - open.startedAt
            runCatching {
                val parts = JSONObject()
                open.parts.forEach { (part, spent) -> parts.put(part, JSONObject().put("ms", spent.ms).put("n", spent.n)) }
                val body = JSONObject().put("name", name).put("ms", total).put("parts", parts)
                open.parent?.let { body.put("inside", it.name) }
                open.said.forEach { (key, value) -> body.put(key, value) }
                write("step", body)
            }
        }
    }

    fun <T> time(part: String, block: () -> T): T {
        val open = here.get()
        if (open == null || part in open.running) return block()
        val started = now()
        val all = generateSequence(open) { it.parent }.filter { it.running.add(part) }.toList()
        try { return block() } finally {
            val spent = now() - started
            all.forEach { it.running.remove(part); it.parts.getOrPut(part) { Part() }.apply { ms += spent; n++ } }
        }
    }

    /** Something worth knowing about the move that is running: why it was refused, how its wait ended. */
    fun say(key: String, value: Any?) { if (value != null) here.get()?.said?.put(key, value) }

    /** One line of its own: a model call, a decision. Never a reason for a run to fail. */
    fun event(kind: String, body: () -> JSONObject) { runCatching { write(kind, body()) } }
}
