package com.cyclone.mobile.ui.overlay.water
import android.graphics.RuntimeShader
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.*
import androidx.compose.ui.layout.*

/** Only bounds of our own printed labels/glyphs. No external pixels, input positions or persistence. */
internal class DockInkMeter{
    var origin by mutableStateOf(Offset.Zero)
    val marks=mutableStateMapOf<Int,Rect>()
    fun bind(s:RuntimeShader,d:Float){
        s.setFloatUniform("meterValid",if(marks.containsKey(0)||marks.containsKey(7))1f else 0f)
        for(i in 0..7){val b=marks[i]
            if(b==null)s.setFloatUniform("m"+i,-1000f,-1000f,-990f,-990f)
            else s.setFloatUniform("m"+i,(b.left-origin.x)/d,(b.top-origin.y)/d,(b.right-origin.x)/d,(b.bottom-origin.y)/d)
        }
    }
}
internal val LocalDockInkMeter=staticCompositionLocalOf<DockInkMeter?>{null}
@Composable internal fun Modifier.printedInk(slot:Int):Modifier{
    val m=LocalDockInkMeter.current?:return this
    return onGloballyPositioned {p->val a=p.positionInRoot();val b=Rect(a,Size(p.size.width.toFloat(),p.size.height.toFloat()))
        if(m.marks[slot]!=b)m.marks[slot]=b}
}
