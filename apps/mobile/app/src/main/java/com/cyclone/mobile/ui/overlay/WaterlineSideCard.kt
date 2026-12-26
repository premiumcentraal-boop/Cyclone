package com.cyclone.mobile.ui.overlay

import android.os.SystemClock
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.drawscope.Stroke
import com.cyclone.mobile.ui.v32.CycloneTypography
import com.cyclone.mobile.ui.v32.CycloneSpacing
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import com.cyclone.mobile.mind.mission.MindMissions
import com.cyclone.mobile.owner.*
import com.cyclone.mobile.runtime.background.*
import com.cyclone.mobile.task.*
import com.cyclone.mobile.ui.CycloneIcons
import com.cyclone.mobile.ui.overlay.cy.*
import com.cyclone.mobile.ui.overlay.water.*
import com.cyclone.mobile.ui.overlay.glass.*
import com.cyclone.mobile.ui.v32.SignatureGlyph
import com.cyclone.mobile.ui.v32.SignatureIcon
import com.cyclone.mobile.ui.v32.SignatureInk

// Existing Alpha 5 Aurora chroma and ASK_COBALT glass optics, not the overlay's legacy teal.
private val azure=Color(0xff4a8dff)
private val sky=GlassPalette.ASK_COBALT.glow
private val bright=GlassPalette.ASK_COBALT.rim
private val low=Color(0xffacb9cc)

/** Home / Ask owner adapter. Recheck live identity and eligibility even if the pointer outlives a recompose.
 * No global stop, approval, resume-after-secret, direct engine control or override switch. */
@Composable internal fun ActiveSideCard(t:WorkspaceTaskUi,r:SideRoute,folded:Boolean,onFold:()->Unit,
                                        diversion:PlanDiversion?=null,overlay:Boolean=false,current:()->Boolean={true}){
    val context=LocalContext.current
    // Over other apps the card reads a mission's change of plan itself, so it stays inside the card (never a panel).
    val live by MindMissions.live.collectAsState()
    val shownDiversion=diversion?:if(overlay)live?.takeIf{t.taskId=="mission-${it.id}"}?.let(PlanDiversion::of) else null
    SideCard(t,r,folded,onFold,shownDiversion,overlay,current){cmd,explicit->
        if(OverlayGesturePassthrough.injectedRecently()||!current())return@SideCard false
        val task=WorkspaceTasks.state.value?.takeIf{it.taskId==r.task}
            ?:MindMissions.behindTasks.value.firstOrNull{it.taskId==r.task}?:return@SideCard false
        val req=if(TaskEngines.of(task)==TaskEngine.MIND)MindMissions.inbox.openFor(task.taskId.removePrefix(TaskEngines.MIND_TASK_PREFIX)) else null
        val pendingGate=OverlayChromeRuntime.gateWait()==OverlayChromeRuntime.GateWait.PENDING
        val latest=if(pendingGate)null else SideRoutes.from(task,OwnerMoments.project(task,req,gatePending=false))
        if(!SideRoutes.permits(r,latest,cmd,explicit))false else TaskCommands.send(context,r.task,cmd).handled
    }
}

