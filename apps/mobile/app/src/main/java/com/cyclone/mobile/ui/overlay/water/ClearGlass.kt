package com.cyclone.mobile.ui.overlay.water

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.pow

/**
 * Glass (Premium): one slab of real glass, not a picture under a grey film.
 *
 * - The rounded rim stretches what lies behind it, softly. It never turns it over: a mirrored strip of page text along the
 *   edge reads as a smear, not as glass.
 * - Words stay readable because light is held back only where it is too bright ([held]), point by point. A photo or a dark app
 *   keeps its own colours; greys take the cool of glass.
 * - Colour is held back the same way ([calm]): glass takes on what lies behind it and never shouts over it. Boosting it made a
 *   strong colour stronger, and a dark violet home screen had an electric blue bar.
 * - Light falls from where the phone's tilt puts it: a thin bright line on the side that faces it, a fainter one opposite, and
 *   a breath of it inside the rounded edge. That is the whole edge: no wide haze.
 */
internal object ClearGlass {
    /** How wide the rounded edge is: a share of the shorter side, and at most this much. */
    const val EDGE_SHARE = .46f
    val EDGE_MAX: Dp = 24.dp
    /** How far the very edge reaches inwards, as a share of [edge]. Below a half the picture is stretched, never mirrored. */
    const val STRETCH = .48f
    /** The picture is a small copy; this takes its pixels away and nothing else. */
    val SMOOTH: Dp = 3.dp
    /** How soft the picture is under one line of type, and under a card with several. */
    val SOFT_LINE: Dp = 13.5.dp
    val SOFT_CARD: Dp = 22.dp
    /** The brightest the middle may be (0..1, as Android stores it): white type keeps 4.5:1 and more. */
    const val CEILING_LINE = .415f
    const val CEILING_CARD = .375f
    const val FILM_LINE = .05f
    const val FILM_CARD = .10f

    fun edge(short: Float, max: Float) = minOf(short * EDGE_SHARE, max)

    /** How far inwards the glass looks, [depth] from its edge. The shader does the same. */
    fun bend(depth: Float, edge: Float): Float {
        val x = 1f - (depth / edge).coerceIn(0f, 1f)
        return edge * STRETCH * x * x
    }

    /** What is left of a brightness: dark and middle tones stay as they are, bright ones never pass [ceiling]. */
    fun held(luma: Float, ceiling: Float): Float = luma / (1f + (luma / ceiling).pow(4)).pow(.25f)

    /** The strongest colour the glass may show (highest minus lowest of red, green and blue), whatever lies behind it. */
    const val COLOUR_LINE = .30f
    const val COLOUR_CARD = .24f

    /** What is left of a colour's strength: a quiet colour comes through, a strong one never passes [ceiling]. The shader does the same. */
    fun calm(chroma: Float, lift: Float, ceiling: Float): Float = held(chroma * lift, ceiling)

    /**
     * What to put where Android leaves the wallpaper out of the picture. [colours] are the ones Android names, most striking
     * first: they give the hue, but their strength and brightness are not the wallpaper's. [dark] is Android's own word on
     * whether the wallpaper as a whole is dark or light (null: neither).
     */
    fun wallpaper(colours: List<Int>, dark: Boolean?): Int? {
        if (colours.isEmpty()) return null
        val weights = listOf(.5f, .3f, .2f)
        val rgb = FloatArray(3); var total = 0f
        colours.take(3).forEachIndexed { i, c ->
            for (k in 0..2) rgb[k] += (c shr (16 - 8 * k) and 255) / 255f * weights[i]
            total += weights[i]
        }
        for (k in 0..2) rgb[k] /= total
        val luma = .2126f * rgb[0] + .7152f * rgb[1] + .0722f * rgb[2]
        val chroma = rgb.max() - rgb.min()
        val aim = when (dark) { true -> luma.coerceIn(.08f, .18f); false -> luma.coerceIn(.62f, .92f); null -> luma.coerceIn(.26f, .52f) }
        val keep = if (chroma <= 0f) 0f else minOf(1f, WALLPAPER_COLOUR / chroma)
        var out = 255
        for (k in 0..2) out = (out shl 8) or ((aim + (rgb[k] - luma) * keep).coerceIn(0f, 1f) * 255f + .5f).toInt()
        return out
    }
    private const val WALLPAPER_COLOUR = .11f

