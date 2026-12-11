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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.geometry.Offset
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
        "availability" in s->CycloneIcons.CalendarMonth
        "time" in s||"schedule" in s->CycloneIcons.Clock
        "calendar" in s||"meeting" in s->CycloneIcons.CalendarMonth
        "opened" in s||"app" in s->CycloneIcons.Apps
        "field" in s||"note" in s||"text" in s->CycloneIcons.EditNote
        "mail" in s||"message" in s->CycloneIcons.Mail
        "search" in s||"find" in s||"check" in s->CycloneIcons.Search
        "document" in s||"file" in s->CycloneIcons.FileDescription
        "pause" in s->CycloneIcons.Pause
        else->CycloneIcons.Progress
    }
}

/** Pull-or-tap only this 48dp printed grip, never the task text, list, OS edge, voice or Pause. */
@Composable private fun Grip(id:Any?,enabled:Boolean,onFold:()->Unit) {
    val action by rememberUpdatedState(onFold)
    val d=LocalDensity.current
    val target=Modifier.size(64.dp,48.dp).pointerInput(id,enabled,d.density){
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
        Canvas(Modifier.offset(y=7.dp).size(32.dp,3.dp).printedInk(6)){
            drawRoundRect(Color(0xffe0e5e8),cornerRadius=androidx.compose.ui.geometry.CornerRadius(size.height*.5f))
        }
    }
}
@Composable private fun Character(cy:Boolean,paused:Boolean,still:Boolean) {
    Box(Modifier.size(33.dp).printedInk(3),contentAlignment=Alignment.Center){
        if(cy)Cy(if(paused)CyMood.PAUSE else CyMood.WORK,26.dp,Modifier,hands=true,still=still,coolAccent=ink,fused=true)
        else Icon(androidx.compose.ui.res.painterResource(com.cyclone.mobile.R.drawable.ic_cyclone_status),null,Modifier.size(23.dp),tint=ink)
    }
}
@Composable private fun Step(row:LedgerRow,modifier:Modifier=Modifier,center:Boolean=false) {
    val now=row.role==LedgerRole.CURRENT||row.role==LedgerRole.PAUSED
    val role=when(row.role){LedgerRole.CURRENT->"Current step";LedgerRole.VERIFIED->"Verified";LedgerRole.NEXT->"Upcoming";LedgerRole.PAUSED->"Paused"}
    val primary=CycloneTypography.titleMedium.copy(fontSize=17.sp,lineHeight=21.sp,fontWeight=FontWeight.SemiBold,letterSpacing=(-.24).sp)
    val secondary=CycloneTypography.bodySmall.copy(fontSize=12.5.sp,lineHeight=16.sp,fontWeight=FontWeight.Medium,letterSpacing=.04.sp)
    val contrast=if(now)ink else ink.copy(alpha=.95f)
    val large=LocalDensity.current.fontScale>=1.35f
    Row(modifier.clearAndSetSemantics{contentDescription=role+": "+row.label},verticalAlignment=Alignment.CenterVertically,
        horizontalArrangement=if(center)Arrangement.Center else Arrangement.Start){
        Icon(glyph(row.label),null,Modifier.size(if(now)19.dp else 15.dp),tint=contrast)
        Spacer(Modifier.width(if(now)8.dp else 7.dp))
        val label=when(row.role){LedgerRole.NEXT->"Next: "+row.label;else->row.label}
        Text(label,style=if(now)primary else secondary,color=contrast,maxLines=if(large&&now)2 else 1,overflow=TextOverflow.Ellipsis,modifier=Modifier.weight(1f,fill=false).printedInk(when(row.role){LedgerRole.VERIFIED->1;LedgerRole.NEXT->2;else->0}))
        if(row.role==LedgerRole.VERIFIED){Spacer(Modifier.width(4.dp));Icon(CycloneIcons.Check,null,Modifier.size(13.dp),tint=contrast)}
    }
}
@Composable internal fun CommandPause(r:SideRoute,id:Any?,enabled:Boolean,held:Boolean,setHeld:(Boolean)->Unit,inlay:WaterDecor?,tap:()->Boolean,stop:()->Boolean) {
    Box(Modifier.size(48.dp).then(intentTarget(id,enabled,if(r.paused)"Resume task"else "Pause task",
        (if(r.paused)"Paused"else "Working")+". Hold, then release to stop.",setHeld,tap,stop)),contentAlignment=Alignment.Center){
        DockControlWell(inlay,Modifier.printedInk(4))
        if(held)Canvas(Modifier.size(13.dp)){drawRoundRect(ink,cornerRadius=androidx.compose.ui.geometry.CornerRadius(2.dp.toPx()))}
        else Icon(if(r.paused)CycloneIcons.PlayArrow else CycloneIcons.Pause,null,Modifier.size(21.dp),tint=ink)
    }
}
@Composable private fun Mic(shown:Boolean,inlay:WaterDecor?,enabled:Boolean,action:String="Add a voice note",
                            description:String="Add a voice note to this run",onClick:()->Unit){
    if(!shown)return
    Box(Modifier.size(48.dp).clickable(enabled=enabled,role=Role.Button,onClickLabel=action,onClick=onClick)
        .semantics{contentDescription=description},contentAlignment=Alignment.Center){
        DockControlWell(inlay,Modifier.printedInk(5));Icon(CycloneIcons.Mic,null,Modifier.size(20.dp),tint=ink)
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

@Composable internal fun DockWorkingPanel(book:LedgerRead,r:SideRoute,id:Any?,enabled:Boolean,allowed:()->Boolean,
    cy:Boolean,quiet:Boolean,cut:WaterCut,route:WaterRoute,decor:WaterDecor?,held:Boolean,setHeld:(Boolean)->Unit,
    tap:()->Boolean,stop:()->Boolean,fold:()->Unit) {
    val trial:DockNotePort?=null // No recorded notes: a spoken change goes through Live voice, which steers via Task Kit.
    var voice by remember(id,trial){mutableStateOf<DockVoice>(DockVoice.Quiet)}
    val talk=if(OverlayChromeRuntime.isAttached())({OverlayChromeRuntime.beginLiveVoice();Unit}) else null
    DockWorkingSurface(book,r,id,enabled,allowed,cy,quiet,cut,route,decor,held,setHeld,tap,stop,fold,trial,voice,talk=talk){voice=it}
}

/** Stateless actual surface. Runtime controller always starts Quiet. Debug can replay the
 * strict no-audio reducer without introducing a way to prefill or submit a production note. */
@Composable internal fun DockWorkingSurface(book:LedgerRead,r:SideRoute,id:Any?,enabled:Boolean,allowed:()->Boolean,
    cy:Boolean,quiet:Boolean,cut:WaterCut,route:WaterRoute,decor:WaterDecor?,held:Boolean,setHeld:(Boolean)->Unit,
    tap:()->Boolean,stop:()->Boolean,fold:()->Unit,trial:DockNotePort?,voice:DockVoice,talk:(()->Unit)?=null,setVoice:(DockVoice)->Unit) {
    val field=if(decor!=null&&cut.inlaid)rememberLayerBackdrop()else null
    val inlay=if(field!=null)remember(field){WaterDecor(field,false)}else null
    val style=LocalDockArrangement.current
    val declared=if(r.paused)"Paused"else "Working"
    val scope=Modifier.fillMaxWidth()
    val blur=if(route==WaterRoute.SMOKED)com.cyclone.mobile.ui.overlay.glass.rememberBlurPanel(cut.trim.dp) else null
    val skin=when(route){WaterRoute.OWNED->scope.clip(remember(cut.trim,cut.power){ShoreShape(cut.trim.dp,cut.power)})
        else->waterShell(scope.then(blur?.modifier?:Modifier),null,cut,night=true,opaque=route==WaterRoute.OPAQUE,lift=blur?.lift?:{0f},dockPop=true)}
    val meter=remember(book,voice,style,trial){DockInkMeter()}
    CompositionLocalProvider(LocalDockInkMeter provides meter){
    BoxWithConstraints(skin.onGloballyPositioned{val a=it.positionInRoot();if(meter.origin!=a)meter.origin=a}.semantics{stateDescription=declared+". "+book.goal}){
        val large=LocalDensity.current.fontScale>=1.35f||maxWidth<265.dp
        if(decor!=null){
            val dst=Modifier.matchParentSize().then(if(field!=null)Modifier.layerBackdrop(field)else Modifier)
            // Reuse the frozen Ledger optics; only its existing text-reading extent follows this arrangement.
            Spacer(waterShell(dst,decor,cut,night=true,readEnd=maxWidth.value-17f,paused=true,dockPop=true,meter=meter))
        }
        val checked=book.rows.firstOrNull{it.role==LedgerRole.VERIFIED}
        val main=if(r.paused)LedgerRow(LedgerRole.PAUSED,"Paused")else book.rows.firstOrNull{it.role==LedgerRole.CURRENT}
        val after=book.rows.firstOrNull{it.role==LedgerRole.NEXT||it.role==LedgerRole.PAUSED}
        val canVoice=if(!r.paused)trial else null
        val canTalk=if(!r.paused&&trial==null)talk else null
        val pause=@Composable{CommandPause(r,id,enabled,held,setHeld,inlay,tap,stop)}
        val grip=@Composable{Grip(id,enabled,fold)}
        val mic=@Composable{
            if(canTalk!=null)Mic(true,inlay,enabled,"Say a change","Talk to Cyclone. Say how this task should change"){if(allowed())canTalk()}
            else Mic(canVoice!=null,inlay,enabled){if(allowed())setVoice(DockNotes.begin(r,canVoice))}}
        val face=@Composable{Character(cy,r.paused,quiet||!enabled||route==WaterRoute.OPAQUE)}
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
        }else{
            Column(Modifier.fillMaxWidth().padding(start=12.dp,end=8.dp,bottom=3.dp)){
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                    Box(Modifier.width(48.dp),contentAlignment=Alignment.CenterStart){face()}
                    Spacer(Modifier.weight(1f));grip();Spacer(Modifier.weight(1f));pause()
                }
                main?.let{Step(it,Modifier.fillMaxWidth().padding(horizontal=2.dp),center=true)}
                Spacer(Modifier.height(4.dp))
                Row(Modifier.fillMaxWidth().heightIn(min=38.dp),verticalAlignment=Alignment.CenterVertically){
                    if(large){
                        Column(Modifier.weight(1f).padding(start=2.dp)){
                            checked?.let{Step(it)};after?.let{Step(it)}
                        }
                    }else{
                        checked?.let{Step(it,Modifier.weight(.85f))}
                        if(checked!=null && after!=null)Spacer(Modifier.width(6.dp))
                        after?.let{Step(it,Modifier.weight(1.15f))}
                        if(checked==null && after==null)Spacer(Modifier.weight(1f))
                    }
                    mic()
                }
            }
        }
    }
}
}
