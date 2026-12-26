package com.cyclone.mobile.ui.overlay.water

import androidx.compose.foundation.layout.*
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import com.cyclone.mobile.ui.overlay.glass.GlassLight
import android.app.UiModeManager
import android.content.Context
import android.graphics.RuntimeShader
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.border
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.*
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.effect
import kotlinx.coroutines.flow.*
import kotlin.math.*

internal enum class WaterChoice(val label:String) { GRAPHITE("Classic"), WATER("Glass (Premium)");
    companion object{fun from(value:String?)=entries.firstOrNull{it.name==value}?:GRAPHITE}
}
/** Limited to the appearance preference. The codec also preserves the existing optional WATER value. */
internal class MaterialMemory {
    private val current=MutableStateFlow(WaterChoice.GRAPHITE);val choice=current.asStateFlow()
    private var loaded=false
    @Synchronized fun load(read:()->String?){if(!loaded){current.value=WaterChoice.from(read());loaded=true}}
    /** Hydrate before emitting, not after collecting the default value. A newer explicit selection wins. */
    fun observe(initial:WaterChoice):Flow<WaterChoice> = flow {
        load { initial.name }
        emitAll(choice)
    }
    @Synchronized fun set(value:WaterChoice,write:(String)->Unit){write(value.name);current.value=value;loaded=true}
}
internal object WaterLook{
    // v2 (Alpha 10): every phone starts again on Classic, the Alpha 5 look the owner chose to bring back; Glass stays one
    // tap away in Settings. The v1 value is left unread.
    private const val FILE="cyclone_ui";private const val KEY="working_material_v2"
    private val memory=MaterialMemory();val choice=memory.choice
    private fun prefs(c:Context)=c.applicationContext.getSharedPreferences(FILE,Context.MODE_PRIVATE)
    fun stored(c:Context)=WaterChoice.from(prefs(c).getString(KEY,null))
    fun observe(initial:WaterChoice)=memory.observe(initial)
    fun set(c:Context,v:WaterChoice)=memory.set(v){prefs(c).edit().putString(KEY,it).apply()}
}
internal data class WaterCut(val band:Float=40f,val depth:Float=16.2f,val trim:Float=38f,val finish:Boolean=true, val power:Float=3.45f,val pearl:Boolean=true,val inlaid:Boolean=true,val program:String=WATER_CELL,val dockRevision:Float=2f,val probeLayer:Float=0f,val prefilterDp:Float=2.5f,val edgeProbe:Float=0f,val liquid:Boolean=true,val liquidAdapt:Boolean=true)
internal data class WaterDecor(val backdrop:Backdrop,val lightInkSurface:Boolean)
internal val LocalWaterDecor=staticCompositionLocalOf<WaterDecor?>{null}
internal val LocalWaterPreview=staticCompositionLocalOf<WaterChoice?>{null}
internal val LocalWaterCut=staticCompositionLocalOf{WaterCut()}
/** Previews can try another glass program; the phone always uses [ClearGlass]. */
internal val LocalGlassProgram=staticCompositionLocalOf<()->RuntimeShader?>{ClearGlass::program}
internal val LocalWaterHigh=staticCompositionLocalOf<Boolean?>{null}
/** The first composition uses the stored value. The flow starts after composition and never
 * briefly emits Classic on a cold launch with Glass saved. The setter is still the sole writer. */
