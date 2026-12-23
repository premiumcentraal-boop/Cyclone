package com.cyclone.mobile.fastpath

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ComeToRestTest {
    private fun wait(quietAfter: Long): Long {
        var now = 0L
        return FastPathLoop.comeToRest({ if (now >= quietAfter) now - quietAfter else 0L }, { now }, { now += it })
    }

    @Test fun aStillPageIsLookedAtAfterTheShortestWait() = assertEquals(FastPathLoop.REST_AT_LEAST_MS, wait(0))
    @Test fun aPageThatIsStillMovingGetsALittleLonger() = assertTrue(wait(200) in 280..300)
    @Test fun aPageThatNeverStandsStillIsNotWaitedForForever() = assertEquals(FastPathLoop.REST_AT_MOST_MS, wait(Long.MAX_VALUE))
}
