package com.cyclone.mobile.ui.overlay.water

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import androidx.compose.foundation.background
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.cyclone.mobile.ui.overlay.glass.GlassLight
import com.cyclone.mobile.ui.overlay.glass.GlassOptics
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.effect

/** The existing presentation layer is the only input. No readback, image copy, window or input event.
 * One blur + one optical pass. The content, controls and hit targets live above both. */
@Composable
internal fun Modifier.workingGlass(
    backdrop: Backdrop,
    shape: Shape,
    corner: Dp,
    still: Boolean,
    wave: (() -> Float)?,
): Modifier {
    val program = remember {
        try { RuntimeShader(WORKING_FIELD) } catch (_: RuntimeException) { null }
    }
    var unavailable by remember { mutableStateOf(false) }
    if (program == null || unavailable) return clip(shape).background(Slate)
    return drawBackdrop(
        backdrop = backdrop,
        shape = { shape },
        effects = {
            try {
                // Clamp as the first effect keeps backdrop coordinates local to the panel.
                blur(4.15.dp.toPx())
                val x = if (still) GlassOptics.REST_X else GlassLight.x
                val y = if (still) GlassOptics.REST_Y else GlassLight.y
                program.setFloatUniform("viewport", size.width, size.height, density, corner.toPx())
                program.setFloatUniform("light", x, y)
                program.setFloatUniform("rtl", if (layoutDirection == LayoutDirection.Rtl) 1f else 0f)
                program.setFloatUniform("phase", if (still) -1f else wave?.invoke() ?: -1f)
                effect(RenderEffect.createRuntimeShaderEffect(program, "content"))
            } catch (_: RuntimeException) {
                unavailable = true // a vendor that cannot attach the effect gets the readable solid path
            }
        },
        highlight = { null },
        shadow = { null },
        innerShadow = { null },
    ).clip(shape)
}

private val Slate = Color(0xff101c34)

/** No texture: the platform may blur behind its own window, but we have no pixels to refract.
 * The ink stays readable over a white window as well as over a dark one. */
internal fun Modifier.workingSmoke(shape: Shape, lift: () -> Float): Modifier = clip(shape).drawWithCache {
    val blur = WaterSmoke.clarity(lift())
    val body = Brush.verticalGradient(listOf(
        Color(0xff102746).copy(alpha = .94f - .22f * blur),
        Color(0xff081631).copy(alpha = .97f - .24f * blur),
    ))
    val shoulder = Brush.linearGradient(
        0f to Color.White.copy(alpha = .68f), .48f to Color.Transparent, 1f to Color.Black.copy(alpha = .3f),
        start = Offset.Zero, end = Offset(size.width, size.height),
    )
    val cut = shape.createOutline(size, layoutDirection, this)
    val shine = Stroke(2f) // the clip leaves one physical pixel, not a dp-wide border
    onDrawBehind {
        drawRect(body)
        drawOutline(cut, shoulder, style = shine)
    }
}

/**
 * The shoulder bends the supplied image inwards, never the printed text. In the centre we use one
 * sample and a smooth exposure shoulder: vivid dark scenes can breathe; a bright stripe directly
 * beneath small white text is limited locally rather than dimming the entire screen. Motion is
 * a single refracted front from Cy, only for a newly witnessed check. No running clock.
 */
