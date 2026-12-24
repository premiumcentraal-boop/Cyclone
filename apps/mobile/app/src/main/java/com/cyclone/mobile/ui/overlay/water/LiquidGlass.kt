package com.cyclone.mobile.ui.overlay.water

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.cyclone.mobile.ui.overlay.OverlayLite
import com.cyclone.mobile.ui.overlay.glass.BlurPanel
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.colorControls
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.highlight.HighlightStyle
import com.kyant.backdrop.shadow.InnerShadow
import kotlin.math.hypot
import kotlin.math.min

/**
 * Liquid Glass in the Apple sense: the glass is clear, the picture behind it is bent at the rim (a lens that grows
 * towards the edge, with a little colour split), lifted in saturation, barely blurred, and lit by a thin specular rim.
 * The light and colour come from what is behind; the glass itself only adds a soft dark film so white type stays
 * readable. The film follows the brightness and colour of the picture under the glass ([LiquidLook]).
 *
 * Draw-only. It reads a [Backdrop] (an owned layer inside Cyclone, or [GlassSource]'s memory-only picture over other
 * apps) and starts no capture, sensor or clock of its own.
 */
internal object LiquidRecipe {
    /** How far in from the rim the lens bends, as a share of the shorter side, and at most this much. */
    const val BEND_SHARE = .4f
    val BEND_MAX: Dp = 20.dp
    /** How far the rim pulls the picture inwards, relative to the shorter side. */
    const val PULL = .42f
    /** Enough blur that letters behind a one-line bar become texture; shapes and colours stay recognisable. */
    val SOFTEN: Dp = 6.dp
    /** The specular rim: a thin line of light, brightest where the light falls. */
    val RIM: Dp = 1.6.dp
    const val RIM_ALPHA = 1f
    /** How bright the rim is where the light falls (top left and bottom right), added to the picture. */
    const val RIM_LIGHT = .8f
}

/** The first look's neutral film (kept as [LiquidLook.first]). Pure, so it is unit tested. */
internal object LiquidFilm {
    /** Over a dark picture the glass is nearly clear. */
    const val CLEAR = .14f
    /** Over a white page it darkens enough for white type (about 4.5:1 for the label size used on the glass). */
    const val DENSE = .58f
    /** No measure of the picture (an owned layer inside Cyclone): a middle film. */
    const val UNKNOWN = .26f
    /** [luma] is the mean brightness under the glass, 0..1, or null when it is not known. */
    fun alpha(luma: Float?): Float {
        if (luma == null || luma.isNaN()) return UNKNOWN
        val t = ((luma.coerceIn(0f, 1f) - .22f) / .66f).coerceIn(0f, 1f)
        return CLEAR + (DENSE - CLEAR) * (t * t * (3f - 2f * t))
    }
}

/**
 * The adaptive look (after the owner compared Apple's glass on light, colourful and dark backgrounds): the glass takes
 * the colour of what is behind it instead of a neutral grey film, is clearer everywhere, and lifts saturation and
 * brightness more over colourful and bright backgrounds. The film stays dark enough for white type. Pure, so it is
 * unit tested. The first Liquid Glass look (bf66ac15) is kept as [LiquidLook.FIRST] and chosen with `WaterCut.liquidAdapt`.
 */
internal data class LiquidLook(val film: Float, val tint: Color, val saturation: Float, val lift: Float) {
    companion object {
        val GRAPHITE = Color(0xff0b0e13)
        /** Over a dark picture the glass is almost clear. */
        const val CLEAR = .08f
        /** Over a white page: white type stays at 4.5:1 or better. */
        const val DENSE = .52f
        const val UNKNOWN = .24f
        const val SATURATION = 1.5f
        /** Extra saturation over colourful backgrounds, and over bright ones. */
        const val COLOUR_BOOST = .45f
        const val BRIGHT_BOOST = .15f
        /** Brightness lift over bright backgrounds, before the film. */
        const val LIFT = .04f
        /** The tint's brightness: the background's hue, kept dark enough for white type. */
        const val TINT_LUMA = .14f

        /** The first Liquid Glass look: a neutral graphite film. */
        fun first(luma: Float?) = LiquidLook(LiquidFilm.alpha(luma), GRAPHITE, SATURATION, 0f)

        fun of(tone: GlassSource.Tone?): LiquidLook {
            if (tone == null || tone.luma.isNaN()) return LiquidLook(UNKNOWN, GRAPHITE, SATURATION, 0f)
            val luma = tone.luma.coerceIn(0f, 1f)
            // Type must read over the brightest part under the glass (a white search field under half the bar),
            // so the film follows the mean and the brightest cell together.
            val readable = ((luma + tone.peak.coerceIn(luma, 1f)) / 2f)
            val t = smooth((readable - .22f) / .66f)
            val colour = smooth(tone.chroma / .3f)
            val bright = smooth((luma - .5f) / .4f)
            // The background's own hue at a fixed dark brightness; grey backgrounds keep graphite.
            val k = TINT_LUMA / maxOf(luma, .02f)
            val hue = Color((tone.red * k).coerceIn(0f, .4f), (tone.green * k).coerceIn(0f, .4f), (tone.blue * k).coerceIn(0f, .4f))
            val w = smooth(tone.chroma / .18f)
            val tint = Color(GRAPHITE.red + (hue.red - GRAPHITE.red) * w, GRAPHITE.green + (hue.green - GRAPHITE.green) * w,
                GRAPHITE.blue + (hue.blue - GRAPHITE.blue) * w)
            return LiquidLook(CLEAR + (DENSE - CLEAR) * t, tint, SATURATION + COLOUR_BOOST * colour + BRIGHT_BOOST * bright,
                LIFT * smooth((luma - .35f) / .5f))
        }

        private fun smooth(x: Float): Float { val t = x.coerceIn(0f, 1f); return t * t * (3f - 2f * t) }
    }
}

