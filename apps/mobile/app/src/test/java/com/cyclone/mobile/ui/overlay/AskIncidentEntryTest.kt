package com.cyclone.mobile.ui.overlay

import org.junit.Assert.*
import org.junit.Test

class AskIncidentEntryTest {
    private val idle=OverlayChromeSnapshot()
    @Test fun onlyTypedPreferenceOrMissingTrustOrMicChoosesTyped() {
        for(typed in listOf(false,true))for(trusted in listOf(false,true))for(mic in listOf(false,true))
            assertEquals(typed||!trusted||!mic,IdleLauncherChoice.shouldOpenTyped(typed,trusted,mic))
    }
    private fun hide(s:OverlayChromeSnapshot=idle,hidden:Boolean=true,task:Boolean=false,owner:Boolean=false,background:Boolean=false)=
        IdleLauncherChoice.suppress(hidden,s,task,owner,background)
    @Test fun explicitlyHiddenOnlyRemovesIdleAndIdleCollapsedAsk() {
        assertTrue(hide());assertFalse(hide(hidden=false))
        assertTrue(hide(idle.copy(state=OverlayChromeState.ANALYSIS,launcherCollapsed=true)))
        assertFalse(hide(idle.copy(state=OverlayChromeState.ANALYSIS)));assertFalse(hide(idle.copy(composerText="draft")))
    }
    @Test fun noActiveOwnerProtectedVoiceOrPendingStopSurfaceDisappears() {
        assertFalse(hide(task=true));assertFalse(hide(owner=true));assertFalse(hide(background=true))
        assertFalse(hide(idle.copy(voiceListening=true)));assertFalse(hide(idle.copy(userPaused=true)))
        for(state in listOf(OverlayChromeState.WORKING,OverlayChromeState.LIVE,OverlayChromeState.GATE,OverlayChromeState.DONE))
            assertFalse(hide(idle.copy(state=state,launcherCollapsed=true)))
    }
}