private const val WORKING_FIELD = """
uniform shader content;
uniform float4 viewport;
uniform float2 light;
uniform float rtl;
uniform float phase;

float bell(float x) {
    float a = max(0.0, 1.0 - x * x);
    return a * a;
}

half4 main(float2 p) {
    float dp = viewport.z;
    float2 halfExtent = viewport.xy * .5;
    float radius = min(viewport.w, min(halfExtent.x, halfExtent.y));
    float2 v = p - halfExtent;
    float2 q = abs(v) - halfExtent + radius;
    float2 outside = max(q, float2(0));
    float arc = length(outside);
    float edge = max(0.0, radius - arc - min(0.0, max(q.x, q.y)));
    float2 normal = sign(v) * (arc > .001 ? outside / arc :
        (q.x > q.y ? float2(1,0) : float2(0,1)));
    float2 ray = dot(light,light) > .02 ? normalize(light) : float2(-.54,-.84);
    float side = dot(normal, ray);
    float shoulder = 1.0 - smoothstep(0.0, 8.6 * dp, edge);
    float2 uv = p - normal * (6.7 * dp * shoulder * shoulder);
    float2 cy = float2(mix(34.0 * dp, viewport.x - 34.0 * dp, rtl), 28.0 * dp);
    float2 fromCy = p - cy;
    float crest = 0.0;
    float trough = 0.0;
    if (phase > 0.0 && phase < 1.0) {
        float age = 1.0 - (1.0 - phase) * (1.0 - phase);
        float envelope = smoothstep(.0,.11,phase) * (1.0 - smoothstep(.46,1.0,phase));
        float distance = length(fromCy);
        float d = (distance - length(viewport.xy) * age) / dp;
        crest = bell(d/10.0) * envelope;
        trough = bell((d+14.0)/13.0) * envelope;
        uv += fromCy / max(1.0, distance) * dp * (3.8 * crest - 2.4 * trough);
    }
    float2 lower = float2(.5,.5);
    float2 upper = viewport.xy - lower;
    uv = clamp(uv, lower, upper);
    float4 sampleColor = float4(content.eval(uv));
    float3 c = sampleColor.rgb;
    if (shoulder > .01) {
        float2 fringe = normal * (shoulder * .54 * dp);
        c.r = content.eval(clamp(uv + fringe,lower,upper)).r;
        c.b = content.eval(clamp(uv - fringe,lower,upper)).b;
    }
    // Premultiplied transparent source pixels rest on the same ink-safe slate.
    c += float3(.061,.108,.203) * (1.0 - sampleColor.a);
    const float3 Y = float3(.2126,.7152,.0722);
    float luma = dot(c,Y);
    // Give neutral paper a blue transmission, not a grey film. Already vivid art keeps its hue.
    float chroma = max(c.r, max(c.g,c.b)) - min(c.r, min(c.g,c.b));
    float pale = smoothstep(.3,.83,luma) * (1.0 - smoothstep(.20,.52,chroma));
    float paper = pale * (1.0 - smoothstep(.025,.19,chroma));
    // A cream appointment and a blue route can be equally light. Recover their different
    // colours before adding the cool cast, which belongs on near-neutral paper only.
    float amber = pale * smoothstep(.03,.24,c.r-c.b);
    c = max(float3(0), mix(float3(luma),c,1.63 + 1.65 * (pale - paper)));
    c *= mix(float3(.96,.979,1),float3(.385,.735,1.36),paper);
    c += float3(.014,.028,.084) + float3(.21,-.087,.015) * amber;
    c += float3(.00,.087,.232) * bell(length(fromCy)/(78.0*dp));
    c = c * (1.0 - .29 * trough) + float3(.07,.20,.40) * crest;
    // Between Cy and the pause control there is clear glass. Let that unprinted upper well catch
    // the scene's light, but keep the grip, icons, step lines and compact assembly on the ink curve.
    float2 crown = float2((p.x-halfExtent.x)/max(1.0,halfExtent.x-42.0*dp), (p.y-31.0*dp)/(20.0*dp));
    float pool = step(90.0*dp,viewport.y) * bell(length(crown));
    float ceiling = .398 + .235 * pool + .395 * (1.0 - smoothstep(0.0,3.8*dp,edge));
    c *= inversesqrt(1.0 + dot(c*c,Y)/(ceiling*ceiling));
    // Bright edge only on the light-facing shoulder. The far side falls away softly.
    c *= 1.0 - .28 * max(0.0,-side) * shoulder;
    c += float3(.055,.105,.165) * shoulder * max(0.0,side);
    float glint = (1.0 - smoothstep(.18,1.78,edge)) * pow(max(0.0,side),2.0);
    c = mix(c, float3(.96,.985,1.0), glint * .90);
    return half4(clamp(c,float3(0),float3(1)),1);
}
"""
