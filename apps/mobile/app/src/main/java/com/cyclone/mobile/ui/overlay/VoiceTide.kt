package com.cyclone.mobile.ui.overlay

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.cyclone.mobile.ui.overlay.glass.GlassLight
import com.cyclone.mobile.ui.overlay.glass.GlassOptics
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Live voice's tide (the Classic blue redesign): when Cyclone listens or talks, the Ask card fills with blue.
 * Three layers of waves rise in from the bottom edge, roll across the card and swell with the voice (the owner's
 * microphone while listening, Cyclone's own speech while it talks); a glint sweeps across as the tide comes in, and the
 * card's edge stays lit from the side the phone tilts towards, brighter while someone speaks.
 *
 * Decoration only: no touch, semantics or text. Lite and Android's "remove animations" draw one still tide (no clock).
 * The level is a loudness number between 0 and 1; no sound is kept or sent.
 */
internal object VoiceTide {
    /** How fast the shown level climbs to a louder voice and settles after it, per second. */
    const val ATTACK_PER_S = 18f
    const val RELEASE_PER_S = 4f
    /** How long the tide takes to come in. */
    const val ENTER_MS = 760
    /** The clock wraps here; every wave speed is a whole number of hundredths of a cycle per second, so it is seamless. */
    const val WRAP_S = 100f
    /** Glass: how bright the light at the lower edge is at rest, and how much the loudest voice adds. */
    const val LIGHT_REST = 0.10f
    const val LIGHT_VOICE = 0.26f
    /** The resting swell with no voice, as a level. */
    const val REST = 0.16f

    /** The shown level after [dt] seconds: quick to rise with a word, slow to fall, so a wave swells and then settles. */
    fun follow(shown: Float, target: Float, dt: Float): Float {
        val goal = target.coerceIn(0f, 1f)
        val rate = if (goal > shown) ATTACK_PER_S else RELEASE_PER_S
        val k = 1f - exp(-rate * dt.coerceAtLeast(0f))
        return shown + (goal - shown) * k
    }

    /** Wave height for the wave band [band] tall: a calm swell at rest, up to about a fifth of the band when loud. */
    fun amplitude(band: Float, level: Float, maxPx: Float): Float =
        min(maxPx, band * (0.045f + 0.16f * level.coerceIn(0f, 1f)))

    /** Android's recognizer reports roughly -2..10 dB while someone speaks; mapped to 0..1 for dictation's bars. */
    fun fromRmsDb(db: Float): Float = if (db.isNaN()) 0f else ((db + 2f) / 12f).coerceIn(0f, 1f)

    /** The voice the tide follows: what is being said right now, the microphone or Cyclone's speech; nothing otherwise. */
    fun audible(listening: Boolean, speaking: Boolean, level: Float): Float =
        if (listening || speaking) level.coerceIn(0f, 1f) else 0f
}

/** Dictation's loudness in the Ask bar (the recognizer's RMS), for the Classic voice button's bars. Only a number, never sound. */
internal object DictationLevel {
    private val current = MutableStateFlow(0f)
    val level: StateFlow<Float> = current.asStateFlow()
    fun rms(db: Float) { current.value = VoiceTide.fromRmsDb(db) }
    fun clear() { current.value = 0f }
}

/** The tide's clock, shown level and entrance, read only while drawing: a louder voice redraws, it never recomposes. */
@Stable
internal class TideState(still: Boolean) {
    var time by mutableFloatStateOf(0f)
        internal set
    var level by mutableFloatStateOf(VoiceTide.REST)
        internal set
    internal val rise = Animatable(if (still) 1f else 0f)
    val still: Boolean = still
}

/**
 * Runs the tide while it is on screen: one frame clock, the level eased towards [level] every frame, and the entrance.
 * Held still (no clock) for Lite and for Android's "remove animations".
 */
@Composable
internal fun rememberVoiceTide(level: () -> Float, still: Boolean = rememberReducedMotion()): TideState {
    val state = remember(still) { TideState(still) }
    val target by rememberUpdatedState(level)
    LaunchedEffect(state) {
        if (state.still) return@LaunchedEffect
        launch { state.rise.animateTo(1f, tween(VoiceTide.ENTER_MS, easing = FastOutSlowInEasing)) }
        var last = 0L
        while (true) {
            withFrameNanos { now ->
                val dt = if (last == 0L) 0.016f else ((now - last) / 1e9f).coerceIn(0f, 0.1f)
                last = now
                state.time = (state.time + dt) % VoiceTide.WRAP_S
                state.level = VoiceTide.follow(state.level, max(VoiceTide.REST, target()), dt)
            }
        }
    }
    return state
}

// The tide is the card's one colour event, so it is bluer than the glass, but in the glass's family (the same hue,
// lighter and only a little more colourful) and see-through enough that the app still shows behind the flood.
private val FloodTop = Color(0xFF264A8E)
private val FloodLow = Color(0xFF2F59AB)
private val WaveBack = Color(0xFF507ED3)
private val WaveMid = Color(0xFF3B6AC5)
private val WaveFrontTop = Color(0xFF305EB7)
private val WaveFrontLow = Color(0xFF234993)
private val EdgeLight = Color(0xFFD8E5FD)
private val EdgeGlow = Color(0xFF6F97E2)

/**
 * Draws the tide over the glass below it and under the card's content, clipped to the card's continuous corners
 * ([radius]). [warm] turns the lit edge to the overlay's warm colour (Cyclone needs the owner).
 */
internal fun Modifier.voiceTide(state: TideState, radius: Dp, warm: Boolean = false): Modifier = drawWithCache {
    val w = size.width
    val h = size.height
    val outline = Path()
    when (val o = com.kyant.capsule.ContinuousRoundedRectangle(radius).createOutline(size, layoutDirection, this)) {
        is androidx.compose.ui.graphics.Outline.Generic -> outline.addPath(o.path)
        is androidx.compose.ui.graphics.Outline.Rounded -> outline.addRoundRect(o.roundRect)
        is androidx.compose.ui.graphics.Outline.Rectangle -> outline.addRect(o.rect)
    }
    // Fast: the same blue and the moving bars, without computing five waves for every frame.
    if (OverlayLite.active) {
        val still = Brush.verticalGradient(listOf(FloodTop.copy(alpha = 0.70f), WaveFrontTop.copy(alpha = 0.92f)))
        val line = Stroke(1.dp.toPx())
        val edge = (if (warm) GlassWarm else EdgeLight).copy(alpha = 0.5f)
        return@drawWithCache onDrawBehind { drawPath(outline, still); drawPath(outline, edge, style = line) }
    }
    // The waves live in the bottom band, behind the Ask row; a taller card (with the owner's words) gets the flood above.
    val band = min(h, 78.dp.toPx())
    val maxAmp = 12.dp.toPx()
    val steps = max(12, (w / 5.dp.toPx()).toInt())
    val dx = w / steps
    val back = Path(); val mid = Path(); val front = Path(); val crest = Path()
    val frontBrush = Brush.verticalGradient(listOf(WaveFrontTop, WaveFrontLow), startY = h - band, endY = h)
    val crestStroke = Stroke(1.2.dp.toPx(), cap = StrokeCap.Round)
    val edgeLine = Stroke(1.3.dp.toPx())
    val edgeHalo = Stroke(4.dp.toPx())

    /** One wave: a main swell and a smaller harmonic travelling the other way, so the surface never looks mechanical. */
    fun wave(path: Path, baseline: Float, amp: Float, length: Float, phase: Float, closed: Boolean) {
        path.reset()
        val k = (2f * PI.toFloat()) / length
        for (i in 0..steps) {
            val x = i * dx
            val y = baseline + amp * sin(k * x + phase) + 0.32f * amp * sin(2.3f * k * x - 1.7f * phase)
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        if (closed) { path.lineTo(w, h); path.lineTo(0f, h); path.close() }
    }

    onDrawBehind {
        val rise = state.rise.value
        val level = state.level
        val t = state.time
        val turn = 2f * PI.toFloat()
        clipPath(outline) {
            // The flood: the glass turns bluer as the tide comes in, still letting the app show through.
            drawRect(Brush.verticalGradient(
                0f to FloodTop.copy(alpha = 0.38f * rise),
                1f to FloodLow.copy(alpha = 0.64f * rise),
            ))
            val amp = VoiceTide.amplitude(band, level, maxAmp)
            // Each layer rises from below the card to its height, with a little lag per layer, so the tide rolls in.
            fun height(fill: Float, lag: Float): Float {
                val r = ((rise - lag) / (1f - lag)).coerceIn(0f, 1f)
                return h - band * fill * r + (1f - r) * (amp + 2f)
            }
            wave(back, height(0.86f, 0f), amp, w * 0.95f, turn * 0.21f * t, closed = true)
            drawPath(back, WaveBack.copy(alpha = 0.50f))
            wave(mid, height(0.64f, 0.08f), amp * 0.85f, w * 0.62f, -turn * 0.33f * t + 1.1f, closed = true)
            drawPath(mid, WaveMid.copy(alpha = 0.70f))
            wave(crest, height(0.64f, 0.08f), amp * 0.85f, w * 0.62f, -turn * 0.33f * t + 1.1f, closed = false)
            drawPath(crest, Color.White.copy(alpha = 0.10f + 0.32f * level), style = crestStroke)
            wave(front, height(0.42f, 0.16f), amp * 0.65f, w * 0.44f, turn * 0.47f * t + 2.3f, closed = true)
            drawPath(front, frontBrush, alpha = 0.88f)
            wave(crest, height(0.42f, 0.16f), amp * 0.65f, w * 0.44f, turn * 0.47f * t + 2.3f, closed = false)
            drawPath(crest, Color.White.copy(alpha = 0.08f + 0.26f * level), style = crestStroke)
            // A glint sweeps across once as the tide comes in.
            val glint = sin(PI.toFloat() * rise)
            if (glint > 0.01f && !state.still) {
                val at = -0.35f * w + 1.7f * w * rise
                drawRect(Brush.horizontalGradient(
                    0f to Color.Transparent, 0.5f to Color.White.copy(alpha = 0.16f * glint), 1f to Color.Transparent,
                    startX = at - 0.22f * w, endX = at + 0.22f * w,
                ))
            }
        }
        litEdge(outline, state, warm, edgeLine, edgeHalo, 1f)
    }
}

/**
 * Glass's voice: the glass stays as it is, a soft light rises at the lower edge with the voice and the edge brightens.
 * No waves and no flood, so listening is the same bar as typing.
 */
internal fun Modifier.voiceLight(state: TideState, radius: Dp, warm: Boolean = false): Modifier = drawWithCache {
    val outline = Path()
    when (val o = com.cyclone.mobile.ui.overlay.water.Squircle(radius).createOutline(size, layoutDirection, this)) {
        is androidx.compose.ui.graphics.Outline.Generic -> outline.addPath(o.path)
        is androidx.compose.ui.graphics.Outline.Rounded -> outline.addRoundRect(o.roundRect)
        is androidx.compose.ui.graphics.Outline.Rectangle -> outline.addRect(o.rect)
    }
    val line = Stroke(1.1.dp.toPx())
    val halo = Stroke(3.dp.toPx())
    val tall = min(size.height, 78.dp.toPx())
    onDrawBehind {
        val level = state.level
        val glow = (VoiceTide.LIGHT_REST + VoiceTide.LIGHT_VOICE * level) * state.rise.value
        val wide = size.width * (0.42f + 0.16f * level)
        val at = Offset(size.width / 2f, size.height)
        clipPath(outline) {
            // A flat pool of light: a circle drawn squashed to the bar's height.
            scale(1f, tall / wide, pivot = at) {
                drawCircle(Brush.radialGradient(listOf((if (warm) GlassWarm else GlassAccent).copy(alpha = glow), Color.Transparent),
                    center = at, radius = wide), wide, at)
            }
        }
        litEdge(outline, state, warm, line, halo, 0.6f)
    }
}

/** The card's edge, lit from where the phone leans and brighter while someone speaks. */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.litEdge(outline: Path, state: TideState, warm: Boolean,
                                                                     edgeLine: Stroke, edgeHalo: Stroke, gain: Float) {
    val w = size.width
    val h = size.height
    val rise = state.rise.value * gain
    val level = state.level
    // The edge stays lit from where the phone leans (the Classic shine), and brightens while someone speaks.
    val degrees = GlassOptics.rimRotationDegrees(GlassLight.x, GlassLight.y)
    val a = (((degrees / 360f) % 1f) + 1f) % 1f
    val light = if (warm) GlassWarm else EdgeLight
    val stops = listOf(a to light, (a + 0.5f) % 1f to light.copy(alpha = 0.45f))
    val colors = buildList {
        stops.forEach { (at, color) ->
            add((at - 0.2f + 1f) % 1f to Color.Transparent); add(at to color); add((at + 0.2f) % 1f to Color.Transparent)
        }
    }.sortedBy { it.first }.toTypedArray()
    val sweep = Brush.sweepGradient(*colors, center = Offset(w / 2f, h / 2f))
    val strength = (0.55f + 0.45f * level) * rise
    drawPath(outline, (if (warm) GlassWarm else EdgeGlow).copy(alpha = (0.14f + 0.30f * level) * rise), style = edgeHalo)
    drawPath(outline, sweep, alpha = strength, style = edgeLine)
}

/**
 * The talk button's face while voice is live: five bars that move with the voice the tide follows. Still in Lite and
 * with animations off; the button around it carries the touch and the words.
 */
@Composable
internal fun VoiceBars(state: TideState, warm: Boolean, modifier: Modifier = Modifier.size(22.dp),
    color: Color = if (warm) GlassWarm else Color.White) {
    Canvas(modifier) {
        val bars = 5
        val gap = size.width / (bars * 2f - 1f)
        val t = state.time
        for (i in 0 until bars) {
            val shape = floatArrayOf(0.45f, 0.8f, 1f, 0.8f, 0.45f)[i]
            val wobble = if (state.still) 0.7f else 0.6f + 0.4f * sin(2f * PI.toFloat() * (0.9f + 0.17f * i) * t + i * 1.3f)
            val tall = (0.22f + 0.78f * state.level * shape * wobble).coerceIn(0.18f, 1f) * size.height
            val x = i * gap * 2f
            drawRoundRect(color, Offset(x, (size.height - tall) / 2f), Size(gap, tall), CornerRadius(gap / 2f))
        }
    }
}