    /** Puts [behind] (opaque) under every see-through pixel. Pure, so it is unit tested. */
    fun fill(pixels: IntArray, behind: Int): Boolean {
        val r = behind shr 16 and 255; val g = behind shr 8 and 255; val b = behind and 255
        for (i in pixels.indices) {
            val p = pixels[i]; val a = p ushr 24
            if (a == 255) continue
            val rest = 255 - a
            pixels[i] = (255 shl 24) or (((p shr 16 and 255) * a + r * rest) / 255 shl 16) or
                (((p shr 8 and 255) * a + g * rest) / 255 shl 8) or (((p and 255) * a + b * rest) / 255)
        }
        return true
    }

    fun program(): RuntimeShader? = runCatching { RuntimeShader(CLEAR_GLASS) }.getOrNull()

    fun effect(program: RuntimeShader): RenderEffect = RenderEffect.createRuntimeShaderEffect(program, "content")
}

/**
 * The outline of every glass surface: a corner that runs on into its sides, as on Apple's hardware. A plain round corner
 * meets the straight side with a visible joint, most of all at the ends of a bar. The shader uses the same curve.
 */
internal class Squircle(private val radius: Dp) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val w = size.width; val h = size.height
        val r = minOf(with(density) { radius.toPx() }, w / 2f, h / 2f)
        if (r <= 0f) return Outline.Rectangle(Rect(Offset.Zero, size))
        val path = Path()
        // Clockwise from the top left corner's lower end; each corner is centred r inside its own corner of the box.
        listOf(Triple(r, r, 180), Triple(w - r, r, 270), Triple(w - r, h - r, 0), Triple(r, h - r, 90)).forEach { (cx, cy, from) ->
            for (i in 0..STEPS) {
                val a = (from + 90.0 * i / STEPS) * Math.PI / 180
                val (x, y) = point(a)
                if (path.isEmpty) path.moveTo(cx + r * x, cy + r * y) else path.lineTo(cx + r * x, cy + r * y)
            }
        }
        path.close()
        return Outline.Generic(path)
    }
    override fun equals(other: Any?) = other is Squircle && other.radius == radius
    override fun hashCode() = radius.hashCode()

    companion object {
        /** 2 is a circle, more is squarer. Written once more in the glass program. */
        const val CURVE = 2.5
        private const val STEPS = 28

        /** The curve's point at [angle], for a corner of size 1. Pure, so it is unit tested. */
        fun point(angle: Double): Pair<Float, Float> {
            val c = kotlin.math.cos(angle); val s = kotlin.math.sin(angle)
            fun out(v: Double) = (kotlin.math.sign(v) * kotlin.math.abs(v).let { if (it < 1e-9) 0.0 else it.pow(2 / CURVE) }).toFloat()
            return out(c) to out(s)
        }
    }
}

