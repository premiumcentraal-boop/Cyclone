package com.cyclone.mobile.link

import com.cyclone.mobile.share.LanShareProtocol
import com.cyclone.mobile.share.LanShareServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.security.Signature
import java.util.concurrent.atomic.AtomicInteger

/** The real phone link code, served to the real PC link code. Skipped unless CYCLONE_LINK_INTEROP names a folder. */
class LinkInteropHost {
    @Test
    fun serve() {
        val folder = System.getenv("CYCLONE_LINK_INTEROP")?.let(::File)
        assumeTrue(folder != null)
        folder!!
        val key = LanShareProtocol.newEphemeral()
        val pc = File(folder, "pc.txt").readText().trim()
        val boot = LanShareProtocol.nonce()
        val clock = { System.nanoTime() / 1_000_000 + 7_000_000 }
        val ran = AtomicInteger(0)
        val blobs = LinkBlobs(clock, LanShareProtocol::nonce)
        val shot = File(folder, "shot.png").apply { writeBytes(kotlin.random.Random(7).nextBytes(3_000_000)) }
        val ledger = LinkLedger(boot, clock, { it == "session" }) { line ->
            val ask = JSONObject(line)
            val op = ask.getString("op")
            if (op == "action.execute") { Thread.sleep(ask.getJSONObject("args").optLong("ms")); File(folder, "ran.txt").appendText(ask.getString("id") + "\n"); ran.incrementAndGet() }
            JSONObject().put("id", ask.getString("id")).put("ok", true).put("result", JSONObject().put("ran", ran.get())
                .put("gatewayEnabled", true).put("socketListening", true).put("accessibilityConnected", true)
                .put("filePath", if (op == "capture.screenshot") shot.path else "")
                .put("text", if (op == "observe.semantic") "é".repeat(700_000) else "")).toString()
        }
        fun handle(line: String): LinkAnswer = JSONObject(line).takeIf { it.getString("op") == LinkBlobs.OP }
            ?.let { blobs.piece(it.getString("id"), "t1", it.getJSONObject("args")) }
            ?: blobs.shape(line, ledger.handle(line), listOf(folder)) { if (it == "session") "t1" else null }
        lateinit var server: LinkServer
        fun ping(line: String): String? = JSONObject(line).takeIf { it.getString("op") == "link.ping" }?.let {
            JSONObject().put("id", it.getString("id")).put("ok", true).put("result", JSONObject().put("v", 1).put("boot", boot)
                .put("clock", clock()).put("lanes", JSONArray(listOf("data"))).put("wifi", true)
                .put("port", File(folder, "wifi_port").takeIf { it.exists() }?.readText()?.trim()?.toIntOrNull() ?: server.port).put("addresses", JSONArray(listOf("127.0.0.1")))).toString()
        }
        server = LinkServer(
            trust = { id -> if (id == "t1" && !File(folder, "removed").exists()) pc else null },
            identity = object : LanShareServer.PhoneSigner {
                override val phoneId = "phone-1"
                override fun sign(transcript: String) = Signature.getInstance("SHA256withECDSA").run {
                    initSign(key.private); update(transcript.toByteArray()); LanShareProtocol.b64(sign())
                }
            },
            onLine = { trustId, line -> (ping(line) ?: LinkGate.refusal(line, trustId) { if (it == "session") "t1" else null })?.let { LinkAnswer(it) } ?: handle(line) },
            bindAddress = InetAddress.getLoopbackAddress(), preferredPort = 0)
        server.start()
        val usb = ServerSocket(0, 8, InetAddress.getLoopbackAddress())
        Thread {
            while (true) {
                val socket = runCatching { usb.accept() }.getOrNull() ?: break
                Thread { runCatching { socket.use { s ->
                    val out = s.getOutputStream()
                    s.getInputStream().bufferedReader().forEachLine { line ->
                        val answer = ping(line)?.let { LinkAnswer(it) } ?: handle(line)
                        out.write((answer.line + "\n").toByteArray() + (answer.raw ?: ByteArray(0))); out.flush() }
                } } }.apply { isDaemon = true }.start()
            }
        }.apply { isDaemon = true }.start()
        File(folder, "phone.tmp").writeText(JSONObject().put("usb", usb.localPort).put("wifi", server.port).put("key", LanShareProtocol.publicKeyB64(key.public)).toString())
        File(folder, "phone.tmp").renameTo(File(folder, "phone.json"))
        val until = System.currentTimeMillis() + 180_000
        while (!File(folder, "stop").exists() && System.currentTimeMillis() < until) { if (File(folder, "drop").delete()) server.dropAll(); Thread.sleep(20) }
        server.stop(); usb.close()
    }
}
