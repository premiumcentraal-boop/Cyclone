package com.cyclone.mobile.ai

import org.json.JSONObject

/** Human-readable trace copy and the shared scrubber for values that can reach diagnostics. */
object TraceHumanizer {
    fun decision(tool: String, params: JSONObject, providedSummary: String?): String {
        if (tool == "phone.type") return "Filling the requested field without storing its contents"
        val clean = providedSummary?.trim().orEmpty()
        if (clean.isNotBlank()) return TracePrivacy.clean(clean).take(260)
        val verb = when (tool) {
            "phone.observe" -> "Checking the current screen before acting"
            "phone.find" -> "Looking for the safest matching control"
            "phone.click" -> "Opening the selected control using Android's semantic UI"
            "phone.scroll" -> "Scrolling to find the next relevant control"
            "phone.swipe" -> "Using a learned directional gesture on this page"
            "phone.open_app" -> "Opening the app needed for this task"
            "phone.launch_intent" -> "Opening the requested Android destination"
            "phone.open_notification" -> "Opening the relevant notification"
            "phone.wait_for" -> "Waiting for the expected screen state"
            "phone.assert" -> "Verifying the expected result before continuing"
            "phone.screenshot" -> "Structured UI is not enough, so checking the screen visually"
            "phone.back" -> "Going back one screen"
            "phone.home" -> "Returning to the Android home screen"
            else -> "Using ${tool.removePrefix("phone.").replace('_', ' ')}"
        }
        val selector = params.optJSONObject("selector")
        val target = selector?.optString("text").orEmpty()
            .ifBlank { selector?.optString("contentDescription").orEmpty() }
            .ifBlank { selector?.optString("resourceId").orEmpty().substringAfterLast('/') }
        return if (target.isBlank()) verb else "$verb: ${target.take(80)}"
    }

    fun result(tool: String, ok: Boolean): String = when {
        ok && tool == "phone.observe" -> "Current screen understood"
        ok && tool == "phone.assert" -> "Verification passed"
        ok -> "Action completed and Cyclone will verify the new state"
        tool == "phone.assert" -> "Verification failed; the expected state was not found"
        else -> "That action did not succeed; Cyclone will use the fresh screen state to recover"
    }
}

object TracePrivacy {
    private val email = Regex("(?i)[A-Z0-9._%+-]+@[A-Z0-9.-]+\\.[A-Z]{2,}")
    private val secretAssignments = Regex("(?i)(password|passwd|token|api[_ -]?key|secret|otp|2fa|pin)\\s*[:=]\\s*[^,;\\s}]+")
    private val bearer = Regex("(?i)bearer\\s+[a-z0-9._~+/-]{8,}")
    private val longBase64 = Regex("[A-Za-z0-9+/]{180,}={0,2}")
    // Digits inside words/hex ids (page keys) are not card numbers; timestamps and counters are not either.
    private val paymentCard = Regex("(?<![\\p{L}\\p{N}_])(?:\\d[ -]?){12,18}\\d(?![\\p{L}\\p{N}_])")
    private val groupedCard = Regex("^\\d{4}([ -])\\d{4}\\1\\d{4}\\1\\d{1,7}$")
    private val numericField = Regex("(?i)(?:ms|at|time|timestamp|generation|gen|id|span|start|end|elapsed|duration|count|size|bytes)[\"']?\\s*[:=]\\s*[\"']?$")
    private val usSsn = Regex("(?<!\\d)\\d{3}-\\d{2}-\\d{4}(?!\\d)")

    fun clean(value: String): String = value
        .replace(email) { com.cyclone.mobile.agent.plan.DestinationAuthority.maskEmail(it.value) }
        .replace(secretAssignments) { "${it.groupValues[1]}=[REDACTED]" }
        .replace(bearer, "Bearer [REDACTED]")
        .replace(usSsn, "[IDENTIFIER_REDACTED]")
        .replace(paymentCard) { match -> if (looksLikeCard(value, match)) "[PAYMENT_REDACTED]" else match.value }
        .replace(longBase64, "[BINARY_REDACTED]")
        .replace(Regex("(?s)\\\"pngBase64\\\"\\s*:\\s*\\\".*?\\\""), "\"pngBase64\":\"[REDACTED]\"")

    /**
     * A card number is Luhn-valid or written in card groups (4-4-4-…); a millisecond timestamp or counter in a known
     * numeric field is neither redacted nor mangled (alpha.22 reports showed readAtMs as [PAYMENT_REDACTED]).
     */
    private fun looksLikeCard(source: String, match: MatchResult): Boolean {
        val raw = match.value.trim()
        if (groupedCard.matches(raw)) return true
        val before = source.substring(maxOf(0, match.range.first - 24), match.range.first)
        if (numericField.containsMatchIn(before)) return false
        return luhn(raw.filter(Char::isDigit))
    }

    internal fun luhn(digits: String): Boolean {
        if (digits.length !in 13..19) return false
        var sum = 0
        digits.reversed().forEachIndexed { index, char ->
            var d = char - '0'
            if (index % 2 == 1) { d *= 2; if (d > 9) d -= 9 }
            sum += d
        }
        return sum % 10 == 0
    }
}
