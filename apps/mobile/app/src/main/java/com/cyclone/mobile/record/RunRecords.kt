package com.cyclone.mobile.record

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import com.cyclone.mobile.CycloneAccessibilityService
import com.cyclone.mobile.DeviceState
import com.cyclone.mobile.PhoneToolRequest
import com.cyclone.mobile.PhoneToolResult
import com.cyclone.mobile.ai.AiTraceBus
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Records what a run on the main screen saw, did and cost, the same whichever road the PC uses. Three places every run
 * passes are tapped: each look at the screen, each action, and each line of the run's own trace. Everything else happens on
 * one background thread: recording never decides, waits for, changes or stops a step.
 *
 * At most two records are open at a time: one of a mission and one of a PC's run. Both are about the same screen, so both
 * get all of it, and each says when the other one started.
 *
 * Off until the owner turns it on in PC Gateway, except for Lab missions, which exist to be measured. What a record may
 * hold is in [RecordPrivacy].
 */
internal object RunRecords {
    private const val PREFS = "cyclone_run_records"
    private const val QUIET_MS = 10 * 60_000L
    private const val SAME_MS = 3_000L

    private class Run(val id: String, val key: String, val trace: String?, val lab: Boolean, val startedAt: Long) {
        /** What this run typed: taken out of everything it says about itself. */
        val words: MutableSet<String> = ConcurrentHashMap.newKeySet()
        /** The last look was at a screen that is not recorded. Only the background thread uses it. */
        var hidden = false
        val lost = AtomicInteger(0)
        @Volatile var lastFingerprint = ""
        @Volatile var lastScreen = 0L
        // The last real picture: its screen, and what the phone's screen was at that time.
        var shotOf = 0L
        var shotGeneration = -1L
        var shotAt = 0L
        @Volatile var lastUse = SystemClock.elapsedRealtime()
        @Volatile var logs: java.lang.Process? = null
        var unsubscribe: () -> Unit = {}
    }

    private val runs = CopyOnWriteArrayList<Run>()
    @Volatile private var store: RecordStore? = null
    private var spentShot: File? = null
    private val worker = ThreadPoolExecutor(1, 1, 30, TimeUnit.SECONDS, ArrayBlockingQueue(400),
        { Thread(it, "cyclone-record").apply { isDaemon = true; priority = Thread.MIN_PRIORITY + 1 } }, ThreadPoolExecutor.AbortPolicy())
        .apply { allowCoreThreadTimeOut(true) }

    fun wanted(context: Context): Boolean = prefs(context).getBoolean("on", false)
    fun setWanted(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean("on", on).apply()
        if (!on) runs.filterNot { it.lab }.forEach { end(it.key, "recording switched off") }
    }

    /** How many records are on this phone. Asked every second while the settings are open, so it only counts folders. */
    fun kept(context: Context): Int = File(context.applicationContext.filesDir, "run-records").list()?.size ?: 0

    /** The owner deletes what is on this phone, or no PC is left that may have it. A run still going goes on being recorded. */
    fun forgetFinished(context: Context) { worker.execute { runCatching { store(context).removeFinished() } } }

    fun forgetAll(context: Context) {
        runs.filter { it.trace == null }.forEach { end(it.key, "its PC was removed") }
        forgetFinished(context)
    }

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Also closes what was still open when Cyclone last stopped, with Android's own reason for that. */
    @Synchronized
    fun store(context: Context): RecordStore = store ?: context.applicationContext.let { app ->
        RecordStore(File(app.filesDir, "run-records").apply { mkdirs() }, System::currentTimeMillis, SystemClock::elapsedRealtime).also { made ->
            store = made
            made.leftOpen().forEach { id ->
                made.end(id, JSONObject().put("status", "interrupted")
                    .put("health", runCatching { RecordPrivacy.scrub(com.cyclone.mobile.runtime.health.AppHealth.report(app)) }.getOrDefault(JSONObject.NULL)))
            }
        }
    }

