package com.cyclone.mobile.record

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile

/**
 * Run records on the phone (docs/TELEPATHIC_PLAN.md, stage 2): one folder per record with `events.jsonl` and pictures.
 * Written here first, so no road and no PC is needed for a complete record; a paired PC collects it afterwards and says what
 * it has, and only then is it removed.
 *
 * Each event has a number `n` from 1 up without holes. That is how the PC knows nothing is missing.
 */
internal class RecordStore(
    private val root: File,
    private val wall: () -> Long,
    private val up: () -> Long,
    private val maxBytes: Long = 400L * 1024 * 1024,
    private val freeBytes: () -> Long = { root.usableSpace },
) {
    private class Open(val events: File, val ends: MutableList<Long>)

    private val index = HashMap<String, Open>()

    /** True if this record is new; false if it is already there. */
    @Synchronized
    fun begin(id: String, first: JSONObject): Boolean {
        require(ID.matches(id)) { "record id" }
        val dir = File(root, id)
        if (dir.exists()) return false
        trim()
        try {
            dir.mkdirs()
            File(dir, OPEN).writeText("")
            append(id, "begin", first)
        } catch (failure: Exception) {
            remove(id)
            throw failure
        }
        return true
    }

    /** The event's number, or 0 if this record has ended. */
    @Synchronized
    fun append(id: String, kind: String, body: JSONObject): Long {
        val open = load(id) ?: return 0
        if (!isOpen(id)) return 0 // "end" is the last event, also for a log line that was already on its way
        val n = open.ends.size + 1L
        val line = (body.put("n", n).put("at", wall()).put("up", up()).put("kind", kind).toString() + "\n").toByteArray(Charsets.UTF_8)
        val whole = open.ends.lastOrNull() ?: 0L
        try {
            open.events.appendBytes(line)
        } catch (failure: Exception) {
            // Half of it may be there. The next event must not come behind that.
            if (runCatching { if (open.events.length() > whole) RandomAccessFile(open.events, "rw").use { it.setLength(whole) } }.isFailure) index.remove(id)
            throw failure
        }
        open.ends += whole + line.size
        return n
    }

    /** Where the picture of event [n] goes. */
    fun pictureFile(id: String, n: Long): File = File(File(root, id), "$n.png")

    @Synchronized
    fun end(id: String, last: JSONObject) {
        val mark = File(File(root, id), OPEN)
        if (!mark.exists()) return
        try { append(id, "end", last) } finally { mark.delete() }
    }

    fun isOpen(id: String): Boolean = File(File(root, id), OPEN).exists()

    /** Records that were still open when Cyclone last stopped. */
    fun leftOpen(): List<String> = ids().filter(::isOpen)

    fun list(): JSONArray = JSONArray().also { out ->
        ids().forEach { id ->
            synchronized(this) {
                val events = load(id)?.ends ?: return@forEach
                out.put(JSONObject().put("record", id).put("last", events.size).put("bytes", events.lastOrNull() ?: 0L)
                    .put("open", isOpen(id)).put("pictures", JSONArray(pictures(id))))
            }
        }
    }

    /** Events after number [after], as they are on disk, at most about [max] bytes but at least one. */
    @Synchronized
    fun read(id: String, after: Long, max: Int): JSONObject {
        val open = load(id) ?: throw NoSuchElementException("No such record.")
        val ends = open.ends
        require(after in 0..ends.size.toLong()) { "Bad event number." }
        val from = if (after == 0L) 0L else ends[after.toInt() - 1]
        var through = after.toInt()
        while (through < ends.size && (through == after.toInt() || ends[through] - from <= max)) through++
        val bytes = ByteArray(((if (through == 0) 0L else ends[through - 1]) - from).toInt())
        RandomAccessFile(open.events, "r").use { it.seek(from); it.readFully(bytes) }
        return JSONObject().put("record", id).put("after", after).put("through", through).put("last", ends.size)
            .put("open", isOpen(id)).put("events", String(bytes, Charsets.UTF_8))
    }

    /**
     * What a PC has safely stored: events up to [through], and these [pictures]. Its pictures go at once; the record itself
     * goes when it has ended and nothing in it is left to collect.
     */
    @Synchronized
    fun confirm(id: String, through: Long, pictures: List<Long>): JSONObject {
        val open = load(id) ?: return JSONObject().put("removed", true)
        pictures.forEach { pictureFile(id, it).delete() }
        val done = !isOpen(id) && through == open.ends.size.toLong() && pictures(id).isEmpty()
        if (done) remove(id)
        return JSONObject().put("removed", done)
    }

    /** Room for one more picture? Oldest finished records give up their pictures first; their events stay. */
    @Synchronized
    fun makeRoom(size: Long): Boolean {
        if (freeBytes() - size < KEEP_FREE) return false
        var used = ids().sumOf { id -> File(root, id).listFiles().orEmpty().sumOf { it.length() } }
        for (id in ids().filterNot(::isOpen)) {
            if (used + size <= maxBytes) break
            val given = pictures(id)
            if (given.isEmpty()) continue
            used -= given.sumOf { pictureFile(id, it).length() }
            given.forEach { pictureFile(id, it).delete() }
        }
        return used + size <= maxBytes
    }

    /** Events no PC ever came for may not fill the phone either: above a quarter of the limit the oldest finished records go. */
    private fun trim() {
        val sizes = ids().associateWith { File(File(root, it), "events.jsonl").length() }
        var used = sizes.values.sum()
        for ((id, size) in sizes) {
            if (used <= maxBytes / 4) return
            if (isOpen(id)) continue
            remove(id)
            used -= size
        }
    }

    /** The owner's choice, or no PC is left that may have them. Returns how many went. */
    @Synchronized
    fun removeFinished(): Int = ids().filterNot(::isOpen).onEach(::remove).size

    private fun remove(id: String) {
        index.remove(id)
        File(root, id).listFiles().orEmpty().forEach { it.delete() }
        File(root, id).delete()
    }

    private fun pictures(id: String): List<Long> =
        File(root, id).list().orEmpty().filter { it.endsWith(".png") }.mapNotNull { it.dropLast(4).toLongOrNull() }.sorted()

    /** Oldest first. */
    private fun ids(): List<String> = root.listFiles().orEmpty().filter { it.isDirectory && ID.matches(it.name) }
        .sortedBy { File(it, "events.jsonl").let { f -> firstAt(f) } }.map { it.name }

    private val firsts = HashMap<String, Long>()
    private fun firstAt(events: File): Long = synchronized(firsts) {
        firsts.getOrPut(events.path) {
            runCatching { events.bufferedReader().use { JSONObject(it.readLine()).getLong("at") } }.getOrDefault(0L)
        }
    }

    private fun load(id: String): Open? {
        index[id]?.let { return it }
        if (!ID.matches(id)) return null
        val dir = File(root, id).takeIf { it.isDirectory } ?: return null
        val events = File(dir, "events.jsonl")
        val ends = ArrayList<Long>()
        if (events.exists()) {
            val buffer = ByteArray(64 * 1024)
            var at = 0L
            events.inputStream().use { input ->
                while (true) {
                    val size = input.read(buffer)
                    if (size < 0) break
                    for (i in 0 until size) if (buffer[i] == '\n'.code.toByte()) ends += at + i + 1
                    at += size
                }
            }
            // Cyclone was stopped halfway through a line: that event was never finished, so it does not count.
            val whole = ends.lastOrNull() ?: 0L
            if (whole < at) RandomAccessFile(events, "rw").use { it.setLength(whole) }
        }
        return Open(events, ends).also { index[id] = it }
    }

    companion object {
        val ID = Regex("^[A-Za-z0-9_-]{4,80}$")
        private const val OPEN = "open"
        const val KEEP_FREE = 500L * 1024 * 1024
    }
}
