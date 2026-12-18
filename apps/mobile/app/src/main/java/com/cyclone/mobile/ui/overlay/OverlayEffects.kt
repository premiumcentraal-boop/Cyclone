package com.cyclone.mobile.ui.overlay

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import com.cyclone.mobile.ui.v32.ask.GlassQuality
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * What the overlay draws for each Visual quality preset. Every preset keeps the same windows, words, layout, colours
 * and approval boundaries; only the work that runs every frame or all the time changes. Pure, so it is unit tested.
 */
data class OverlayEffectsProfile(
    val tier: GlassQuality,
    /** Android's blur of the app behind the glass (it puts the whole screen on GPU composition). */
    val crossWindowBlur: Boolean,
    /** The Glass material bends a picture of the app below (GlassSource). */
    val screenPicture: Boolean,
    /** Fewest milliseconds between two looks-only pictures of the app below. */
    val pictureIntervalMs: Long,
    /** The light follows the phone's tilt (gravity sensor) and the dots breathe (the glass clock). */
    val tiltLight: Boolean,
    /** The Trace Field may fill the screen; otherwise it stays at the edge. */
    val fullTraceField: Boolean,
    /** Cards grow and fold with the spring; otherwise sizes snap (the window resizes once). */
    val animatedSizes: Boolean,
)

object OverlayEffectsPolicy {
    fun profile(tier: GlassQuality): OverlayEffectsProfile = when (tier) {
        GlassQuality.FULL -> OverlayEffectsProfile(tier, crossWindowBlur = true, screenPicture = true,
            pictureIntervalMs = 900L, tiltLight = true, fullTraceField = true, animatedSizes = true)
        GlassQuality.STANDARD -> OverlayEffectsProfile(tier, crossWindowBlur = true, screenPicture = true,
            pictureIntervalMs = 1_800L, tiltLight = false, fullTraceField = false, animatedSizes = true)
        GlassQuality.LITE -> OverlayEffectsProfile(tier, crossWindowBlur = false, screenPicture = false,
            pictureIntervalMs = 1_800L, tiltLight = false, fullTraceField = false, animatedSizes = false)
    }

    /**
     * The preset the overlay runs now: the owner's (or Auto's) choice, lowered while the phone is under load.
     * - Hot (Android's thermal status SEVERE or worse): Lite, whatever was chosen, until it cools.
     * - Warm (MODERATE): one preset down.
     * - Battery Saver: at most Standard while Auto is chosen (an explicit Premium stays Premium, minus Android's own blur,
     *   which Battery Saver turns off).
     */
    fun adapt(chosen: GlassQuality, auto: Boolean, thermalStatus: Int, powerSave: Boolean): GlassQuality {
        var tier = chosen
        if (thermalStatus >= PowerManager.THERMAL_STATUS_SEVERE) return GlassQuality.LITE
        if (thermalStatus >= PowerManager.THERMAL_STATUS_MODERATE) tier = tier.lower()
        if (powerSave && auto && tier == GlassQuality.FULL) tier = GlassQuality.STANDARD
        return tier
    }
}

/**
 * The overlay's live effects profile. [profile] is Compose state: composition and drawing that read it follow a
 * change. Set from the overlay's root composition (main thread).
 */
object OverlayEffects {
    private val _tier = MutableStateFlow(GlassQuality.LITE)
    val tier: StateFlow<GlassQuality> = _tier
    var profile by mutableStateOf(OverlayEffectsPolicy.profile(GlassQuality.LITE))
        private set

    /** Profile reads from any thread (the Glass picture's capture pacing). */
    @Volatile var pictureIntervalMs: Long = profile.pictureIntervalMs
        private set

    /** Publish only visual state. No service/window, platform blur or trace renderer is started by app startup. */
    fun applyCurrentLoad(chosen: GlassQuality, auto: Boolean) {
        set(OverlayEffectsPolicy.adapt(chosen, auto, PhoneLoad.thermalStatus, PhoneLoad.powerSave))
    }

    fun set(tier: GlassQuality) {
        if (profile.tier == tier) return
        profile = OverlayEffectsPolicy.profile(tier)
        pictureIntervalMs = profile.pictureIntervalMs
        OverlayLite.set(tier == GlassQuality.LITE)
        // The connected service alone owns any native Trace Field window.
        _tier.value = tier
    }
}

/**
 * How loaded the phone is, from Android's own signals: its heat (one listener) and Battery Saver (one broadcast).
 * Nothing polls and nothing measures frames. Runs while the overlay is up.
 */
object PhoneLoad {
    var thermalStatus by mutableStateOf(PowerManager.THERMAL_STATUS_NONE)
        private set
    var powerSave by mutableStateOf(false)
        private set

    private var started = false
    private var heatListener: PowerManager.OnThermalStatusChangedListener? = null
    private var saverReceiver: BroadcastReceiver? = null

    /** Main thread, idempotent. */
    fun start(context: Context) {
        if (started) return
        started = true
        val app = context.applicationContext
        val pm = app.getSystemService(PowerManager::class.java) ?: return
        runCatching {
            thermalStatus = pm.currentThermalStatus
            val listener = PowerManager.OnThermalStatusChangedListener { thermalStatus = it }
            heatListener = listener
            pm.addThermalStatusListener(app.mainExecutor, listener)
        }
        powerSave = runCatching { pm.isPowerSaveMode }.getOrDefault(false)
        runCatching {
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(c: Context?, intent: Intent?) {
                    powerSave = runCatching { pm.isPowerSaveMode }.getOrDefault(false)
                }
            }
            saverReceiver = receiver
            ContextCompat.registerReceiver(app, receiver, IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED),
                ContextCompat.RECEIVER_NOT_EXPORTED)
        }
    }

    fun stop(context: Context) {
        if (!started) return
        started = false
        val app = context.applicationContext
        val pm = app.getSystemService(PowerManager::class.java)
        heatListener?.let { listener -> runCatching { pm?.removeThermalStatusListener(listener) } }
        heatListener = null
        saverReceiver?.let { receiver -> runCatching { app.unregisterReceiver(receiver) } }
        saverReceiver = null
    }
}
