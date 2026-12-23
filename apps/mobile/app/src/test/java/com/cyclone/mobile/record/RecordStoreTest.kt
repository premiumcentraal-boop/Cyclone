package com.cyclone.mobile.record

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class RecordStoreTest {
    @get:Rule val folder = TemporaryFolder()
    private var now = 1_000L
    private fun store(max: Long = 1_000_000, free: Long = Long.MAX_VALUE) = RecordStore(folder.root, { now++ }, { now }, max) { free }

    private fun numbers(read: JSONObject) = read.getString("events").trim().lines().filter { it.isNotBlank() }.map { JSONObject(it).getLong("n") }

    private fun RecordStore.fill(id: String, events: Int) {
        assertTrue(begin(id, JSONObject().put("goal", "é")))
        repeat(events) { append(id, "action", JSONObject().put("text", "line\nbreak é $it")) }
    }

    @Test
    fun eventsAreNumberedWithoutHolesAndReadInPieces() {
        val store = store()
        store.fill("run-1", 50)
        val all = ArrayList<Long>()
        while (true) {
            val piece = store.read("run-1", all.size.toLong(), 500)
            if (piece.getInt("last") == all.size) break
            all += numbers(piece)
            assertEquals(all.size, piece.getInt("through"))
        }
        assertEquals((1L..51L).toList(), all)
    }

    @Test
    fun aRestartKeepsTheRecordAndDropsAHalfWrittenEvent() {
        store().fill("run-1", 3)
        File(folder.root, "run-1/events.jsonl").appendText("{\"n\":5,\"ki")
        val again = store()
        assertEquals(listOf("run-1"), again.leftOpen())
        assertEquals(5L, again.append("run-1", "action", JSONObject()))
        again.end("run-1", JSONObject().put("status", "interrupted"))
        assertEquals((1L..6L).toList(), numbers(again.read("run-1", 0, 100_000)))
        assertTrue(again.leftOpen().isEmpty())
    }

    @Test
    fun aRecordIsRemovedOnlyWhenItEndedAndThePcHasAllOfIt() {
        val store = store()
        store.fill("run-1", 2)
        store.pictureFile("run-1", 2).writeBytes(ByteArray(10)); store.pictureFile("run-1", 3).writeBytes(ByteArray(10))
        assertFalse(store.confirm("run-1", 3, listOf(2)).getBoolean("removed"))
        assertEquals(1, store.list().getJSONObject(0).getJSONArray("pictures").length())
        assertFalse("still open", store.confirm("run-1", 3, listOf(3)).getBoolean("removed"))
        store.end("run-1", JSONObject())
        assertFalse("one event short", store.confirm("run-1", 3, emptyList()).getBoolean("removed"))
        assertTrue(store.confirm("run-1", 4, emptyList()).getBoolean("removed"))
        assertEquals(0, store.list().length())
        assertTrue("asking twice is fine", store.confirm("run-1", 4, emptyList()).getBoolean("removed"))
    }

    @Test
    fun whenFullTheOldestFinishedRecordsGiveUpTheirPicturesFirst() {
        val store = store(max = 10_000)
        for (id in listOf("run-b", "run-a")) { store.fill(id, 1); store.pictureFile(id, 2).writeBytes(ByteArray(4_000)); store.end(id, JSONObject()) }
        store.fill("run-c", 1)
        assertTrue(store.makeRoom(4_000))
        assertFalse("the older one", store.pictureFile("run-b", 2).exists())
        assertTrue(store.pictureFile("run-a", 2).exists())
        assertEquals("events stay", 3, store.read("run-b", 0, 9_999).getInt("last"))
        assertFalse(store.makeRoom(9_999))
        assertFalse("the phone needs its space", store(free = RecordStore.KEEP_FREE).makeRoom(1))
    }

    @Test
    fun nothingComesAfterTheEnd() {
        val store = store()
        store.fill("run-1", 1)
        store.end("run-1", JSONObject())
        assertEquals(0L, store.append("run-1", "log", JSONObject()))
        assertEquals(listOf(1L, 2L, 3L), numbers(store.read("run-1", 0, 10_000)))
    }

    @Test
    fun namesCannotLeaveTheFolder() {
        for (bad in listOf("../x1", "a/b/c", "", "run 1")) assertTrue(bad, runCatching { store().begin(bad, JSONObject()) }.isFailure)
        assertTrue(runCatching { store().read("../..", 0, 10) }.isFailure)
    }

    private fun nodes(vararg texts: String) = JSONArray().also { out -> texts.forEach { out.put(JSONObject().put("text", it).put("clickable", false).put("hint", "")) } }

    @Test
    fun privateScreensAndSecretsStayOut() {
        assertTrue(RecordPrivacy.isPrivate("com.ing.mobile", "ING", nodes("Balance")))
        assertTrue(RecordPrivacy.isPrivate("com.example", "Example", JSONArray().put(JSONObject().put("password", true))))
        assertFalse(RecordPrivacy.isPrivate("com.android.settings", "Settings", nodes("Display")))
        assertTrue(RecordPrivacy.showsSecret(nodes("482913 is your verification code")))
        assertTrue("split over two views", RecordPrivacy.showsSecret(nodes("Your code", "482913")))
        assertFalse(RecordPrivacy.showsSecret(nodes("Display", "Battery 80%")))
        assertEquals(setOf("text"), RecordPrivacy.compact(nodes("Display")).getJSONObject(0).keys().asSequence().toSet())
    }

    @Test
    fun anAppThatIsNotKnownYetIsNotCalledNull() {
        val look = JSONObject().put("package", JSONObject.NULL).put("title", "null").put("app", "com.bank")
        assertEquals("", RecordPrivacy.said(look, "package"))
        assertEquals("", RecordPrivacy.said(look, "title"))
        assertEquals("", RecordPrivacy.said(look, "nothing"))
        assertEquals("com.bank", RecordPrivacy.said(look, "app"))
    }

    @Test
    fun typedWordsAreCountedNotKept() {
        val params = JSONObject().put("text", "hunter2 geheim").put("elementId", "e1")
        val kept = RecordPrivacy.params("phone.type", params).toString()
        assertFalse(kept, kept.contains("hunter2") || kept.contains("geheim"))
        assertTrue(kept, kept.contains("14 characters") && kept.contains("e1"))
        assertFalse(RecordPrivacy.payload("phone.type", JSONObject().put("text", "hunter2").put("ok", true)).toString().contains("hunter2"))
        assertFalse(RecordPrivacy.payload("phone.click", JSONObject().put("label", "482913 is your login code")).toString().contains("482913"))
    }

    @Test
    fun aWriteThatFailsHalfwayLeavesNothingBehind() {
        val store = store()
        store.fill("run-1", 2)
        val events = File(folder.root, "run-1/events.jsonl")
        val whole = events.readBytes()
        // Half an event on disk that this store does not know of, and then a write that can't happen.
        events.appendText("{\"n\":4,\"half")
        assertTrue(events.setReadOnly())
        assertTrue(runCatching { store.append("run-1", "action", JSONObject()) }.isFailure)
        assertTrue(events.setWritable(true))
        assertEquals("the next event comes right behind the last whole one", 4L, store.append("run-1", "action", JSONObject()))
        assertEquals((1L..4L).toList(), numbers(store.read("run-1", 0, 100_000)))
        assertTrue(events.readBytes().copyOf(whole.size).contentEquals(whole))
    }

    @Test
    fun recordsNoPcCameForMakeRoomForNewOnesAndCanBeDeleted() {
        val store = store(max = 4_000)
        for (id in listOf("run-1", "run-2", "run-3")) { store.fill(id, 10); store.end(id, JSONObject()) }
        store.fill("run-4", 1)
        val left = (0 until store.list().length()).map { store.list().getJSONObject(it).getString("record") }
        assertFalse(left.toString(), "run-1" in left)
        assertTrue(left.toString(), "run-4" in left)
        assertEquals(left.size - 1, store.removeFinished())
        assertEquals("the run still going stays", 1, store.list().length())
        assertEquals(3L, store.append("run-4", "action", JSONObject()))
    }

    private fun trace(kind: String, code: String?, text: String, detail: String?, ok: Boolean? = null, hidden: Boolean = false) =
        RecordPrivacy.trace(kind, code, text, detail, ok, hidden).toList().joinToString(" | ")

    @Test
    fun aMissionsOwnTraceDoesNotSayWhatItTypedOrRead() {
        val typed = """{"ref":"e3","text":"dear mum, see you","press_enter":true}"""
        val action = trace("MIND_ACTION", "type_text", "type_text", typed)
        assertTrue(action, action.contains("e3") && action.contains("true") && action.contains("17 characters") && !action.contains("mum"))
        assertFalse(trace("MIND_ACTION", "type_text", "type_text", typed.dropLast(4)).contains("mum"))
        assertTrue(trace("MIND_ACTION", "scroll", "scroll", """{"direction":"down"}""").contains("down"))
        assertFalse(trace("MIND_ACTION", "contact_find", "contact_find", """{"query":"Anna"}""").contains("Anna"))
        assertFalse(trace("MIND_ACTION", "open_app", "open_app", """{"app":"Rabobank"}""").contains("Rabobank"))
        assertEquals("Tapped Send | <5 characters>", trace("MIND_RESULT", "tap", "Tapped Send", "words", ok = true))
        assertFalse(trace("MIND_RESULT", "contact_find", "Anna 0612", "Anna 0612", ok = true).contains("Anna"))
        assertFalse(trace("MIND_RESULT", "tap", "Tapped Pay Anna", null, ok = true, hidden = true).contains("Anna"))
        assertFalse(trace("MIND_TURN", "MIND_TURN", "I'll type dear mum", "calls: type_text").contains("mum"))
        assertTrue(trace("MIND_TURN", "MIND_TURN", "Turn 2: open Display", "calls: tap").contains("open Display"))
    }

    @Test
    fun whatARunTypedIsTakenOutOfEverythingItSays() {
        val words = RecordPrivacy.written("phone.type", JSONObject().put("text", "dear mum").put("elementId", "e1")) +
            RecordPrivacy.writtenByCall("reply_notification", """{"id":"n1","text":"on my way"}""")
        assertEquals(setOf("dear mum", "on my way"), words.toSet())
        assertTrue(RecordPrivacy.written("phone.click", JSONObject().put("text", "Display")).isEmpty())
        val kept = RecordPrivacy.without(JSONObject().put("lines", JSONArray().put("typed 'dear mum' ok")).put("n", 2), words).toString()
        assertTrue(kept, !kept.contains("mum") && kept.contains("8 characters") && kept.contains("2"))
    }

    @Test
    fun repliesAndContactsStayOutOfActions() {
        val reply = RecordPrivacy.params("phone.reply_notification", JSONObject().put("key", "k1").put("text", "on my way, love")).toString()
        assertTrue(reply, reply.contains("k1") && !reply.contains("love"))
        val event = RecordPrivacy.params("phone.direct_calendar_add", JSONObject().put("title", "Doctor").put("start", "2026-12-24")).toString()
        assertTrue(event, event.contains("2026-12-24") && !event.contains("Doctor"))
        assertFalse(RecordPrivacy.params("phone.direct_contacts_find", JSONObject().put("query", "Anna")).toString().contains("Anna"))
        for (tool in listOf("phone.direct_contacts_find", "phone.direct_calendar_find", "phone.reply_notification"))
            assertEquals(tool, JSONObject.NULL, RecordPrivacy.payload(tool, JSONObject().put("name", "Anna")))
    }
}
