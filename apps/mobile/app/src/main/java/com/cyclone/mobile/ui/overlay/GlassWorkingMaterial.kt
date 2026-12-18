package com.cyclone.mobile.ui.overlay
import androidx.compose.foundation.shape.CircleShape

import android.content.Context
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.cyclone.mobile.capture.*
import com.cyclone.mobile.runtime.background.WorkspaceTaskUi
import com.cyclone.mobile.secrets.SecretsCardRuntime
import com.cyclone.mobile.ui.CycloneIcons
import com.cyclone.mobile.ui.overlay.cy.*
import com.cyclone.mobile.ui.overlay.tracefield.TraceFieldCaptureGate
import com.cyclone.mobile.ui.overlay.water.*
import com.cyclone.mobile.ui.v32.ask.*
import com.kyant.backdrop.backdrops.*

/** The same source, shader and density cut as the expanded card; only the size/silhouette changes. Inside Cyclone the
 * page supplies its own backdrop; over other apps the overlay supplies GlassSource's memory-only picture of the app
 * below, or nothing (a window that refuses capture, Lite, Classic) and Android's window blur shows instead. */
@Composable internal fun GlassTaskMini(decor:WaterDecor?,route:WaterRoute,cut:WaterCut,
    cy:Boolean,paused:Boolean,quiet:Boolean,enabled:Boolean,onExpand:()->Unit,
    idle:Boolean=false,openLabel:String=if(idle)"Expand Ask Cyclone" else "Open the task",control:@Composable (WaterDecor?)->Unit){
    val source=decor.takeIf{route==WaterRoute.OWNED}
    val rear=if(source!=null&&!cut.liquid)rememberLayerBackdrop()else null
    val inlay=rear?.let{ remember(it){WaterDecor(it,false)} }
    val shape=remember(cut){waterOutline(cut)}
    // No owned source (over other apps): Android's window blur sits behind the pill and the smoke thins over it.
    val blur=if(source==null&&route==WaterRoute.SMOKED)com.cyclone.mobile.ui.overlay.glass.rememberBlurPanel(cut.trim.dp) else null
    Box(Modifier.then(blur?.modifier?:Modifier).clip(shape)){
        Spacer(waterShell(Modifier.matchParentSize().then(if(rear!=null)Modifier.layerBackdrop(rear)else Modifier),
            source,cut,night=true,opaque=route==WaterRoute.OPAQUE,lift=blur?.lift?:{0f},readEnd=118f,paused=true,dockPop=true,
            working=true,still=quiet||paused||!enabled||idle))
        Row(Modifier.padding(horizontal=7.dp,vertical=4.dp),verticalAlignment=Alignment.CenterVertically,
            horizontalArrangement=Arrangement.spacedBy(3.dp)){
            Box(Modifier.size(48.dp).clip(CircleShape).dockFocus().clickable(enabled=enabled,role=Role.Button,onClick=onExpand)
                .semantics{contentDescription=openLabel},contentAlignment=Alignment.Center){
                if(cy)Cy(if(idle)CyMood.IDLE else if(paused)CyMood.PAUSE else CyMood.WORK,26.dp,
                    hands=false,still=quiet||route==WaterRoute.OPAQUE,coolAccent=Color.White,fused=true)
                else Icon(androidx.compose.ui.res.painterResource(com.cyclone.mobile.R.drawable.ic_cyclone_status),null,
                    Modifier.size(24.dp),tint=Color.White)
            }
            control(inlay)
        }
    }
}
internal fun glassIdleEligible(t:WorkspaceTaskUi?,mind:Boolean,foreground:OverlayChromeState,busy:Boolean,
    owner:Boolean,ime:Boolean,attachment:Boolean,draft:String,listening:Boolean)= t==null && !mind &&
    foreground==OverlayChromeState.IDLE && !busy&&!owner&&!ime&&!attachment&&draft.isBlank()&&!listening
internal fun glassIdleCanAct(context:Context):Boolean{
    val locked=context.getSystemService(android.app.KeyguardManager::class.java)?.isDeviceLocked ?:true
    return !locked&&!OverlayGesturePassthrough.injectedRecently() && !OverlayExternalInteraction.active.value &&
        !TraceFieldCaptureGate.exclusion.value.held && SecretsCardRuntime.state.value?.visible!=true &&
        LiveCaptureSessionManager.state.value.phase==ScreenSharePhase.OFF && OverlayChromeRuntime.gateWait()!=OverlayChromeRuntime.GateWait.PENDING
}
@Composable internal fun glassIdleSurfaceClear():Boolean{
    val s by SecretsCardRuntime.state.collectAsState();val pick by OverlayExternalInteraction.active.collectAsState()
    val cap by TraceFieldCaptureGate.exclusion.collectAsState();val share by LiveCaptureSessionManager.state.collectAsState()
    val life by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    return LocalWindowInfo.current.isWindowFocused && life.isAtLeast(Lifecycle.State.RESUMED)&& !pick&&
        !cap.held&&s?.visible!=true&&share.phase==ScreenSharePhase.OFF&&WindowInsets.ime.getBottom(LocalDensity.current)==0
}
@Composable internal fun GlassIdleMini(onExpand:()->Unit,onVoice:()->Unit){
    val decor=LocalWaterDecor.current;val access=waterAccess();val cy by CyLook.enabled.collectAsState()
    val route=WaterPolicy.choose(true,true,decor!=null,!OverlayLite.active&&LocalGlassQuality.current==GlassQuality.FULL,access.noMotion,access.extendedContrast)
    Box(Modifier.fillMaxWidth().padding(bottom=8.dp).windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.mandatorySystemGestures).only(WindowInsetsSides.Bottom)),contentAlignment=Alignment.Center){
        GlassTaskMini(decor,route,LocalWaterCut.current,cy,false,true,true,onExpand,idle=true){inlay->
            Box(Modifier.size(48.dp).clip(CircleShape).dockFocus().clickable(role=Role.Button,onClick=onVoice).semantics{contentDescription="Dictate a request"},contentAlignment=Alignment.Center){
                DockControlWell(inlay, still = true);Icon(CycloneIcons.Mic,null,Modifier.size(20.dp),tint=Color.White)
            }
        }
    }
}

