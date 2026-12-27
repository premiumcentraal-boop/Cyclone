package com.cyclone.mobile.mind.mission

/** Last line of defence for anything written to disk: numbers and tokens that look like secrets are masked. */
object MindRedaction {
    private val rules = listOf(
        Regex("(?i)\\b(password|passcode|wachtwoord|pin|otp|token|secret|api[_ -]?key)(\\s*[:=]\\s*)\\S+") to "$1$2[hidden]",
        Regex("(?i)\\b(code|otp|verification|verificatie)([^0-9\\n]{0,24})\\b\\d{4,8}\\b") to "$1$2[hidden]",
        Regex("\\bsk-[A-Za-z0-9_-]{8,}") to "[key hidden]",
        Regex("\\bAIza[0-9A-Za-z_-]{20,}") to "[key hidden]",
        Regex("(?i)\\bbearer\\s+[A-Za-z0-9._~+/=-]{12,}") to "Bearer [hidden]",
        Regex("\\b(?:\\d[ -]?){13,19}\\b") to "[number hidden]",
        Regex("\\b[A-Z]{2}\\d{2}[A-Z0-9]{4}\\d{7}[A-Z0-9]{0,16}\\b") to "[account hidden]",
    )

    fun scrub(text: String): String = rules.fold(text) { acc, (pattern, replacement) -> pattern.replace(acc, replacement) }

    private val codeContext = Regex("(?i)\\b(code|otp|verification|verificatie|verify|passcode|pin|2fa|one[- ]time|login|sign[- ]in|inlog)")
    private val shortNumber = Regex("\\b\\d{4,8}\\b")

    /**
     * For free text from other apps (notifications): when the text is about a code or a sign-in, every 4-8 digit
     * number is masked too, whatever the word order ("482913 is your code").
     */
    fun scrubText(text: String): String {
        val scrubbed = scrub(text)
        return if (codeContext.containsMatchIn(scrubbed)) shortNumber.replace(scrubbed, "[hidden]") else scrubbed
    }

    private val mail = Regex("[A-Za-z0-9._%+-]+@(?!\\d+x\\.(?:[A-Za-z0-9-]+\\.)?(?:png|jpe?g|webp|gif|svg|avif|heic|bmp|ico)\\b)[A-Za-z0-9-]+(?:\\.[A-Za-z0-9-]+)*\\.[A-Za-z]{2,}")
    /** With a country in front, from a zero, or in the American groups: a price, a score or a size has none of these shapes. */
    private val phones = listOf(
        Regex("(?<![\\w.,:+-])(?:\\+|00)[1-9]\\d{0,2}(?:[ ().-]{0,3}\\d){6,12}(?![\\w:])"),
        Regex("(?<![\\w.,:+(-])\\(?0[1-9]\\d{0,3}\\)?(?:[ -]{0,2}\\d){6,9}(?![\\w:]|[.,-]\\d)"),
        Regex("(?<![\\w.,:+(-])\\(?[2-9]\\d{2}\\)?[ .-]\\d{3}[ .-]\\d{4}(?![\\w:]|[.,-]\\d)"),
    )
    /** Digits in one piece are a phone number only when the words before them say so. */
    private val called = Regex("(?i)\\b(call|phone|telephone|tel|mobile|cell|whatsapp|sms|text|dial|ring|bel|telefoon|mobiel|nummer|number)\\b([^0-9\\n]{0,16}?)(?<![\\d.,])\\d{9,12}(?![\\w:]|[.,-]\\d)")
    private val version = Regex("(?i)(?:\\b(?:version|versie|build|release|firmware|driver|v)\\s*[:#]?\\s*)$")
    private val date = Regex("\\b\\d{1,2}[-. ]\\d{1,2}[-. ](?:19|20)\\d{2}\\b")

    /**
     * For what is kept of a run or sent along with it (run records, recorded screens). Nobody has to be reached from there, so
     * e-mail addresses and phone numbers are taken out as well. Not for what the owner is told or what a task works with: it
     * could not send the mail, and could not say whom it is for.
     */
    fun forRecord(text: String): String {
        var out = scrubText(text)
        if ('@' in out) out = mail.replace(out, "[address hidden]")
        if (out.count(Char::isDigit) >= 8) for (shape in phones) out = shape.replace(out) { m ->
            val labelled = ' ' !in m.value && version.containsMatchIn(out.substring(0, m.range.first).takeLast(24))
            if (labelled || date.containsMatchIn(m.value) || m.value.count(Char::isDigit) < 9) m.value else "[phone number hidden]"
        }
        if (out.count(Char::isDigit) >= 9) out = called.replace(out) { m -> m.groupValues[1] + m.groupValues[2] + "[phone number hidden]" }
        return out
    }
}