    /**
     * Starts a record; null if nothing may be recorded or the phone can't write it. A run never waits for that or stops on it.
     * [key] is the mission's id, or the PC's name for its run. A resumed mission gets a new record that names the same run.
     */
    fun begin(context: Context, key: String, source: String, goal: String, lab: Boolean = false, trace: String? = null): String? =
        runCatching { open(context, key, source, goal, lab, trace) }.getOrNull()

    @Synchronized
    private fun open(context: Context, key: String, source: String, goal: String, lab: Boolean, trace: String?): String? {
        val app = context.applicationContext
        if (!lab && !wanted(app)) return null
        runs.filter { (it.trace == null) == (trace == null) }.forEach { end(it.key, "another run started") }
        val now = System.currentTimeMillis()
        val id = key.filter { it.isLetterOrDigit() || it == '-' || it == '_' }.take(50) + "-" + now.toString(36)
        val made = store(app)
        val version = runCatching { app.packageManager.getPackageInfo(app.packageName, 0) }.getOrNull()
        val started = made.begin(id, JSONObject().put("v", 1).put("run", key).put("source", source).put("lab", lab)
            .put("beside", JSONArray(runs.map { it.key }))
            .put("goal", com.cyclone.mobile.mind.mission.MindRedaction.scrubText(goal).take(2_000))
            .put("trace", trace ?: JSONObject.NULL)
            .put("phone", JSONObject().put("model", android.os.Build.MODEL).put("android", android.os.Build.VERSION.RELEASE)
                .put("sdk", android.os.Build.VERSION.SDK_INT).put("build", android.os.Build.DISPLAY))
            .put("app", JSONObject().put("version", version?.versionName ?: "").put("code", version?.longVersionCode ?: 0))
            .put("condition", condition(app)))
        if (!started) return null
        val next = Run(id, key, trace, lab, now)
        next.unsubscribe = AiTraceBus.subscribe { event ->
            if (trace != null && event.sessionId == trace && event.timestampMs >= now) {
                if (event.kind == "MIND_ACTION") next.words += RecordPrivacy.writtenByCall(event.code, event.detail)
                add(next, "trace") {
                    val (text, detail) = RecordPrivacy.trace(event.kind, event.code, event.displayText, event.detail, event.ok, next.hidden)
                    JSONObject().put("what", event.kind).put("text", RecordPrivacy.scrub(text)).put("code", event.code ?: JSONObject.NULL)
                        .put("ok", event.ok ?: JSONObject.NULL).put("detail", detail?.let { RecordPrivacy.scrub(it) } ?: JSONObject.NULL)
                        .put("saidAt", event.timestampMs)
                }
            }
        }
        runs.forEach { other -> add(other, "beside") { JSONObject().put("run", key).put("source", source) } }
        runs += next
        followLog(next)
        return id
    }

    @Synchronized
    fun end(key: String, status: String, result: JSONObject? = null): Boolean {
        val ending = runs.firstOrNull { it.key == key } ?: return false
        runs -= ending
        ending.unsubscribe()
        ending.logs?.destroy()
        val app = CycloneAccessibilityService.instance?.applicationContext
        result?.remove("events") // the trace has them, checked line by line
        val finish = Runnable {
            // A full phone may refuse even this. Then the record has no end, and Cyclone goes on.
            runCatching {
                store?.end(ending.id, JSONObject().put("status", status).put("tookMs", System.currentTimeMillis() - ending.startedAt)
                    .put("result", result?.let { RecordPrivacy.without(RecordPrivacy.scrub(it), ending.words) } ?: JSONObject.NULL)
                    .put("condition", app?.let(::condition) ?: JSONObject.NULL))
            }
        }
        // The last event may never be the one that did not fit.
        Thread({ while (runCatching { worker.execute(finish) }.isFailure) Thread.sleep(50) }, "cyclone-record-end").start()
        return true
    }

    fun current(): String? = runs.lastOrNull()?.id

