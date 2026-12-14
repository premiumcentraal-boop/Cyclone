package com.cyclone.mobile.ui.v32.ask

import kotlinx.coroutines.CompletableDeferred

/**
 * One decoder at a time. Stopping revokes its right to publish immediately. Native codec cleanup
 * can take arbitrarily long, so it must never be awaited on the UI thread. A quick resume replaces
 * the pending request, not the decoder that is still releasing its buffers.
 */
internal class AskSceneWorker<T : Any>(private val decode: (Session<T>) -> Unit) {
    class Session<T : Any> internal constructor(
        private val owner: AskSceneWorker<T>,
        val still: Boolean,
    ) {
        @Volatile var active = true
            private set

        internal fun cancel() { active = false }
        fun publish(value: T) = owner.publish(this, value)
    }

    @Volatile var frame: T? = null
        private set
    @Volatile var failed = false
        private set
    private val firstFrame = CompletableDeferred<Unit>()
    private var requested: Session<T>? = null
    private var worker: Thread? = null

    suspend fun awaitFrameOrFailure() = firstFrame.await()

    @Synchronized fun start(still: Boolean) {
        if (requested != null || failed) return
        val session = Session(this, still)
        requested = session
        if (worker == null) launch(session)
    }

    @Synchronized fun stop() {
        val session = requested ?: return
        requested = null
        session.cancel()
        worker?.interrupt()
    }

    // Only the short ownership checks are serialized. The decoder owns its codec and buffers.
    private fun launch(session: Session<T>) {
        val thread = Thread({
            var failure = false
            try {
                if (session.active) decode(session)
            } catch (_: Throwable) {
                // A cancelled or superseded worker cannot poison a later session.
                failure = true
            } finally {
                finish(session, failure)
            }
        }, "cyclone-ask-scene").apply { isDaemon = true }
        worker = thread
        thread.start()
    }

    @Synchronized private fun publish(session: Session<T>, value: T) {
        if (requested !== session) return
        val first = frame == null
        frame = value
        if (first) firstFrame.complete(Unit)
    }

    @Synchronized private fun finish(session: Session<T>, failure: Boolean) {
        worker = null
        val next = requested ?: return
        if (next !== session) {
            launch(next)
        } else if (failure || frame == null) {
            failed = true
            firstFrame.complete(Unit)
        }
    }
}