@Composable internal fun rememberWaterChoice(context:Context):WaterChoice {
    val initial = remember(context) { WaterLook.stored(context) }
    val updates = remember(context,initial) { WaterLook.observe(initial) }
    return updates.collectAsState(initial=initial).value
}
@Composable internal fun waterSelected():Boolean{
    val c=LocalContext.current;val local=LocalWaterPreview.current
    if(local!=null)return local==WaterChoice.WATER
    return rememberWaterChoice(c)==WaterChoice.WATER
}
internal enum class WaterRoute { ORIGINAL, OWNED, SMOKED, OPAQUE }
internal object WaterPolicy{
    /** Only extended contrast (or Lite) makes Glass solid. Remove animations stills the glass; it never turns it into
     * a black slab (Apple's split: Reduce Motion stops movement, only Reduce Transparency removes see-through). */
    fun choose(on:Boolean,ordinary:Boolean,source:Boolean,largeQuality:Boolean,reduced:Boolean,high:Boolean)=when{
        !on||!ordinary->WaterRoute.ORIGINAL
        high||!largeQuality->WaterRoute.OPAQUE
        source->WaterRoute.OWNED
        else->WaterRoute.SMOKED
    }
    /** Android's contrast is -1..1 (Standard 0, Medium 0.5, High 1). Only High counts as extended contrast. */
    fun highContrast(contrast:Float)=contrast>=HIGH_CONTRAST
    const val HIGH_CONTRAST=.75f
}
internal data class WaterAccess(val extendedContrast:Boolean=false,val noMotion:Boolean=false)
/** Android delivers these accessibility and animator callbacks on the main thread. An already
 * queued callback must neither read a detached Context nor publish after its host is disposed. */
internal class WaterAccessUpdates(private val read:()->WaterAccess,private val publish:(WaterAccess)->Unit) {
    private var attached = true
    fun refresh() { if (attached) publish(read()) }
    fun detach(unregister:()->Unit) {
        if (!attached) return
        attached = false
        unregister()
    }
}
internal val LocalWaterReduced=staticCompositionLocalOf<Boolean?>{null}
@Composable internal fun waterAccess():WaterAccess{
    val hp=LocalWaterHigh.current;val rp=LocalWaterReduced.current
    if(hp!=null||rp!=null)return WaterAccess(hp?:false,rp?:false)
    val context=LocalContext.current
    fun current():WaterAccess{
        // A setting that cannot be read is not evidence that it is on: unreadable means the Glass the owner chose.
        val highText=runCatching{if(Build.VERSION.SDK_INT>=36)
            context.getSystemService(android.view.accessibility.AccessibilityManager::class.java)?.isHighContrastTextEnabled==true
            else android.provider.Settings.Secure.getInt(context.contentResolver,"high_text_contrast_enabled",0)!=0}.getOrDefault(false)
        val contrast=if(Build.VERSION.SDK_INT>=34)runCatching{WaterPolicy.highContrast(context.getSystemService(UiModeManager::class.java)?.contrast?:0f)}.getOrDefault(false) else false
        val stop=runCatching{android.provider.Settings.Global.getFloat(context.contentResolver,android.provider.Settings.Global.ANIMATOR_DURATION_SCALE,1f)==0f}.getOrDefault(false)
        return WaterAccess(highText||contrast,stop)
    }
    val access = remember(context) { mutableStateOf(current()) }
    DisposableEffect(context) {
        val updates = WaterAccessUpdates(::current) { access.value = it }
        val resolver=context.contentResolver
        val o=object:android.database.ContentObserver(android.os.Handler(android.os.Looper.getMainLooper())){override fun onChange(selfChange:Boolean){updates.refresh()}}
        val animatorKey=android.provider.Settings.Global.getUriFor(android.provider.Settings.Global.ANIMATOR_DURATION_SCALE)
        runCatching{resolver.registerContentObserver(animatorKey,false,o)}
        val legacy=Build.VERSION.SDK_INT<36
        if(legacy)runCatching{resolver.registerContentObserver(android.provider.Settings.Secure.getUriFor("high_text_contrast_enabled"),false,o)}
        var unregisterContrast:(()->Unit)?=null;var unregisterText:(()->Unit)?=null
        if(Build.VERSION.SDK_INT>=34){val manager=context.getSystemService(UiModeManager::class.java);val cb=UiModeManager.ContrastChangeListener{updates.refresh()}
            runCatching{manager?.addContrastChangeListener(context.mainExecutor,cb);unregisterContrast={manager?.removeContrastChangeListener(cb);Unit}}}
        if(Build.VERSION.SDK_INT>=36){val manager=context.getSystemService(android.view.accessibility.AccessibilityManager::class.java)
            val cb=android.view.accessibility.AccessibilityManager.HighContrastTextStateChangeListener{updates.refresh()}
            runCatching{manager?.addHighContrastTextStateChangeListener(context.mainExecutor,cb);unregisterText={manager?.removeHighContrastTextStateChangeListener(cb);Unit}}}
        // Observe first, then reconcile, so no change is lost during registration.
        updates.refresh()
        onDispose {
            updates.detach {
                runCatching { resolver.unregisterContentObserver(o) }
                runCatching { unregisterContrast?.invoke() }
                runCatching { unregisterText?.invoke() }
            }
        }
    }
    return access.value
}
/** The outline of a glass panel. Liquid Glass uses a plain rounded rectangle: Android's cross-window blur behind the
 * panel and the lens are cut with plain rounded corners, so a squircle rim drawn over them never lined up. */