    /** A PC that went away without ending its run. Missions always end themselves. */
    fun closeQuiet() {
        runs.filter { it.trace == null && SystemClock.elapsedRealtime() - it.lastUse > QUIET_MS }.forEach { end(it.key, "quiet for 10 minutes") }
    }

    private fun add(to: Run, kind: String, written: (Long) -> Unit = {}, body: () -> JSONObject) {
        try {
            worker.execute {
                runCatching {
                    val missed = to.lost.getAndSet(0)
                    if (missed > 0) store?.append(to.id, "lost", JSONObject().put("events", missed).put("why", "the phone was too busy"))
                    val said = body().let { if (kind == "screen" || to.words.isEmpty()) it else RecordPrivacy.without(it, to.words) as JSONObject }
                    written(store?.append(to.id, kind, said) ?: 0)
                }.onFailure { to.lost.incrementAndGet() }
            }
        } catch (_: RejectedExecutionException) {
            to.lost.incrementAndGet()
        }
    }

    /** How the run itself is going: a move's clock, a model call, a decision. On a private screen only its numbers are kept. */
    fun note(kind: String, body: JSONObject) {
        val open = runs.toList().ifEmpty { return }
        runCatching { open.forEach { to -> add(to, kind) { if (to.hidden) RecordPrivacy.numbers(body) else RecordPrivacy.scrub(body) as JSONObject } } }
    }

    // -- the three taps -------------------------------------------------------------------------------------------------

    /** [payload] is the look as Cyclone gives it to a model or a PC: typed text and passwords are already out. */
    fun looked(context: Context, payload: JSONObject, generation: Long) {
        val open = runs.toList().ifEmpty { return }
        runCatching {
            if (payload.optString("sessionId") != "default-foreground") return
            val raw = payload.optJSONObject("rawAccessibility") ?: return
            // Copied here, because whoever asked for this look goes on with the same object.
            val nodes = RecordPrivacy.compact(raw.optJSONArray("nodes") ?: JSONArray())
            val evidence = payload.optJSONObject("pageEvidence")
            val shot = payload.optJSONObject("screenshot")?.optString("filePath")?.takeIf { it.isNotBlank() && it != "null" }
            val packageName = RecordPrivacy.said(payload, "package")
            val fingerprint = payload.optString("accessibilityFingerprint")
            val lookedAt = System.currentTimeMillis()
            fun body() = JSONObject().put("package", packageName.ifBlank { JSONObject.NULL }).put("activity", payload.opt("activity")).put("observation", payload.optString("observationId"))
                .put("page", payload.optString("pageKey")).put("title", RecordPrivacy.said(payload, "pageTitle")).put("fingerprint", fingerprint)
                .put("display", payload.optJSONObject("display")?.let { JSONObject(it.toString()) }).put("rotation", evidence?.opt("rotation"))
                .put("lookMs", evidence?.opt("captureDurationMs")).put("lookedAt", lookedAt)
            val app = context.applicationContext
            val of = LongArray(open.size) // both steps run on the one background thread, but other events may come between them
            open.forEachIndexed { i, to ->
                to.lastUse = SystemClock.elapsedRealtime()
                val body = body()
                add(to, "screen", { of[i] = it }) { screen(app, to, body, nodes, packageName, fingerprint) }
            }
            worker.execute {
                var taken = shot // one picture does for both records
                open.forEachIndexed { i, to ->
                    if (of[i] > 0) runCatching { taken = picture(app, to, of[i], nodes, packageName, fingerprint, generation, taken) ?: taken }
                }
            }
        }
    }

