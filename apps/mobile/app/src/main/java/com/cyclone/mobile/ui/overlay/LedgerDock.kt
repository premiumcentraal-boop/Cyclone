package com.cyclone.mobile.ui.overlay

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import com.cyclone.mobile.ui.CycloneIcons
import com.cyclone.mobile.ui.overlay.cy.*
import com.cyclone.mobile.ui.overlay.water.*
import com.cyclone.mobile.ui.v32.CycloneTypography
import com.kyant.backdrop.backdrops.*

internal val LocalDockNotePort=staticCompositionLocalOf<DockNotePort?>{null}
internal enum class DockArrangement { MARGIN, FOCUS }
internal val LocalDockArrangement=staticCompositionLocalOf{DockArrangement.FOCUS}
private val ink=Color.White
private fun glyph(label:String):ImageVector {
    val s=label.lowercase()
    return when{
        "availability" in s || "calendar" in s || "appointment" in s || "meeting" in s -> CycloneIcons.CalendarMonth
        "time" in s || "schedule" in s -> CycloneIcons.Clock
        "opened" in s || s=="app" || " app " in s -> CycloneIcons.Apps
        "field" in s||"note" in s||"text" in s->CycloneIcons.EditNote
        "mail" in s||"message" in s->CycloneIcons.Mail
        "search" in s||"find" in s||"check" in s->CycloneIcons.Search
        "document" in s||"file" in s->CycloneIcons.FileDescription
        "pause" in s->CycloneIcons.Pause
        else->CycloneIcons.Progress
    }
}

/** No persistent outline. The keyboard cursor is always visible, even against a very bright page. */
@Composable
internal fun Modifier.dockFocus(): Modifier {
    var focused by remember { mutableStateOf(false) }
    val keyboard = LocalInputModeManager.current.inputMode == InputMode.Keyboard
    val target = onFocusChanged { focused = it.isFocused }
    if (!keyboard || !focused) return target
    return target.drawWithCache {
        val width = 2.dp.toPx()
        val r = size.minDimension / 2f - width
        val stroke = Stroke(width)
        onDrawWithContent {
            drawContent()
            drawCircle(ink, r, style = stroke)
        }
    }
}

