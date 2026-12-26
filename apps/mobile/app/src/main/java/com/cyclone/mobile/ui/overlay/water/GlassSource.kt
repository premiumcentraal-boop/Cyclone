package com.cyclone.mobile.ui.overlay.water

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.graphics.Paint
import android.graphics.Picture
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.kyant.backdrop.Backdrop
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * The picture of the app under Cyclone's overlay that the Glass shader bends (owner decision after Alpha 7: Glass
 * refracts other apps too). Android never lets one window read another's pixels, so the source is Android 14's
 * accessibility window screenshot of the app window alone (never Cyclone's own windows, so the glass never sees itself).
 *
 * Privacy: the picture is a small downscaled copy held in memory only, for drawing. It is never written to a file,
 * logged, sent or kept after the glass leaves the screen. A window that forbids capture (FLAG_SECURE: banking,
 * codes) returns no picture: the glass then shows its capture-free frosted look and nothing is retried for it.
 *
 * Freshness: while the app under the glass moves (scroll, content change) the last picture stays, so the glass keeps
 * one look instead of flipping to Android's plain blur; once the app settles a new picture replaces it. During a run Cyclone's own observations feed it and no
 * extra capture is taken, so the agent's screenshot budget is never spent on looks.
 */
object GlassSource {
    /** [image] covers the app window at [origin] on screen, [scale] screen pixels per image pixel. */
    class Frame internal constructor(val image: ImageBitmap, val origin: IntOffset, val windowSize: IntSize,
                                     val scale: Float, val revision: Long, val takenAt: Long,
                                     internal val brightness: Brightness? = null,
                                     /** The window the picture was taken of; it is never shown over another one. */
                                     val window: Int = NO_WINDOW) {
        /** Mean brightness (0..1) of the app under a screen rectangle, or null outside the picture. */
        fun brightnessUnder(left: Float, top: Float, width: Float, height: Float): Float? =
            toneUnder(left, top, width, height)?.luma

        /** Mean brightness and colour of the app under a screen rectangle, or null outside the picture. */
        fun toneUnder(left: Float, top: Float, width: Float, height: Float): Tone? =
            brightness?.tone((left - origin.x) / windowSize.width, (top - origin.y) / windowSize.height,
                width / windowSize.width, height / windowSize.height)
    }

    /** Mean brightness and colour (sRGB 0..1) of a region. Numbers only; never the picture itself. */
    data class Tone(val luma: Float, val red: Float, val green: Float, val blue: Float, val peak: Float = luma) {
        /** How colourful the region is: 0 for white, grey or black. */
        val chroma: Float get() = maxOf(red, green, blue) - minOf(red, green, blue)
    }

    /** A coarse grid of mean brightness and colour over the picture, so the glass can follow the app below. */
    internal class Brightness(private val columns: Int, private val rows: Int, private val cells: FloatArray,
                              private val colours: FloatArray = FloatArray(cells.size * 3)) {
        fun mean(x: Float, y: Float, w: Float, h: Float): Float? = tone(x, y, w, h)?.luma

        fun tone(x: Float, y: Float, w: Float, h: Float): Tone? {
            if (x + w <= 0f || y + h <= 0f || x >= 1f || y >= 1f) return null
            val c0 = (x * columns).toInt().coerceIn(0, columns - 1); val c1 = ((x + w) * columns).toInt().coerceIn(c0, columns - 1)
            val r0 = (y * rows).toInt().coerceIn(0, rows - 1); val r1 = ((y + h) * rows).toInt().coerceIn(r0, rows - 1)
            var sum = 0f; var red = 0f; var green = 0f; var blue = 0f; var n = 0; var peak = 0f
            for (r in r0..r1) for (c in c0..c1) {
                val i = r * columns + c
                peak = maxOf(peak, cells[i])
                sum += cells[i]; red += colours[i * 3]; green += colours[i * 3 + 1]; blue += colours[i * 3 + 2]; n++
            }
            return if (n == 0) null else Tone(sum / n, red / n, green / n, blue / n, peak)
        }

        companion object {
            const val COLUMNS = 12
            const val ROWS = 24
            /** [argb] is a picture [width] x [height]; each cell averages a sparse sample of its pixels. */
            fun of(argb: IntArray, width: Int, height: Int): Brightness {
                val cells = FloatArray(COLUMNS * ROWS); val colours = FloatArray(COLUMNS * ROWS * 3)
                for (r in 0 until ROWS) for (c in 0 until COLUMNS) {
                    val x0 = c * width / COLUMNS; val x1 = ((c + 1) * width / COLUMNS).coerceAtLeast(x0 + 1)
                    val y0 = r * height / ROWS; val y1 = ((r + 1) * height / ROWS).coerceAtLeast(y0 + 1)
                    var sum = 0f; var red = 0f; var green = 0f; var blue = 0f; var n = 0
                    var y = y0
                    while (y < y1 && y < height) {
                        var x = x0
                        while (x < x1 && x < width) {
                            val p = argb[y * width + x]
                            val pr = ((p shr 16) and 255) / 255f; val pg = ((p shr 8) and 255) / 255f; val pb = (p and 255) / 255f
                            sum += .2126f * pr + .7152f * pg + .0722f * pb
                            red += pr; green += pg; blue += pb
                            n++; x += 2
                        }
                        y += 2
                    }
                    val i = r * COLUMNS + c
                    if (n > 0) { cells[i] = sum / n; colours[i * 3] = red / n; colours[i * 3 + 1] = green / n; colours[i * 3 + 2] = blue / n }
                }
                return Brightness(COLUMNS, ROWS, cells, colours)
            }
        }
    }

    const val NO_WINDOW = -1
    /** Each image pixel covers this many screen pixels. The rim of the glass is clear, so the copy may not be much coarser. */
    const val DOWNSCALE = 2
    /** A new picture melts into the one before; swapped at once, the glass flickered every time the app below settled. */
    const val MELT_MS = 240
    /** Quiet time after the screen moves before a new picture is taken. */
    const val SETTLE_MS = 260L
    /** Never two looks-only captures closer than this (Android limits accessibility screenshots). */
    const val MIN_INTERVAL_MS = 900L
    /** With no picture yet (the glass just appeared) only Android's own spacing applies (333 ms), so the glass gets
     *  its picture sooner. */
    const val FIRST_INTERVAL_MS = 350L
    /** Android said "too soon" (an agent's or another service's screenshot just ran): try again after this. */
    const val RETRY_MS = 360L
    private const val MAX_RETRIES = 3
    /** This often it looks for the app under a bar that just appeared (about three seconds). */
    private const val MAX_LOOKS = 8

    private val _frame = MutableStateFlow<Frame?>(null)
    val frame: StateFlow<Frame?> = _frame
    /** The app under the glass refuses capture: the frosted look shows. */
    private val _secure = MutableStateFlow(false)
    val secure: StateFlow<Boolean> = _secure
    private val _moving = MutableStateFlow(false)
    val moving: StateFlow<Boolean> = _moving

    private val watchers = AtomicInteger(0)
    private val main = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor()
    @Volatile private var revision = 0L
    @Volatile private var lastCaptureAt = 0L
    @Volatile private var capturing = false
    @Volatile private var retries = 0
    /** Bumped by every clear(): a picture made before it is never shown after it. */
    @Volatile private var epoch = 0L
    @Volatile private var agentBusy: () -> Boolean = { false }
    @Volatile private var wallpaperColour: () -> Int? = { null }
    @Volatile private var capture: ((AccessibilityService.TakeScreenshotCallback) -> Boolean)? = null

    val supported: Boolean get() = Build.VERSION.SDK_INT >= 34
    /** The overlay window is on screen. A hidden overlay never asks for a picture, even with its composition alive. */
    @Volatile private var overlay = false
    /** The voice panel has the bottom of the screen instead; it is the same glass over the same app. */
    @Volatile private var voice = false
    private val shown: Boolean get() = overlay || voice
    val watching: Boolean get() = shown && watchers.get() > 0

    fun overlayShown(visible: Boolean) = nowShown { overlay = visible }
    fun voiceShown(visible: Boolean) = nowShown { voice = visible }

    private fun nowShown(change: () -> Unit) {
        val before = shown
        change()
        if (shown == before) return
        if (shown) main.post { requestCapture() } else clear()
    }

    /** Another window came to the front: a picture of the previous one is never shown over it, and a new one is asked. */
    fun frontWindow(window: Int?) {
        if (window == null || !watching) return
        val stale = _frame.value?.window ?: return
        if (stale == NO_WINDOW || stale == window) return
        clear()
        main.postDelayed(settle, SETTLE_MS)
    }

    /** The accessibility service connects its window capture once; [busy] is true while an agent is acting. */
    fun connect(busy: () -> Boolean, wallpaper: () -> Int? = { null }, takeWindow: (AccessibilityService.TakeScreenshotCallback) -> Boolean) {
        agentBusy = busy
        wallpaperColour = wallpaper
        capture = takeWindow
    }

    fun disconnect() {
        capture = null
        clear()
    }

    /** Called for every screen event of another app (never Cyclone's own windows: those would loop). */
    fun screenChanged() {
        if (!watching) return
        if (!_moving.value) _moving.value = true
        main.removeCallbacks(settle)
        main.postDelayed(settle, SETTLE_MS)
    }

    private val settle = Runnable { requestCapture() }

    /**
     * A Cyclone observation of the app window (no extra capture): reuse it. Safe from any thread. Only the downscale
     * runs on the caller's thread (it owns [screen]); the colour grid runs on the glass's own thread and the hand-over
     * on the main thread, so a run's observation is never held up by looks.
     */
    fun ingest(screen: Bitmap, left: Int, top: Int, window: Int = NO_WINDOW) {
        if (!watching || screen.isRecycled) return
        val made = epoch
        val small = runCatching { shrink(screen) }.getOrNull() ?: return
        val width = screen.width; val height = screen.height
        executor.execute {
            if (!watching || made != epoch) { small.recycle(); return@execute }
            runCatching { publish(small, left, top, width, height, made, window) }.onFailure { small.recycle() }
        }
    }

    /** A half-size copy. A window capture (a GPU buffer) shrinks on the GPU: no full-size copy in CPU memory. */
    private fun shrink(screen: Bitmap): Bitmap {
        val w = (screen.width / DOWNSCALE).coerceAtLeast(1)
        val h = (screen.height / DOWNSCALE).coerceAtLeast(1)
        if (screen.config == Bitmap.Config.HARDWARE) gpuShrink(screen, w, h)?.let { return it }
        val source = if (screen.config == Bitmap.Config.HARDWARE) screen.copy(Bitmap.Config.ARGB_8888, false) else screen
        val small = Bitmap.createScaledBitmap(source, w, h, true)
        if (source !== screen && source !== small) source.recycle()
        return small
    }

    private fun gpuShrink(screen: Bitmap, w: Int, h: Int): Bitmap? = runCatching {
        val picture = Picture()
        picture.beginRecording(w, h).drawBitmap(screen, null, Rect(0, 0, w, h), Paint(Paint.FILTER_BITMAP_FLAG))
        picture.endRecording()
        val gpu = Bitmap.createBitmap(picture, w, h, Bitmap.Config.HARDWARE)
        try { gpu.copy(Bitmap.Config.ARGB_8888, false) } finally { gpu.recycle() }
    }.getOrNull()

    /** The window under the glass refused capture (FLAG_SECURE). */
    fun refused() {
        _frame.value = null
        _secure.value = true
        _moving.value = false
    }

    fun clear() {
        epoch += 1
        retries = 0
        main.removeCallbacks(settle)
        _frame.value = null
        _secure.value = false
        _moving.value = false
    }

    private const val WALLPAPER_UNKNOWN = 0xff3a3f48.toInt()

    /** Off the main thread: the colour grid. The hand-over is on the main thread, in order with clear(). */
    private fun publish(small: Bitmap, left: Int, top: Int, width: Int, height: Int, made: Long, window: Int) {
        val pixels = IntArray(small.width * small.height)
        small.getPixels(pixels, 0, small.width, 0, 0, small.width, small.height)
        // Android leaves the wallpaper out of a home screen's picture; the glass was black there over a light wallpaper.
        val filled = pixels.any { it ushr 24 < 255 } && ClearGlass.fill(pixels, runCatching(wallpaperColour).getOrNull() ?: WALLPAPER_UNKNOWN)
        val brightness = Brightness.of(pixels, small.width, small.height)
        val image = (if (filled) Bitmap.createBitmap(pixels, small.width, small.height, Bitmap.Config.ARGB_8888) else small).asImageBitmap()
        main.post {
            // The glass left (or the window changed) while this picture was made: it is never shown.
            if (!watching || made != epoch) { small.recycle(); return@post }
            revision += 1
            lastCaptureAt = SystemClock.uptimeMillis()
            retries = 0
            _frame.value = Frame(image, IntOffset(left, top), IntSize(width, height),
                width.toFloat() / small.width, revision, SystemClock.uptimeMillis(), brightness, window)
            _secure.value = false
            _moving.value = false
        }
    }

    private fun requestCapture() {
        if (!watching || !supported || capturing) return
        val take = capture ?: return
        // A run's own observations feed the glass; looks never compete with the agent for a screenshot.
        if (agentBusy()) return
        // The first picture only waits for Android's own spacing; later ones keep the slower looks-only pace.
        // Standard refreshes half as often as Premium (OverlayEffects).
        val spacing = if (_frame.value == null) FIRST_INTERVAL_MS
            else maxOf(MIN_INTERVAL_MS, com.cyclone.mobile.ui.overlay.OverlayEffects.pictureIntervalMs)
        val wait = lastCaptureAt + spacing - SystemClock.uptimeMillis()
        if (wait > 0) { main.postDelayed(settle, wait); return }
        capturing = true
        lastCaptureAt = SystemClock.uptimeMillis()
        val started = runCatching { take(callback) }.getOrDefault(false)
        if (!started) {
            capturing = false
            // No app to look through yet: the bar came up while Cyclone's own window was still in front (the assistant
            // gesture). Waiting for that app to move could take forever on a still page, and the glass stayed smoke.
            if (_frame.value == null && retries < MAX_LOOKS) {
                retries += 1
                main.removeCallbacks(settle)
                main.postDelayed(settle, RETRY_MS)
            }
        }
    }

    private val callback = object : AccessibilityService.TakeScreenshotCallback {
        override fun onSuccess(result: AccessibilityService.ScreenshotResult) {
            executor.execute {
                try {
                    val wrapped = Bitmap.wrapHardwareBuffer(result.hardwareBuffer,
                        result.colorSpace ?: ColorSpace.get(ColorSpace.Named.SRGB)) ?: return@execute
                    val origin = pendingOrigin
                    ingest(wrapped, origin.x, origin.y, pendingWindow)
                    wrapped.recycle()
                } catch (_: Throwable) {
                } finally {
                    result.hardwareBuffer.close()
                    capturing = false
                }
            }
        }

        override fun onFailure(errorCode: Int) {
            capturing = false
            if (Build.VERSION.SDK_INT >= 34 && errorCode == AccessibilityService.ERROR_TAKE_SCREENSHOT_SECURE_WINDOW) refused()
            // Android spaces screenshots and another one just ran: try again shortly instead of waiting for the app
            // below to move (the glass used to stay without its picture until then).
            else if (errorCode == AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT && retries < MAX_RETRIES) {
                retries += 1
                main.removeCallbacks(settle)
                main.postDelayed(settle, RETRY_MS)
            }
        }
    }

    /** Where the window being captured sits on screen; set by the service just before it asks Android. */
    @Volatile var pendingOrigin = IntOffset.Zero
    @Volatile var pendingWindow = NO_WINDOW

    /** Glass that can bend the app below registers while it is on screen; the last one leaving frees the picture. */
    @Composable
    internal fun rememberDecor(enabled: Boolean): WaterDecor? {
        DisposableEffect(enabled) {
            if (enabled) {
                if (watchers.incrementAndGet() == 1) main.post { requestCapture() }
            }
            onDispose {
                if (enabled && watchers.decrementAndGet() == 0) clear()
            }
        }
        val current by frame.collectAsState()
        // The last picture holds while the app below moves or a run acts: swapping to the plain blur and back made
        // the glass flip between two looks. It is freed when the overlay hides (clear()).
        val shown = current?.takeIf { enabled }
        val last = remember { arrayOfNulls<Frame>(1) }
        val melt = remember(shown) { androidx.compose.animation.core.Animatable(if (last[0] == null || shown == null) 1f else 0f) }
        val still = waterAccess().noMotion
        LaunchedEffect(melt) {
            if (melt.value < 1f) { if (still) melt.snapTo(1f) else melt.animateTo(1f, androidx.compose.animation.core.tween(MELT_MS)) }
        }
        return remember(shown) {
            val before = last[0]?.takeIf { it.window == shown?.window }
            last[0] = shown
            shown?.let { WaterDecor(ScreenBackdrop(it, before) { melt.value }, false) }
        }
    }
}

/** Draws [GlassSource]'s picture so the part under a panel lines up with the app on screen. */
internal class ScreenBackdrop(private val frame: GlassSource.Frame, private val before: GlassSource.Frame? = null,
                              private val melt: () -> Float = { 1f }) : Backdrop {
    override val isCoordinatesDependent: Boolean = true
    @Volatile private var drawnAt: Offset? = null
    @Volatile private var drawnSize = androidx.compose.ui.geometry.Size.Zero

    /** Mean brightness of the app under the glass where it was last drawn, or null before the first draw. */
    fun brightnessUnder(): Float? = toneUnder()?.luma

    /** Mean brightness and colour of the app under the glass where it was last drawn, or null before the first draw. */
    fun toneUnder(): GlassSource.Tone? = drawnAt?.let { frame.toneUnder(it.x, it.y, drawnSize.width, drawnSize.height) }

    override fun DrawScope.drawBackdrop(density: Density, coordinates: LayoutCoordinates?,
                                        layerBlock: (GraphicsLayerScope.() -> Unit)?) {
        val at = coordinates?.takeIf { it.isAttached }?.positionOnScreen() ?: Offset.Zero
        drawnAt = at; drawnSize = size
        val done = if (before == null) 1f else melt().coerceIn(0f, 1f)
        if (done < 1f) picture(before!!, at, 1f)
        picture(frame, at, done)
    }

    private fun DrawScope.picture(frame: GlassSource.Frame, at: Offset, alpha: Float) =
        translate(frame.origin.x - at.x, frame.origin.y - at.y) {
            scale(frame.scale, frame.scale, pivot = Offset.Zero) {
                drawImage(frame.image, alpha = alpha, filterQuality = FilterQuality.Low)
            }
        }
}
