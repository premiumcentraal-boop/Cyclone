package com.cyclone.mobile.ui.v32

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.cyclone.mobile.runtime.background.WorkspaceTaskUi
import com.cyclone.mobile.ui.overlay.*
import com.cyclone.mobile.ui.overlay.water.waterSelected

/** True only for the existing ordinary card route. Decisions, approvals, secrets, other
 * screens and our keyboard keep their prior hosts. This is placement, not an authority check. */
@Composable internal fun dockSeatEligible(task:WorkspaceTaskUi?):Boolean{
    if(task==null||!waterSelected())return false
    val owner=com.cyclone.mobile.owner.rememberOwnerMoment()?.takeIf{it.taskId==task.taskId}
    val route=SideRoutes.from(task,owner)?:return false
    val live by com.cyclone.mobile.mind.mission.MindMissions.live.collectAsState()
    if(route.takeOver||live?.takeIf{task.taskId=="mission-${it.id}"}?.let(PlanDiversion::of)!=null)return false
    val overlay by OverlayChromeRuntime.activity.collectAsState()
    val ext by OverlayExternalInteraction.active.collectAsState()
    val secret by com.cyclone.mobile.secrets.SecretsCardRuntime.state.collectAsState()
    val cap by com.cyclone.mobile.ui.overlay.tracefield.TraceFieldCaptureGate.exclusion.collectAsState()
    val share by com.cyclone.mobile.capture.LiveCaptureSessionManager.state.collectAsState()
    return !ext&&secret?.visible!=true&&!cap.held&&overlay!=OverlayChromeState.GATE&&
        share.phase==com.cyclone.mobile.capture.ScreenSharePhase.OFF&&WindowInsets.ime.getBottom(LocalDensity.current)==0
}
/** The parent reserves this row below its scroll viewport and composer. Insets are a union,
 * not summed; Compose subtracts any already consumed by Scaffold / imePadding. No WindowManager. */
@Composable internal fun LedgerDockSeat(task:WorkspaceTaskUi,home:Boolean,modifier:Modifier=Modifier,
    bottom:WindowInsets=WindowInsets.navigationBars.union(WindowInsets.mandatorySystemGestures).union(WindowInsets.ime)){
    Box(modifier.fillMaxWidth().windowInsetsPadding(bottom.only(WindowInsetsSides.Bottom))
        .padding(horizontal=if(home)14.dp else 0.dp).padding(top=2.dp,bottom=6.dp),contentAlignment=Alignment.BottomCenter){
        if(home)HomeCurrentTaskCard(task,showPlane=false) else InAppTaskStack(task,showPlane=false)
    }
}