/** Pull-or-tap only this 48dp printed grip, never the task text, list, OS edge, voice or Pause. */
@Composable private fun Grip(id:Any?,enabled:Boolean,onFold:()->Unit) {
    val action by rememberUpdatedState(onFold)
    val d=LocalDensity.current
    var focused by remember { mutableStateOf(false) }
    val cursor = focused && LocalInputModeManager.current.inputMode == InputMode.Keyboard
    val target=Modifier.size(64.dp,48.dp).onFocusChanged { focused = it.isFocused }.pointerInput(id,enabled,d.density){
        if(!enabled)return@pointerInput
        awaitEachGesture{
            val down=awaitFirstDown();val origin=down.position;val key=down.id;down.consume()
            val pull=DockPull(viewConfiguration.touchSlop,32.dp.toPx());var end=false
            try{while(!end){
                val event=awaitPointerEvent();val ch=event.changes.singleOrNull()
                if(ch==null||ch.id!=key){pull.cancel();break}
                val delta=ch.position-origin
                if(!pull.sample(delta.x,delta.y,true,ch.isConsumed)){break}
                if(!ch.pressed){ch.consume();end=true;if(pull.release(delta.x,delta.y))action()}
                else if(delta.y>viewConfiguration.touchSlop)ch.consume()
            }}finally{pull.cancel()}
        }
    }.onKeyEvent{e->if(enabled&&e.type==KeyEventType.KeyUp&&e.key in listOf(Key.Spacebar,Key.Enter,Key.NumPadEnter,Key.DirectionCenter)){action();true}else false}
        .focusable(enabled).semantics{role=Role.Button;contentDescription="Make smaller"
            if(enabled)onClick("Make smaller"){action();true}else disabled()}
    Box(target,contentAlignment=Alignment.TopCenter){
        // A sheet grip, printed into its upper header; never overlaps or replaces Android navigation.
        // The grip itself becomes the keyboard cursor. A second underline looked like an equals sign.
        val w = if (cursor) 54.dp else 40.dp
        val h = if (cursor) 6.dp else 3.dp
        Box(Modifier.offset(y = if (cursor) 1.dp else 2.dp).size(w, h).printedInk(6)
            .background(if (cursor) ink else Color(0xe0e1e9fa), CircleShape))
    }
}
@Composable private fun Character(cy:Boolean,paused:Boolean,still:Boolean,wave:(()->Float)?) {
    val gesture = if (wave == null || still || paused) Modifier else Modifier.graphicsLayer {
        val dip = DockMotion.dip(wave())
        scaleX = 1f + .045f * dip
        scaleY = 1f - .085f * dip
        translationY = 2.dp.toPx() * dip
    }
    Box(Modifier.size(50.dp,32.dp).printedInk(3),contentAlignment=Alignment.Center){
        if(cy)Cy(if(paused)CyMood.PAUSE else CyMood.WORK,25.dp,gesture,hands=true,still=still,coolAccent=ink,fused=true)
        else Icon(androidx.compose.ui.res.painterResource(com.cyclone.mobile.R.drawable.ic_cyclone_status),null,Modifier.size(23.dp),tint=ink)
    }
}
@Composable
private fun Step(row: LedgerRow, modifier: Modifier = Modifier, center: Boolean = false) {
    val now = row.role == LedgerRole.CURRENT || row.role == LedgerRole.PAUSED
    val role = when (row.role) {
        LedgerRole.CURRENT -> "Current step"
        LedgerRole.VERIFIED -> "Verified"
        LedgerRole.NEXT -> "Upcoming"
        LedgerRole.PAUSED -> "Paused"
    }
    val icon = remember(row) {
        when (row.role) {
            LedgerRole.VERIFIED -> CycloneIcons.CheckCircle
            LedgerRole.NEXT -> CycloneIcons.Clock
            else -> glyph(row.label)
        }
    }
    val style = if (now) CycloneTypography.titleMedium.copy(
        fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-.2).sp,
    ) else CycloneTypography.bodySmall.copy(
        fontSize = 13.sp, lineHeight = 17.sp, fontWeight = FontWeight.Medium, letterSpacing = .02.sp,
    )
    val label = if (row.role == LedgerRole.NEXT) "Next: " + row.label else row.label
    val color = if (now) ink else ink.copy(alpha = .85f)
    val scale = LocalDensity.current.fontScale
    val lines = when {
        now && scale >= 1.65f -> 4
        (now && scale >= 1.35f) || scale >= 1.65f -> 3
        now || scale >= 1.25f -> 2
        else -> 1
    }
    val slot = when (row.role) { LedgerRole.VERIFIED -> 1; LedgerRole.NEXT -> 2; else -> 0 }
    Row(
        modifier.clearAndSetSemantics {
            contentDescription = if (row.label == role) role else "$role: " + row.label
            if (now) liveRegion = LiveRegionMode.Polite
        },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = if (center) Arrangement.Center else Arrangement.Start,
    ) {
        Icon(icon, null, Modifier.size(if (now) 20.dp else 16.dp), tint = color)
        Spacer(Modifier.width(if (now) 8.dp else 5.dp))
        Text(
            label, style = style, color = color,
            maxLines = lines,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false).printedInk(slot),
        )
    }
}

/**
 * B2's present stays centred. Checks and plans read as supporting evidence, never as two equal
 * fixed-width buckets. A second line is cheaper than truncating an entire next step.
 */