/** Only one responsive form is ever mounted. The tiny Cy face is the only reopen target. */
@Composable internal fun SideCard(t:WorkspaceTaskUi,r:SideRoute,folded:Boolean,onFold:()->Unit,
                                  diversion:PlanDiversion?,overlay:Boolean=false,current:()->Boolean={true},
                                  send:(TaskCommand,Boolean)->Boolean){
    val cy by CyLook.enabled.collectAsState()
    val quiet=rememberReducedMotion()||OverlayLite.active
    // Over other apps the overlay window never takes focus (the app below keeps it); its own boundary checks stand in.
    val focus=LocalWindowInfo.current.isWindowFocused||overlay
    val owner=LocalLifecycleOwner.current
    val lifecycleState by owner.lifecycle.currentStateAsState()
    var incarnation by remember(r,folded,focus){mutableIntStateOf(0)}
    DisposableEffect(owner){val ob=LifecycleEventObserver{_,e->if(e==Lifecycle.Event.ON_PAUSE||e==Lifecycle.Event.ON_STOP)incarnation++}
        owner.lifecycle.addObserver(ob);onDispose{owner.lifecycle.removeObserver(ob)}}
    var held by remember(r,folded,focus,incarnation){mutableStateOf(false)}
    val density=androidx.compose.ui.platform.LocalDensity.current
    val ime=WindowInsets.ime.getBottom(density)>0
    val picker by OverlayExternalInteraction.active.collectAsState()
    val secret by com.cyclone.mobile.secrets.SecretsCardRuntime.state.collectAsState()
    val overlay by OverlayChromeRuntime.activity.collectAsState()
    val capture by com.cyclone.mobile.ui.overlay.tracefield.TraceFieldCaptureGate.exclusion.collectAsState()
    val share by com.cyclone.mobile.capture.LiveCaptureSessionManager.state.collectAsState()
    val disclose=!ime&&!picker&&secret?.visible!=true&&overlay!=OverlayChromeState.GATE&&!capture.held&&
        share.phase==com.cyclone.mobile.capture.ScreenSharePhase.OFF
    val allowed={disclose && !com.cyclone.mobile.ui.overlay.tracefield.TraceFieldCaptureGate.exclusion.value.held &&
        com.cyclone.mobile.capture.LiveCaptureSessionManager.state.value.phase==com.cyclone.mobile.capture.ScreenSharePhase.OFF && focus && owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
        !OverlayGesturePassthrough.injectedRecently() && !OverlayExternalInteraction.active.value &&
        com.cyclone.mobile.secrets.SecretsCardRuntime.state.value?.visible!=true &&
        OverlayChromeRuntime.gateWait()!=OverlayChromeRuntime.GateWait.PENDING && current()}
    val enabled=disclose&&focus&&lifecycleState.isAtLeast(Lifecycle.State.RESUMED)
    val config=androidx.compose.ui.platform.LocalConfiguration.current
    val id=listOf(r,folded,focus,incarnation,disclose,config.orientation,config.screenWidthDp,config.screenHeightDp)
    val radius=OverlayStackGeometry.CARD_RADIUS_DP.dp
    val selected=waterSelected();val access=if(selected)waterAccess()else WaterAccess()
    // The look follows the owner's choice and the card's structure only. A passing privacy moment (Cyclone's own
    // screenshot, a picker, the keyboard) withholds the owned texture and the controls, never swaps in Classic.
    val structural=diversion==null && !r.takeOver
    val eligible=disclose && structural
    val supplied=if(eligible&&selected)LocalWaterDecor.current else null
    val route=WaterPolicy.choose(selected,structural,supplied!=null,!OverlayLite.active&&com.cyclone.mobile.ui.v32.ask.LocalGlassQuality.current!=com.cyclone.mobile.ui.v32.ask.GlassQuality.LITE,access.noMotion,access.extendedContrast)
    val premium=route!=WaterRoute.ORIGINAL
    val decor=if(route==WaterRoute.OWNED)supplied else null
    val cut=LocalWaterCut.current
    if (folded && premium) {
        val still = quiet || access.noMotion || route == WaterRoute.OPAQUE || !enabled
        val cue = rememberDockHoldCue(id, !still && cut.liquid)
        Box(Modifier.fillMaxWidth(),contentAlignment=Alignment.Center){
            val talk=rememberRunTalk(r.task,r.paused)
            GlassTaskMini(decor,route,cut,cy,r.paused,still,enabled,{if(allowed())onFold()}) { inlay ->
                if(talk!=null)Mic(true,inlay,enabled,still,RunTalk.LABEL,RunTalk.DESCRIPTION){if(allowed())talk()}
                CommandPause(r,id,enabled,held,{held=it},inlay,
                    {if(allowed())send(r.tap,false)else false},{if(allowed())send(TaskCommand.Stop,true)else false},
                    still = still || r.paused, cue = cue)
            }
        }
        return
    }
    if(premium){
        val vocabulary = remember(t.app) { LedgerVocabulary(t.app) }
        val book = remember(t, r.paused, vocabulary) { LedgerProgress.read(t, r.paused, vocabulary) }
        DockWorkingPanel(book,r,id,enabled,allowed,cy,quiet||access.noMotion,cut,route,decor,held,{held=it},
            {if(allowed())send(r.tap,false)else false},{if(allowed())send(TaskCommand.Stop,true)else false},
            {if(allowed()){held=false;onFold()}}, capture.epoch)
        return
    }
    // The Glass path has its own projection. Never pay to format the Classic copy there.
    val snapshot=remember(t){TaskPresentationProjector.project(t)}
    val steps=OverlayGlassCopy.steps(snapshot.milestones)
    val rawNow=steps.lastOrNull{it.state==SemanticStepState.ACTIVE}?.label?:snapshot.currentMilestone?:t.message
    val active=OverlayGlassCopy.label(rawNow)
    val done=steps.filter{it.state==SemanticStepState.DONE}.takeLast(2)
    val lightSurface=false
    val bright=GlassPalette.ASK_COBALT.rim
    // The overlay's secondary ink: it stays readable where the blue glass is most see-through (over a white app).
    val low=GlassMuted
    val sky=GlassPalette.ASK_COBALT.glow
    val glass=rememberBlurPanel(radius)
    // Classic's run card is the one seen most over other apps: Cyclone blue, like the Ask bar (Glass keeps its veil).
    // A changed plan and a take-over keep the glass of the card they came from.
    val coat=if(selected)Modifier.fillMaxWidth().oneGlass(radius,glass)
        else Modifier.fillMaxWidth().then(glass.modifier).tiltGlass(radius,palette=hostGlassPalette(),lift=glass.lift)
    BoxWithConstraints(coat){
        // A large-type reader should not get two-character line breaks beside Cy. At small widths
        // move the same avatar up beside the status, leaving the full interior width to real step text.
        val fsBody=androidx.compose.ui.platform.LocalDensity.current.fontScale
        val compactCopy=maxWidth < (if(fsBody>=1.3f)320 else 224).dp
        val inset=if(maxWidth<162.dp)8.dp else 18.dp
        Column(Modifier.fillMaxWidth().padding(start=inset,end=inset,top=6.dp,bottom=17.dp)){
            Box(Modifier.align(Alignment.CenterHorizontally).size(28.dp,3.dp).background(bright.copy(alpha=.20f),CircleShape))
            Spacer(Modifier.height(10.dp))
            BoxWithConstraints(Modifier.fillMaxWidth()){
              val fs=androidx.compose.ui.platform.LocalDensity.current.fontScale
              val stacked=compactCopy || maxWidth<(98+82*fs).dp
              val status=@Composable {
                Row(Modifier.background(if(premium) (if(lightSurface)Color(0xffe8f4ff)else Color(0xff192e46)).copy(alpha=.82f) else (if(r.paused)low else azure).copy(alpha=.13f),RoundedCornerShape(14.dp))
                     .padding(horizontal=10.dp,vertical=4.dp),verticalAlignment=Alignment.CenterVertically){
                    if(r.paused)Icon(CycloneIcons.Pause,null,Modifier.size(12.dp),tint=bright)
                    else Box(Modifier.size(6.dp).background(azure,CircleShape))
                    Spacer(Modifier.width(6.dp));Text(if(r.paused)"Paused" else "Working",color=if(r.paused)bright else if(selected)bright else sky,
                        fontSize=13.sp,lineHeight=16.sp,fontWeight=FontWeight.SemiBold)
                }
              }
              val rail=@Composable {
                Row(verticalAlignment=Alignment.CenterVertically){
                  SideButton(r,id,enabled=enabled,held=held,setHeld={held=it},water=premium,
                      tap={if(allowed())send(r.tap,false) else false},stop={if(allowed())send(TaskCommand.Stop,true) else false})
                  Spacer(Modifier.width(2.dp))
                  Box(Modifier.size(48.dp).clip(CircleShape).clickable(enabled=enabled,role=Role.Button,onClickLabel="Make smaller"){if(allowed()){held=false;onFold()}}
                    .semantics{contentDescription="Make smaller"},contentAlignment=Alignment.Center){
                    Box(Modifier.size(40.dp).background(if(premium) (if(lightSurface)Color(0xffe6f0ff) else Color(0xff1a273b)).copy(alpha=.90f) else Color.White.copy(alpha=.055f),CircleShape)
                        .border(.75.dp,bright.copy(alpha=.31f),CircleShape),contentAlignment=Alignment.Center){
                        Icon(CycloneIcons.KeyboardArrowDown,null,Modifier.size(21.dp),tint=bright)
                    }
                  }
                }
              }
              if(stacked)Column(Modifier.fillMaxWidth()){
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){status();Spacer(Modifier.weight(1f))
                  if(cy&&compactCopy)Cy(if(r.paused)CyMood.PAUSE else CyMood.WORK,22.dp,hands=false,still=quiet||route==WaterRoute.OPAQUE,coolAccent=azure,fused=premium)}
                Box(Modifier.fillMaxWidth(),contentAlignment=Alignment.CenterEnd){rail()}
              }
              else Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){status();Spacer(Modifier.weight(1f));rail()}
            }
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment=Alignment.CenterVertically){
                    if(cy && !compactCopy){Cy(if(r.paused)CyMood.PAUSE else CyMood.WORK,34.dp,still=quiet||route==WaterRoute.OPAQUE,coolAccent=azure,fused=premium);Spacer(Modifier.width(12.dp))}
                    Column(Modifier.weight(1f)){
                        Text(if(r.paused)"Work paused" else active,color=bright,fontSize=18.sp,lineHeight=23.sp,fontWeight=FontWeight.SemiBold,maxLines=3,overflow=TextOverflow.Ellipsis)
                        if(r.paused)Text(if(r.tap==TaskCommand.Unpause)"Tap Resume to continue." else t.interruption?.prompt?:t.message,color=low,fontSize=13.sp,lineHeight=18.sp,maxLines=4,overflow=TextOverflow.Ellipsis)
                        if(!r.paused&&diversion!=null)PlanDiversionBlock(diversion)
                        else if(!r.paused)done.forEach{item->
                            Row(Modifier.padding(top=4.dp),verticalAlignment=Alignment.CenterVertically){
                                Icon(CycloneIcons.Check,null,Modifier.size(14.dp),tint=sky);Spacer(Modifier.width(6.dp))
                                Text(OverlayGlassCopy.label(item.label),color=low,fontSize=13.sp,lineHeight=18.sp,maxLines=2,overflow=TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
                if(r.takeOver)Text("Take over",Modifier.clip(RoundedCornerShape(12.dp)).clickable(role=Role.Button){
                    if(allowed())send(TaskCommand.TakeOver,false)
                }.heightIn(min=48.dp).padding(horizontal=8.dp,vertical=12.dp),color=sky,fontSize=14.sp)
                // No footer labelled with an app/gesture. Draw a real progress value only when known.
                snapshot.progressFraction?.takeIf{it>0f}?.let{f->
                    Spacer(Modifier.height(12.dp))
                    Canvas(Modifier.fillMaxWidth().padding(horizontal=1.dp).height(1.5.dp)){
                        drawLine(bright.copy(alpha=.12f),Offset(0f,center.y),Offset(size.width,center.y),size.height)
                        drawLine(azure,Offset(0f,center.y),Offset(size.width*f.coerceIn(0f,1f),center.y),size.height,StrokeCap.Round)
                    }
                }
        }
    }
}

private val studioAction=Regex("^(?:checking|browsing|opening|searching|working in|task in|looking in)\\s+(.+)$",RegexOption.IGNORE_CASE)
private val redundantPause=setOf("your task is paused","work paused","paused","task paused")
/** Only existing consumer-safe projection and already-published step text. Do not copy raw goals into an overlay. */
internal fun studioLines(projected:String,rawStep:String,paused:Boolean,reason:String?):Pair<String,String?>{
    fun normalized(s:String)=s.trim().trimEnd('.').lowercase()
    val title=projected.trim().ifBlank{rawStep};val step=rawStep.trim()
    val first=studioAction.matchEntire(normalized(title))?.groupValues?.getOrNull(1)
    val next=studioAction.matchEntire(normalized(step))?.groupValues?.getOrNull(1)
    val repeats=normalized(title)==normalized(step)||(first!=null && first==next)
    val meaningful=reason?.trim()?.takeIf{it.isNotBlank()&&normalized(it) !in redundantPause}
    if(paused)return (if(repeats&&step.isNotBlank())step else title) to meaningful?.takeIf{normalized(it)!=normalized(title)&&normalized(it)!=normalized(step)}
    if(repeats)return step.ifBlank{title} to null
    return title to step.takeIf{it.isNotBlank()&&normalized(it)!="working"}
}
/** Actual first-party type measures, not screen pixels or a read of external content. */
@Composable internal fun studioReadingEnd(title:String,detail:String?,head:TextStyle,body:TextStyle,w:Float,left:Float):Float{
    val m=rememberTextMeasurer();val den=androidx.compose.ui.platform.LocalDensity.current
    return remember(title,detail,head,body,w,left,m,den.density,den.fontScale){
      val room=(w-left-12f).coerceAtLeast(1f);val maxPx=(room*den.density).toInt().coerceAtLeast(1)
      fun span(t:String,s:TextStyle):Float{val l=m.measure(t,style=s,constraints=androidx.compose.ui.unit.Constraints(maxWidth=maxPx))
         return (0 until l.lineCount).maxOfOrNull{k->kotlin.math.abs(l.getLineRight(k)-l.getLineLeft(k))/den.density}?:0f}
      left+maxOf(span(title,head),detail?.let{span(it,body)}?:0f)+5f
    }
}
/** Bound the *shared* reading volume to the real, typed lines. Never measure external screen pixels. */
@Composable internal fun ledgerReadingEnd(book:LedgerRead,activeStyle:TextStyle,bodyStyle:TextStyle,w:Float,left:Float):Float {
    val m=rememberTextMeasurer();val den=androidx.compose.ui.platform.LocalDensity.current
    return remember(book,activeStyle,bodyStyle,w,left,m,den.density,den.fontScale){
        val lead=left+24f;val limit=((w-lead-15f).coerceAtLeast(1f)*den.density).toInt().coerceAtLeast(1)
        val span=book.rows.maxOfOrNull {row->
            val t=if(row.role==LedgerRole.NEXT)"Next · "+row.label else row.label
            val l=m.measure(t,style=if(row.role==LedgerRole.CURRENT)activeStyle else bodyStyle,constraints=androidx.compose.ui.unit.Constraints(maxWidth=limit))
            (0 until l.lineCount).maxOfOrNull{k->kotlin.math.abs(l.getLineRight(k)-l.getLineLeft(k))/den.density}?:0f
        }?:0f
        (lead+span+7f).coerceAtMost(w-8f)
    }
}
/** Two real 48 dp targets; a shared optical recess is decorative and never changes hit-testing. */
@Composable private fun StudioRail(r:SideRoute,id:Any?,enabled:Boolean,held:Boolean,setHeld:(Boolean)->Unit,
    ink:Color,inlaid:Boolean,src:WaterDecor?,tap:()->Boolean,stop:()->Boolean,fold:()->Unit){
    val label=if(r.paused)"Resume task"else "Pause task"
    val keyboard=LocalInputModeManager.current.inputMode==InputMode.Keyboard
    var pFocus by remember{mutableStateOf(false)};var fFocus by remember{mutableStateOf(false)}
    @Composable fun Cell(focus:Boolean,mod:Modifier,mark:@Composable ()->Unit){
        val s=RoundedCornerShape(14.dp);Box(mod.size(48.dp).clip(s).then(if(focus&&keyboard)Modifier.drawBehind{drawLine(ink,Offset(center.x-6.dp.toPx(),size.height-5.dp.toPx()),Offset(center.x+6.dp.toPx(),size.height-5.dp.toPx()),1.2.dp.toPx(),StrokeCap.Round)}else Modifier),contentAlignment=Alignment.Center){mark()}
    }
    Box(Modifier.width(96.dp).height(48.dp)){
       if(inlaid)Box(waterRecess(Modifier.align(Alignment.Center).size(88.dp,29.dp),src))
       Row(Modifier.fillMaxSize(),verticalAlignment=Alignment.CenterVertically){
          Cell(pFocus,Modifier.onFocusChanged{pFocus=it.isFocused}.then(intentTarget(id,enabled,label,
             (if(r.paused)"Paused"else "Working")+". Hold, then release to stop.",setHeld,tap,stop))){
             Canvas(Modifier.size(20.dp)){val u=size.width/20f;val c=ink
               if(held)drawRoundRect(c,Offset(4.3f*u,4.3f*u),androidx.compose.ui.geometry.Size(11.4f*u,11.4f*u),androidx.compose.ui.geometry.CornerRadius(2f*u))
               else if(r.paused){val p=Path().apply{moveTo(6*u,2.7f*u);quadraticBezierTo(5*u,2.3f*u,5*u,4*u);lineTo(5*u,16*u)
                 quadraticBezierTo(5*u,17.4f*u,6.6f*u,16.9f*u);lineTo(16*u,11*u);quadraticBezierTo(17.5f*u,10*u,16*u,9*u);close()};drawPath(p,c)}
               else for(x in listOf(6.6f,13.4f))drawLine(c,Offset(x*u,3.8f*u),Offset(x*u,16.2f*u),2.6f*u,StrokeCap.Round)
             }
          }
          Cell(fFocus,Modifier.onFocusChanged{fFocus=it.isFocused}.clickable(enabled=enabled,role=Role.Button,onClickLabel="Make smaller",onClick=fold)
              .semantics{contentDescription="Make smaller"}){
             Canvas(Modifier.size(20.dp)){val u=size.width/20f;val p=Path().apply{moveTo(4*u,7.3f*u);lineTo(10*u,13*u);lineTo(16*u,7.3f*u)}
               drawPath(p,ink,style=Stroke(1.96f*u,cap=StrokeCap.Round,join=StrokeJoin.Round))}
          }
       }
    }
}

/** One command, on release only. A pointer crossing slop, cancellation, route replacement or second contact wins over intent. */
@Composable internal fun intentTarget(identity:Any?,enabled:Boolean,label:String,desc:String,setHeld:(Boolean)->Unit,
                                      tap:()->Boolean,stop:()->Boolean,feedback: DockHoldCue? = null):Modifier {
    val currentFeedback by rememberUpdatedState(feedback)
    val doTap by rememberUpdatedState(tap);val doStop by rememberUpdatedState(stop);val setHint by rememberUpdatedState(setHeld)
    return Modifier.pointerInput(identity,enabled){
        if(!enabled)return@pointerInput
        try{awaitEachGesture{
            val down=awaitFirstDown(requireUnconsumed=true);val origin=down.position;val id=down.id;val stamp=down.uptimeMillis
            val press=SidePress(stamp);down.consume();var armed=false;var finished=false
            // A one-way visual observer. It receives a timestamp, never a pointer, command or callback.
            val visual = currentFeedback
            try{
                visual?.begin(stamp)
                while(!finished){
                    val wait= (SidePress.HOLD_MS-(SystemClock.uptimeMillis()-stamp)).coerceAtLeast(1L)
                    val event=if(armed)awaitPointerEvent() else withTimeoutOrNull(wait){awaitPointerEvent()}
                    if(event==null){armed=true;visual?.clear();setHint(true);continue}
                    val change=event.changes.singleOrNull()
                    if(change==null||!press.track(change.position.x>=0&&change.position.y>=0&&change.position.x<size.width&&change.position.y<size.height,
                         (change.position-origin).getDistance()<=viewConfiguration.touchSlop,change.id==id,change.isConsumed)){
                        press.cancel();finished=true;continue
                    }
                    if(!change.pressed){
                        change.consume();finished=true
                        when(press.release(change.uptimeMillis)){SideRelease.TAP->doTap();SideRelease.STOP->doStop();else->Unit}
                    }
                }
            }finally{press.cancel();visual?.clear();setHint(false)}
        }}finally{setHint(false)}
    }.onKeyEvent{ev-> if(enabled&&ev.type==KeyEventType.KeyUp&&ev.key in listOf(Key.Enter,Key.NumPadEnter,Key.DirectionCenter,Key.Spacebar))doTap() else false}
        .focusable(enabled=enabled).semantics{
            role=Role.Button;contentDescription=label;stateDescription=desc
            if(enabled){onClick(label){doTap()};customActions=listOf(CustomAccessibilityAction("Stop request"){doStop()})}
            else disabled()
        }
}
@Composable private fun SideButton(route:SideRoute,identity:Any?,enabled:Boolean,held:Boolean,setHeld:(Boolean)->Unit,water:Boolean=false,
                                  tap:()->Boolean,stop:()->Boolean){
    val label=if(route.paused)"Resume task" else "Pause task"
    Box(Modifier.size(48.dp).clip(CircleShape).then(intentTarget(identity,enabled,label,(if(route.paused)"Paused" else "Working")+". Hold, then release to stop.",setHeld,tap,stop)),
        contentAlignment=Alignment.Center){
        val luminous=if(held).46f else .24f
        Box(Modifier.size(40.dp).background(Brush.linearGradient(if(water) listOf(Color(0xff498ce2),Color(0xff28569a),Color(0xff19345f)) else listOf(azure.copy(alpha=luminous),Color(0xff1a2e47))),CircleShape)
          .border(1.dp,sky.copy(alpha=if(held).9f else .58f),CircleShape),contentAlignment=Alignment.Center){
            if(held)Box(Modifier.size(13.dp).background(bright,RoundedCornerShape(2.dp))) else Canvas(Modifier.size(20.dp)){
                val u=size.width/20f;val c=bright
                if(route.paused){val p=Path().apply{moveTo(6*u,2.8f*u);quadraticBezierTo(5*u,2.1f*u,5*u,4*u)
                    lineTo(5*u,16*u);quadraticBezierTo(5*u,17.8f*u,6.6f*u,17*u);lineTo(16.1f*u,11*u)
                    quadraticBezierTo(17.6f*u,10*u,16.1f*u,9*u);close()};drawPath(p,c)}
                else for(x in listOf(6.6f,13.4f))drawLine(c,Offset(x*u,3.8f*u),Offset(x*u,16.2f*u),2.9f*u,StrokeCap.Round)
            }
        }
    }
}


/** Exact compact rest material/geometry. While held the content changes in-place, never growing or dragging
 * the target away from the contact. No second tap on ordinary Stop; protected screens retain their owners. */
@Composable internal fun CompactIntentButton(identity:Any?,paused:Boolean,enabled:Boolean,stillCurrent:()->Boolean,
                                              onPause:()->Unit,onStop:()->Unit,sideCommand:((Boolean)->Boolean)?=null,fullTarget:Boolean=sideCommand!=null){
    var held by remember(identity,paused,enabled){mutableStateOf(false)}
    val state=if(paused)"Paused" else "Working"
    val label=if(sideCommand!=null){if(paused)"Resume request" else "Pause request"}
        else if(paused)"Resume request. Hold then release to stop" else "Pause request. Hold then release to stop"
    fun valid()=enabled && stillCurrent() && !OverlayGesturePassthrough.injectedRecently()
    val press=intentTarget(identity to paused,enabled,label,if(sideCommand!=null)"$state. Hold, then release to stop." else state,{held=it},
        {if(!valid())false else sideCommand?.invoke(false)?:run{onPause();true}},
        {if(!valid())false else sideCommand?.invoke(true)?:run{onStop();true}})
    val art=Modifier.size(48.dp).clip(CircleShape)
        .background(Brush.radialGradient(listOf(Color.White.copy(alpha=.07f),Color.White.copy(alpha=.02f)))).litRim()
    val white=waterSelected()
    val face=@Composable {
        if(held)Box(Modifier.size(13.dp).background(if(white)Color.White else bright,RoundedCornerShape(2.dp)))
        else SignatureIcon(if(paused) SignatureGlyph.PLAY else SignatureGlyph.PAUSE,color=if(white)Color.White else SignatureInk)
    }
    // Preserve the original silhouette. The side and opt-in external forms reclaim gap for a full 48dp hit target.
    if(!fullTarget)Box(art.then(press),contentAlignment=Alignment.Center){face()}
    else Box(Modifier.size(48.dp).clip(CircleShape).then(press),contentAlignment=Alignment.Center){
        Box(art,contentAlignment=Alignment.Center){face()}
    }
}
