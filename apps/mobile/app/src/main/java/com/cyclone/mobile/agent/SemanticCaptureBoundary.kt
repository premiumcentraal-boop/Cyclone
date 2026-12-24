package com.cyclone.mobile.agent

import org.json.JSONObject

/** Lightweight metadata samples surround exactly one semantic traversal. No projection can recapture. */
data class ObservationSurface(
    val sessionId: String, val displayId: Int, val scope: String,
    val windowSignature: String, val width: Int, val height: Int, val rotation: Int,
    val revision: Long, val profileId: Int? = null,
)

class CaptureChanged : IllegalStateException("OBSERVATION_CHANGED_DURING_CAPTURE")

data class CapturedSemantic<T>(
    val semantic: T, val surface: ObservationSurface, val startMs: Long, val endMs: Long,
    val image: JSONObject?, val imageStartMs: Long?, val imageEndMs: Long?,
)

object SemanticCaptureBoundary {
    fun workspaceProfile(plane: com.cyclone.mobile.runtime.session.SessionPlane,
        holder: com.cyclone.mobile.runtime.workspaces.WorkspaceLease?,
        workspace: com.cyclone.mobile.runtime.workspaces.Workspace?): Int? {
        val id = plane.workspaceId ?: return null
        if (holder?.workspaceId != id || holder.generation != plane.workspaceGeneration || workspace?.id != id) throw CaptureChanged()
        return workspace.androidUserId
    }
    /**
     * Driver 9.3: the grips Android puts at both ends of selected words are windows of their own. They stand there after any
     * hold on a web page and move with every line that moves, and each time the whole page counted as another one: no press
     * and no reading went through. A window that is this small, takes no typing and isn't in use says nothing about which page
     * this is. What lies over a press or a swipe is checked where the finger lands.
     */
    private fun speck(window: com.cyclone.mobile.UiWindowSnapshot, screen: Long): Boolean =
        window.type == 1 && !window.active && !window.focused && area(window) * SPECK < screen
    private fun area(window: com.cyclone.mobile.UiWindowSnapshot): Long =
        (window.bounds.right - window.bounds.left).coerceAtLeast(0).toLong() * (window.bounds.bottom - window.bounds.top).coerceAtLeast(0)
    /** Smaller than one part in so many of the largest window. */
    private const val SPECK = 200

    /**
     * Driver 9.4: Cyclone's own bar holds the keyboard after the owner typed a task in it. Android then says that no app is
     * in use, and says so until a moment after the bar has stepped back, so every movement over a page was refused by
     * Cyclone itself. The bar lies over the page; the page under it is the one in use. A panel, a keyboard or anything else
     * of Android's that is in use stays what it is. [windows] must still hold the overlay windows (type 4).
     */
    fun pageInUse(windows: List<com.cyclone.mobile.UiWindowSnapshot>): List<com.cyclone.mobile.UiWindowSnapshot> {
        val pages = windows.filter { it.type == 1 }
        if (windows.none { it.type == 4 } || pages.any { it.active && it.focused } ||
            windows.any { it.type != 1 && it.type != 4 && (it.active || it.focused) }) return windows
        val screen = windows.maxOf(::area)
        val page = pages.singleOrNull { it.active || it.focused } ?: pages.filterNot { speck(it, screen) }
            .maxWithOrNull(compareBy(::area, com.cyclone.mobile.UiWindowSnapshot::layer)) ?: return windows
        return windows.map { if (it.id == page.id) it.copy(active = true, focused = true) else it }
    }

    /** A page with no words and nothing to press, type in or scroll: a picture, a game, or a page that was not there yet. */
    fun tellsNothing(nodes: List<com.cyclone.mobile.UiNodeSnapshot>): Boolean = nodes.none { it.text.isNotBlank() || it.contentDescription.isNotBlank() ||
        it.clickable || it.editable || it.scrollable }

    fun windowSignature(windows: List<com.cyclone.mobile.UiWindowSnapshot>): String = pageInUse(windows)
        .filter { it.type != 4 && it.id != 0x0C4C0E }
        .let { shown -> val screen = shown.maxOfOrNull(::area) ?: 0L; shown.filterNot { speck(it, screen) } }.sortedBy { it.id }.joinToString("|") {
            "${it.id}:${it.type}:${it.layer}:${it.active}:${it.focused}:${it.bounds.left},${it.bounds.top},${it.bounds.right},${it.bounds.bottom}"
        }
    /**
     * The same windows in the same use, though the page in use may have moved (it was still sliding into its place). A keyboard,
     * a panel or a window that isn't in use must stand exactly where it stood: it can have moved over what is touched.
     */
    fun sameWindows(one: String, other: String): Boolean {
        fun lines(signature: String) = signature.split('|').map { line ->
            val part = line.split(':')
            if (part.size == 6 && part[1] == "1" && (part[3] == "true" || part[4] == "true")) line.substringBeforeLast(':') else line
        }
        return lines(one) == lines(other)
    }

    /** Between two pages, for a moment, no window is in use: a reading then finds an empty screen. */
    const val NOBODY = "no window in use"

