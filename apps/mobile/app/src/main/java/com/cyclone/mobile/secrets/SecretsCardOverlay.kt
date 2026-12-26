package com.cyclone.mobile.secrets

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cyclone.mobile.ui.icons.rounded.Key
import com.cyclone.mobile.ui.overlay.GlassCapsuleButton
import com.cyclone.mobile.ui.overlay.GlassCard
import com.cyclone.mobile.ui.overlay.GlassInk
import com.cyclone.mobile.ui.overlay.GlassMuted
import com.cyclone.mobile.ui.overlay.glass.GlassRoundButton
import com.cyclone.mobile.ui.overlay.glass.litRim

@Composable
internal fun SecretsCardOverlay(
    state: SecretsCardUiState,
    modifier: Modifier = Modifier,
) {
    var draft by remember(state.request.placeId, state.request.persona, state.request.slot) {
        mutableStateOf("")
    }

    DisposableEffect(state.request.placeId, state.request.persona, state.request.slot) {
        onDispose { draft = "" }
    }

    Box(modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
        GlassCard {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Icon(Icons.Rounded.Key, contentDescription = null, tint = GlassInk, modifier = Modifier.size(22.dp))
                    Column(Modifier.weight(1f)) {
                        Text(SecretsCardCopy.title(state), color = Color(0xFFF7F8FA), fontSize = 19.sp,
                            fontWeight = FontWeight.SemiBold, lineHeight = 25.sp)
                        Text(SecretsCardCopy.slotLine(state), color = GlassMuted, fontSize = 13.sp, lineHeight = 18.sp)
                    }
                    GlassRoundButton("Cancel", { if (!state.busy) SecretsCardRuntime.cancel() }, size = 44.dp) {
                        Icon(Icons.Rounded.Close, null, Modifier.size(20.dp), tint = GlassInk)
                    }
                }
                Text(SecretsCardCopy.reasonLine(state), color = GlassInk, fontSize = 15.sp, lineHeight = 21.sp)
                Text(SecretsCardCopy.personaLine(state), color = GlassMuted, fontSize = 12.5.sp, lineHeight = 17.sp)

                if (state.hasStoredSlot && state.canUseStored) {
                    GlassCapsuleButton("Use saved " + state.request.slot, true, SecretsCardRuntime::useStored,
                        Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = !state.busy, wrapLabel = true)
                    Text("The saved value stays hidden.", color = GlassMuted, fontSize = 12.5.sp)
                }

                val label = if (state.hasStoredSlot) "Replace " + state.request.slot else state.request.slot
                BasicTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    enabled = !state.busy,
                    singleLine = true,
                    textStyle = TextStyle(color = Color.White, fontSize = 16.sp),
                    cursorBrush = SolidColor(Color.White),
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp))
                        .background(Color.White.copy(alpha = 0.10f)).litRim(cornerRadius = 24.dp)
                        .padding(horizontal = 18.dp, vertical = 13.dp)
                        .semantics { contentDescription = label },
                    decorationBox = { field ->
                        Box(contentAlignment = Alignment.CenterStart) {
                            if (draft.isEmpty()) Text(label, color = Color.White.copy(alpha = 0.78f), fontSize = 16.sp, maxLines = 1)
                            field()
                        }
                    },
                )

                SecretsCardCopy.errorLine(state)?.let { message ->
                    Text(message, color = Color(0xFFFFC2BA), fontSize = 13.5.sp, lineHeight = 19.sp)
                }

                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    GlassCapsuleButton("Skip", false, SecretsCardRuntime::skip, Modifier.heightIn(min = 48.dp), enabled = !state.busy)
                    GlassCapsuleButton(
                        if (state.hasStoredSlot) "Replace and continue" else "Save and continue",
                        !(state.hasStoredSlot && state.canUseStored) || draft.isNotEmpty(),
                        {
                            val submitted = draft.toCharArray()
                            draft = ""
                            SecretsCardRuntime.submit(submitted)
                        },
                        Modifier.weight(1f).heightIn(min = 48.dp),
                        enabled = draft.isNotEmpty() && !state.busy,
                    )
                }
            }
        }
    }
}
