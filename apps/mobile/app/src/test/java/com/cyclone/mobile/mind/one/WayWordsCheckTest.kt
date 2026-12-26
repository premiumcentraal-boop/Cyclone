package com.cyclone.mobile.mind.one

import com.cyclone.mobile.mind.modes.InstantGrammar
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** A second look at WayWords, written from its rules alone, by someone else than who wrote it. */
class WayWordsCheckTest {
    private fun n(text: String) = InstantGrammar.normalize(text)
    private fun words(request: String, learned: String, typed: String) =
        WayWords.find(request, setOf(WayWords.learn(learned, typed)!!)).map { it.words }

    /** The slow and simple way to say it. Words are counted as the owner wrote them: "Wi-Fi" is one. */
    private fun allowed(tokens: List<String>, typed: String): Boolean {
        val want = n(typed)
        val real = tokens.map(::n).filter { it.isNotEmpty() }
        if (want.isEmpty() || typed.split(" ").size > 12) return false
        val rows = real.indices.flatMap { i -> (i + 1..real.size).map { real.subList(i, it) } }.filter { it.joinToString(" ") == want }
        return rows.size == 1 && real.size - rows.single().size >= 2
    }

    @Test fun `every row of words of many requests is learned and found exactly as the rules say`() {
        val pool = listOf("search", "Zoek", "for", "naar", "café", "Wi-Fi", "AC/DC", "C++", "-", "🐱", "the", "play", "on", "TV", "дом", "猫", "a", "b", "«rock»", "it's", "24:7", "x.", "\"Queen\"")
        val random = Random(20261226)
        var learned = 0; var refused = 0
        repeat(1500) {
            val tokens = List(random.nextInt(1, 16)) { pool.random(random) }
            val request = tokens.joinToString(" ")
            val from = random.nextInt(tokens.size); val to = random.nextInt(from + 1, tokens.size + 1)
            val typed = tokens.subList(from, to).joinToString(" ")
            val key = WayWords.learn(request, typed)
            assertEquals("learn($request | $typed)", allowed(tokens, typed), key != null)
            if (key == null) { refused++; return@repeat }
            learned++
            val found = WayWords.find(request, setOf(key))
            assertEquals("$request | $typed", listOf(n(typed)), found.map { n(it.words) })
            assertEquals(key, found.single().key)
        }
        assertTrue("both kinds were seen: $learned learned, $refused refused", learned > 300 && refused > 300)
    }

    @Test fun `part of a word is no blank`() {
        assertNull(WayWords.learn("Turn on Wi-Fi now", "wi"))
        assertNull(WayWords.learn("Turn on Wi-Fi now", "fi now"))
        assertNotNull(WayWords.learn("Turn on Wi-Fi now", "wi fi"))
        assertNull(WayWords.learn("Search the catalogue for me", "cat"))
        // The blank of another request may not end up half in Wi-Fi either.
        val key = WayWords.learn("turn on cats fi now", "cats")!!
        assertEquals(emptyList<WayWords.Match>(), WayWords.find("turn on Wi-Fi now", setOf(key)))
    }

    @Test fun `overlapping twice is twice`() = assertNull(WayWords.learn("now go up go up go please", "go up go"))

    @Test fun `no word in a request is taken for the blank`() {
        val key = WayWords.learn("play cats on the radio", "cats")!!
        for (mark in listOf("{}", "{blank}", "_", "*", "blank", "\u0000", "\u0001", "\uFFFC", "<blank>", "%s", "way:", "", "''", ":", "…"))
            assertNotEquals(mark, key, WayWords.exact("play $mark on the radio"))
        assertNotEquals(WayWords.learn("play cats on the radio", "cats"), WayWords.learn("play cats on the radio", "radio"))
    }

