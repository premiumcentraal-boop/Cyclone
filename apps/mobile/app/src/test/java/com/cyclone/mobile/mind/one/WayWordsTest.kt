package com.cyclone.mobile.mind.one

import com.cyclone.mobile.mind.mission.MindRedaction
import com.cyclone.mobile.mind.modes.InstantGrammar
import java.security.MessageDigest
import java.util.Random
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WayWordsTest {
    private fun fit(example: String, typed: String, request: String, expected: String) {
        val key = requireNotNull(WayWords.learn(example, typed))
        assertEquals(listOf(WayWords.Match(key, expected)), WayWords.find(request, setOf(key)))
    }

    @Test fun englishAndDifferentTasks() {
        val key = requireNotNull(WayWords.learn("Search YouTube for cat videos", "cat videos"))
        assertEquals(listOf(WayWords.Match(key, "Dog Videos")),
            WayWords.find("search youtube for Dog Videos", setOf(key)))
        for (different in listOf("Search Maps for cat videos", "Open YouTube")) {
            assertTrue(WayWords.find(different, setOf(key)).isEmpty())
        }
    }

    @Test fun dutchAndNonLatinScript() {
        fit("Zoek op Marktplaats naar een fiets", "een fiets",
            "Zoek op Marktplaats naar een houten tafel", "een houten tafel")
        fit("ابحث هنا عن زهرة", "زهرة", "ابحث هنا عن قمر جميل", "قمر جميل")
    }

    @Test fun normalizationKeepsFillerAndOrder() {
        val original = WayWords.exact("Pléase, play the song!")
        assertEquals(WayWords.exact("please PLAY the song"), original)
        assertNotEquals(WayWords.exact("play the song"), original)
        assertNotEquals(WayWords.exact("please the play song"), original)
        val key = requireNotNull(WayWords.learn("Please search for café", "cafe"))
        assertTrue(WayWords.find("search for tea", setOf(key)).isEmpty())
        assertTrue(WayWords.find("please for search tea", setOf(key)).isEmpty())
        assertEquals(listOf(WayWords.Match(key, "THÉ")), WayWords.find("PLEASE! search for THÉ.", setOf(key)))
    }

    @Test fun wholeOriginalWordsAndEmptyEdges() {
        assertNull(WayWords.learn("please find Wi-Fi now", "fi"))
        assertNull(WayWords.learn("please find Wi-Fi now", "wi"))
        fit("please find Wi-Fi now", "wi fi", "please find --- AC/DC ... now", "AC/DC")
        fit("please find tea now", "tea", "please find ... Red --- Blue ... now", "Red --- Blue")
        val key = requireNotNull(WayWords.learn("please find Wire now", "Wire"))
        assertTrue(WayWords.find("please find --- now", setOf(key)).isEmpty())
    }

    @Test fun uniqueBoundedBlankAndEnoughContext() {
        assertNull(WayWords.learn("please find articles", "art"))
        assertNull(WayWords.learn("please find articles", "absent"))
        assertNull(WayWords.learn("search blue or blúe today", "Blue"))
        assertNull(WayWords.learn("search a a a today", "a a"))
        assertNull(WayWords.learn("play cats", "cats"))
        assertNull(WayWords.learn("... --- play cats", "cats"))
        assertNull(WayWords.learn("go find anything", "..."))
        val twelve = (1..12).joinToString(" ") { "word$it" }
        val thirteen = "$twelve extra"
        val key = requireNotNull(WayWords.learn("go find $twelve", twelve))
        assertNull(WayWords.learn("go find $thirteen", thirteen))
        assertTrue(WayWords.find("go find $thirteen", setOf(key)).isEmpty())
        assertEquals(listOf(WayWords.Match(key, twelve)), WayWords.find("go find $twelve", setOf(key)))
    }

    @Test fun blankPositionAndMatchOrder() {
        fit("cat goes here", "cat", "Dog goes here", "Dog")
        fit("put cat here", "cat", "put Dog here", "Dog")
        fit("put here cat", "cat", "put here Dog", "Dog")
        val request = "play X on Y"
        val first = requireNotNull(WayWords.learn(request, "X"))
        val last = requireNotNull(WayWords.learn(request, "Y"))
        val two = requireNotNull(WayWords.learn(request, "X on"))
        val exact = requireNotNull(WayWords.exact(request))
        assertNotEquals(first, last)
        val expected = listOf(WayWords.Match(exact, ""), WayWords.Match(first, "X"),
            WayWords.Match(last, "Y"), WayWords.Match(two, "X on"))
        assertEquals(expected, WayWords.find(request, linkedSetOf(last, two, first, exact)))
        assertEquals(expected, WayWords.find(request, linkedSetOf(exact, first, two, last)))
    }

    @Test fun fingerprintsUseSha256AndNoInputCanSpellTheMarker() {
        val goal = "Pléase search fór C++"
        val expected = MessageDigest.getInstance("SHA-256")
            .digest(InstantGrammar.normalize(goal).toByteArray(Charsets.UTF_8))
            .take(16).joinToString("") { "%02x".format(it) }
        assertEquals("way:$expected", WayWords.exact(goal))
        val key = requireNotNull(WayWords.learn("please search for value", "value"))
        for (text in listOf("blank", "SLOT", "_", "*", "\u0000", "<slot>", "way:")) {
            assertNotEquals(key, WayWords.exact("please search for $text"))
        }
        val form = Regex("way:[0-9a-f]{32}")
        assertTrue(form.matches(key))
        assertTrue(form.matches(requireNotNull(WayWords.exact(goal))))
    }

    @Test fun spellingQuotesStopsAndInteriorPunctuation() {
        fit("look up café", "CAFÉ", "look up  “Été   ÀC/DC.”  ", "Été   ÀC/DC")
        fit("look up 'plums'.", "plums", "look up 'C++'.", "C++")
        fit("look up music", "music", "look up \"AC/DC\".", "AC/DC")
        fit("look up music", "music", "look up «O’Connor’s  Café».", "O’Connor’s  Café")
    }

    @Test fun sensitiveTextIsNeverKeyedOrReturned() {
        val clean = requireNotNull(WayWords.learn("look up item", "item"))
        for (secret in listOf("code 4829", "token=example", "runner@example.invalid", "+31 (6) 12345678")) {
            val request = "look up $secret"
            assertNull(WayWords.exact(request))
            assertNull(WayWords.learn(request, secret))
            assertNull(WayWords.learn("$request item", "item"))
            assertTrue(WayWords.find(request, setOf(clean)).isEmpty())
        }
        // The raw typed spelling is sensitive even when the request spells its normalized twin safely.
        val typed = "token=example"
        val request = "look up token example"
        assertEquals(InstantGrammar.normalize("token example"), InstantGrammar.normalize(typed))
        assertNotEquals(typed, MindRedaction.scrubText(typed))
        assertEquals(request, MindRedaction.scrubText(request))
        assertTrue(WayWords.learn(request, "token example") != null)
        assertNull(WayWords.learn(request, typed))
    }

    @Test fun boundedRequestsAndBlanks() {
        val words = (0 until 60).map { "w$it" }
        val sixty = words.joinToString(" ")
        val sixtyOne = "$sixty more"
        val exact = requireNotNull(WayWords.exact(sixty))
        val blank = requireNotNull(WayWords.learn(sixty, words.last()))
        assertEquals(listOf(WayWords.Match(exact, ""), WayWords.Match(blank, words.last())),
            WayWords.find(sixty, setOf(blank, exact)))
        assertNull(WayWords.exact(sixtyOne))
        assertNull(WayWords.learn(sixtyOne, "more"))
        assertTrue(WayWords.find(sixtyOne, setOf(blank, exact)).isEmpty())
        assertNull(WayWords.exact("...\t "))
        assertTrue(WayWords.find("", emptySet()).isEmpty())
    }

    @Test fun aLongerGoalIsALexicalMatchNotAnExecutionDecision() {
        fit("Search YouTube for dogs", "dogs", "Search YouTube for cats and like the first one",
            "cats and like the first one")
    }

    @Test fun concurrentCallsAreDeterministic() {
        val pool = Executors.newFixedThreadPool(2)
        val ready = CountDownLatch(2)
        val start = CountDownLatch(1)
        try {
            val runs = listOf("Téa", "C++").map { spelling ->
                val request = "open $spelling now"
                val key = requireNotNull(WayWords.learn(request, spelling))
                val exact = requireNotNull(WayWords.exact(request))
                pool.submit(Callable {
                    ready.countDown()
                    check(start.await(10, TimeUnit.SECONDS))
                    repeat(60) {
                        assertEquals(key, WayWords.learn(request, spelling))
                        assertEquals(exact, WayWords.exact(request))
                        assertEquals(listOf(WayWords.Match(exact, ""), WayWords.Match(key, spelling)),
                            WayWords.find(request, setOf(key, exact)))
                    }
                })
            }
            assertTrue(ready.await(10, TimeUnit.SECONDS))
            start.countDown()
            runs.forEach { it.get(30, TimeUnit.SECONDS) }
        } finally {
            start.countDown()
            pool.shutdownNow()
        }
    }

    @Test fun thousandFixedSeedRoundTrips() {
        val random = Random(540L)
        val vocabulary = listOf("Téa", "Wi-Fi", "C++", "AC/DC", "قمر", "O'Neil", "土星")
        repeat(1_000) { sample ->
            val left = random.nextInt(5)
            val right = maxOf(2 - left, random.nextInt(5))
            val payload = List(1 + random.nextInt(12)) { vocabulary[random.nextInt(vocabulary.size)] }
            val typed = payload.joinToString(if (random.nextBoolean()) " " else "\t")
            val anchors = List(left) { "left$it" } + typed + List(right) { "right$it" }
            val request = anchors.joinToString("  ")
            val key = requireNotNull(WayWords.learn(request, typed)) { "sample $sample" }
            val match = WayWords.find(request, setOf(key)).single()
            assertEquals(key, match.key)
            assertEquals("sample $sample", InstantGrammar.normalize(typed), InstantGrammar.normalize(match.words))
        }
    }

    @Test fun sixtyOriginalWordsTwoHundredKeysUnderOneHundredMilliseconds() {
        val words = (0 until 60).map { "w$it" }
        val request = words.joinToString(" ")
        val exact = requireNotNull(WayWords.exact(request))
        val slot = requireNotNull(WayWords.learn(request, words[35]))
        val known = (0 until 198).mapTo(mutableSetOf()) { requireNotNull(WayWords.exact("other shape row$it")) }
        known.addAll(listOf(exact, slot))
        assertEquals(200, known.size)
        val expected = listOf(WayWords.Match(exact, ""), WayWords.Match(slot, words[35]))
        assertEquals(expected, WayWords.find(request, known)) // One warm-up, no timing loop or best-of.
        val start = System.nanoTime()
        val actual = WayWords.find(request, known)
        val elapsed = System.nanoTime() - start
        println("WayWords.find: 60 words, 200 keys, one warm-up, measured $elapsed ns")
        assertEquals(expected, actual)
        assertTrue("elapsed $elapsed ns", elapsed < 100_000_000L)
    }
}
