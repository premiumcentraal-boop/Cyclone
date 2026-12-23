package com.cyclone.mobile.gateway

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cyclone.mobile.ui.CycloneIcons
import com.cyclone.mobile.ui.v32.V5SettingsGroup
import com.cyclone.mobile.ui.v32.ask.*

private val Ink51 = Color(0xFFF7F9FF)
private val Sub51 = Color(0xFFD8E1F7)
private val Ice51 = Color(0xFFD8E6FF)

@Composable internal fun GatewayHomeReview51(onReview: () -> Unit) {
    V5SettingsGroup(focus = true) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(CycloneIcons.Computer, null, Modifier.size(21.dp), tint = Ink51)
            Text("PC connection request", Modifier.weight(1f), color = Ink51, fontWeight = FontWeight.SemiBold)
            TextButton(onClick = onReview, modifier = Modifier.heightIn(min = 48.dp)) { Text("Fix", color = Ice51) }
        }
    }
}

@Composable internal fun Gateway51Screen(
    page: GatewayPage51, review: GatewayReview51?, now: Long, onClose: () -> Unit,
    onDecision: (Boolean) -> Unit, onPrimary: (() -> Unit)?, primaryLabel: String?,
    detailContent: @Composable ColumnScope.() -> Unit = {},
) {
    val scroll = rememberScrollState()
    LaunchedEffect(review) { if (review != null) scroll.scrollTo(0) }
    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 18.dp)) {
        Row(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            AskRoundChip("Back", onClose, size = 48.dp) { Icon(CycloneIcons.ArrowBack, null, tint = Ink51) }
            Column { Text("Connections", color = Sub51, style = MaterialTheme.typography.labelMedium)
                Text("PC Gateway", Modifier.semantics { heading() }, color = Ink51,
                    style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold) }
        }
        Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(scroll),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            V5SettingsGroup(focus = true) {
                Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(11.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                        Icon(if (review != null) CycloneIcons.Security else CycloneIcons.Computer, null,
                            Modifier.size(19.dp), tint = Ice51)
                        Surface(shape = CircleShape, color = Color(0xFF253859)) {
                            Text(page.badge, Modifier.padding(horizontal = 11.dp, vertical = 5.dp),
                                color = Ice51, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    Text(page.title, Modifier.semantics { heading() }, color = Ink51, style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.SemiBold)
                    review?.label?.takeIf { it.isNotBlank() }?.let {
                        Text(it, color = Ice51, maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                    }
                    Text(page.detail, color = Sub51, style = MaterialTheme.typography.bodyMedium)
                    if (review != null) {
                        val seconds = ((review.expiresAt - now).coerceAtLeast(0L) + 999L) / 1000L
                        review.matchingDigits?.let {
                            Surface(shape = MaterialTheme.shapes.large, color = Color(0xFF10213D)) {
                                Column(Modifier.fillMaxWidth().padding(horizontal = 15.dp, vertical = 11.dp)) {
                                    Text("Matching code", color = Sub51, style = MaterialTheme.typography.labelSmall)
                                    Text(it, color = Ink51, fontFamily = FontFamily.Monospace, fontSize = 29.sp, lineHeight = 38.sp,
                                        fontWeight = FontWeight.SemiBold, letterSpacing = 1.3.sp)
                                }
                            }
                        }
                        Text(if (seconds > 0) "Expires in ${seconds}s" else "Expired", color = Sub51, style = MaterialTheme.typography.labelMedium)
                        BoxWithConstraints(Modifier.fillMaxWidth()) {
                            val stacked = maxWidth < 270.dp || androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.5f
                            if (stacked) Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                GatewayDecision51("Allow", true, seconds > 0, Modifier.fillMaxWidth(), onDecision)
                                GatewayDecision51("Deny", false, seconds > 0, Modifier.fillMaxWidth(), onDecision)
                            } else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                GatewayDecision51("Deny", false, seconds > 0, Modifier.weight(1f), onDecision)
                                GatewayDecision51("Allow", true, seconds > 0, Modifier.weight(1f), onDecision)
                            }
                        }
                    } else if (onPrimary != null && primaryLabel != null) {
                        Button(onClick = onPrimary, colors = ButtonDefaults.buttonColors(containerColor = Ice51, contentColor = Color(0xFF0B1935)),
                            modifier = Modifier.heightIn(min = 48.dp)) { Text(primaryLabel) }
                    }
                }
            }
            detailContent()
            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable private fun GatewayDecision51(name: String, allow: Boolean, enabled: Boolean, modifier: Modifier, decide: (Boolean) -> Unit) {
    val size = modifier.heightIn(min = 48.dp)
    if (allow) Button(onClick = { decide(true) }, enabled = enabled, modifier = size,
        colors = ButtonDefaults.buttonColors(containerColor = Ice51, contentColor = Color(0xFF0B1935))) { Text(name, fontWeight = FontWeight.SemiBold) }
    else OutlinedButton(onClick = { decide(false) }, enabled = enabled, modifier = size) { Text(name, color = Ink51) }
}

@Composable internal fun GatewayCard51(label: String, body: @Composable ColumnScope.() -> Unit) {
    V5SettingsGroup {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Text(label, Modifier.semantics { heading() }, color = Ink51, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleSmall)
            body()
        }
    }
}

@Composable internal fun GatewayFold51(label: String, summary: String, open: Boolean, toggle: () -> Unit, body: @Composable ColumnScope.() -> Unit) {
    V5SettingsGroup {
        Column(Modifier.fillMaxWidth()) {
            TextButton(onClick = toggle, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)
                .semantics { stateDescription = if (open) "Expanded" else "Collapsed" }) {
                Column(Modifier.weight(1f).padding(start = 4.dp)) {
                    Text(label, color = Ink51, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleSmall)
                    if (summary.isNotBlank()) Text(summary, color = Sub51, style = MaterialTheme.typography.bodySmall)
                }
                Icon(if (open) CycloneIcons.ExpandLess else CycloneIcons.ExpandMore, null, tint = Ice51)
            }
            if (open) Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 14.dp),
                verticalArrangement = Arrangement.spacedBy(9.dp), content = body)
        }
    }
}