/** A labelled static material preview: no listener, task, sensor, screenshot, account or permissions. */
@Composable internal fun WorkingMaterialSample(choice:WaterChoice){
    val owned=rememberLayerBackdrop();val shape=RoundedCornerShape(22.dp)
    val access=waterAccess();val route=WaterPolicy.choose(choice==WaterChoice.WATER,true,true,
        !OverlayLite.active&&LocalGlassQuality.current==GlassQuality.FULL,access.noMotion,access.extendedContrast)
    Box(Modifier.fillMaxWidth().height(100.dp).clip(shape).clearAndSetSemantics{contentDescription=choice.label+" material sample. No task is running."}){
        Canvas(Modifier.matchParentSize().layerBackdrop(owned)){
            drawRect(Brush.linearGradient(listOf(Color(0xff172332),Color(0xff426f89),Color(0xffc9d8de)),Offset.Zero,Offset(size.width,size.height)))
            drawLine(Color(0xff9ecbea),Offset(-.04f*size.width,.92f*size.height),Offset(1.05f*size.width,.19f*size.height),size.height*.21f)
        }
        val cut=LocalWaterCut.current;val skin=if(route==WaterRoute.ORIGINAL)Modifier.background(Color(0xeb252d34),shape)
            else waterShell(Modifier,if(route==WaterRoute.OWNED)WaterDecor(owned,false)else null,cut,night=true,
                opaque=route==WaterRoute.OPAQUE,readEnd=260f,paused=true,dockPop=true,working=true)
        Box(Modifier.align(Alignment.Center).fillMaxWidth(.82f).height(66.dp).then(skin),contentAlignment=Alignment.Center){
            Text("Material preview",color=Color.White,style=MaterialTheme.typography.titleMedium)
        }
    }
}

/** The round face under a Glass control (pause, voice, the idle mic). With Liquid Glass it is the Ask bar's Send face:
 * 46dp, a faint radial lens and the directional rim whose bright arc follows the phone's tilt ([litRim] / GlassLight),
 * so Add, Voice, Send, Pause and the dock mic share one face. The previous cut keeps its 36dp refracted recess.
 * Decoration only: no hit region, motion or semantics of its own. */
@Composable internal fun DockControlWell(field:WaterDecor?,modifier:Modifier=Modifier, still: Boolean = false) {
    if (LocalWaterCut.current.liquid) {
        // Keep the 46dp Send face and directional arcs. An ink-safe cobalt well sets it into the glass.
        com.cyclone.mobile.ui.overlay.glass.AskSendFace(
            modifier.background(Color(0x41335cd8), CircleShape),
            still = still,
        )
    }
    else Spacer(waterRecess(Modifier.size(36.dp).then(modifier),field,round=true))
}

internal class AskControlField(val route:WaterRoute,val decor:WaterDecor?,val rear:LayerBackdrop?,
                              val inlay:WaterDecor?,val quiet:Boolean,val meter:DockInkMeter?)

/** Bake only the owner's finished sheet into a separate rear layer before drawing icons or text.
 * Outside Cyclone there is no image layer at all: controls use the dock's same static no-source cut. */
@Composable internal fun rememberAskControlField(owned:Boolean):AskControlField {
    val decor=if(owned)LocalWaterDecor.current else null
    val access=waterAccess()
    val route=WaterPolicy.choose(true,true,decor!=null,
        !OverlayLite.active && LocalGlassQuality.current==GlassQuality.FULL,access.noMotion,access.extendedContrast)
    val source=decor.takeIf{route==WaterRoute.OWNED}
    val rear=if(source==null)null else rememberLayerBackdrop()
    return remember(route,source,rear){AskControlField(route,source,rear,rear?.let{WaterDecor(it,false)},route==WaterRoute.OPAQUE,source?.let{DockInkMeter()})}
}

/** Decoration only. The existing editor and all actual actions remain above this layer. */
@Composable internal fun AskWaterShell(owned:Boolean,modifier:Modifier=Modifier,field:AskControlField=rememberAskControlField(owned)) {
    val panel=if(!owned && field.route==WaterRoute.SMOKED)com.cyclone.mobile.ui.overlay.glass.rememberBlurPanel(LocalWaterCut.current.trim.dp) else null
    val blur=panel?.modifier?:Modifier
    val blurLift=panel?.lift?:{0f}
    val rear=field.rear
    val meter=field.meter
    val origin=if(meter==null)Modifier else Modifier.onGloballyPositioned {p->val a=p.positionInRoot();if(meter.origin!=a)meter.origin=a}
    val coat=modifier.then(origin).then(if(rear==null)Modifier else Modifier.layerBackdrop(rear)).then(blur)
    Spacer(waterShell(coat,field.decor,LocalWaterCut.current,night=true,
        opaque=field.route==WaterRoute.OPAQUE,lift=blurLift,readEnd=300f,paused=true,dockPop=true,meter=meter))
}
