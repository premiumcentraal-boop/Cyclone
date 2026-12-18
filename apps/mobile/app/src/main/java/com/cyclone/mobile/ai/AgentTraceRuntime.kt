package com.cyclone.mobile.ai

import android.content.Context
import com.cyclone.mobile.CycloneAccessibilityService
import com.cyclone.mobile.gateway.TelepathicWan
import java.util.concurrent.CopyOnWriteArrayList

/**
 * User-visible decision history. This is intentionally NOT a hidden-chain-of-thought recorder.
 * It stores compact status/decision summaries, phone-tool names, verification outcomes and failures.
 * Typed values, screenshots, credentials and provider-private reasoning are not persisted here.
 */
object AgentTraceRuntime {
    @Volatile private var initialized = false
    lateinit var store: AgentTraceStore
        private set

    /** True once the trace database is open; readers (Glass `runs.*`) check this instead of touching [store]. */
    fun isReady(): Boolean = initialized

    @Synchronized
    fun initialize(context: Context) {
        if (initialized) return
        store = AgentTraceStore(context.applicationContext)
        initialized = true
    }

    fun start(context: Context, goal: String, model: String): String {
        initialize(context)
        val id = store.startSession(goal, model)
        CycloneAccessibilityService.instance?.let { AiTraceOverlayV27Runtime.startTask(it, id) }
        return id
    }

    fun event(
        context: Context,
        sessionId: String,
        kind: String,
        displayText: String,
        code: String? = null,
        ok: Boolean? = null,
        detail: String? = null,
    ) {
        initialize(context)
        store.append(sessionId, kind, displayText, code, ok, detail)
        when (kind) {
            "GATE_SUSPEND" -> store.setLiveStatus(sessionId, "SUSPENDED", displayText)
            "GATE_RESUME" -> store.setLiveStatus(sessionId, "RUNNING", null)
        }
    }

    /** Budget is a checkpoint, not a result or a message to another device. */
    fun pauseForBudget(context: Context, sessionId: String, summary: String, decisions: Int) {
        initialize(context)
        store.setLiveStatus(sessionId, "PAUSED", summary, decisions)
    }

    /** Do not reopen an immutable terminal trace (including a receipt produced by an old version). */
    fun resumeMission(context: Context, sessionId: String): Boolean {
        initialize(context)
        if (!store.setLiveStatus(sessionId, "RUNNING", null)) return false
        CycloneAccessibilityService.instance?.let { AiTraceOverlayV27Runtime.startTask(it, sessionId) }
        return true
    }

    fun finish(context: Context, sessionId: String, status: String, result: String, decisions: Int) {
        initialize(context)
        if (status == "PAUSED") {
            pauseForBudget(context, sessionId, result, decisions)
            return
        }
        val state = TelepathicRunSummaryState.fromTrace(status)
        val session = store.session(sessionId) ?: return
        if (session.endedAt != null) return
        val destinations = if (state == null) emptyList() else
            runCatching { TelepathicWan.destinations(context.applicationContext, session.startedAt) }.getOrDefault(emptyList())
        val ok = status == "COMPLETED"
        if (!store.finishSession(sessionId, status, result, decisions, state, destinations)) return
        if (destinations.isNotEmpty()) runCatching { TelepathicWan.resume(context.applicationContext) }
        runCatching { AgentRunDiagnosticV39.ensureCanonical(context.applicationContext, sessionId) }
        AiTraceOverlayV27Runtime.finishTask(sessionId, ok, result)

        // Consolidation may append useful learning events. Refresh the same canonical file afterward;
        // the stable session-id filename guarantees one diagnostic artifact per run.
        MissionLearningConsolidatorV292.enqueue(context, sessionId) { compiled ->
            AiTraceOverlayV27Runtime.compilationComplete(sessionId, compiled.summary)
            runCatching { AgentRunDiagnosticV39.ensureCanonical(context.applicationContext, sessionId) }
            TaskResultNotifierV292.notify(context, sessionId, ok, result, compiled.summary)
        }
        runCatching { com.cyclone.mobile.brain.UserMdCompiler.enqueue(context.applicationContext, sessionId) }
    }
}

object AiTraceBus {
    private val listeners = CopyOnWriteArrayList<(AiTraceEvent) -> Unit>()
    @Volatile var latest: AiTraceEvent? = null
        private set

    fun publish(event: AiTraceEvent) {
        latest = event
        listeners.forEach { listener -> runCatching { listener(event) } }
    }

    fun subscribe(listener: (AiTraceEvent) -> Unit): () -> Unit {
        listeners += listener
        latest?.let(listener)
        return { listeners -= listener }
    }
}
