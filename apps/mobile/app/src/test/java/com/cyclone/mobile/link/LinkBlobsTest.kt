package com.cyclone.mobile.link

import com.cyclone.link.*
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LinkBlobsTest {
    @get:Rule val folder = TemporaryFolder()
    private var now = 1_000L
    private var ids = 0
    private val blobs = LinkBlobs({ now }) { "blob-${ids++}" }
    private val data = ByteArray(100_000) { (it * 7).toByte() }

    private fun piece(blob: String, offset: Long, max: Int = 30_000, owner: String = "pc-1") =
        blobs.piece("r", owner, JSONObject().put("blob", blob).put("offset", offset).put("max", max))

    private fun code(answer: LinkAnswer) = JSONObject(answer.line).optJSONObject("error")?.getString("code")

    private fun whole(blob: JSONObject): ByteArray {
        var out = ByteArray(0)
        while (out.size < blob.getInt("size")) {
            val answer = piece(blob.getString("id"), out.size.toLong())
            assertEquals(JSONObject(answer.line).getInt("raw"), answer.raw!!.size)
            assertTrue(answer.line.endsWith("\"raw\":${answer.raw!!.size}}"))
            out += answer.raw!!
        }
        return out
    }

    @Test
    fun piecesMakeTheWholeFromMemoryAndFromAFile() {
        val memory = blobs.keep("pc-1", data)!!
        val file = blobs.keep("pc-1", folder.newFile().apply { writeBytes(data) })!!
        assertArrayEquals(data, whole(memory))
        assertArrayEquals(data, whole(file))
        assertEquals(memory.getString("sha256"), file.getString("sha256"))
    }

    @Test
    fun onlyItsOwnPcCanReadItAndOnlyForAWhile() {
        val id = blobs.keep("pc-1", data)!!.getString("id")
        assertEquals("LINK_GONE", code(piece(id, 0, owner = "pc-2")))
        assertEquals("LINK_INVALID", code(piece(id, 100_000)))
        assertEquals("LINK_INVALID", code(piece(id, -1)))
        now += LinkBlobs.KEEP_MS - 1
        assertNull(code(piece(id, 0)))
        now += LinkBlobs.KEEP_MS + 1
        assertEquals("LINK_GONE", code(piece(id, 0)))
        val other = blobs.keep("pc-1", data)!!.getString("id")
        blobs.forget("pc-1")
        assertEquals("LINK_GONE", code(piece(other, 0)))
    }

    @Test
    fun anAppCanHoldMoreAndDropItAllAtOnce() {
        val app = object : LinkPhone.App {
            override fun name() = "Meridian"
            override fun ownerOf(auth: String?) = auth?.takeIf { it == "pc-1" }
            override fun on() = true
            override fun run(line: String?) = ""
            override fun memory() = LinkBlobs.MAX_MEMORY + 1
        }
        val phone = LinkPhone(app, LinkGate({ false }, { false }, { true }), { now })
        val kept = phone.offer("pc-1", ByteArray(LinkBlobs.MAX_MEMORY + 1))!!
        val line = JSONObject().put("id", "r").put("op", LinkBlobs.OP).put("auth", "pc-1")
            .put("args", JSONObject().put("blob", kept.getString("id")).put("offset", 0).put("max", 5)).toString()
        assertEquals(5, phone.wifi("pc-1", line).raw!!.size)
        phone.dropFiles()
        assertEquals("LINK_GONE", code(phone.wifi("pc-1", line)))
    }

    @Test
    fun itNeverHoldsMoreThanItsLimits() {
        assertNull(blobs.keep("pc-1", ByteArray(LinkBlobs.MAX_MEMORY + 1)))
        val first = blobs.keep("pc-1", ByteArray(LinkBlobs.MAX_MEMORY / 2 + 1))!!.getString("id")
        val second = blobs.keep("pc-1", ByteArray(LinkBlobs.MAX_MEMORY / 2 + 1))!!.getString("id")
        assertEquals("LINK_GONE", code(piece(first, 0)))
        assertNull(code(piece(second, 0)))
    }

    private fun shape(ask: JSONObject, answer: JSONObject, owner: String? = "pc-1") =
        JSONObject(blobs.shape(ask.put("id", "r").put("auth", "s").toString(), answer.toString(), setOf("capture.screenshot"), listOf(folder.root)) { owner }.line)

    @Test
    fun aLargeAnswerIsFetchedInPiecesOnlyWhenAsked() {
        val answer = JSONObject().put("id", "r").put("ok", true).put("result", JSONObject().put("text", "é\n".repeat(50_000)))
        val ask = { JSONObject().put("op", "runs.get") }
        assertFalse(shape(ask(), answer).has("parts"))
        assertFalse(shape(ask().put("parts", true), answer, owner = null).has("parts"))
        val parts = shape(ask().put("parts", true), answer).getJSONObject("parts")
        assertEquals(answer.toString(), String(whole(parts), Charsets.UTF_8))
        assertNotNull(shape(ask().put("parts", true), JSONObject().put("ok", true).put("result", JSONObject())).optJSONObject("result"))
    }

    @Test
    fun aWholePictureIsOfferedAndNeverAFileFromElsewhere() {
        val ask = { JSONObject().put("op", "capture.screenshot").put("args", JSONObject().put("whole", true)) }
        val answer = { path: String -> JSONObject().put("ok", true).put("result", JSONObject().put("filePath", path)) }
        val inside = folder.newFile("shot.png").apply { writeBytes(data) }
        val result = shape(ask(), answer(inside.path)).getJSONObject("result")
        assertFalse(result.has("filePath"))
        assertArrayEquals(data, whole(result.getJSONObject("blob")))
        val outside = java.io.File.createTempFile("cyclone", ".png").apply { writeBytes(data); deleteOnExit() }
        assertFalse(shape(ask(), answer(outside.path)).getJSONObject("result").has("blob"))
        // The word alone, in something typed or searched for, changes nothing.
        val search = JSONObject().put("op", "ui.search").put("args", JSONObject().put("whole", true))
        assertEquals(inside.path, shape(search, answer(inside.path)).getJSONObject("result").getString("filePath"))
    }
}
