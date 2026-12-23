package com.cyclone.mobile.infrastructure.v31

import android.content.ContextWrapper
import com.cyclone.mobile.gateway.GatewayActionAuthorityOutcome
import com.cyclone.mobile.gateway.GatewayActionAuthorityRegistry
import com.cyclone.mobile.gateway.GatewayActionAuthorityRequest
import java.io.File
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The PC's link comes back by itself after a restart of the process; so must the rules that judge its actions. */
class CycloneProductStartTest {
    @Before fun unbound() = GatewayActionAuthorityRegistry.resetForTests()
    @After fun cleanUp() = GatewayActionAuthorityRegistry.resetForTests()

    @Test fun whenTheRulesCannotLoadAnActionStaysRefused() {
        val decision = GatewayActionAuthorityRegistry.authorize(ContextWrapper(null), request("phone.click"))
        assertEquals(GatewayActionAuthorityOutcome.CAPABILITY_UNAVAILABLE, decision.outcome)
        assertFalse(GatewayActionAuthorityRegistry.isProductionAuthorityBound())
    }

    @Test fun theFirstActionLoadsTheRulesBeforeItIsJudged() {
        val source = File("src/main/java/com/cyclone/mobile/gateway/GatewayActionAuthority.kt").readText()
        val authorize = source.substringAfter("internal fun authorize(").substringBefore("fun bindingName()")
        assertTrue(authorize.indexOf("CycloneProductStart.ensure(context)") in 0 until authorize.indexOf("return authority.authorize(context, request)"))
    }

    private fun request(tool: String) =
        GatewayActionAuthorityRequest("r", tool, JSONObject(), "o", "PC_CODEX", "test", JSONObject())
}