@Composable
private fun FocusDock(
    checked: LedgerRow?,
    main: LedgerRow?,
    after: LedgerRow?,
    hasVoice: Boolean,
    face: @Composable () -> Unit,
    grip: @Composable () -> Unit,
    pause: @Composable () -> Unit,
    mic: @Composable () -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(50.dp), contentAlignment = Alignment.Center) { face() }
            Spacer(Modifier.weight(1f))
            grip()
            Spacer(Modifier.weight(1f))
            Box(Modifier.width(50.dp), contentAlignment = Alignment.Center) { pause() }
        }
        main?.let { Step(it, Modifier.fillMaxWidth().padding(horizontal = 8.dp), center = true) }
        if (checked != null || after != null || hasVoice) {
            Spacer(Modifier.height(3.dp))
            Row(
                Modifier.fillMaxWidth().heightIn(min = if (hasVoice) 48.dp else 37.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FlowRow(
                    Modifier.weight(1f).padding(start = 9.dp, end = if (hasVoice) 4.dp else 9.dp, top = 5.dp, bottom = 5.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    checked?.let { Step(it) }
                    after?.let { Step(it) }
                }
                if (hasVoice) Box(Modifier.width(50.dp), contentAlignment = Alignment.Center) { mic() }
            }
        } else {
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable internal fun CommandPause(
    r: SideRoute, id: Any?, enabled: Boolean, held: Boolean, setHeld: (Boolean) -> Unit, inlay: WaterDecor?,
    tap: () -> Boolean, stop: () -> Boolean, still: Boolean = true, cue: DockHoldCue? = null,
) {
    Box(Modifier.size(48.dp).dockFocus().then(intentTarget(id,enabled,if(r.paused)"Resume task"else "Pause task",
        (if(r.paused)"Paused"else "Working")+". Hold, then release to stop.",setHeld,tap,stop,cue)),contentAlignment=Alignment.Center){
        DockPauseFace(inlay, r.paused, held, still, cue)
    }
}

/** Both sizes use the same release-to-stop cue. Commands still belong to their original host. */
@Composable
internal fun DockPauseFace(inlay: WaterDecor?, paused: Boolean, held: Boolean, still: Boolean, cue: DockHoldCue?) {
    val signal = if (held) Modifier.background(Color(0xdebd1d37), CircleShape) else Modifier.holdArc(cue)
    DockControlWell(inlay, signal.printedInk(4), still = still || held)
    if (held) {
        Canvas(Modifier.size(13.dp)) {
            drawRoundRect(ink, cornerRadius = androidx.compose.ui.geometry.CornerRadius(2.dp.toPx()))
        }
    } else {
        Icon(if (paused) CycloneIcons.PlayArrow else CycloneIcons.Pause, null, Modifier.size(21.dp), tint = ink)
    }
}

@Composable private fun Mic(shown:Boolean,inlay:WaterDecor?,enabled:Boolean,still:Boolean,action:String="Add a voice note",
                            description:String="Add a voice note to this run",onClick:()->Unit){
    if(!shown)return
    Box(Modifier.size(48.dp).clip(CircleShape).dockFocus().clickable(enabled=enabled,role=Role.Button,onClickLabel=action,onClick=onClick)
        .semantics{contentDescription=description},contentAlignment=Alignment.Center){
        DockControlWell(inlay,Modifier.printedInk(5),still);Icon(CycloneIcons.Mic,null,Modifier.size(20.dp),tint=ink)
    }
}
@Composable private fun NoteAction(label:String,doIt:()->Unit) {
    Box(Modifier.heightIn(min=48.dp).clickable(role=Role.Button,onClick=doIt).padding(horizontal=10.dp),contentAlignment=Alignment.Center){
        Text(label,color=ink,style=CycloneTypography.labelLarge.copy(fontWeight=FontWeight.SemiBold))
    }
}
@Composable private fun NotePage(state:DockVoice,review:()->Unit,add:()->Unit,cancel:()->Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=5.dp).printedInk(7).semantics{liveRegion=LiveRegionMode.Polite}){
        val title=when(state){DockVoice.Listening->"Listening";is DockVoice.Review->"Review voice note";is DockVoice.Message->state.text;else->""}
        Text(title,color=ink,style=CycloneTypography.titleMedium)
        if(state==DockVoice.Listening)Text("Sample only · no microphone",color=ink,style=CycloneTypography.bodySmall)
        if(state is DockVoice.Review)Text(state.text,color=ink,style=CycloneTypography.bodyMedium)
        Row{if(state==DockVoice.Listening)NoteAction("Review",review)
            if(state is DockVoice.Review)NoteAction("Add to this run",add)
            NoteAction(if(state is DockVoice.Message)"Close"else "Cancel",cancel)}
    }
}

/** Opens the Ask bar to write a change for the running task; null where the card stands beside a bar already. */
internal val LocalWriteChange = androidx.compose.runtime.compositionLocalOf<(() -> Unit)?> { null }

@Composable internal fun DockWorkingPanel(book:LedgerRead,r:SideRoute,id:Any?,enabled:Boolean,allowed:()->Boolean,
    cy:Boolean,quiet:Boolean,cut:WaterCut,route:WaterRoute,decor:WaterDecor?,held:Boolean,setHeld:(Boolean)->Unit,
    tap:()->Boolean,stop:()->Boolean,fold:()->Unit,captureEpoch:Long) {
    val trial:DockNotePort?=null // No recorded notes: a spoken change goes through Live voice, which steers via Task Kit.
    var voice by remember(id,trial){mutableStateOf<DockVoice>(DockVoice.Quiet)}
    val talk=if(OverlayChromeRuntime.isAttached())({OverlayChromeRuntime.beginLiveVoice();Unit}) else null
    val cue = rememberDockHoldCue(id, enabled && cut.liquid && !quiet && route != WaterRoute.OPAQUE)
    val wave = rememberDockWave(
        book.proof, id, captureEpoch,
        eligible = DockMotion.canStart(route, cut.liquid && decor != null, cy, enabled, quiet,
            held || cue?.active == true, r.paused, voice == DockVoice.Quiet),
    )
    DockWorkingSurface(book,r,id,enabled,allowed,cy,quiet,cut,route,decor,held,setHeld,tap,stop,fold,trial,voice,talk=talk,wave=wave,cue=cue){voice=it}
}

/** Stateless actual surface. Runtime controller always starts Quiet. Debug can replay the
 * strict no-audio reducer without introducing a way to prefill or submit a production note. */
@Composable internal fun DockWorkingSurface(book:LedgerRead,r:SideRoute,id:Any?,enabled:Boolean,allowed:()->Boolean,
    cy:Boolean,quiet:Boolean,cut:WaterCut,route:WaterRoute,decor:WaterDecor?,held:Boolean,setHeld:(Boolean)->Unit,
    tap:()->Boolean,stop:()->Boolean,fold:()->Unit,trial:DockNotePort?,voice:DockVoice,talk:(()->Unit)?=null,wave:(()->Float)?=null,cue:DockHoldCue?=null,setVoice:(DockVoice)->Unit) {
    val field=if(decor!=null&&cut.inlaid&&!cut.liquid)rememberLayerBackdrop()else null
    val inlay=if(field!=null)remember(field){WaterDecor(field,false)}else null
    val style=LocalDockArrangement.current
    val declared=if(r.paused)"Paused"else "Working"
    val scope=Modifier.fillMaxWidth()
    val blur=if(route==WaterRoute.SMOKED)com.cyclone.mobile.ui.overlay.glass.rememberBlurPanel(cut.trim.dp) else null
    val skin=when(route){WaterRoute.OWNED->scope.clip(remember(cut){waterOutline(cut)})
        else->waterShell(scope.then(blur?.modifier?:Modifier),null,cut,night=true,opaque=route==WaterRoute.OPAQUE,lift=blur?.lift?:{0f},dockPop=true,working=true,still=quiet||!enabled)}
    val meter = if (decor != null && !cut.liquid) remember(book, voice, style, trial) { DockInkMeter() } else null
    val measured = if (meter == null) skin else skin.onGloballyPositioned {
        val origin = it.positionInRoot()
        if (meter.origin != origin) meter.origin = origin
    }
    CompositionLocalProvider(LocalDockInkMeter provides meter){
    BoxWithConstraints(measured.semantics{stateDescription=declared+". "+book.goal}){
        val large=LocalDensity.current.fontScale>=1.35f||maxWidth<265.dp
        if(decor!=null){
            val dst=Modifier.matchParentSize().then(if(field!=null)Modifier.layerBackdrop(field)else Modifier)
            // Only the legacy recipe needs measured text bounds. The B2 glass never samples its own ink.
            Spacer(waterShell(dst,decor,cut,night=true,readEnd=maxWidth.value-17f,paused=true,dockPop=true,meter=meter,
                working=true,still=quiet||!enabled||r.paused,wave=wave))
        }
        val checked=book.rows.firstOrNull{it.role==LedgerRole.VERIFIED}
        val main=if(r.paused)LedgerRow(LedgerRole.PAUSED,"Paused")else book.rows.firstOrNull{it.role==LedgerRole.CURRENT}
        val after=book.rows.firstOrNull{it.role==LedgerRole.NEXT||it.role==LedgerRole.PAUSED}
        val canVoice=if(!r.paused)trial else null
        val canTalk=if(!r.paused&&trial==null)talk else null
        val still = quiet || !enabled || r.paused || route == WaterRoute.OPAQUE
        val pause=@Composable{CommandPause(r,id,enabled,held,setHeld,inlay,tap,stop,still,cue)}
        val grip=@Composable{Grip(id,enabled,fold)}
        val mic=@Composable{
            if(canTalk!=null)Mic(true,inlay,enabled,still,"Say a change","Talk to Cyclone. Say how this task should change"){if(allowed())canTalk()}
            else Mic(canVoice!=null,inlay,enabled,still){if(allowed())setVoice(DockNotes.begin(r,canVoice))}}
        val write=LocalWriteChange.current
        val face=@Composable{
            if(write==null)Character(cy,r.paused,quiet||!enabled||route==WaterRoute.OPAQUE,wave)
            // The same mark opens the Ask bar on the small capsule; on this card it did nothing, and a change could only be spoken.
            else Box(Modifier.clip(CircleShape).clickable(enabled=enabled,role=Role.Button,onClickLabel="Write a change"){if(allowed())write()}
                .semantics{contentDescription="Write a change to this task"}){Character(cy,r.paused,quiet||!enabled||route==WaterRoute.OPAQUE,wave)}
        }
        if(voice!=DockVoice.Quiet&&enabled){
            Column(Modifier.fillMaxWidth().padding(end=7.dp)){
                Row(Modifier.fillMaxWidth().padding(start=13.dp),verticalAlignment=Alignment.CenterVertically){face();Spacer(Modifier.weight(1f));grip();pause()}
                NotePage(voice,{if(allowed())setVoice(DockNotes.review(r,voice,trial))},
                    {if(allowed())setVoice(DockNotes.add(r,voice,trial))},{setVoice(DockVoice.Quiet)})
            }
        }
        else if(style==DockArrangement.MARGIN){
            Column(Modifier.fillMaxWidth().padding(start=if(large)12.dp else 16.dp,end=8.dp,top=1.dp,bottom=if(canVoice!=null||canTalk!=null)1.dp else 10.dp)){
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                    face();Spacer(Modifier.width(8.dp))
                    Box(Modifier.weight(1f)){if(checked!=null&&!large)Step(checked)}
                    grip();pause()
                }
                if(checked!=null&&large){Step(checked);Spacer(Modifier.height(6.dp))}
                main?.let{Step(it,Modifier.fillMaxWidth().padding(end=7.dp))}
                if(after!=null||canVoice!=null||canTalk!=null){
                    Row(Modifier.fillMaxWidth().heightIn(min=if(canVoice!=null||canTalk!=null)43.dp else 24.dp),verticalAlignment=Alignment.CenterVertically){
                        Box(Modifier.weight(1f)){after?.let{Step(it)}}
                        mic()
                    }
                }
            }
        } else {
            FocusDock(checked, main, after, canVoice != null || canTalk != null, face, grip, pause, mic)
        }
    }
    }
}