internal fun waterOutline(cut:WaterCut,radius:Dp=cut.trim.dp):Shape=if(cut.liquid)Squircle(radius) else ShoreShape(radius,cut.power)
/** Immutable 3.2-power corner patches with straight sides. Matches the shader's signed edge field. */
internal class ShoreShape(private val radius:Dp,private val power:Float):Shape{
    override fun createOutline(size:Size,layoutDirection:LayoutDirection,density:Density):Outline{
        val w=size.width;val h=size.height;val r=with(density){radius.toPx()}.coerceAtMost(min(w,h)*.46f)
        if(r<=0f)return Outline.Rectangle(Rect(Offset.Zero,size))
        val p=Path();val e=2.0/power
        fun arc(cx:Float,cy:Float,start:Double){
            for(i in 0..22){val a=(start+i*90.0/22)*PI/180;val x=cos(a);val y=sin(a)
                p.lineTo(cx+r*(sign(x)*abs(x).pow(e)).toFloat(),cy+r*(sign(y)*abs(y).pow(e)).toFloat())}}
        p.moveTo(r,0f);p.lineTo(w-r,0f);arc(w-r,r,-90.0);p.lineTo(w,h-r);arc(w-r,h-r,0.0);p.lineTo(r,h);arc(r,h-r,90.0);p.lineTo(0f,r);arc(r,r,180.0);p.close()
        return Outline.Generic(p)
    }
}
/** How dense the no-source smoke is. clarity 0: no blur behind (dense, readable over any app). clarity 1: Android's
 * window blur is behind the panel and the glass is source-lit (B2): the blurred app behind supplies its colour and
 * light, the tint only keeps white type readable, a little denser under the controls. Nobody knows here how bright that
 * app is (its picture is not there yet, or never comes), so the tint is enough for a white page: at .16 the choice between
 * Steer, Queue and Parallel was white on white. Pure, so it is unit tested. */
internal object WaterSmoke{
    const val DENSE=.93f;const val FROSTED=.60f;const val COMPACT_DENSE=.94f;const val COMPACT_FROSTED=.62f
    /** The lower part (the controls row) keeps this much more tint than the top. */
    const val FLOOR=.14f
    /** The white shoulder: a 1 px rim at the top edge (was a soft band over the top 45%), none outside the glass. */
    const val RIM=.62f;const val RIM_SIDE=.14f
    fun clarity(lift:Float)=(lift/com.cyclone.mobile.ui.overlay.glass.GlassBlur.VEIL_LIFT).coerceIn(0f,1f)
    fun alpha(clarity:Float,compact:Boolean,top:Boolean):Float{
        val dense=if(compact)COMPACT_DENSE else DENSE;val frost=if(compact)COMPACT_FROSTED else FROSTED
        val a=dense+(frost-dense)*clarity.coerceIn(0f,1f)
        return if(top)a else (a+FLOOR).coerceAtMost(1f)
    }
}
internal val Paper=Color(0xff101b31);internal val MutedPaper=Color(0xff263a52)
internal val Frost=Color(0xfffbfdff);internal val Mist=Color(0xffe6f0ff)

