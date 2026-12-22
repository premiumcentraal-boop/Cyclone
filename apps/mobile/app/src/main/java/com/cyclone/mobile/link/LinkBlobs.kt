package com.cyclone.mobile.link

import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest

/** One answer line, with raw bytes behind it when a PC asked for a piece of something large. */
internal class LinkAnswer(val line: String, val raw: ByteArray? = null)

/**
 * Pictures and large answers a PC fetches in pieces, so a drop costs one piece and nothing large ever stands in front of a
 * tap. Only the PC it was made for can read it, only while its session is good, and for [KEEP_MS] after its last piece.
 */
internal class LinkBlobs(private val clock: () -> Long, private val newId: () -> String) {
    private class Blob(val owner: String, val bytes: ByteArray?, val file: File?, val size: Long, var until: Long)

    private val blobs = LinkedHashMap<String, Blob>()

    /** What the PC needs to fetch it, or null if it is too large to hold in memory. */
    fun keep(owner: String, bytes: ByteArray): JSONObject? {
        if (bytes.isEmpty() || bytes.size > MAX_MEMORY) return null
        return add(Blob(owner, bytes, null, bytes.size.toLong(), 0), MessageDigest.getInstance("SHA-256").digest(bytes))
    }

    fun keep(owner: String, file: File): JSONObject? {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        var size = 0L
        runCatching {
            file.inputStream().use { input ->
                while (true) { val n = input.read(buffer); if (n < 0) break; digest.update(buffer, 0, n); size += n }
            }
        }.onFailure { return null }
        return if (size == 0L) null else add(Blob(owner, null, file, size, 0), digest.digest())
    }

    @Synchronized
    private fun add(blob: Blob, digest: ByteArray): JSONObject {
        val now = clock()
        blobs.values.removeAll { now > it.until }
        while (blobs.size >= MAX_BLOBS || blobs.values.sumOf { it.bytes?.size ?: 0 } + (blob.bytes?.size ?: 0) > MAX_MEMORY) {
            blobs.remove(blobs.keys.first())
        }
        val id = newId()
        blob.until = now + KEEP_MS
        blobs[id] = blob
        return JSONObject().put("id", id).put("size", blob.size).put("sha256", digest.joinToString("") { "%02x".format(it) })
    }

    /** One piece for [owner]. */
    fun piece(requestId: String, owner: String, args: JSONObject): LinkAnswer {
        val offset = args.optLong("offset", -1)
        val blob = synchronized(this) {
            blobs[args.optString("blob")]?.takeIf { it.owner == owner && clock() <= it.until }?.also { it.until = clock() + KEEP_MS }
        } ?: return LinkAnswer(LinkLedger.refuse(requestId, "LINK_GONE", "The phone no longer has this."))
        if (offset !in 0 until blob.size) return LinkAnswer(LinkLedger.refuse(requestId, "LINK_INVALID", "Bad offset."))
        val size = minOf(args.optInt("max", MAX_PIECE).coerceIn(1, MAX_PIECE).toLong(), blob.size - offset).toInt()
        val raw = runCatching {
            blob.bytes?.copyOfRange(offset.toInt(), offset.toInt() + size) ?: RandomAccessFile(blob.file!!, "r").use {
                it.seek(offset)
                ByteArray(size).also(it::readFully)
            }
        }.getOrNull() ?: return LinkAnswer(LinkLedger.refuse(requestId, "LINK_GONE", "The phone no longer has this."))
        // "raw" comes last, where the USB side of the PC looks for how many bytes follow the line.
        return LinkAnswer(JSONObject().put("id", requestId).put("ok", true).toString().dropLast(1) + ",\"raw\":$size}", raw)
    }

    @Synchronized
    fun forget(owner: String) {
        blobs.values.removeAll { it.owner == owner }
    }

    /**
     * After an operation ran. A PC that asked for `parts` gets a large answer as something to fetch; one that asked for the
     * `whole` picture gets the full-size file the same way, instead of a path on the phone it can't open.
     */
    fun shape(line: String, answer: String, picturesIn: List<File>, ownerOf: (String) -> String?): LinkAnswer {
        val picture = line.contains("\"whole\":true")
        val large = line.contains("\"parts\":true") && answer.length > PART_FROM
        if (!picture && !large) return LinkAnswer(answer)
        val ask = runCatching { JSONObject(line) }.getOrNull() ?: return LinkAnswer(answer)
        val owner = ownerOf(ask.optString("auth")) ?: return LinkAnswer(answer)
        if (picture && ask.optString("op") in setOf("capture.screenshot", "records.picture") && ask.optJSONObject("args")?.optBoolean("whole") == true) {
            val json = JSONObject(answer)
            val result = json.optJSONObject("result") ?: return LinkAnswer(answer)
            val file = result.optString("filePath").takeIf { it.isNotBlank() }?.let(::File)
            result.remove("filePath")
            if (file != null && picturesIn.any { file.canonicalFile.startsWith(it.canonicalFile) }) {
                keep(owner, file)?.let { result.put("blob", it) }
            }
            return LinkAnswer(json.toString())
        }
        if (!large || ask.opt("parts") != true) return LinkAnswer(answer)
        val kept = keep(owner, answer.toByteArray(Charsets.UTF_8)) ?: return LinkAnswer(answer)
        return LinkAnswer(JSONObject().put("id", ask.optString("id")).put("ok", true).put("parts", kept).toString())
    }

    companion object {
        const val OP = "link.blob"
        const val KEEP_MS = 120_000L
        const val MAX_PIECE = 1024 * 1024
        const val MAX_BLOBS = 16
        const val MAX_MEMORY = 24 * 1024 * 1024
        const val PART_FROM = 64 * 1024
    }
}
