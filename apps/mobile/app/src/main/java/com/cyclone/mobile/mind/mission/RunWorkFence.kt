package com.cyclone.mobile.mind.mission

import java.util.concurrent.atomic.AtomicBoolean

/** Per-run admission. Reserving a dispatch and requesting Pause/Stop have a single linearization point. */
class RunWorkFence {
    enum class Phase { RUNNING, PAUSING, PAUSED, STOPPING, STOPPED, FINISHED }
    data class Snapshot(val phase: Phase, val generation: Long) {
        val holding get() = phase == Phase.PAUSING || phase == Phase.PAUSED
        val stopping get() = phase == Phase.STOPPING || phase == Phase.STOPPED
    }

    private val lock = Any()
    private var state = Snapshot(Phase.RUNNING, 0)
    private var inFlight = 0
    @Volatile var uncertainInput = false
        private set
    private var unanswered = 0
    private val decision = ThreadLocal<Long>()
    @Volatile var onDrained: (() -> Unit)? = null

    fun snapshot(): Snapshot = synchronized(lock) { state }
    fun generation(): Long = decision.get() ?: snapshot().generation
    fun permits(generation: Long = generation()): Boolean = synchronized(lock) {
        !uncertainInput && state.phase == Phase.RUNNING && state.generation == generation
    }

    /** Bind all downstream tool steps (including a retry after an approval) to when the decision began. */
    fun <T> withGeneration(generation: Long, work: () -> T): T {
        val old = decision.get()
        val oldTransport = activeScope.get()
        decision.set(generation)
        activeScope.set(TransportScope(this, generation))
        return try { work() } finally {
            if (old == null) decision.remove() else decision.set(old)
            if (oldTransport == null) activeScope.remove() else activeScope.set(oldTransport)
        }
    }

    fun pause(): Boolean = synchronized(lock) {
        if (state.holding) return true
        if (state.phase != Phase.RUNNING) return false
        state = Snapshot(if (inFlight == 0) Phase.PAUSED else Phase.PAUSING, state.generation + 1)
        true
    }

    fun resume(): Boolean = synchronized(lock) {
        if (uncertainInput || state.phase != Phase.PAUSED) return false
        // The pause already retired the old generation. Never resurrect it when the owner resumes.
        state = state.copy(phase = Phase.RUNNING)
        true
    }

    fun stop(): Boolean = synchronized(lock) {
        if (state.stopping) return true
        if (state.phase == Phase.FINISHED) return false
        state = Snapshot(if (inFlight == 0) Phase.STOPPED else Phase.STOPPING, state.generation + 1)
        true
    }

    /** A terminal proof must win the same fence as Pause. A retired observation cannot complete the run. */
    fun confirm(generation: Long): Boolean = synchronized(lock) {
        if (uncertainInput || state.phase != Phase.RUNNING || state.generation != generation) return false
        state = Snapshot(Phase.FINISHED, state.generation + 1)
        true
    }

    /** Freeze ownership for natural completion. Return whether an owner Stop preceded this boundary. */
    fun finish(): Boolean = synchronized(lock) {
        val stopped = state.stopping
        state = Snapshot(Phase.FINISHED, state.generation + 1)
        stopped
    }

    /** A reserved operation is in flight until Android/model transport has returned. Never wait here for a permit. */
    fun begin(generation: Long = generation()): AutoCloseable? {
        synchronized(lock) {
            if (uncertainInput || state.phase != Phase.RUNNING || state.generation != generation) return null
            inFlight++
        }
        val closed = AtomicBoolean(false)
        return AutoCloseable { if (closed.compareAndSet(false, true)) drain() }
    }

    /** Hold accepted platform input until Android reports completion or cancellation. A missing callback is not success. */
    class AndroidStroke internal constructor(private val owner: RunWorkFence?, private val permit: AutoCloseable?) : AutoCloseable {
        private var closed = false
        @Synchronized fun unconfirmed() {
            if (!closed) owner?.let { it.uncertainInput = true }
        }
        /**
         * Android said nothing for so long that the stroke is over, whatever became of it. It is never called done and never
         * made again; the run looks at the screen and decides from there. Once is a missed answer (the owner's own touch or
         * the keyboard can take it away), and that ended whole tasks. Twice in a row means input does not work: then it stops.
         */
        @Synchronized fun unanswered() {
            if (closed) return
            owner?.let { synchronized(it.lock) { if (++it.unanswered >= MAX_UNANSWERED) it.uncertainInput = true } }
            close()
        }
        /** Android answered: done or cancelled. */
        @Synchronized fun answered() {
            if (!closed) owner?.let { synchronized(it.lock) { it.unanswered = 0 } }
            close()
        }
        @Synchronized override fun close() {
            if (closed) return
            closed = true
            permit?.close()
        }
    }

    private data class TransportScope(val fence: RunWorkFence, val generation: Long)
    companion object {
        const val MAX_UNANSWERED = 2
        private val activeScope = ThreadLocal<TransportScope>()
        /** Other Android engines use their existing dispatch behavior; only an exact owner mission is fenced here. */
        fun beginAndroidStroke(): AndroidStroke? {
            val scope = activeScope.get() ?: return AndroidStroke(null, null)
            val permit = scope.fence.begin(scope.generation) ?: return null
            return AndroidStroke(scope.fence, permit)
        }
    }

    private fun drain() {
        val changed = synchronized(lock) {
            check(--inFlight >= 0)
            if (inFlight != 0) false else when (state.phase) {
                Phase.PAUSING -> { state = state.copy(phase = Phase.PAUSED); true }
                Phase.STOPPING -> { state = state.copy(phase = Phase.STOPPED); true }
                else -> false
            }
        }
        // Never call Android or perform I/O while holding the admission lock.
        if (changed) onDrained?.invoke()
    }
}