@Composable internal fun waterShell(modifier:Modifier,decor:WaterDecor?,cut:WaterCut,night:Boolean=false,compact:Boolean=false,
    opaque:Boolean=false,lift:()->Float={0f},readEnd:Float=217f,paused:Boolean=false,dockPop:Boolean=false,meter:DockInkMeter?=null,
    working:Boolean=false,still:Boolean=true,wave:(()->Float)?=null):Modifier{
    val rad=if(compact)34.dp else cut.trim.dp
    val shape=remember(rad,compact,cut.power,cut.liquid,dockPop){if(compact)RoundedCornerShape(percent=50)else if(dockPop)waterOutline(cut,rad)else ShoreShape(rad,cut.power)}
    val hw=LocalView.current.isHardwareAccelerated;val preview=LocalInspectionMode.current
    if(opaque)return modifier.clip(shape).background(Color(0xff171c24),shape).border(.9.dp,Color(0xff8193a6),shape)
    // The Ask bar, the working card, the opened card and voice are one glass; [working] only asks for its reading variant.
    if(decor!=null&&dockPop&&!compact&&cut.liquid&&(hw||preview))
        return modifier.liquidGlass(decor.backdrop,rad,liquidLook(decor,cut.liquidAdapt),reading=working,
            still=waterAccess().noMotion,program=LocalGlassProgram.current.let{make->remember(make){make()}},wave=wave.takeIf{!still}).clip(shape)
    // Only the legacy material reaches this point. Do not compile its fragment program for Liquid or Lite.
    val shader=remember(decor!=null,cut.program,compact,hw,preview){if(decor==null||compact||(!hw&&!preview))null else runCatching{RuntimeShader(cut.program)}.getOrNull()}
    var failed by remember(shader){mutableStateOf(false)}
    if(shader==null||decor==null||failed||compact){
        // No texture or simulated cross-window refraction. Explicit graphite/luminous fallback controls have single filled ink.
        // Over other apps there is no owned source: the glass is Android's own cross-window blur behind the panel
        // (GlassBlur/BlurHost), and the smoke thins while that blur is really there. Without it the smoke stays dense.
        val base=if(decor==null)modifier.drawBehind{
                val outline=shape.createOutline(size,layoutDirection,this)
                val clear=WaterSmoke.clarity(lift())
                // Neutral graphite: a coloured tint would fight the colour the backdrop supplies.
                val (top,bottom)=if(compact)Color(0xff2c3034) to Color(0xff15181b) else Color(0xff161b21) to Color(0xff10141a)
                drawOutline(outline,Brush.verticalGradient(listOf(top.copy(alpha=WaterSmoke.alpha(clear,compact,true)),
                    bottom.copy(alpha=WaterSmoke.alpha(clear,compact,false)))))
                if(clear>0f){
                    // The 1 px white shoulder, inset so the blur and the light stay inside the glass (no exterior halo).
                    val px=1.dp.toPx().coerceAtLeast(1f)
                    val inset=shape.createOutline(Size(size.width-px,size.height-px),layoutDirection,this)
                    translate(px/2f,px/2f){
                        drawOutline(inset,Brush.verticalGradient(0f to Color.White.copy(alpha=WaterSmoke.RIM*clear),
                            (24.dp.toPx()/size.height).coerceIn(.05f,.5f) to Color.White.copy(alpha=WaterSmoke.RIM_SIDE*clear),
                            1f to Color.White.copy(alpha=WaterSmoke.RIM_SIDE*.4f*clear)),style=Stroke(px))
                    }
                }
            }
            else modifier.background(Color(0xff171c24),shape)
        if(dockPop && !compact)return base.clip(shape)
        return base.clip(shape).drawWithCache{
            val outline=shape.createOutline(size,layoutDirection,this)
            val brush=Brush.linearGradient(listOf(Color.White.copy(alpha=.78f),Color.Transparent,Color.Black.copy(alpha=.22f)),
                Offset.Zero,Offset(size.width,size.height))
            onDrawWithContent{drawContent()
                // Over other apps with the blur behind, the 1 px shoulder above is the only edge light.
                if(decor!=null||WaterSmoke.clarity(lift())<=0f)drawOutline(outline,brush,style=Stroke(1.35.dp.toPx()))}
        }
    }
    return modifier.drawBackdrop(backdrop=decor.backdrop,shape={shape},effects={
        try{
            // Same order as Cyclone's existing smoked-glass pipeline: prefilter the owned child, then refract it.
            // Neutral QA disables both prefilter and finish to isolate geometric displacement.
            if(cut.finish&&cut.prefilterDp>0f)blur(cut.prefilterDp.dp.toPx())
            if(cut.program==WATER_CELL){
                shader.setFloatUniform("dockPop",if(dockPop)cut.dockRevision else 0f)
                shader.setFloatUniform("probeLayer",cut.probeLayer);shader.setFloatUniform("edgeProbe",cut.edgeProbe)
                meter?.bind(shader,density)?:shader.setFloatUniform("meterValid",0f)
            }
            shader.setFloatUniform("readEnd",readEnd);shader.setFloatUniform("paused",if(paused)1f else 0f);shader.setFloatUniform("rtl",if(layoutDirection==LayoutDirection.Rtl)1f else 0f)
            shader.setFloatUniform("extent",size.width,size.height);shader.setFloatUniform("dp",density)
            shader.setFloatUniform("exponent",cut.power);shader.setFloatUniform("corner",cut.trim);shader.setFloatUniform("band",cut.band);shader.setFloatUniform("depth",cut.depth)
            shader.setFloatUniform("finish",if(cut.finish)1f else 0f)
            // Draw-phase read of Cyclone's already-filtered light; no sensor or clock is started by this material.
            var x=GlassLight.x;var y=GlassLight.y
            if(x*x+y*y<.02f){x=com.cyclone.mobile.ui.overlay.glass.GlassOptics.REST_X;y=com.cyclone.mobile.ui.overlay.glass.GlassOptics.REST_Y}
            shader.setFloatUniform("light",x,y)
            effect(android.graphics.RenderEffect.createRuntimeShaderEffect(shader,"content"))
        }catch(_:RuntimeException){failed=true}
    },highlight={null},shadow={null},innerShadow={null}).clip(shape)
}

