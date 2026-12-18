package com.cyclone.mobile.fastpath

import java.util.concurrent.atomic.AtomicLong

/** Nonblocking UI reads. One scan per package generation; an overlapping event is never consumed. */
internal class LauncherInventoryCache<T> {
    private val generation = AtomicLong(0)
    private var loadedGeneration = -1L
    @Volatile var snapshot: List<T> = emptyList()
        private set

    fun invalidate() { generation.incrementAndGet() }

    @Synchronized
    fun load(scan: () -> List<T>) {
        val current = generation.get()
        if (loadedGeneration == current) return
        val result = runCatching(scan).getOrElse { return }
        if (generation.get() != current) return
        snapshot = result.toList()
        loadedGeneration = current
    }

    @Synchronized
    fun replace(values: List<T>) {
        snapshot = values.toList()
        // Explicit injected/fallback inventories must not suppress the next real scan.
        loadedGeneration = -1
    }
}