private const val CLEAR_GLASS = """
uniform shader content;
uniform float2 extent;
uniform float corner;
uniform float dp;
uniform float edge;
uniform float soft;
uniform float ceiling;
uniform float vivid;
uniform float2 light;
uniform float saturation;
uniform float3 tint;
uniform float film;
uniform float rtl;
uniform float phase;

const float3 Y = float3(.2126, .7152, .0722);
const float CURVE = 2.5; /* Squircle.CURVE */

float2 inside(float2 q) { return clamp(q, float2(.5), extent - float2(.5)); }

/* A soft round spot of the picture; every point turns the pattern, so no pattern shows. */
float3 spot(float2 at, float size, float turn) {
    float3 sum = float3(0);
    float weight = 0.;
    for (int i = 0; i < 36; i++) {
        float k = (float(i) + .5) / 36.;
        float a = float(i) * 2.399963 + turn;
        float w = 1. - .80 * k;
        sum += w * content.eval(inside(at + float2(cos(a), sin(a)) * sqrt(k) * size)).rgb;
        weight += w;
    }
    return sum / weight;
}

half4 main(float2 p) {
    float2 mid = extent * .5;
    float radius = min(corner, min(mid.x, mid.y));
    float2 v = p - mid;
    float2 q = abs(v) - mid + radius;
    /* The corner is a squircle: it leaves the straight side without a joint, and the light runs round it in one go. */
    float2 past = max(q, float2(0)) / radius;
    float2 rise = pow(past, float2(CURVE - 1.));
    float arc = pow(dot(past, rise), 1. / CURVE);
    float steep = length(rise) / max(.0001, pow(arc, CURVE - 1.));
    float depth = max(0., arc > .001 ? radius * (1. - arc) / steep : radius - min(0., max(q.x, q.y)));
    float2 n = sign(v) * (arc > .001 ? normalize(rise) : (q.x > q.y ? float2(1, 0) : float2(0, 1)));

    /* A gentle roll-off: it stretches what lies behind the rim and never turns it over, so letters do not fold into a tangle. */
    float t = clamp(depth / edge, 0., 1.);
    float x = 1. - t;
    float bend = edge * .48 * x * x;

    /* A checked step sends one ring of light through the glass. */
    float2 mark = float2(mix(34. * dp, extent.x - 34. * dp, rtl), 28. * dp);
    float2 from = p - mark;
    float ring = 0.;
    float2 push = float2(0);
    if (phase > 0. && phase < 1.) {
        float age = 1. - (1. - phase) * (1. - phase);
        float d = (length(from) - length(extent) * age) / (12. * dp);
        float a = max(0., 1. - d * d);
        ring = a * a * smoothstep(0., .11, phase) * (1. - smoothstep(.46, 1., phase));
        push = from / max(1., length(from)) * dp * 5. * ring;
    }

    float2 at = p - n * bend + push;
    float split = bend * .075;
    float calm = smoothstep(0., .55, t);
    float turn = fract(52.9829189 * fract(dot(p, float2(.06711056, .00583715)))) * 6.2831853;
    float3 c = spot(at, mix(9. * dp, soft, calm), turn);
    float luma = dot(c, Y);
    /* Colour has a ceiling of its own: a quiet page keeps its tint, a loud one is brought down to it. */
    float strong = (max(c.r, max(c.g, c.b)) - min(c.r, min(c.g, c.b))) * saturation / vivid;
    c = max(float3(0), mix(float3(luma), c, saturation * pow(1. + strong * strong * strong * strong, -.25)));
    c = mix(c, tint, film);

    float2 ray = dot(light, light) > .02 ? normalize(light) : float2(-.54, -.84);
    float side = dot(n, ray);
    float facing = max(0., side);
    float away = max(0., -side);
    float shine = pow(facing, 1.6) + .55 * pow(away, 2.4);

    /* Only what is too bright for white type is held back. The slab is a little lighter where the light comes in, and its
       rounded edge catches more of it: that is what gives it thickness. */
    float bevel = exp(-depth / (3.4 * dp));
    float across = .5 - .5 * dot(v / max(1., length(extent)) * 2., -ray);
    float top = ceiling * (1.10 - .16 * across) * (1. + bevel * (.10 + .62 * shine));
    luma = sqrt(max(.0001, dot(c * c, Y)));
    float share = luma / top;
    c *= pow(1. + share * share * share * share, -.25);
    /* Greys take the cool of glass; colours keep their own. */
    float grey = 1. - clamp((max(c.r, max(c.g, c.b)) - min(c.r, min(c.g, c.b))) * 5., 0., 1.);
    c *= mix(float3(1), float3(.90, .985, 1.17), grey);

    /* One thin line of light, brightest where the light falls, answered on the far side; a soft breath of it just inside. */
    c += float3(.93, .97, 1.) * bevel * (.03 + .15 * shine);
    float line = 1. - smoothstep(.40 * dp, 1.20 * dp, depth);
    c = mix(c, float3(1), line * (.24 + .70 * min(1., shine)));

    c += float3(.16) * ring;
    return half4(half3(clamp(c, float3(0), float3(1))), 1.);
}
"""
