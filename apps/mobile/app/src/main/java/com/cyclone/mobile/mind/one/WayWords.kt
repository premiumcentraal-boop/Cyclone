package com.cyclone.mobile.mind.one

import com.cyclone.mobile.mind.mission.MindRedaction
import com.cyclone.mobile.mind.modes.InstantGrammar
import java.security.MessageDigest

/** Lexical candidates only. A matching way says nothing about whether replay is appropriate. */
object WayWords {
    data class Match(val key: String, val words: String)

    private const val REQUEST_LIMIT = 60
    private const val BLANK_LIMIT = 12
    private const val BLANK = "\u0000" // Cannot occur in InstantGrammar.normalize's output.
    private const val HEX = "0123456789abcdef"

    // Recipes also rejects addresses and phone-shaped strings: scrubText alone does not cover them.
    private val phone = Regex("""(?:\d[\s()+.-]*){7}""")
    private fun safe(s: String) = '@' !in s && !phone.containsMatchIn(s) && MindRedaction.scrubText(s) == s

    private data class Word(val rawStart: Int, val rawEnd: Int, val start: Int, val end: Int, val ordinal: Int)
    private data class Phrase(val raw: String, val folded: String, val words: List<Word>) {
        fun template(first: Word, last: Word) =
            folded.substring(0, first.start) + BLANK + folded.substring(last.end)

        fun spelling(first: Word, last: Word) = raw.substring(first.rawStart, last.rawEnd).trim(::edge)

        fun fits(first: Word, last: Word, needle: String): Boolean {
            // normalize retains ASCII apostrophes. Ignore only enclosing ones, not contractions.
            var lo = first.start
            var hi = last.end
            while (lo < hi && folded[lo] == '\'') lo++
            while (hi > lo && folded[hi - 1] == '\'') hi--
            return hi - lo == needle.length && folded.regionMatches(lo, needle, 0, needle.length)
        }
    }

    private fun edge(c: Char) = c.isWhitespace() || c == '.' || c == '\'' || c == '"' ||
        c.category == CharCategory.INITIAL_QUOTE_PUNCTUATION || c.category == CharCategory.FINAL_QUOTE_PUNCTUATION

    /** Offset pairs map normalized text back to whole, whitespace-delimited original words. */
    private fun parse(s: String, limit: Int): Phrase? {
        if (!safe(s)) return null
        val words = ArrayList<Word>()
        val folded = StringBuilder()
        var at = 0
        var ordinal = 0
        while (at < s.length) {
            if (s[at].isWhitespace()) { at++; continue }
            if (++ordinal > limit) return null
            val begin = at
            while (at < s.length && !s[at].isWhitespace()) at++
            val part = InstantGrammar.normalize(s.substring(begin, at))
            if (part.isEmpty()) continue
            if (folded.isNotEmpty()) folded.append(' ')
            val pos = folded.length
            folded.append(part)
            if (part.any { it != '\'' }) words.add(Word(begin, at, pos, folded.length, ordinal))
        }
        return if (words.isEmpty()) null else Phrase(s, folded.toString(), words)
    }

    private fun key(text: String, sha: MessageDigest): String {
        val hash = sha.digest(text.toByteArray(Charsets.UTF_8))
        return buildString(36) {
            append("way:")
            for (i in 0 until 16) {
                val n = hash[i].toInt() and 255
                append(HEX[n ushr 4]); append(HEX[n and 15])
            }
        }
    }

    fun exact(request: String): String? =
        parse(request, REQUEST_LIMIT)?.let { key(it.folded, MessageDigest.getInstance("SHA-256")) }

    fun learn(request: String, typed: String): String? {
        val query = parse(request, REQUEST_LIMIT) ?: return null
        val needle = parse(typed, BLANK_LIMIT)?.folded?.trim(' ', '\'') ?: return null
        if (needle.isEmpty()) return null
        var template: String? = null
        for ((i, first) in query.words.withIndex()) {
            for (j in i until query.words.size) {
                val last = query.words[j]
                if (!query.fits(first, last, needle)) continue
                if (template != null || last.ordinal - first.ordinal + 1 > BLANK_LIMIT ||
                    query.words.size - (j - i + 1) < 2) return null
                template = query.template(first, last)
            }
        }
        return template?.let { key(it, MessageDigest.getInstance("SHA-256")) }
    }

    fun find(request: String, known: Set<String>): List<Match> {
        if (known.isEmpty()) return emptyList()
        val query = parse(request, REQUEST_LIMIT) ?: return emptyList()
        val sha = MessageDigest.getInstance("SHA-256") // Local to this call; digest() resets it.
        val matches = mutableListOf<Match>()
        val exact = key(query.folded, sha)
        if (exact in known) matches.add(Match(exact, ""))

        // Width is in original words; a normalized "wi fi" from one token still has width one.
        // Discover left to right, then stable-sort only the hits, never the whole set of keys.
        val slots = mutableListOf<Pair<Int, Match>>()
        for ((i, first) in query.words.withIndex()) {
            for (j in i until query.words.size) {
                val last = query.words[j]
                val width = last.ordinal - first.ordinal + 1
                if (width > BLANK_LIMIT) break
                val candidate = key(query.template(first, last), sha)
                if (candidate !in known) continue
                val spelling = query.spelling(first, last)
                if (!safe(spelling)) return emptyList()
                slots.add(width to Match(candidate, spelling))
            }
        }
        slots.sortedBy { it.first }.mapTo(matches) { it.second }
        return matches
    }
}
