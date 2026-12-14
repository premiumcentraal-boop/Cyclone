package com.cyclone.mobile.ui.v32.ask

import android.os.SystemClock
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.cyclone.mobile.ui.overlay.glass.GlassPalette
import com.cyclone.mobile.ui.overlay.glass.LocalGlassPalette
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop

/** True under [AskGlassWorld]: pages then take the backdrop, shine and quality from the app instead of their own. */
val LocalAskWorld = staticCompositionLocalOf { false }

/** True where surfaces draw as smoked glass over the rain (R3 AI page, R4 Home, R5 every in-app page). */
@Composable
@ReadOnlyComposable
fun inAskGlass(): Boolean = LocalAskWorld.current || LocalAskBackdrop.current != null

/**
 * R5's colour scheme for Material parts on the rain: neutral graphite and white instead of teal. The accents are the
 * state colours of the smoked glass (done green, waiting amber, problem red).
 */
val AskGlassScheme = darkColorScheme(
    primary = Color(0xFFF5F7FA), onPrimary = Color(0xFF0B0C0F),
    primaryContainer = Color(0xFF2B2E34), onPrimaryContainer = Color(0xFFF5F7FA),
    secondary = Color(0xFF7EE2A8), onSecondary = Color(0xFF06291A),
    secondaryContainer = Color(0xFF1D3328), onSecondaryContainer = Color(0xFFC8F5DA),
    tertiary = Color(0xFFFFC46B), onTertiary = Color(0xFF3A2804),
    tertiaryContainer = Color(0xFF3A3122), onTertiaryContainer = Color(0xFFFFE2B3),
    error = Color(0xFFFF8A80), onError = Color(0xFF4A0F0B),
    errorContainer = Color(0xFF45282A), onErrorContainer = Color(0xFFFFDAD5),
    background = Color(0xFF050608), onBackground = Color(0xFFF5F7FA),
    surface = Color(0xFF15171B), onSurface = Color(0xFFF5F7FA),
    surfaceVariant = Color(0xFF24272D), onSurfaceVariant = Color(0xFFB3B7BF),
    surfaceTint = Color(0xFFF5F7FA),
    outline = Color(0xFF5E626A), outlineVariant = Color(0xFF34373D),
    inverseSurface = Color(0xFFF5F7FA), inverseOnSurface = Color(0xFF0B0C0F), inversePrimary = Color(0xFF2B2E34),
    scrim = Color(0xFF000000),
)

/**
 * The one glass world under every in-app page (R5, docs/design/redesign/rounds/R5-app.md). The rain is drawn once for
 * the whole app and recorded as the backdrop every smoked-glass surface blurs; pages no longer own a canvas, so moving
 * between tabs never restarts it.
 *
 * - [aiStage]: the AI page is in front, so the official scene (or the owner's video) plays; elsewhere the drawn dome.
 * - Quality: [VisualQuality] resolves before composition. Lite has no live scene, recorded layer, decoder or shine.
 * - While any list scrolls, the rain holds still ([AskMotion]).
 */
@Composable
fun AskGlassWorld(
    aiStage: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    AskGlassWorldSurface(aiStage, modifier, previewQuality = null, content = content)
}

@Composable
internal fun AskGlassWorldSurface(
    aiStage: Boolean,
    modifier: Modifier = Modifier,
    previewQuality: GlassQuality?,
    content: @Composable BoxScope.() -> Unit,
) {
    val context = LocalContext.current
    val quality = previewQuality ?: resolvedVisualQuality()
    val rich = quality != GlassQuality.LITE
    val backdrop = if (rich) rememberLayerBackdrop() else null
    val shine = if (quality == GlassQuality.FULL) rememberInfiniteTransition(label = "Glass world shine").animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(AskGlass.SHINE_MS, easing = LinearEasing), RepeatMode.Restart),
        label = "Glass world shine phase",
    ) else null
    val video = if (rich && aiStage) {
        if (previewQuality == null) LaunchedEffect(context) { AskBackground.load(context) }
        AskBackground.video.collectAsState().value
    } else null
    val scrollHold = remember(previewQuality) {
        object : NestedScrollConnection {
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (previewQuality == null && consumed != Offset.Zero) AskMotion.scrolled(SystemClock.uptimeMillis())
                return Offset.Zero
            }
        }
    }
    if (previewQuality == null && aiStage) AskFrameWatch(quality)
    CompositionLocalProvider(
        LocalAskWorld provides true,
        LocalAskBackdrop provides backdrop,
        // The only eligible pixels are the built-in decorative field. Never the page's foreground or the owner's video.
        com.cyclone.mobile.ui.overlay.water.LocalWaterDecor provides if(backdrop != null && (!aiStage||video==null))
            com.cyclone.mobile.ui.overlay.water.WaterDecor(backdrop,false) else null,
        LocalAskShine provides shine,
        LocalGlassQuality provides quality,
        LocalGlassPalette provides GlassPalette.SMOKE,
        LocalAskCalm provides !aiStage,
    ) {
        Box(modifier.fillMaxSize().background(if (aiStage) AskWorld.Canvas else AskCalm.Bottom).then(if (rich) Modifier.nestedScroll(scrollHold) else Modifier)) {
            // R6: the rain (and the scene or the owner's video) is the AI page's alone; every other page rests on the
            // calm blue, which never moves.
            val stageVideo = video?.takeIf { aiStage }
            when {
                backdrop == null -> if (!aiStage) AskCalmField(Modifier.matchParentSize()) else Unit
                !aiStage -> AskCalmField(Modifier.matchParentSize().layerBackdrop(backdrop))
                stageVideo != null -> AskVideoField(stageVideo, Modifier.matchParentSize().layerBackdrop(backdrop))
                else -> AskRainField(Modifier.matchParentSize().layerBackdrop(backdrop), withScene = true, quality = quality)
            }
            // Paint below the Scaffold, not inside its inset content: the same tint reaches under the bottom bar.
            if (aiStage && rich) AskStageShade(Modifier.matchParentSize(), customVideo = stageVideo != null)
            content()
        }
    }
}

object AskWorld {
    val Canvas = Color(0xFF050608)
}

/**
 * The AI scene is always visible. A continuous navy gradient quiets the moving field without adding a separate
 * panel behind the body; top and bottom have a little extra contrast for their chrome.
 */
@Composable
internal fun AskStageShade(modifier: Modifier = Modifier, customVideo: Boolean = false) {
    val navy = Color(0xFF0B1730)
    val extra = if (customVideo) 0.12f else 0f
    Box(
        modifier.background(
            Brush.verticalGradient(
                0f to navy.copy(alpha = 0.48f + extra),
                0.28f to navy.copy(alpha = 0.30f + extra),
                0.66f to navy.copy(alpha = 0.31f + extra),
                1f to navy.copy(alpha = 0.54f + extra),
            ),
        ),
    )
}

/** The soft pool behind a greeting on the rain (Home, the AI page's empty canvas); the app scrim does the rest. */
@Composable
fun AskGreetingPool(modifier: Modifier = Modifier) {
    Box(
        modifier.drawBehind {
            drawRect(
                Brush.radialGradient(
                    listOf(Color.Black.copy(alpha = 0.5f), Color.Transparent),
                    center = Offset(size.width / 2f, size.height * 0.14f),
                    radius = size.width * 0.7f,
                ),
            )
        },
    )
}
