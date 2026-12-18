package com.cyclone.mobile.ai

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.util.UUID

/** Owns SQLite trace records and the transactional transfer-intent outbox, not delivery. */
class AgentTraceStore(context: Context) : SQLiteOpenHelper(context, "cyclone_ai_history.db", null, 2) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE sessions(
              id TEXT PRIMARY KEY,
              goal TEXT NOT NULL,
              model TEXT NOT NULL,
              status TEXT NOT NULL,
              started_at INTEGER NOT NULL,
              ended_at INTEGER,
              result TEXT,
              decisions INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE events(
              id TEXT PRIMARY KEY,
              session_id TEXT NOT NULL,
              timestamp_ms INTEGER NOT NULL,
              kind TEXT NOT NULL,
              display_text TEXT NOT NULL,
              code TEXT,
              ok INTEGER,
              detail TEXT
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX events_session_time ON events(session_id, timestamp_ms)")
        createCompletionIntentTable(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) createCompletionIntentTable(db)
    }

    private fun createCompletionIntentTable(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE completion_delivery (trace_id TEXT NOT NULL, pair TEXT NOT NULL, epoch INTEGER NOT NULL, "
            + "consent_since INTEGER NOT NULL, state INTEGER NOT NULL, elapsed INTEGER NOT NULL, finished INTEGER NOT NULL, "
            + "PRIMARY KEY(trace_id,pair,epoch,consent_since))")
    }

    /** Only IDs, scope and bounded numeric result; no prompt, text, key or networking data in this table. */
    internal data class SyncDestination(val pair: String, val epoch: Long, val consentSince: Long)
    internal data class CompletionIntent(val traceId: String, val destination: SyncDestination, val state: Int,
                                         val elapsedMs: Long)

    internal fun completionIntents(now: Long, limit: Int = 64): List<CompletionIntent> {
        val db = writableDatabase
        db.delete("completion_delivery", "finished<?", arrayOf((now - COMPLETION_RETENTION_MS).toString()))
        return db.query("completion_delivery", arrayOf("trace_id", "pair", "epoch", "consent_since", "state", "elapsed"),
            null, null, null, null, "rowid", limit.coerceIn(1, COMPLETION_CAPACITY).toString()).use { rows ->
            buildList {
                while (rows.moveToNext()) add(CompletionIntent(rows.getString(0),
                    SyncDestination(rows.getString(1), rows.getLong(2), rows.getLong(3)), rows.getInt(4), rows.getLong(5)))
            }
        }
    }

    internal fun removeCompletionIntent(intent: CompletionIntent) {
        writableDatabase.delete("completion_delivery", "trace_id=? AND pair=? AND epoch=? AND consent_since=?",
            with(intent.destination) { arrayOf(intent.traceId, pair, epoch.toString(), consentSince.toString()) })
    }

    private companion object {
        const val COMPLETION_CAPACITY = 2048
        const val COMPLETION_RETENTION_MS = 7 * 24 * 60 * 60 * 1000L
    }

    fun startSession(goal: String, model: String): String {
        val id = "ai-${UUID.randomUUID()}"
        writableDatabase.insertOrThrow(
            "sessions",
            null,
            ContentValues().apply {
                put("id", id)
                put("goal", TracePrivacy.clean(goal).take(500))
                put("model", model.take(180))
                put("status", "RUNNING")
                put("started_at", System.currentTimeMillis())
                put("decisions", 0)
            },
        )
        append(id, "START", "Starting task", code = "task.start", detail = "Model: ${model.take(120)}")
        return id
    }

    fun append(
        sessionId: String,
        kind: String,
        displayText: String,
        code: String? = null,
        ok: Boolean? = null,
        detail: String? = null,
    ): AiTraceEvent {
        val event = AiTraceEvent(
            id = "evt-${UUID.randomUUID()}",
            sessionId = sessionId,
            timestampMs = System.currentTimeMillis(),
            kind = kind.take(40),
            displayText = TracePrivacy.clean(displayText).take(360),
            code = code?.take(120),
            ok = ok,
            detail = detail?.let(TracePrivacy::clean)?.take(1200),
        )
        insertEvent(writableDatabase, event)
        AiTraceBus.publish(event)
        return event
    }

    private fun insertEvent(db: SQLiteDatabase, event: AiTraceEvent) {
        db.insertOrThrow(
            "events",
            null,
            ContentValues().apply {
                put("id", event.id)
                put("session_id", event.sessionId)
                put("timestamp_ms", event.timestampMs)
                put("kind", event.kind)
                put("display_text", event.displayText)
                put("code", event.code)
                if (event.ok == null) putNull("ok") else put("ok", if (event.ok) 1 else 0)
                put("detail", event.detail)
            },
        )
    }

    /** Update a non-terminal task state without closing the run. */
    fun setLiveStatus(id: String, status: String, result: String?, decisions: Int? = null): Boolean =
        writableDatabase.update(
            "sessions",
            ContentValues().apply {
                put("status", status.take(40))
                if (result == null) putNull("result") else put("result", TracePrivacy.clean(result).take(1500))
                decisions?.let { put("decisions", it.coerceAtLeast(0)) }
            },
            "id=? AND ended_at IS NULL",
            arrayOf(id),
        ) == 1

    internal fun finishSession(id: String, status: String, result: String, decisions: Int,
                               state: Int? = null, destinations: List<SyncDestination> = emptyList()): Boolean {
        require(status != "PAUSED")
        val db = writableDatabase
        val now = System.currentTimeMillis()
        val ok = status == "COMPLETED"
        val event = AiTraceEvent("evt-${UUID.randomUUID()}", id, now, if (ok) "DONE" else "STOPPED",
            if (ok) "Task finished" else "Task stopped", "task.finish", ok, TracePrivacy.clean(result).take(1200))
        db.beginTransaction()
        try {
            val changed = db.update(
                "sessions",
                ContentValues().apply {
                    put("status", status.take(40))
                    put("ended_at", now)
                    put("result", TracePrivacy.clean(result).take(1500))
                    put("decisions", decisions.coerceAtLeast(0))
                },
                "id=? AND ended_at IS NULL",
                arrayOf(id),
            )
            if (changed == 0) return false
            insertEvent(db, event)
            if (state != null && destinations.isNotEmpty()) {
                val started = session(id)?.startedAt ?: now
                if (now >= started) destinations.distinct().filter { it.consentSince <= started }.forEach { dst ->
                    db.insertOrThrow("completion_delivery", null, ContentValues().apply {
                        put("trace_id", id)
                        put("pair", dst.pair)
                        put("epoch", dst.epoch)
                        put("consent_since", dst.consentSince)
                        put("state", state)
                        put("elapsed", (now - started).coerceIn(0, 86_400_000))
                        put("finished", now)
                    })
                }
                // Receipt delivery has bounded retention; local results never depend on network availability.
                db.execSQL("DELETE FROM completion_delivery WHERE finished<? OR rowid IN (SELECT rowid " +
                    "FROM completion_delivery ORDER BY rowid DESC LIMIT -1 OFFSET $COMPLETION_CAPACITY)",
                    arrayOf(now - COMPLETION_RETENTION_MS))
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        AiTraceBus.publish(event)
        return true
    }

    fun session(id: String): AiTraceSession? {
        readableDatabase.query(
            "sessions",
            arrayOf("id", "goal", "model", "status", "started_at", "ended_at", "result", "decisions"),
            "id=?",
            arrayOf(id),
            null,
            null,
            null,
            "1",
        ).use { c ->
            if (!c.moveToFirst()) return null
            return AiTraceSession(
                id = c.getString(0), goal = c.getString(1), model = c.getString(2), status = c.getString(3),
                startedAt = c.getLong(4), endedAt = if (c.isNull(5)) null else c.getLong(5),
                result = if (c.isNull(6)) null else c.getString(6), decisions = c.getInt(7),
            )
        }
    }

    fun listSessions(limit: Int = 40): List<AiTraceSession> {
        val out = mutableListOf<AiTraceSession>()
        readableDatabase.query(
            "sessions",
            arrayOf("id", "goal", "model", "status", "started_at", "ended_at", "result", "decisions"),
            null,
            null,
            null,
            null,
            "started_at DESC",
            limit.coerceIn(1, 200).toString(),
        ).use { c ->
            while (c.moveToNext()) {
                out += AiTraceSession(
                    id = c.getString(0), goal = c.getString(1), model = c.getString(2), status = c.getString(3),
                    startedAt = c.getLong(4), endedAt = if (c.isNull(5)) null else c.getLong(5),
                    result = if (c.isNull(6)) null else c.getString(6), decisions = c.getInt(7),
                )
            }
        }
        return out
    }

    fun events(sessionId: String): List<AiTraceEvent> {
        val out = mutableListOf<AiTraceEvent>()
        readableDatabase.query(
            "events",
            arrayOf("id", "session_id", "timestamp_ms", "kind", "display_text", "code", "ok", "detail"),
            "session_id=?",
            arrayOf(sessionId),
            null,
            null,
            "timestamp_ms ASC",
        ).use { c ->
            while (c.moveToNext()) {
                out += AiTraceEvent(
                    id = c.getString(0), sessionId = c.getString(1), timestampMs = c.getLong(2), kind = c.getString(3),
                    displayText = c.getString(4), code = if (c.isNull(5)) null else c.getString(5),
                    ok = if (c.isNull(6)) null else c.getInt(6) == 1,
                    detail = if (c.isNull(7)) null else c.getString(7),
                )
            }
        }
        return out
    }
}
