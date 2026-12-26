package com.cyclone.mobile.ui.overlay

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cyclone.mobile.ui.CycloneIcons
import com.cyclone.mobile.ui.overlay.glass.GlassPalette
import com.cyclone.mobile.ui.overlay.glass.tiltGlass
import com.cyclone.mobile.ui.overlay.water.LocalWaterCut
import com.cyclone.mobile.ui.overlay.water.Squircle
import com.cyclone.mobile.ui.overlay.water.WaterChoice
import com.cyclone.mobile.ui.overlay.water.WaterDecor
import com.cyclone.mobile.ui.overlay.water.WaterLook
import com.cyclone.mobile.ui.overlay.water.rememberWaterChoice
import com.cyclone.mobile.ui.overlay.water.waterShell
import com.cyclone.mobile.ui.v32.ask.GlassQuality
import com.cyclone.mobile.ui.v32.ask.QualityMode
import com.cyclone.mobile.ui.v32.ask.VisualQuality
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.capsule.ContinuousRoundedRectangle

/**
 * How Cyclone looks: one choice of three. It replaces two settings that could be combined eight ways, with "Premium" in
 * both. Each look is one material with one amount of work, and nothing in between can be picked.
 */
internal enum class Look(val label: String, val line: String, val material: WaterChoice, val quality: QualityMode) {
    FAST("Fast", "Flat and quick. No blur and nothing moving in the background. Uses the least power.", WaterChoice.GRAPHITE, QualityMode.LITE),
    MEDIUM("Medium", "Blue glass with blur and smooth motion.", WaterChoice.GRAPHITE, QualityMode.STANDARD),
    PREMIUM("Premium", "Clear glass that bends what is behind it and catches the light. Uses the most power.", WaterChoice.WATER, QualityMode.FULL);

    companion object {
        /** What the phone shows now. */
        fun of(material: WaterChoice, quality: GlassQuality): Look = when {
            material == WaterChoice.WATER -> PREMIUM
            quality == GlassQuality.LITE -> FAST
            else -> MEDIUM
        }

        /**
         * The look an earlier combination becomes, or null where nothing has to change. Glass stays glass, Lite stays the
         * fast one, and a phone whose owner never chose keeps [QualityMode.AUTO]: Medium, or Fast on a light phone.
         */
        fun settle(material: WaterChoice, mode: QualityMode, resolved: GlassQuality): Look? {
            val look = when {
                resolved == GlassQuality.LITE && mode != QualityMode.FULL -> FAST
                material == WaterChoice.WATER -> PREMIUM
                mode == QualityMode.AUTO -> return null
                else -> MEDIUM
            }
            if (look == FAST && mode == QualityMode.AUTO && material == WaterChoice.GRAPHITE) return null
            return look.takeUnless { it.material == material && it.quality == mode }
        }

        fun set(context: Context, look: Look) {
            WaterLook.set(context, look.material)
            VisualQuality.setMode(context, look.quality)
        }
    }
}

@Composable
internal fun rememberLook(context: Context): Look {
    // Loaded before it is read, so the first picture already has the right look.
    val quality by remember(context) { VisualQuality.load(context); VisualQuality.resolved }.collectAsState()
    return Look.of(rememberWaterChoice(context), quality)
}

/** The three looks, each shown as it really is. */
@Composable
internal fun LookSetting(context: Context) {
    val current = rememberLook(context)
    Column(Modifier.fillMaxWidth().selectableGroup(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Look.entries.forEach { look ->
            val chosen = look == current
            val shape = remember { Squircle(26.dp) }
            Column(
                Modifier.fillMaxWidth().clip(shape)
                    .background(Color.White.copy(alpha = if (chosen) .10f else .04f))
                    .border(if (chosen) 1.5.dp else 1.dp, Color.White.copy(alpha = if (chosen) .85f else .10f), shape)
                    .selectable(selected = chosen, role = Role.RadioButton, onClick = { Look.set(context, look) }),
            ) {
                LookSample(look)
                Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 13.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(look.label, style = MaterialTheme.typography.titleMedium)
                        Text(look.line, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (chosen) Icon(CycloneIcons.Check, null, Modifier.size(20.dp), tint = Color.White)
                }
            }
        }
    }
}

/** The Ask bar in one look, over a made-up picture. Nothing listens, runs or reads the screen. */
@Composable
internal fun LookSample(look: Look, modifier: Modifier = Modifier) {
    val picture = rememberLayerBackdrop()
    Box(modifier.fillMaxWidth().height(112.dp).clipToBounds().clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
        Canvas(Modifier.matchParentSize().layerBackdrop(picture)) {
            drawRect(Brush.linearGradient(listOf(Color(0xFF14647A), Color(0xFFE79A34), Color(0xFFBF2F63)), Offset.Zero, Offset(size.width, size.height)))
            drawCircle(Color(0x59FFFFFF), size.height * .52f, Offset(size.width * .80f, size.height * .18f))
            drawCircle(Color(0x4D10202C), size.height * .60f, Offset(size.width * .34f, size.height * .86f))
            drawCircle(Color(0x66FFE2B0), size.height * .20f, Offset(size.width * .55f, size.height * .30f))
        }
        val bar = Modifier.fillMaxWidth(.88f).height(66.dp)
        val skin = when (look) {
            Look.FAST -> bar.tiltGlass(33.dp, dots = false, palette = GlassPalette.ASK_COBALT, flat = true)
            Look.MEDIUM -> bar.drawBackdrop(picture, { ContinuousRoundedRectangle(33.dp) }, effects = { blur(16.dp.toPx()) }, highlight = null, shadow = null)
                .tiltGlass(33.dp, palette = GlassPalette.ASK_COBALT, flat = false)
            Look.PREMIUM -> waterShell(bar, WaterDecor(picture, false), LocalWaterCut.current, night = true, dockPop = true)
        }
        Row(skin.padding(horizontal = 11.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            SampleButton { Icon(CycloneIcons.Add, null, Modifier.size(19.dp), tint = Color.White) }
            Text("Ask Cyclone…", Modifier.weight(1f), color = Color.White, fontSize = 16.sp, maxLines = 1)
            SampleButton { Icon(CycloneIcons.Mic, null, Modifier.size(19.dp), tint = Color.White) }
        }
    }
}

@Composable
private fun SampleButton(icon: @Composable () -> Unit) {
    Box(Modifier.size(44.dp).background(Color.White.copy(alpha = .08f), CircleShape).border(.8.dp, Color.White.copy(alpha = .30f), CircleShape),
        contentAlignment = Alignment.Center) { icon() }
}