    private fun screen(context: Context, to: Run, body: JSONObject, nodes: JSONArray, packageName: String, fingerprint: String): JSONObject {
        body.put("condition", condition(context))
        to.hidden = RecordPrivacy.isPrivate(packageName, label(context, packageName), nodes)
        if (to.hidden) {
            to.lastFingerprint = ""
            return JSONObject().put("private", true).put("condition", body.opt("condition")).put("lookedAt", body.opt("lookedAt"))
        }
        body.put("app", label(context, packageName) ?: packageName.ifBlank { JSONObject.NULL }).put("title", RecordPrivacy.scrub(body.optString("title")))
        if (fingerprint.isNotBlank() && fingerprint == to.lastFingerprint) body.put("sameAs", to.lastScreen)
        else body.put("nodes", RecordPrivacy.scrub(nodes))
        return body
    }

    fun acted(context: Context, request: PhoneToolRequest, result: PhoneToolResult) {
        val open = runs.toList().ifEmpty { return }
        runCatching {
            // What happens on a background screen is another task's work.
            val session = runCatching { com.cyclone.mobile.runtime.session.SessionContract.classify(request.params).sessionId }.getOrNull()
            if (session != null && session != com.cyclone.mobile.runtime.session.ExecutionSession.DEFAULT_FOREGROUND_SESSION_ID) return
            val packages = listOfNotNull(DeviceState.currentPackage, request.params.optString("package").takeIf { it.isNotBlank() })
            val words = RecordPrivacy.written(request.tool, request.params)
            val bare = JSONObject().put("tool", request.tool).put("private", true).put("ok", result.ok).put("startedAt", result.startedAtMs)
                .put("tookMs", result.finishedAtMs - result.startedAtMs).put("attempts", result.attempts).toString()
            val body = JSONObject().put("tool", request.tool).put("params",
                RecordPrivacy.drawn(RecordPrivacy.params(request.tool, request.params), result.payload, result.error?.code?.name))
                .put("ok", result.ok).put("startedAt", result.startedAtMs).put("tookMs", result.finishedAtMs - result.startedAtMs)
                .put("attempts", result.attempts).put("changed", if (result.beforeFingerprint == null || result.afterFingerprint == null) JSONObject.NULL
                    else result.beforeFingerprint != result.afterFingerprint)
                .put("result", RecordPrivacy.payload(request.tool, result.payload))
                .put("error", result.error?.let { JSONObject().put("code", it.code.name).put("message", RecordPrivacy.scrub(it.message)) } ?: JSONObject.NULL)
            val app = context.applicationContext
            val full = body.toString()
            open.forEach { to ->
                to.lastUse = SystemClock.elapsedRealtime()
                to.words += words
                add(to, "action") { JSONObject(if (to.hidden || packages.any { RecordPrivacy.isPrivate(it, label(app, it), JSONArray()) }) bare else full) }
            }
        }
    }

    // -- pictures ---------------------------------------------------------------------------------------------------------

