package com.cyclone.mobile.gesture

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import org.json.JSONObject

/** What a scroll is for. It decides how far the page should move, as a share of what is visible of the list. */
enum class ScrollPurpose(val least: Float, val most: Float) {
    /** One or two rows further. */
    NUDGE(0.18f, 0.32f),

    /** Reading on: nearly a page, and the last rows stay in sight so nothing is passed over. */
    READ(0.66f, 0.82f),

    /** Looking for one thing: as far as it goes without passing over a row. */
    SEARCH(0.76f, 0.88f),

    /** On to the far end; what lies between does not matter. */
    FAR(1.6f, 2.6f);

    companion object {
        fun parse(raw: String?): ScrollPurpose? = when (raw?.trim()?.lowercase()) {
            "short", "nudge", "little" -> NUDGE
            "page", "read" -> READ
            "search" -> SEARCH
            "far" -> FAR
            else -> null
        }
    }
}

/** One movement of the finger as a list feels it: how far it was dragged and how fast it was let go. */
data class ScrollStroke(val travelPx: Float, val liftPxPerS: Float)

/** What the page did. */
sealed interface ScrollOutcome {
    /** The same rows were found again, this much further. */
    data class Moved(val px: Float) : ScrollOutcome

    /** Another part of the page, with nothing of what was there before: it went further than what was in sight. */
    data object Beyond : ScrollOutcome

    /** A feed showed its next one: the buttons stayed and what they belong to is another. */
    data object Turned : ScrollOutcome

    /** Everything stands where it stood. */
    data object Still : ScrollOutcome
}

/** Android's own rolling-out of a list after a flick: how far and how long, from the speed at lift-off. */
object FlingPhysics {
    private const val FRICTION = 0.015
    private val SLOWING = ln(0.78) / ln(0.9)

    private fun pull(density: Float) = FRICTION * 9.80665 * 39.37 * (density * 160.0) * 0.84
    private fun strength(speed: Float, density: Float) = ln(0.35 * speed / pull(density))

    /** Slower than this and a list simply stops where the finger left it. */
    fun rolls(speed: Float, density: Float): Boolean = speed >= 50f * density

    fun distancePx(speed: Float, density: Float): Float =
        if (!rolls(speed, density)) 0f else (pull(density) * exp(SLOWING / (SLOWING - 1) * strength(speed, density))).toFloat()

    fun durationMs(speed: Float, density: Float): Long =
        if (!rolls(speed, density)) 0L else (1000.0 * exp(strength(speed, density) / (SLOWING - 1))).toLong()
}

/**
 * How one list answers the finger. Two numbers carry it: how much of the drag it follows ([drag]) and how far it rolls out
 * compared with an ordinary Android list ([roll]). [doubt] is how far off the guesses about the rolling were, as a share of it;
 * a slow drag that came out right says nothing about that. It starts as an ordinary list and is corrected after every scroll, more by the first ones than by later ones.
 */
data class ScrollFeel(
    val drag: Float = 1f,
    val roll: Float = 0.7f,
    val doubt: Float = 0.3f,
    val known: Int = 0,
    /** So many scrolls in a row that put a wholly other page there, however soft they were. */
    val whole: Int = 0,
) {
    /** A feed that shows one thing at a time: it turns a page or comes back, whatever the strength. */
    val turnsPages: Boolean get() = whole >= 3

    fun expectPx(stroke: ScrollStroke, density: Float): Float =
        drag * stroke.travelPx + roll * FlingPhysics.distancePx(stroke.liftPxPerS, density)

    fun learn(stroke: ScrollStroke, outcome: ScrollOutcome, visiblePx: Float, density: Float): ScrollFeel {
        val expected = expectPx(stroke, density)
        val rolled = FlingPhysics.distancePx(stroke.liftPxPerS, density)
        return when (outcome) {
            // The end of a list, a page that was loading or one that sprang back: it says nothing about the finger.
            ScrollOutcome.Still -> this
            ScrollOutcome.Turned -> copy(known = known + 1, whole = whole + 1)
            ScrollOutcome.Beyond -> {
                // At least everything that was in sight went by. Never read as less than what was expected.
                val more = if (rolled > 0.05f * visiblePx) (visiblePx * 1.1f - drag * stroke.travelPx) / rolled else roll
                val short = expected < visiblePx * 0.75f
                copy(roll = if (more > roll) (roll + (more - roll) * 0.5f).coerceAtMost(MOST_ROLL) else roll,
                    doubt = (doubt * 0.7f + 0.3f * 0.4f).coerceIn(LEAST_DOUBT, 1f), known = known + 1, whole = if (short) whole + 1 else whole)
            }
            is ScrollOutcome.Moved -> {
                val moved = outcome.px
                if (moved < 4f) return this
                val pace = maxOf(0.25f, 1f / (known + 1.5f))
                val next = if (rolled > 0.12f * stroke.travelPx) {
                    val seen = ((moved - drag * stroke.travelPx) / rolled).coerceIn(0f, MOST_ROLL)
                    val off = (abs(moved - expected) / rolled).coerceAtMost(1f)
                    copy(roll = roll + (seen - roll) * pace, doubt = (doubt * 0.7f + off * 0.3f).coerceIn(LEAST_DOUBT, 1f))
                } else copy(drag = (drag + (moved / stroke.travelPx - drag) * pace).coerceIn(0.3f, 1.6f))
                next.copy(known = known + 1, whole = 0)
            }
        }
    }

    fun toJson(): JSONObject = JSONObject().put("drag", round(drag)).put("roll", round(roll)).put("doubt", round(doubt))
        .put("known", known).put("whole", whole)

    companion object {
        private const val MOST_ROLL = 3f
        private const val LEAST_DOUBT = 0.08f
        private fun round(v: Float) = Math.round(v * 1000) / 1000.0

        fun fromJson(json: JSONObject): ScrollFeel = ScrollFeel(
            json.optDouble("drag", 1.0).toFloat().coerceIn(0.3f, 1.6f), json.optDouble("roll", 0.7).toFloat().coerceIn(0f, MOST_ROLL),
            json.optDouble("doubt", 0.3).toFloat().coerceIn(LEAST_DOUBT, 1f), json.optInt("known", 0).coerceAtLeast(0), json.optInt("whole", 0).coerceAtLeast(0))
    }
}

