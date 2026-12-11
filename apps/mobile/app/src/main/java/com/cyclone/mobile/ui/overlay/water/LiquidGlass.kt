package com.cyclone.mobile.ui.overlay.water

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.highlight.HighlightStyle
import com.kyant.backdrop.shadow.InnerShadow
import kotlin.math.min

/**
 * Liquid Glass in the Apple sense: the glass is clear, the picture behind it is bent at the rim (a lens that grows
 * towards the edge, with a little colour split), lifted in saturation, barely blurred, and lit by a thin specular rim.
 * The light and colour come from what is behind; the glass itself only adds a soft dark film so white type stays
 * readable. The film follows how bright the picture under the glass is ([LiquidFilm]).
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
    /** A breath of blur: Apple's glass keeps the picture behind recognisable. */
    val SOFTEN: Dp = 1.5.dp
    /** The specular rim: a thin line of light, brightest where the light falls. */
    val RIM: Dp = 1.6.dp
    const val RIM_ALPHA = 1f
    /** How bright the rim is where the light falls (top left and bottom right), added to the picture. */
    const val RIM_LIGHT = .8f
}

/** The dark film that keeps white type readable on the glass. Pure, so it is unit tested. */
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

/** The film for [decor]: measured over another app, the middle film over Cyclone's own layer. */
internal fun liquidFilm(decor: WaterDecor): () -> Float {
    val screen = decor.backdrop as? ScreenBackdrop ?: return { LiquidFilm.alpha(null) }
    return { LiquidFilm.alpha(screen.brightnessUnder()) }
}

internal fun Modifier.liquidGlass(backdrop: Backdrop, corner: Dp, film: () -> Float): Modifier {
    val shape = RoundedCornerShape(corner)
    return drawBackdrop(
        backdrop = backdrop,
        shape = { shape },
        effects = {
            vibrancy()
            blur(LiquidRecipe.SOFTEN.toPx())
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
            val a = film()
            // A soft top-to-bottom film: a little clearer at the top where the light enters, denser under the type.
            drawRect(Brush.verticalGradient(listOf(Color(0xff0c1016).copy(alpha = a * .82f),
                Color(0xff0a0d12).copy(alpha = (a * 1.12f).coerceAtMost(1f)))))
            // A faint inner sheen across the top third, inside the glass only.
            drawRect(Brush.verticalGradient(0f to Color.White.copy(alpha = .10f), .38f to Color.Transparent),
                topLeft = Offset.Zero)
        },
    )
}
