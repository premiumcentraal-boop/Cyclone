package com.cyclone.mobile.ui.v32.ask

/**
 * How much optical work the glass does (R5), as three presets the owner can pick (Settings › Visual quality).
 * - [FULL] is Premium, the designed look: every panel blurs and lenses, the light follows the phone's tilt, the dots
 *   breathe, the overlay's glass bends a live picture of the app below and the Trace Field fills the screen.
 * - [STANDARD] keeps the same look and drops the work that runs all the time: the light rests (no gravity sensor and
 *   no glass clock), the overlay's picture of the app below refreshes half as often, the Trace Field stays at the edge
 *   and the rain runs at 20 frames a second. Blur, lens, motion and sizes stay.
 * - [LITE] keeps the words, layout, colours, rims and shine with the least work: no live AI or working background, no decorative Trace Field or decoder, no lens on
 *   the AI page, no cross-window blur, still spinners and sizes that snap (see OverlayLite).
 */
enum class GlassQuality(val label: String) { FULL("Premium"), STANDARD("Standard"), LITE("Lite");
    /** One preset down (Premium → Standard → Lite). */
    fun lower(): GlassQuality = entries[(ordinal + 1).coerceAtMost(entries.lastIndex)]
}

/** The owner's choice in Settings › Appearance › Visual quality. FULL keeps its stored name; it reads "Premium". */
enum class QualityMode(val label: String) { AUTO("Auto"), FULL("Premium"), STANDARD("Standard"), LITE("Lite") }

/** The phone facts Auto decides on. Pure, so the choice is tested without a device. */
data class DeviceClass(
    val lowRam: Boolean,
    val totalRamGb: Double,
    val cores: Int,
    /** Android's media performance class (0 when the phone does not declare one, 31+ when it does). */
    val performanceClass: Int,
)

object QualityPolicy {
    /**
     * Auto picks by what the phone can do:
     * - LITE on phones that are clearly older or budget: Android's low-RAM flag, under 4.5 GB of RAM, fewer than 6
     *   cores, or no declared performance class together with under 6 GB;
     * - PREMIUM (FULL) on phones Android itself rates as recent high-end (media performance class 33 or later, e.g.
     *   Pixel 8) or with 7.5 GB or more and 8 cores;
     * - STANDARD in between.
     * [PassiveFrameSample] can still step it down one preset at a time while it runs.
     */
    fun autoTier(device: DeviceClass): GlassQuality = when {
        !device.totalRamGb.isFinite() || device.totalRamGb <= 0.0 || device.cores < 1 -> GlassQuality.LITE
        device.lowRam -> GlassQuality.LITE
        device.totalRamGb < 4.5 -> GlassQuality.LITE
        device.cores < 6 -> GlassQuality.LITE
        device.performanceClass == 0 && device.totalRamGb < 6.0 -> GlassQuality.LITE
        device.performanceClass >= 33 -> GlassQuality.FULL
        device.totalRamGb >= 7.5 && device.cores >= 8 -> GlassQuality.FULL
        else -> GlassQuality.STANDARD
    }

    /** The owner's choice wins; Auto uses the device, lowered by each step down this phone has taken (0..2). */
    fun resolve(mode: QualityMode, device: DeviceClass, steps: Int): GlassQuality = when (mode) {
        QualityMode.FULL -> GlassQuality.FULL
        QualityMode.STANDARD -> GlassQuality.STANDARD
        QualityMode.LITE -> GlassQuality.LITE
        QualityMode.AUTO -> {
            var tier = autoTier(device)
            repeat(steps.coerceIn(0, 2)) { tier = tier.lower() }
            tier
        }
    }

    /** The line Settings shows under Visual quality. */
    fun explain(mode: QualityMode, resolved: GlassQuality, device: DeviceClass, steps: Int): String = when {
        mode != QualityMode.AUTO -> when (resolved) {
            GlassQuality.FULL -> "Premium: full glass, tilt light and live effects."
            GlassQuality.STANDARD -> "Standard: the same look, without the effects that run all the time."
            GlassQuality.LITE -> "Lite keeps the controls and turns off animated backgrounds."
        }
        steps > 0 -> "Auto moved to ${resolved.label} after some slow frames on this phone."
        resolved == GlassQuality.FULL -> "Auto chose Premium for this phone."
        !device.totalRamGb.isFinite() || device.totalRamGb <= 0.0 || device.cores < 1 ->
            "Auto chose Lite because this phone did not report its full capacity."
        else -> "Auto chose ${resolved.label} for this phone (${"%.1f".format(device.totalRamGb)} GB, ${device.cores} cores)."
    }
}

/** Passive readings from already-rendered frames; a long idle gap is not a slow frame.
 * Two consecutive thirty-frame blocks must both miss the (generous) budget on > 20% of frames.
 * A short burst won't stick the device in Lite. A very slow phone can still fill a block.
 * No frame identities, histories, model information, or device IDs are retained. */
internal class PassiveFrameSample {
    enum class Result { WATCHING, KEEP, STEP_DOWN }
    var result = Result.WATCHING
        private set
    private var seen = 0
    private var late = 0
    private var previousSlow = false

    fun record(durationNs: Long, deadlineNs: Long, firstDraw: Boolean): Result {
        if (result != Result.WATCHING || firstDraw || durationNs <= 0) return result
        val budget = maxOf(16_666_667L, deadlineNs.coerceIn(0, 100_000_000))
        if (durationNs > budget + budget / 2) late++
        if (++seen % BLOCK == 0) {
            val slow = late * 5 > BLOCK
            result = when {
                previousSlow && slow -> Result.STEP_DOWN
                seen >= MAX_FRAMES -> Result.KEEP
                else -> Result.WATCHING
            }
            previousSlow = slow
            late = 0
        }
        return result
    }

    companion object {
        const val BLOCK = 30
        const val MAX_FRAMES = 120
        const val SETTLE_MS = 4_000L
        const val WATCH_MS = 20_000L
    }
}

/**
 * While a finger moves a list the eye is on the content, so the rain holds still (R5): the shared blur stays cached
 * and scrolling costs almost nothing. It resumes [RESUME_MS] after the last scroll.
 */
object AskMotion {
    const val RESUME_MS = 350L
    @Volatile var lastScrollMs = 0L
    fun scrolled(nowMs: Long) { lastScrollMs = nowMs }
    fun holding(nowMs: Long): Boolean = nowMs - lastScrollMs < RESUME_MS
}