    @Test fun `the words come back as the owner wrote them`() {
        fun yt(tail: String) = words("Search YouTube for $tail", "Search YouTube for dogs", "dogs")
        assertEquals(listOf("Beyoncé live"), yt("Beyoncé live."))
        assertEquals(listOf("Dog Videos"), yt("“Dog Videos”"))
        assertEquals(listOf("Dog Videos"), yt("  \"Dog Videos\".  "))
        assertEquals(listOf("C++"), yt("C++"))
        assertEquals(listOf("AC/DC"), yt("AC/DC"))
        assertEquals(listOf("AC/DC live"), yt("AC/DC live"))
        assertEquals(listOf("cats"), yt("cats 🐱"))
        assertEquals(listOf("What's up"), yt("What's up"))
    }

    @Test fun `capitals accents and punctuation change no key`() {
        assertEquals(WayWords.learn("Search YouTube for cat videos", "cat videos"), WayWords.learn("search, YOUTUBE for: dogs!".replace("for:", "for"), "Dogs"))
        assertEquals(WayWords.exact("Open Café menu"), WayWords.exact("open cafe menu."))
        assertNotEquals(WayWords.exact("Open the menu now"), WayWords.exact("Open menu now"))
        assertNotEquals(WayWords.exact("menu open"), WayWords.exact("open menu"))
    }

    @Test fun `the exact fit comes first and then the shortest blank`() {
        val request = "Search YouTube for red cat videos"
        val keys = listOf("red cat videos", "videos", "cat videos").map { WayWords.learn(request, it)!! } + WayWords.exact(request)!!
        for (order in listOf(keys, keys.reversed(), keys.shuffled(Random(1))))
            assertEquals(listOf("", "videos", "cat videos", "red cat videos"), WayWords.find(request, LinkedHashSet(order)).map { it.words })
    }

    @Test fun `limits are exact`() {
        fun row(count: Int, word: String = "w") = (1..count).joinToString(" ") { word + ('a' + it / 26) + ('a' + it % 26) }
        assertNotNull(WayWords.exact(row(60))); assertNull(WayWords.exact(row(61)))
        assertNotNull(WayWords.learn("go to " + row(12), row(12))); assertNull(WayWords.learn("go to " + row(13), row(13)))
        assertNotNull(WayWords.learn("go to there", "there")); assertNull(WayWords.learn("go there", "there"))
        val key = WayWords.learn("go to there", "there")!!
        assertEquals(1, WayWords.find("go to " + row(12), setOf(key)).size)
        assertEquals(0, WayWords.find("go to " + row(13), setOf(key)).size)
        assertEquals(0, WayWords.find("go to", setOf(key)).size)
        assertEquals(0, WayWords.find(row(61), setOf(key)).size)
    }

    @Test fun `nothing private becomes a key`() {
        for (private in listOf("me@example.org", "+31 6 12345678", "0612345678")) {
            assertNull(private, WayWords.exact("Send it to $private"))
            assertNull(private, WayWords.learn("Send it to $private please", "please"))
            assertNull(private, WayWords.learn("Send it to $private", private))
            assertEquals(private, 0, WayWords.find("Search YouTube for $private", setOf(WayWords.learn("Search YouTube for cats", "cats")!!)).size)
        }
    }

    @Test fun `empty and odd input gives nothing and never fails`() {
        for (odd in listOf("", " ", "🐱", "...", "\n\t", "\uD83D", "'", "''' '''")) {
            WayWords.exact(odd); WayWords.learn(odd, odd); WayWords.find(odd, setOf("way:x", "", "route:abc"))
            assertNull(odd, WayWords.learn("Search YouTube for cats", odd.takeIf { n(it).isEmpty() } ?: ""))
        }
        assertNull(WayWords.exact("")); assertNull(WayWords.exact("🐱 ..."))
        assertEquals(0, WayWords.find("Search YouTube for cats", emptySet()).size)
    }

    @Test fun `another task never fits`() {
        val key = WayWords.learn("Search YouTube for cat videos", "cat videos")!!
        for (other in listOf("Search Maps for cat videos", "Search YouTube", "Search YouTube for", "YouTube search for cats", "Please search YouTube for cats", "Search YouTube with cats"))
            assertEquals(other, 0, WayWords.find(other, setOf(key)).size)
        assertFalse(key.contains("youtube"))
    }
}
