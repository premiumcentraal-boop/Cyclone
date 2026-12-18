package com.cyclone.mobile.ui.overlay.cy

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import kotlin.math.PI
import kotlin.math.sin

private fun lobe(t:Float,a:Float,b:Float):Float {
    if(t<=a || t>=b)return 0f
    val sn=sin(PI*(t-a)/(b-a)).toFloat()
    return sn*sn
}
@Immutable internal data class PocketPose(val press:Float,val dip:Float,val smile:Float,val hand:Float,
    val light:Float,val spill:Float,val travel:Float) {
    companion object {
        fun at(t:Float,gain:Float=1f):PocketPose? {
            if(t<=0f||t>=1f||gain<=0f)return null
            val g=gain.coerceAtMost(1f)
            return PocketPose(lobe(t,.045f,.62f)*.10f*g,
                (lobe(t,.045f,.63f)*.115f-lobe(t,.55f,.96f)*.032f)*g,
                lobe(t,.10f,.81f)*g, lobe(t,.18f,.89f)*.235f*g,
                lobe(t,.04f,.70f)*g,lobe(t,.18f,.98f)*g,
                ((t-.13f)/.72f).coerceIn(0f,1f).let{it*it*(3-2*it)})
        }
    }
}
internal data class PocketPaint(val fraction:()->Float,val gain:Float=1f)
internal val LocalPocketPaint=staticCompositionLocalOf<PocketPaint?>{null}
internal const val POCKET_MS=440
/** A single glass crescent; most of the circumference stays dark. Never a glow or full ring. */
internal fun DrawScope.pocketCrescent(c:Offset,rad:Float,alpha:Float,travel:Float,pen:Float) {
    if(alpha<=.001f)return
    val start=183f+75f*travel;val sweep=48f+26f*(1-travel)
    val color=Brush.linearGradient(listOf(Color(0xff9fcbff).copy(alpha=.20f*alpha),Color.White.copy(alpha=.96f*alpha),
        Color(0xffc7e4ff).copy(alpha=.35f*alpha)),c-Offset(rad,rad*.30f),c+Offset(rad*.4f,-rad))
    drawArc(color,start,sweep,false,c-Offset(rad,rad),Size(2*rad,2*rad),style=Stroke(pen,cap=StrokeCap.Round))
}
