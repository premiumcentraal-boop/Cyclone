package com.cyclone.mobile.ui.v32.ask

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Handler
import android.os.Looper
import android.view.FrameMetrics
import android.view.Window
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/** Listen only to frames Android already presented. Never request a frame to measure the device. */
@Composable
internal fun AskFrameWatch(quality: GlassQuality) {
    val context = LocalContext.current
    val mode by VisualQuality.mode.collectAsState()
    if (mode != QualityMode.AUTO || quality == GlassQuality.LITE) return
    val activity = context.activityOrNull() ?: return
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(activity, lifecycle, quality) {
        var completed = false
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            if (completed) return@repeatOnLifecycle
            delay(PassiveFrameSample.SETTLE_MS)
            if (AskRain.animationsOff(activity)) return@repeatOnLifecycle
            val window = activity.window ?: return@repeatOnLifecycle
            val sample = PassiveFrameSample()
            val done = CompletableDeferred<PassiveFrameSample.Result>()
            val listener = Window.OnFrameMetricsAvailableListener { _, metrics, _ ->
                val result = sample.record(metrics.getMetric(FrameMetrics.TOTAL_DURATION),
                    metrics.getMetric(FrameMetrics.DEADLINE), metrics.getMetric(FrameMetrics.FIRST_DRAW_FRAME) == 1L)
                if (result != PassiveFrameSample.Result.WATCHING) done.complete(result)
            }
            if (runCatching { window.addOnFrameMetricsAvailableListener(listener, Handler(Looper.getMainLooper())) }.isFailure)
                return@repeatOnLifecycle
            try {
                val result = withTimeoutOrNull(PassiveFrameSample.WATCH_MS) { done.await() }
                completed = true
                if (result == PassiveFrameSample.Result.STEP_DOWN) VisualQuality.stepDown(context)
            } finally {
                runCatching { window.removeOnFrameMetricsAvailableListener(listener) }
            }
        }
    }
}

private tailrec fun Context.activityOrNull(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> if (baseContext !== this) baseContext.activityOrNull() else null
    else -> null
}