    /** The full-size picture of the look just written, or why there is none. Returns the file, for the other record of this look. */
    private fun picture(context: Context, to: Run, of: Long, nodes: JSONArray, packageName: String, fingerprint: String, generation: Long, taken: String?): String? {
        val made = store?.takeIf { it.isOpen(to.id) } ?: return null
        val same = fingerprint.isNotBlank() && fingerprint == to.lastFingerprint
        fun none(why: String): String? { made.append(to.id, "picture", JSONObject().put("of", of).put("missing", why)); return null }
        if (RecordPrivacy.isPrivate(packageName, label(context, packageName), nodes)) return none("private screen")
        to.lastFingerprint = fingerprint
        if (!same) to.lastScreen = of
        if (RecordPrivacy.showsSecret(nodes)) return none("a code or secret is on the screen")
        // Nothing on the screen moved since the last picture: that one shows this look too.
        val clock = SystemClock.elapsedRealtime()
        if (same && to.shotOf > 0 && generation == to.shotGeneration && DeviceState.uiGeneration() == generation && clock - to.shotAt < SAME_MS) {
            made.append(to.id, "picture", JSONObject().put("of", of).put("sameAs", to.shotOf))
            return null
        }
        // Behind on work: the newest look matters more than a late picture of an old one.
        if (taken == null && worker.queue.size > 40) return none("the phone was too busy")
        val started = System.currentTimeMillis()
        val file: File
        val given = taken?.let(::File)?.takeIf { it.isFile && it.length() > 0 }
        if (given != null) file = given else {
            val latch = CountDownLatch(1)
            var got: Result<CycloneAccessibilityService.ScreenshotArtifact>? = null
            val service = CycloneAccessibilityService.instance ?: return none("Accessibility is off")
            val live = com.cyclone.mobile.ai.vision.live.LiveVisionRuntime.capture(context.cacheDir)
            if (live != null) got = Result.success(live) else {
                service.takeScreenshot(null) { got = it; latch.countDown() }
                if (!latch.await(5, TimeUnit.SECONDS)) return none("Android gave no picture in time")
            }
            file = got?.getOrNull()?.file ?: return none(got?.exceptionOrNull()?.message?.take(120) ?: "Android gave no picture")
        }
        try {
            // The screen may have moved on to something private while the picture was made.
            // While an app opens, Cyclone may not know yet which one it is: that look says nothing about what the picture shows.
            val still = packageName.isNotBlank() && DeviceState.uiGeneration() == generation
            if (!still) {
                var seen = JSONArray()
                var front = ""
                for (attempt in 1..8) {
                    val now = CycloneAccessibilityService.instance?.observe(markFresh = false)?.toJson() ?: return none("the screen could not be checked")
                    seen = now.optJSONArray("nodes") ?: JSONArray()
                    front = RecordPrivacy.said(now, "package")
                    if (front.isNotBlank()) break
                    Thread.sleep(150) // an app that opens has a name in a moment
                }
                if (front.isBlank()) return none(RecordPrivacy.NOT_KNOWN)
                if (RecordPrivacy.isPrivate(front, label(context, front), seen) || RecordPrivacy.showsSecret(seen)) return none("private screen")
            }
            if (!made.makeRoom(file.length())) return none("no room on the phone")
            val target = made.pictureFile(to.id, of)
            // The model's own picture is a quick JPEG. It is kept exactly as the model saw it, in the record's one format.
            if (file.extension == "jpg") android.graphics.BitmapFactory.decodeFile(file.path)?.let { shown ->
                try { com.cyclone.mobile.capture.ShotFile.write(shown, target, quick = false) } finally { shown.recycle() }
            } ?: return none("the picture could not be read")
            else file.copyTo(target, overwrite = true)
            val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeFile(target.path, bounds)
            made.append(to.id, "picture", JSONObject().put("of", of).put("bytes", target.length()).put("width", bounds.outWidth).put("height", bounds.outHeight)
                .put("takenAt", started).put("sha256", java.security.MessageDigest.getInstance("SHA-256").digest(target.readBytes()).joinToString("") { "%02x".format(it) }))
            to.shotOf = if (still) of else 0
            to.shotGeneration = generation
            to.shotAt = clock
            return file.path
        } finally {
            // Ours to clear away, but one later: Cyclone may still point at its latest picture.
            if (given == null) { spentShot?.delete(); spentShot = file }
        }
    }

    // -- the phone around it --------------------------------------------------------------------------------------------------

    private val labels = HashMap<String, String?>()
    private fun label(context: Context, packageName: String): String? = synchronized(labels) {
        labels.getOrPut(packageName) { runCatching { context.packageManager.run { getApplicationLabel(getApplicationInfo(packageName, 0)).toString() } }.getOrNull() }
    }

