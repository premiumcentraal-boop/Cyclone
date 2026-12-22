package com.cyclone.mobile.link

import org.json.JSONObject
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * What keeps an action from running twice or late when the PC's connection drops (docs/TELEPATHIC_LINK.md, "What a drop
 * never does"). USB and Wi-Fi share one ledger, so a request sent over one and repeated over the other is still one request.
 *
 * The PC adds `link: {epoch, n, boot, by}` to a request line. `epoch` is random per Workbench start, `n` counts up, `boot`
 * is this process's own mark and `by` is the latest moment to start, on this phone's clock. The same line again gets the
 * first answer back; it never runs again. A line without `link` (an older PC, over USB) is handled as before.
 */
internal class LinkLedger(
    private val boot: String,
    private val clock: () -> Long,
    private val authorized: (String) -> Boolean,
    private val run: (String) -> String,
) {
    private class Entry(val digest: String, val by: Long) {
        val done = CountDownLatch(1)
        @Volatile var answer: String? = null
    }

    private val entries = LinkedHashMap<String, Entry>()

    /** The answer for one request line. Never throws for a bad line: the dispatcher words that refusal. */
    fun handle(line: String): String {
        val json = runCatching { JSONObject(line) }.getOrNull() ?: return run(line)
        val id = json.optString("id")
        val link = json.optJSONObject("link") ?: return run(line)
        val epoch = link.optString("epoch")
        val n = link.optLong("n", -1)
        val by = link.optLong("by", -1)
        if (epoch.length !in 16..64 || n < 0 || by < 0) return refuse(id, "LINK_INVALID", "This request is not numbered correctly.")
        if (link.optString("boot") != boot) return refuse(id, RESTARTED, "Cyclone on the phone restarted. Check the phone before repeating.")

        val key = "$epoch:$n"
        val digest = sha256(line)
        val (entry, first) = synchronized(entries) {
            val known = entries[key]
            if (known != null) known to false
            else {
                val now = clock()
                if (now > by) return refuse(id, TOO_LATE, "This request arrived too late and was not run.")
                if (by - now > MAX_AHEAD_MS) return refuse(id, "LINK_INVALID", "This request's time limit is too long.")
                if (!makeRoom()) return refuse(id, "PHONE_APP_BUSY", "Cyclone on the phone is still busy. Try again in a moment.")
                Entry(digest, by).also { entries[key] = it } to true
            }
        }
        if (!first) {
            if (entry.digest != digest) return refuse(id, "LINK_INVALID", "This number was used for another request.")
            if (!authorized(json.optString("auth"))) return refuse(id, "AUTH_REJECTED", "Trusted session is invalid, expired or revoked")
            if (!entry.done.await(WAIT_MS, TimeUnit.MILLISECONDS)) return refuse(id, "LINK_STILL_RUNNING", "The phone is still working on this.")
            return entry.answer ?: refuse(id, "LINK_ANSWER_GONE", "This was done, but its answer is no longer kept.")
        }
        try {
            val answer = run(line)
            if (answer.length <= MAX_KEPT_ANSWER) entry.answer = answer
            return answer
        } finally {
            entry.done.countDown()
        }
    }

    /** Forgets the oldest finished request whose own time limit has passed: a repeat of it is refused as too late anyway. */
    private fun makeRoom(): Boolean {
        if (entries.size < KEPT) return true
        val now = clock()
        entries.entries.firstOrNull { it.value.done.count == 0L && now > it.value.by }?.let { entries.remove(it.key) }
        return entries.size < KEPT * 5
    }

    companion object {
        const val KEPT = 200
        const val MAX_AHEAD_MS = 10_000L
        const val WAIT_MS = 8_000L
        const val MAX_KEPT_ANSWER = 64 * 1024
        const val TOO_LATE = "LINK_TOO_LATE"
        const val RESTARTED = "LINK_RESTARTED"

        fun refuse(id: String, code: String, message: String): String = JSONObject()
            .put("id", id).put("ok", false).put("result", JSONObject.NULL)
            .put("error", JSONObject().put("code", code).put("message", message).put("details", JSONObject.NULL))
            .toString()

        private fun sha256(line: String): String =
            java.util.Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(line.toByteArray(Charsets.UTF_8)))
    }
}
