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
    fun typedWordsAreCountedNotKept() {
        val params = JSONObject().put("text", "hunter2 geheim").put("elementId", "e1")
        val kept = RecordPrivacy.params("phone.type", params).toString()
        assertFalse(kept, kept.contains("hunter2") || kept.contains("geheim"))
        assertTrue(kept, kept.contains("14 characters") && kept.contains("e1"))
        assertFalse(RecordPrivacy.payload("phone.type", JSONObject().put("text", "hunter2").put("ok", true)).toString().contains("hunter2"))
        assertFalse(RecordPrivacy.payload("phone.click", JSONObject().put("label", "482913 is your login code")).toString().contains("482913"))
    }
}
