package com.cyclone.mobile.ui.v32.ask

import android.content.Context
import android.content.Intent
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.net.Uri
import android.view.Surface
import android.view.TextureView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The AI screen's background choice (R3): Cyclone's own rain (the default), or a video the owner picked from their
 * phone. The video is never copied or uploaded: Cyclone keeps only Android's read grant for the file the owner chose,
 * and plays it muted and looped behind the glass. The owner can go back to the rain at any time.
 */
object AskBackground {
    private const val PREFS = "cyclone_ai"
    private const val KEY = "ask_background_video"

    private val _video = MutableStateFlow<String?>(null)
    /** The picked video's content URI, or null for the rain. */
    val video: StateFlow<String?> = _video
    @Volatile private var loaded = false

    fun load(context: Context): String? {
        if (!loaded) {
            _video.value = prefs(context).getString(KEY, null)
            loaded = true
        }
        return _video.value
    }

    /** Keeps the owner's pick across restarts: Android's persistable read grant, then the URI. */
    fun choose(context: Context, uri: Uri) {
        runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        prefs(context).edit().putString(KEY, uri.toString()).apply()
        _video.value = uri.toString()
        loaded = true
    }

    /** Back to the rain; the read grant is handed back to Android. */
    fun useRain(context: Context) {
        _video.value?.let { old ->
            runCatching { context.contentResolver.releasePersistableUriPermission(Uri.parse(old), Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        }
        prefs(context).edit().remove(KEY).apply()
        _video.value = null
        loaded = true
    }

    /** The video could not be read (deleted, grant gone): fall back to the rain for this session. */
    internal fun failed(uri: String) {
        if (_video.value == uri) _video.value = null
    }

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Centre-crop: the scale that makes a [videoW]×[videoH] video cover a [viewW]×[viewH] view. Pure, tested. */
    fun coverScale(viewW: Float, viewH: Float, videoW: Float, videoH: Float): Pair<Float, Float> {
        if (viewW <= 0f || viewH <= 0f || videoW <= 0f || videoH <= 0f) return 1f to 1f
        val scale = maxOf(viewW / videoW, viewH / videoH)
        return (videoW * scale / viewW) to (videoH * scale / viewH)
    }
}

/**
 * The owner's video behind the glass: a TextureView (so the glass can blur it like the rain), muted, looping,
 * centre-cropped, paused while the app is in the background, and still with Android animations off. If the file
 * cannot be played, the page goes back to the rain.
 */
@Composable
fun AskVideoField(uri: String, modifier: Modifier = Modifier) {
    if (LocalGlassQuality.current == GlassQuality.LITE) return
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val still = remember(context) { AskRain.animationsOff(context) }
    // AndroidView.factory is not reinvoked on ordinary recomposition. Replacing the selection
    // must also retire the old TextureView and its callbacks, not just its player.
    key(uri, lifecycle, still) {
        val surface = remember { AskVideoSurface(uri, still) }
        DisposableEffect(surface) {
            val observer = LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_RESUME -> surface.visible(true)
                    Lifecycle.Event.ON_PAUSE -> surface.visible(false)
                    else -> Unit
                }
            }
            lifecycle.addObserver(observer)
            onDispose {
                lifecycle.removeObserver(observer)
                surface.dispose()
            }
        }
        AndroidView(
            modifier = modifier,
            factory = { viewContext ->
                TextureView(viewContext).also { surface.attach(it) }
            },
        )
    }
}

/** Main-thread owner of one player per surface. Late callbacks never target a replacement. */
private class AskVideoSurface(
    private val uri: String,
    still: Boolean,
) : TextureView.SurfaceTextureListener {
    private val gate = AskVideoPlayback(still)
    private var view: TextureView? = null
    private var current: MediaPlayer? = null
    private var surface: Surface? = null

    fun attach(view: TextureView) {
        this.view = view
        view.surfaceTextureListener = this
    }

    fun visible(value: Boolean) = applyAction(gate.visible(value))

    private fun applyAction(action: AskVideoPlayback.Action?) {
        val player = current ?: return
        runCatching {
            when (action) {
                AskVideoPlayback.Action.START -> player.start()
                AskVideoPlayback.Action.PAUSE -> player.pause()
                AskVideoPlayback.Action.SHOW_STILL -> player.seekTo(0)
                null -> Unit
            }
        }.onFailure { fail(player) }
    }

    private fun crop(videoW: Int, videoH: Int) {
        val view = view ?: return
        val (sx, sy) = AskBackground.coverScale(
            view.width.toFloat(), view.height.toFloat(), videoW.toFloat(), videoH.toFloat(),
        )
        view.setTransform(Matrix().apply { setScale(sx, sy, view.width / 2f, view.height / 2f) })
    }

    override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) {
        val context = view?.context ?: return
        release()
        val player = runCatching { MediaPlayer() }.getOrElse {
            AskBackground.failed(uri)
            return
        }
        current = player
        runCatching {
            player.setDataSource(context, Uri.parse(uri))
            val output = Surface(texture)
            surface = output
            player.setSurface(output)
            player.isLooping = true
            player.setVolume(0f, 0f)
            player.setOnVideoSizeChangedListener { source, w, h ->
                if (source === current) crop(w, h)
            }
            player.setOnErrorListener { source, _, _ ->
                fail(source)
                true
            }
            player.setOnPreparedListener { source ->
                if (source === current) {
                    crop(source.videoWidth, source.videoHeight)
                    applyAction(gate.ready())
                }
            }
            player.prepareAsync()
        }.onFailure { fail(player) }
    }

    override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) {
        val player = current ?: return
        runCatching { crop(player.videoWidth, player.videoHeight) }
    }

    override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
        release()
        return true
    }

    override fun onSurfaceTextureUpdated(texture: SurfaceTexture) = Unit

    private fun fail(player: MediaPlayer) {
        if (player !== current) return
        release()
        AskBackground.failed(uri)
    }

    private fun release() {
        gate.detached()
        val player = current
        current = null
        if (player != null) runCatching { player.release() }
        surface?.release()
        surface = null
    }

    fun dispose() {
        view?.surfaceTextureListener = null
        view = null
        release()
    }
}
