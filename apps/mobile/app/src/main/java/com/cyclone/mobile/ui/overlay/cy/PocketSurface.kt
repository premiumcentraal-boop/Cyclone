package com.cyclone.mobile.ui.overlay.cy

import android.animation.ValueAnimator
import android.os.SystemClock
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import com.cyclone.mobile.capture.LiveCaptureSessionManager
import com.cyclone.mobile.capture.ScreenSharePhase
import com.cyclone.mobile.runtime.background.WorkspaceTaskUi
import com.cyclone.mobile.secrets.SecretsCardRuntime
import com.cyclone.mobile.ui.overlay.OverlayChromeRuntime
import com.cyclone.mobile.ui.overlay.OverlayChromeState
import com.cyclone.mobile.ui.overlay.OverlayExternalInteraction
import com.cyclone.mobile.ui.overlay.OverlayLite
import com.cyclone.mobile.ui.overlay.rememberReducedMotion
import com.cyclone.mobile.ui.overlay.tracefield.TraceFieldCaptureGate

/** A bounded render host, not permission to inspect the screen. Unknown is the default.
 * Alpha 5 does not prove arbitrary external windows/recorders safe. No release host supplies this
 * capability in Stage 2; only the off-device controlled review harness can furnish positive facts. */
internal data class PocketHost(val key:Any,val visible:Boolean,val nonEditable:Boolean,val nonSecure:Boolean,
    val outsideCapture:Boolean,val motionOkay:Boolean=true)
internal val LocalPocketHost=staticCompositionLocalOf<PocketHost?>{null}
internal val LocalPocketFoldClear=staticCompositionLocalOf { false }
private val claims=PocketClaims()

/** Wrap the *existing* content; no layout, semantics, pointer handler, window, overlay or service observer. */
@Composable internal fun PocketSurface(task:WorkspaceTaskUi?,ordinary:Boolean,content:@Composable ()->Unit){
    val host=LocalPocketHost.current
    if(host==null){content();return}
    val life=androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    val lifeState by life.currentStateFlow.collectAsState()
    val config=LocalConfiguration.current;val density=LocalDensity.current
    val window=LocalWindowInfo.current
    val epoch by TraceFieldCaptureGate.exclusion.collectAsState()
    val share by LiveCaptureSessionManager.state.collectAsState()
    val secret by SecretsCardRuntime.state.collectAsState()
    val chrome by OverlayChromeRuntime.activity.collectAsState()
    val picker by OverlayExternalInteraction.active.collectAsState()
    val mascot by CyLook.enabled.collectAsState()
    val reduced=rememberReducedMotion()
    val keyboard=WindowInsets.ime.getBottom(density)>0
    val allowed=PocketSafety(visible=host.visible,nonEditable=host.nonEditable,nonSecure=host.nonSecure,
        clearCapture=host.outsideCapture&&!epoch.held,motion=host.motionOkay&&!reduced&&ValueAnimator.areAnimatorsEnabled(),
        ordinary=ordinary,ownerFree=secret?.visible!=true&&chrome!=OverlayChromeState.GATE,
        inputFree=!picker&&!keyboard,sharingOff=share.phase==ScreenSharePhase.OFF,focused=window.isWindowFocused,
        resumed=lifeState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED),enabled=mascot).allowed
    key(host.key,config.orientation,config.screenWidthDp,config.screenHeightDp,density.density,life){
      val witness=remember{PocketWitness(claims)}
      val read=remember(task){PocketRead.from(task)}
      var start by remember{mutableStateOf<PocketTicket?>(null)}
      val phase=remember{mutableFloatStateOf(-1f)}
      val latest by rememberUpdatedState(allowed)
      // No "newly DONE" inferred from a snapshot alone, no replay on rebuilding or after a capture.
      SideEffect{
        val now=SystemClock.elapsedRealtime()
        val accepted=witness.observe(read,allowed,epoch.epoch,now)
        if(!allowed||read==null){start?.discard();start=null;phase.floatValue=-1f}
        else if(accepted&&read!=null)start=PocketTicket(now,epoch.epoch,read.lane)
      }
      LaunchedEffect(start,read?.lane,allowed,epoch.epoch) {
        phase.floatValue=-1f
        val event=start?:return@LaunchedEffect
        if(!event.permits(SystemClock.elapsedRealtime(),epoch.epoch,read?.lane,allowed))return@LaunchedEffect
        // The absolute monotonic interval prevents a newly resumed/recomposed frame replaying old motion.
        while(true){
          val elapsed=withFrameNanos { SystemClock.elapsedRealtime()-event.ms }
          if(!event.permits(event.ms+elapsed,TraceFieldCaptureGate.exclusion.value.epoch,read?.lane,
                  latest&&ValueAnimator.areAnimatorsEnabled())) break
          phase.floatValue=elapsed.toFloat()/POCKET_MS
        }
        phase.floatValue=-1f
      }
      val cut=epoch.epoch
      val paintLane=read?.lane
      val ticket=start
      val paint=remember(cut,paintLane,ticket){
        PocketPaint(fraction = {
          val fence=TraceFieldCaptureGate.exclusion.value
          val legal=latest&&!OverlayLite.active&&ValueAnimator.areAnimatorsEnabled()&&!fence.held&&
              LiveCaptureSessionManager.state.value.phase==ScreenSharePhase.OFF&&
              SecretsCardRuntime.state.value?.visible!=true&&OverlayChromeRuntime.activity.value!=OverlayChromeState.GATE&&
              !OverlayExternalInteraction.active.value
          if(ticket?.permits(SystemClock.elapsedRealtime(),fence.epoch,paintLane,legal)==true) phase.floatValue else -1f
        })
      }
      CompositionLocalProvider(LocalPocketPaint provides if(allowed)paint else null, LocalPocketFoldClear provides allowed,content=content)
    }
}