/** The look for [decor]: measured over another app, a middle look over Cyclone's own layer. */
internal fun liquidLook(decor: WaterDecor, adapt: Boolean): () -> LiquidLook {
    val screen = decor.backdrop as? ScreenBackdrop
    if (!adapt) return if (screen == null) { { LiquidLook.first(null) } } else { { LiquidLook.first(screen.brightnessUnder()) } }
    if (screen == null) return { LiquidLook.of(null) }
    return { LiquidLook.of(screen.toneUnder()) }
}

/** The same glass under several lines of text (the working card, the opened card, voice): the picture behind is blurred
 * more, so its letters never mix with ours, and the film is a step denser and even from top to bottom. */
internal object ReadingGlass {
    val SOFTEN: Dp = 11.dp
    const val EXTRA = .26f
    /** One line of type in a bar needs less than a panel with several. */
    const val LINE = .08f
    fun film(film: Float): Float = (film + EXTRA).coerceAtMost(.78f)
    fun line(film: Float): Float = (film + LINE).coerceAtMost(.66f)
}

/**
 * The one glass of every floating surface. [reading] is for panels with lines of text. [wave] runs 0..1 once when a step
 * is checked: a thin front of light from the mark at the top start.
 */
internal fun Modifier.liquidGlass(backdrop: Backdrop, corner: Dp, look: () -> LiquidLook, reading: Boolean = false,
                                  wave: (() -> Float)? = null): Modifier {
    val shape = RoundedCornerShape(corner)
    return drawBackdrop(
        backdrop = backdrop,
        shape = { shape },
        effects = {
            val l = look()
            colorControls(brightness = l.lift, contrast = 1f, saturation = l.saturation)
            blur((if (reading) ReadingGlass.SOFTEN else LiquidRecipe.SOFTEN).toPx())
            val short = size.minDimension
            lens(
                refractionHeight = min(short * LiquidRecipe.BEND_SHARE, LiquidRecipe.BEND_MAX.toPx()),
                refractionAmount = short * LiquidRecipe.PULL,
                depthEffect = true,
                chromaticAberration = true,
            )
        },
        highlight = { Highlight.Default.copy(width = LiquidRecipe.RIM, alpha = LiquidRecipe.RIM_ALPHA,
            style = HighlightStyle.Default(intensity = LiquidRecipe.RIM_LIGHT, angle = 45f, falloff = 1f)) },
        shadow = { null },
        innerShadow = { InnerShadow(radius = 10.dp, offset = androidx.compose.ui.unit.DpOffset(0.dp, 2.dp), alpha = .5f) },
        onDrawSurface = {
            val l = look()
            // A soft top-to-bottom film: a little clearer at the top where the light enters, denser under the type.
            val film = if (reading) ReadingGlass.film(l.film) else ReadingGlass.line(l.film)
            drawRect(Brush.verticalGradient(listOf(l.tint.copy(alpha = film * if (reading) .95f else .82f),
                l.tint.copy(alpha = (film * if (reading) 1.05f else 1.12f).coerceAtMost(1f)))))
            // A faint inner sheen across the top third, inside the glass only.
            drawRect(Brush.verticalGradient(0f to Color.White.copy(alpha = .10f), .38f to Color.Transparent),
                topLeft = Offset.Zero)
            stepLight(wave?.invoke() ?: -1f)
        },
    )
}

/** One quiet front of light that leaves the mark when a step is checked, and is gone before it reaches the far edge. */
private fun DrawScope.stepLight(phase: Float) {
    if (phase <= 0f || phase >= 1f) return
    val age = 1f - (1f - phase) * (1f - phase)
    val strength = (phase / .11f).coerceAtMost(1f) * (1f - ((phase - .46f) / .54f).coerceIn(0f, 1f))
    val from = Offset(if (layoutDirection == LayoutDirection.Rtl) size.width - 34.dp.toPx() else 34.dp.toPx(), 28.dp.toPx())
    drawCircle(Color.White.copy(alpha = .16f * strength), hypot(size.width, size.height) * age, from, style = Stroke(12.dp.toPx()))
}

/**
 * One material for every floating surface while Glass is chosen: the empty bar, typing, listening, the working card and
 * the opened card all call this, so the owner sees one Cyclone and not five. With no picture of the app below it is the
 * same smoke the Ask bar uses; with High contrast or Lite it is the same solid panel.
 */
@Composable
internal fun Modifier.oneGlass(radius: Dp, blur: BlurPanel, reading: Boolean = true): Modifier {
    val decor = LocalWaterDecor.current
    val access = waterAccess()
    val route = WaterPolicy.choose(true, true, decor != null, !OverlayLite.active, access.noMotion, access.extendedContrast)
    val source = decor.takeIf { route == WaterRoute.OWNED }
    return waterShell(if (source == null) then(blur.modifier) else this, source,
        LocalWaterCut.current.copy(trim = radius.value), night = true, opaque = route == WaterRoute.OPAQUE, lift = blur.lift,
        paused = true, dockPop = true, working = reading)
}
