package com.cyclone.mobile.runtime.safe

/** Process-local barrier: pairing/restore may run, but ordinary runtime stores must wait for recovery. */
internal class SafeStartupBarrier {
    @Volatile var blocked = true
        private set
    private val waiting = mutableListOf<() -> Unit>()

    fun initialize(restoreRequired: Boolean) {
        if (restoreRequired) synchronized(this) { blocked = true }
        else complete()
    }

    fun whenReady(action: () -> Unit) {
        synchronized(this) { if (blocked) { waiting += action; return } }
        action()
    }

    fun complete() {
        val actions = synchronized(this) { blocked = false; waiting.toList().also { waiting.clear() } }
        actions.forEach { runCatching(it) }
    }
}

internal object SafeStartupGate {
    private val barrier = SafeStartupBarrier()
    val blocked: Boolean get() = barrier.blocked
    fun initialize(restoreRequired: Boolean) = barrier.initialize(restoreRequired)
    fun whenReady(action: () -> Unit) = barrier.whenReady(action)
    fun complete() = barrier.complete()
}
