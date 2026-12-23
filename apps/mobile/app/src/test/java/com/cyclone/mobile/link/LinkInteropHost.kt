package com.cyclone.mobile.link

import com.cyclone.link.*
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
        val key = LinkCrypto.newEphemeral()
        val pc = File(folder, "pc.txt").readText().trim()
        val ran = AtomicInteger(0)
        val shot = File(folder, "shot.png").apply { writeBytes(kotlin.random.Random(7).nextBytes(3_000_000)) }
        val phone = LinkPhone(object : LinkPhone.App {
            override fun name() = "Cyclone"
            override fun on() = true
            override fun ownerOf(auth: String) = if (auth == "session") "t1" else null
            override fun fileOps() = setOf("capture.screenshot")
            override fun filesIn() = listOf(folder)
            override fun addresses() = listOf("127.0.0.1")
            override fun run(line: String): String {
                val ask = JSONObject(line)
                val op = ask.getString("op")
                if (op == "action.execute") { Thread.sleep(ask.getJSONObject("args").optLong("ms")); File(folder, "ran.txt").appendText(ask.getString("id") + "\n"); ran.incrementAndGet() }
                return JSONObject().put("id", ask.getString("id")).put("ok", true).put("result", JSONObject().put("ran", ran.get())
                    .put("gatewayEnabled", true).put("socketListening", true).put("accessibilityConnected", true)
                    .put("filePath", if (op == "capture.screenshot") shot.path else "")
                    .put("text", if (op == "observe.semantic") "é".repeat(700_000) else "")).toString()
            }
        }, PhoneLinkRuntime.gate) { System.nanoTime() / 1_000_000 + 7_000_000 }
        /** A test may put a slow network in between: then the phone names that one's port. */
        fun shown(line: String, answer: LinkAnswer): LinkAnswer {
            val other = File(folder, "wifi_port").takeIf { it.exists() && line.contains(LinkPhone.PING) }?.readText()?.trim()?.toIntOrNull() ?: return answer
            val json = JSONObject(answer.line)
            json.getJSONObject("result").put("port", other)
            return LinkAnswer(json.toString())
        }
        val server = LinkServer(LinkServer.Config().apply {
            version = PhoneLinkRuntime.VERSION
            trust = LinkServer.Trust { id -> if (id == "t1" && !File(folder, "removed").exists()) pc else null }
            identity = object : LinkServer.Signer {
                override fun phoneId() = "phone-1"
                override fun sign(transcript: String) = Signature.getInstance("SHA256withECDSA").run {
                    initSign(key.private); update(transcript.toByteArray()); LinkCrypto.b64(sign())
                }
            }
            onLine = java.util.function.BiFunction { trustId, line -> shown(line, phone.wifi(trustId, line)) }
            bindAddress = InetAddress.getLoopbackAddress()
        })
        phone.serving(server)
        server.start()
        val usb = ServerSocket(0, 8, InetAddress.getLoopbackAddress())
        Thread {
            while (true) {
                val socket = runCatching { usb.accept() }.getOrNull() ?: break
                Thread { runCatching { socket.use { s ->
                    val out = s.getOutputStream()
                    s.getInputStream().bufferedReader().forEachLine { line ->
                        val answer = shown(line, phone.usb(line))
                        out.write((answer.line + "\n").toByteArray() + (answer.raw ?: ByteArray(0))); out.flush() }
                } } }.apply { isDaemon = true }.start()
            }
        }.apply { isDaemon = true }.start()
        File(folder, "phone.tmp").writeText(JSONObject().put("usb", usb.localPort).put("wifi", server.port()).put("key", LinkCrypto.publicKeyB64(key.public)).toString())
        File(folder, "phone.tmp").renameTo(File(folder, "phone.json"))
        val until = System.currentTimeMillis() + 180_000
        while (!File(folder, "stop").exists() && System.currentTimeMillis() < until) { if (File(folder, "drop").delete()) server.dropAll(); Thread.sleep(20) }
        server.stop(); usb.close()
    }
}