// A surface-local recess, not two decorative buttons. No new reception or hit-testing is introduced.
@Composable internal fun waterRecess(m:Modifier,field:WaterDecor?,round:Boolean=false):Modifier{
    val shape=RoundedCornerShape(percent=50)
    val sh=remember(field!=null,round){if(field==null)null else runCatching{RuntimeShader(if(round)WATER_DOCK_WELL else WATER_RECESS)}.getOrNull()}
    if(field==null||sh==null){
        if(!round)return m.clip(shape).background(Color.White.copy(alpha=.055f),shape)
        // No owned pixels. A single fixed directional finish, explicitly not refraction.
        return m.clip(shape).background(Brush.linearGradient(listOf(Color.White.copy(alpha=.22f),
            Color.White.copy(alpha=.07f),Color.Black.copy(alpha=.08f))),shape)
    }
    var failed by remember(sh){mutableStateOf(false)}
    if(failed)return m
    return m.drawBackdrop(backdrop=field.backdrop,shape={shape},effects={
        try{sh.setFloatUniform("sizePx",size.width,size.height);sh.setFloatUniform("dp",density)
            sh.setFloatUniform("light",GlassLight.x,GlassLight.y)
            effect(android.graphics.RenderEffect.createRuntimeShaderEffect(sh,"content"))}catch(_:RuntimeException){failed=true}
    },highlight={null},shadow={null},innerShadow={null}).clip(shape)
}
