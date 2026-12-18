package com.cyclone.mobile.fastpath

import org.junit.Assert.assertEquals
import org.junit.Test

class LauncherInventoryCacheTest {
    @Test fun scansOncePerPackageGenerationIncludingEmptyInventory() {
        val cache = LauncherInventoryCache<String>()
        var scans = 0
        repeat(3) { cache.load { scans++; emptyList() } }
        assertEquals(1, scans)
        cache.invalidate()
        repeat(3) { cache.load { scans++; listOf("installed") } }
        assertEquals(2, scans)
        assertEquals(listOf("installed"), cache.snapshot)
    }

    @Test fun packageChangeDuringScanNeverCommitsStaleResult() {
        val cache = LauncherInventoryCache<String>()
        cache.load { listOf("old") }
        cache.invalidate()
        cache.load {
            cache.invalidate()
            listOf("stale")
        }
        assertEquals(listOf("old"), cache.snapshot)
        cache.load { listOf("current") }
        assertEquals(listOf("current"), cache.snapshot)
    }

    @Test fun transientPackageManagerFailurePreservesLastReadAndAllowsRetry() {
        val cache = LauncherInventoryCache<String>()
        cache.load { listOf("installed") }
        cache.invalidate()
        cache.load { error("Package manager restarting") }
        assertEquals(listOf("installed"), cache.snapshot)
        cache.load { emptyList() }
        assertEquals(emptyList<String>(), cache.snapshot)
    }
}