    private fun condition(context: Context): JSONObject {
        val out = JSONObject()
        runCatching {
            val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            out.put("battery", battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1)
                .put("charging", (battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0)
                .put("batteryC", (battery?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10.0)
        }
        runCatching {
            val power = context.getSystemService(PowerManager::class.java)
            out.put("heat", power.currentThermalStatus).put("saver", power.isPowerSaveMode).put("screenOn", power.isInteractive)
        }
        runCatching {
            val memory = ActivityManager.MemoryInfo().also { context.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }
            val own = Runtime.getRuntime()
            out.put("freeMb", memory.availMem shr 20).put("low", memory.lowMemory).put("ownMb", (own.totalMemory() - own.freeMemory()) shr 20)
        }
        runCatching {
            val network = context.getSystemService(android.net.ConnectivityManager::class.java)
            val has = network.getNetworkCapabilities(network.activeNetwork)
            out.put("network", when {
                has == null -> "none"
                has.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
                has.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR) -> "mobile"
                else -> "other"
            }).put("downKbps", has?.linkDownstreamBandwidthKbps ?: 0)
            out.put("pcOverWifi", com.cyclone.mobile.link.PhoneLinkRuntime.connected())
        }
        out.put("notifications", DeviceState.notificationSnapshot().size)
        return out
    }

    /** Cyclone's own log lines (Android lets an app read only its own). At most 200 a second are kept; the rest are counted. */
    private fun followLog(to: Run) {
        Thread({
            runCatching {
                val process = ProcessBuilder("logcat", "-v", "epoch", "-T", "1", "--pid=${Process.myPid()}").redirectErrorStream(true).start()
                to.logs = process
                if (to !in runs) process.destroy()
                process.inputStream.bufferedReader().use { reader ->
                    val lines = ArrayList<String>()
                    var skipped = 0
                    var sent = SystemClock.elapsedRealtime()
                    while (to in runs) {
                        if (!reader.ready()) Thread.sleep(200) else {
                            val line = reader.readLine() ?: break
                            if (lines.size < 200) lines += line.take(1_000) else skipped++
                        }
                        val now = SystemClock.elapsedRealtime()
                        if (now - sent >= 1_000 && lines.isNotEmpty()) {
                            val batch = lines.toList(); val left = skipped
                            add(to, "log") { JSONObject().put("lines", RecordPrivacy.scrub(JSONArray(batch))).put("skipped", left) }
                            lines.clear(); skipped = 0; sent = now
                        }
                    }
                }
                process.destroy()
            }
        }, "cyclone-record-log").apply { isDaemon = true }.start()
    }

    // -- the PC -------------------------------------------------------------------------------------------------------------

    fun dispatch(context: Context, op: String, args: JSONObject): JSONObject {
        val made = store(context)
        fun id() = args.optString("record").also { require(RecordStore.ID.matches(it)) { "Bad record." } }
        return when (op) {
            "records.begin" -> {
                val name = args.optString("run").take(50)
                require(name.isNotBlank()) { "run is required." }
                val id = begin(context, "pc-$name", "pc", args.optString("goal"))
                    ?: throw IllegalStateException(if (wanted(context)) "The phone can't write a record now." else "Turn on “Keep full run records” in Cyclone on the phone first.")
                JSONObject().put("record", id)
            }
            "records.end" -> JSONObject().put("ended", end("pc-" + args.optString("run").take(50), args.optString("status").take(40).ifBlank { "ended" }))
            "records.list" -> { closeQuiet(); JSONObject().put("on", wanted(context)).put("recording", current() ?: JSONObject.NULL).put("records", made.list()) }
            "records.read" -> made.read(id(), args.optLong("after", 0), args.optInt("max", 256 * 1024).coerceIn(1, 1024 * 1024))
            "records.picture" -> {
                val file = made.pictureFile(id(), args.optLong("n", -1))
                if (!file.isFile) throw NoSuchElementException("No such picture.")
                JSONObject().put("filePath", file.path)
            }
            "records.confirm" -> {
                val pictures = args.optJSONArray("pictures") ?: JSONArray()
                made.confirm(id(), args.optLong("through", 0), (0 until pictures.length()).map { pictures.getLong(it) })
            }
            else -> throw IllegalArgumentException("Unknown records operation.")
        }
    }

    val OPERATIONS = setOf("records.begin", "records.end", "records.list", "records.read", "records.picture", "records.confirm")
}