    /** The app window in use that reaches outside the screen: it is still on its way in. Null when everything has arrived. */
    fun stillArriving(windows: List<com.cyclone.mobile.UiWindowSnapshot>, width: Int, height: Int): String? =
        if (windows.none { it.active || it.focused }) NOBODY else windows
        .firstOrNull { it.type == 1 && (it.active || it.focused) && area(it) * 2 >= width.toLong() * height &&
            (it.bounds.left < 0 || it.bounds.top < 0 || it.bounds.right > width || it.bounds.bottom > height) }
        ?.let { "${it.id}@${it.bounds.left},${it.bounds.top}" }

    private fun imageGeometryMatches(image: JSONObject, surface: ObservationSurface): Boolean {
        val bounds = image.optJSONObject("displayBounds")
        if (bounds == null) return image.optInt("width") == surface.width && image.optInt("height") == surface.height
        val left = bounds.optInt("left", -1); val top = bounds.optInt("top", -1)
        val right = bounds.optInt("right", -1); val bottom = bounds.optInt("bottom", -1)
        return left >= 0 && top >= 0 && right <= surface.width && bottom <= surface.height &&
            right > left && bottom > top && image.optInt("width") == right - left && image.optInt("height") == bottom - top
    }
    /**
     * [tolerateContentChange]: accept a capture during which only the content revision moved (an app that animates
     * all the time) while the window set, size, rotation and scope stayed the same. Only the mapper's last attempt
     * asks for this; its taps still go through PhoneToolExecutor's own freshness checks.
     */
    /**
     * Alpha 109: a read that changed under it is retried in place, after the screen settles, up to [attempts] times
     * while the first one started less than [budgetMs] ago. Before this every race cost the Mind a whole turn.
     * Scope, profile and session changes are not retried: they throw from [surface] or [workspaceProfile] as before.
     */
    fun <T> captureRetrying(surface: () -> ObservationSurface, semantic: () -> T,
        image: (() -> JSONObject)? = null, clock: () -> Long = { android.os.SystemClock.uptimeMillis() },
        settle: () -> Unit = {}, tolerateContentChange: Boolean = false, attempts: Int = 3, budgetMs: Long = 900,
        tolerateOnLastTry: Boolean = true): CapturedSemantic<T> {
        val first = clock()
        var tries = 0
        while (true) {
            tries++
            // Alpha 144: a feed that never goes quiet (autoplay, a refreshing tray) changed under every read, and each one
            // cost the Mind a whole turn (field test 143: 5-7 per Instagram run). The last try accepts a read during which
            // only the content moved; the window set, size, rotation, scope, profile and session must still hold, and
            // every tap is revalidated by the executor anyway.
            val last = tries >= attempts || clock() - first >= budgetMs
            try {
                return capture(surface, semantic, image, clock, settle, tolerateContentChange || (tolerateOnLastTry && last))
            } catch (changed: CaptureChanged) {
                if (last) throw changed
            }
        }
    }

    fun <T> capture(surface: () -> ObservationSurface, semantic: () -> T,
        image: (() -> JSONObject)? = null, clock: () -> Long = { android.os.SystemClock.uptimeMillis() },
        settle: () -> Unit = {}, tolerateContentChange: Boolean = false): CapturedSemantic<T> {
        settle()
        val start = clock()
        val before = surface()
        val tree = semantic()
        val end = clock()
        val after = surface()
        if (before != after && !(tolerateContentChange && before.copy(revision = 0) == after.copy(revision = 0))) throw CaptureChanged()
        val imageStart = image?.let { clock() }
        val pixels = image?.let { capture -> runCatching { capture() }.getOrElse {
            if (it is java.util.concurrent.CancellationException || it is InterruptedException) throw it
            JSONObject().put("available", false).put("errorCode", "SCREENSHOT_FAILED")
        } }
        val imageEnd = image?.let { clock() }
        // The picture may show a page on which only the content went on moving (a video, an animation), when the caller
        // accepts that for the words as well. Another window, size, rotation or scope never.
        val shown = if (image == null) before else surface()
        if (before != shown && !(tolerateContentChange && before.copy(revision = 0) == shown.copy(revision = 0))) throw CaptureChanged()
        val accepted = pixels?.let {
            val frameTime = if (it.isNull("capturedAtMonotonicMs")) -1L else it.optLong("capturedAtMonotonicMs", -1)
            val valid = it.optBoolean("available", true) && it.optString("sessionId") == before.sessionId &&
                it.optInt("displayId", -1) == before.displayId && imageGeometryMatches(it, before) && frameTime in imageStart!!..imageEnd!! &&
                // Counted from the end of the reading: the check above proved the page stood still while it was read, so a
                // long page does not use up the time its picture may take.
                imageEnd!! - end in 0..ObservationCoherence.MAX_CAPTURE_SKEW_MS
            if (valid) com.cyclone.mobile.gateway.ScreenMatch.shallow(it).put("available", true).put("association", if (before == shown) "same_generation" else "same_windows")
            else JSONObject().put("available", false).put("errorCode", if (it.optBoolean("available", true)) "IMAGE_CAPTURE_SKEW" else "SCREENSHOT_FAILED")
                .put("tookMs", imageEnd!! - end)
        }
        return CapturedSemantic(tree, before, start, end, accepted, imageStart, imageEnd)
    }
}