/** The movement that was chosen, with what it is expected to do. */
data class PlannedScroll(val swipe: PlannedSwipe, val stroke: ScrollStroke, val aimPx: Float, val expectedPx: Float, val rollsMs: Long)

/**
 * Chooses the movement for one scroll. The hand model proposes ordinary thumb movements of every length and speed; the feel
 * says where each would bring the page; one that lands in the range asked for is played. So the page goes where it should
 * while no two movements are the same. Rolling out is what a list decides itself, so the less a list is known, the more the
 * choice leans to movements that stay under the finger.
 */
object ScrollPlanner {
    private const val TRIES = 40
    private const val CLOSE = 0.05f

    fun plan(feel: ScrollFeel, purpose: ScrollPurpose, forward: Boolean, region: GestureBounds, viewport: GestureBounds,
        visiblePx: Float, density: Float, handedness: Handedness, rng: GestureRng, allowed: (GesturePoint) -> Boolean): PlannedScroll? {
        val direction = if (forward) SwipeDirection.UP else SwipeDirection.DOWN
        // A feed that turns pages is given an ordinary short swipe: more strength would not show more of it.
        val aim = if (feel.turnsPages) visiblePx * 0.5f else visiblePx * (purpose.least + rng.nextUnit().toFloat() * (purpose.most - purpose.least))
        val most = if (purpose == ScrollPurpose.FAR || feel.turnsPages) Float.MAX_VALUE else visiblePx * 0.93f
        class Option(val it: PlannedScroll, val cost: Float)
        val options = ArrayList<Option>(TRIES)
        repeat(TRIES) {
            val amount = SwipeAmount.entries[(rng.nextUnit() * 4).toInt().coerceIn(0, 3)]
            val speed = SwipeSpeed.entries[(rng.nextUnit() * 3).toInt().coerceIn(0, 2)]
            val lift = 0.62 + rng.nextUnit() * 0.12
            val swipe = HandModel.plan(SwipeIntent(direction, amount, speed, region), viewport, handedness, rng)?.copy(lift = lift) ?: return@repeat
            if (!allowed(swipe.start)) return@repeat
            val travel = abs(swipe.end.y - swipe.start.y)
            val stroke = ScrollStroke(travel, HumanMotion.liftSpeed(swipe.ending, swipe.start.distanceTo(swipe.end), swipe.durationMs, lift))
            val rolled = feel.roll * FlingPhysics.distancePx(stroke.liftPxPerS, density)
            val expected = feel.expectPx(stroke, density)
            val worst = expected + rolled * feel.doubt * 1.5f
            val cost = abs(expected - aim) / visiblePx + rolled * feel.doubt / visiblePx * 0.6f + maxOf(0f, worst - most) / visiblePx * 3f +
                // A slow drag comes back; a flick turns the page.
                if (feel.turnsPages && swipe.ending != StrokeEnding.FLICK) 1f else 0f
            options += Option(PlannedScroll(swipe, stroke, aim, expected, FlingPhysics.durationMs(stroke.liftPxPerS, density)), cost)
        }
        val best = options.minOfOrNull { it.cost } ?: return null
        val good = options.filter { it.cost <= best + CLOSE }
        return good[(rng.nextUnit() * good.size).toInt().coerceIn(0, good.lastIndex)].it
    }
}
