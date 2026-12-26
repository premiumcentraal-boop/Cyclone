package com.cyclone.mobile.ui.v32.ask

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import com.cyclone.mobile.ui.overlay.OverlayEffects
import com.cyclone.mobile.ui.overlay.water.WaterLook
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** The glass quality the current page draws with; FULL outside the glass world. */
val LocalGlassQuality = staticCompositionLocalOf { GlassQuality.FULL }

/** Hosts also call load before setContent. Previews and standalone hosts resolve before their first composition. */
@Composable
internal fun resolvedVisualQuality(): GlassQuality {
    val context = LocalContext.current
    val profile = remember(context) {
        VisualQuality.load(context)
        VisualQuality.resolved
    }
    return profile.collectAsState().value
}

/** The owner's selected mode is portable. The bounded slowdown count is versioned and local to this phone. */
object VisualQuality {
    private const val PREFS = "cyclone_ui"
    private const val KEY_MODE = "visual_quality"
    // Do not import the old, backed-up bit: it may describe another handset. Reassess once on migration.
    private const val AUTO_CACHE = "cyclone_visual_auto_v2"
    private const val KEY_STEPS = "steps"

    private val _mode = MutableStateFlow(QualityMode.AUTO)
    val mode: StateFlow<QualityMode> = _mode
    private val _resolved = MutableStateFlow(GlassQuality.LITE)
    val resolved: StateFlow<GlassQuality> = _resolved
    @Volatile var device: DeviceClass = DeviceClass(lowRam = false, totalRamGb = 0.0, cores = 0, performanceClass = 0)
        private set
    /** How many presets Auto has stepped down on this phone after slow frames (0..2). */
    @Volatile var steps = 0
        private set
    val steppedDown: Boolean get() = steps > 0
    @Volatile private var loaded = false

    /** Main activity, Settings, overlay-only or service-first process starts never guess Full. */
    fun load(context: Context) {
        if (loaded) return
        synchronized(this) {
            if (loaded) return
            _mode.value = runCatching { QualityMode.valueOf(prefs(context).getString(KEY_MODE, null).orEmpty()) }
                .getOrDefault(QualityMode.AUTO)
            steps = runCatching { localCache(context).getInt(KEY_STEPS, 0) }.getOrDefault(0).coerceIn(0, 2)
            // Manual modes need no device query. Auto samples capabilities once, not on every composition or launch.
            if (_mode.value == QualityMode.AUTO) device = readDevice(context)
            // Two settings became one look: an earlier combination becomes the look it came closest to. Slow frames Auto
            // once stepped down for don't count here: they never take away the glass its owner chose.
            com.cyclone.mobile.ui.overlay.Look.settle(WaterLook.stored(context), _mode.value, QualityPolicy.resolve(_mode.value, device, steps = 0))?.let { look ->
                WaterLook.set(context, look.material)
                _mode.value = look.quality
                prefs(context).edit().putString(KEY_MODE, look.quality.name).apply()
            }
            publish()
            loaded = true
        }
    }

    @Synchronized fun setMode(context: Context, mode: QualityMode) {
        load(context)
        if (mode == QualityMode.AUTO) {
            if (_mode.value != QualityMode.AUTO) device = readDevice(context)
            localCache(context).edit().remove(KEY_STEPS).apply()
            steps = 0
        }
        _mode.value = mode
        prefs(context).edit().putString(KEY_MODE, mode.name).apply()
        publish()
    }

    /** Only Auto can downgrade, one preset at a time (Premium → Standard → Lite). No individual frames are stored. */
    @Synchronized fun stepDown(context: Context) {
        if (_mode.value != QualityMode.AUTO || _resolved.value == GlassQuality.LITE || steps >= 2) return
        steps++
        localCache(context).edit().putInt(KEY_STEPS, steps).apply()
        publish()
    }

    private fun publish() {
        // Not chosen yet: Medium, or Fast on a light phone. Premium is only ever the owner's choice.
        val next = QualityPolicy.resolve(_mode.value, device, steps)
            .let { if (_mode.value == QualityMode.AUTO && it == GlassQuality.FULL) GlassQuality.STANDARD else it }
        // The global overlay includes in-app surfaces; it must not wait for a service window to compose.
        OverlayEffects.applyCurrentLoad(next, _mode.value == QualityMode.AUTO)
        _resolved.value = next
    }

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun localCache(context: Context) = context.applicationContext.getSharedPreferences(AUTO_CACHE, Context.MODE_PRIVATE)

    private fun readDevice(context: Context): DeviceClass {
        val am = runCatching { context.getSystemService(ActivityManager::class.java) }.getOrNull()
        val info = ActivityManager.MemoryInfo().also { runCatching { am?.getMemoryInfo(it) } }
        return DeviceClass(
            lowRam = runCatching { am?.isLowRamDevice == true }.getOrDefault(false),
            totalRamGb = info.totalMem / 1_073_741_824.0,
            cores = Runtime.getRuntime().availableProcessors(),
            performanceClass = runCatching { Build.VERSION.MEDIA_PERFORMANCE_CLASS }.getOrDefault(0),
        )
    }
}

