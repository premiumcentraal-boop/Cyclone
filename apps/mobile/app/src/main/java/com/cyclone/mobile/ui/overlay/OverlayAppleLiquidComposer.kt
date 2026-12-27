package com.cyclone.mobile.ui.overlay

import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.graphics.graphicsLayer
import com.cyclone.mobile.ui.overlay.glass.AskSendFace
import com.cyclone.mobile.ui.overlay.glass.askSendFace
import com.cyclone.mobile.ui.CycloneIcons
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.CustomAccessibilityAction
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cyclone.mobile.ui.v32.CycloneSignatureGlass
import com.cyclone.mobile.ui.overlay.glass.GlassRoundButton
import com.cyclone.mobile.ui.overlay.glass.GlassToolRow
import com.cyclone.mobile.ui.overlay.glass.GlassToolTile
import com.cyclone.mobile.ui.overlay.glass.VoiceOrbButton
import com.cyclone.mobile.ui.overlay.glass.litRim
import com.cyclone.mobile.ui.overlay.glass.tiltGlass
import com.cyclone.mobile.ui.overlay.glass.GlassPalette
import com.cyclone.mobile.ui.overlay.water.oneGlass
import com.cyclone.mobile.ui.v32.ask.askWhorls
import com.cyclone.mobile.ui.v32.SignatureAction
import com.cyclone.mobile.ui.v32.SignatureGlyph
import com.cyclone.mobile.ui.v32.SignatureIcon
import com.cyclone.mobile.ui.v32.SignatureInk
import com.cyclone.mobile.ui.v32.SignatureMuted
import androidx.compose.ui.draw.clip

private val OverlayText = SignatureInk
private val OverlaySecondaryText = SignatureMuted
private val OverlayBlue = GlassAccent
private val AskCursor = Color(0xFFB8CFFF)
private val AskPlaceholder = Color(0xFFABB5C7)

/** Quiet companion panel on the same tilt-lit glass as the Ask bar: Cyclone blue in Classic, the veil in Glass. */
@Composable
internal fun OverlayAppleGlass(
    modifier: Modifier,
    cornerRadius: androidx.compose.ui.unit.Dp,
    content: @Composable BoxScope.() -> Unit,
) {
    // One background for every overlay surface: the same tilt-lit glass as the Ask bar and the working card.
    // Inside the overlay window the app behind is blurred too while Android allows it (GlassBlur).
    val blur = com.cyclone.mobile.ui.overlay.glass.rememberBlurPanel(cornerRadius)
    val skin = if (com.cyclone.mobile.ui.overlay.water.waterSelected())
        modifier.oneGlass(cornerRadius, blur)
        else modifier.then(blur.modifier).tiltGlass(cornerRadius, palette = hostGlassPalette(), lift = blur.lift)
    Box(skin, content = content)
}

private const val LINE_FOCUS_TRIES = 8
private const val LINE_FOCUS_LOOK_MS = 300L

@Composable
internal fun OverlayAppleComposerBar(
    text: String,
    onTextChanged: (String) -> Unit,
    focusRequester: FocusRequester,
    onFocusChanged: (Boolean) -> Unit,
    placeholder: String,
    menuOpen: Boolean,
    voiceListening: Boolean,
    working: Boolean,
    paused: Boolean,
    taskKey: String,
    onPause: () -> Unit,
    onStop: () -> Unit,
    onMenu: () -> Unit,
    onDictate: () -> Unit,
    onStopDictation: () -> Unit = {},
    onPrimary: () -> Unit,
    modifier: Modifier = Modifier,
    /** Plan 38: typed text sent while Cyclone works opens the Steer / Queue / Parallel list (null: not offered). */
    onSendWhileWorking: (() -> Unit)? = null,
    /** Live voice: with nothing typed, the send button opens a spoken conversation (null: the button only sends). */
    onLive: (() -> Unit)? = null,
    premiumIdle: Boolean = false,
    /** While a run works the microphone is for changing that run (null: it only dictates, and rests while working). */
    onCorrect: (() -> Unit)? = null,
) {
    // Full keeps the existing tilt response; Lite paints the Home whorls once, without the sensor-driven dots.
    val lite = OverlayLite.active
    val selectedGlass=premiumIdle && com.cyclone.mobile.ui.overlay.water.waterSelected()
    // Over other apps the overlay may supply the picture of the app below (GlassSource): then the bar bends it.
    val controlField=if(selectedGlass)rememberAskControlField(owned=com.cyclone.mobile.ui.overlay.water.LocalWaterDecor.current!=null)else null
    val dockWell:(@Composable ()->Unit)?=if(controlField==null)null else { { AskSendFace() } }
    val capture by com.cyclone.mobile.ui.overlay.tracefield.TraceFieldCaptureGate.exclusion.collectAsState()
    val receipt=LocalAskAudio.current
    val audio=if(selectedGlass && voiceListening && !capture.held)receipt else com.cyclone.mobile.voice.GlassAudio.QUIET
    val status=if(selectedGlass && voiceListening)audio.caption.ifEmpty { "Listening…" } else null
    val skin=if(selectedGlass)Modifier else {
        val blur=com.cyclone.mobile.ui.overlay.glass.rememberBlurPanel(OverlayStackGeometry.BAR_RADIUS_DP.dp)
        // Under a card, while Cyclone works or waits for the owner, this bar kept the older blue beside a card of glass.
        if (com.cyclone.mobile.ui.overlay.water.waterSelected()) Modifier.oneGlass(OverlayStackGeometry.BAR_RADIUS_DP.dp, blur, reading = false) else {
        val quietWhorls=if(lite)Modifier.clip(com.kyant.capsule.ContinuousCapsule).askWhorls() else Modifier
        Modifier.then(blur.modifier)
            .tiltGlass(OverlayStackGeometry.BAR_RADIUS_DP.dp, dots = !lite, thin = true, palette = GlassPalette.ASK_COBALT, lift = blur.lift)
            .then(quietWhorls)
        }
    }
    // While it listens the bar wears the voice panel's face, the one listening look; it stays underneath, unseen.
    Box(modifier.fillMaxWidth(), contentAlignment = Alignment.BottomCenter) {
    Box(Modifier.fillMaxWidth().heightIn(min=OverlayStackGeometry.BAR_HEIGHT_DP.dp)
        .then(if (voiceListening) Modifier.graphicsLayer { alpha = 0f }.clearAndSetSemantics {} else Modifier).then(skin)){
        if(controlField!=null){
            AskWaterShell(owned=controlField.decor!=null,Modifier.matchParentSize(),controlField)
        }
        Row(
            Modifier.fillMaxWidth().heightIn(min = OverlayStackGeometry.BAR_HEIGHT_DP.dp).clip(RoundedCornerShape(OverlayStackGeometry.BAR_RADIUS_DP.dp)).padding(horizontal = 13.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            GlassRoundButton(if (menuOpen) "Close tools" else "Open tools", onMenu, dockWell=dockWell) {
                SignatureIcon(SignatureGlyph.ADD, color = if(selectedGlass)Color.White else SignatureInk)
            }
            // While Cyclone acts on the app below, its own windows take no focus, and a tap on this line in that second got no
            // keyboard. The tap is remembered: focus and keyboard are asked for again until the window has them.
            var lineTaps by remember { mutableIntStateOf(0) }
            var lineFocused by remember { mutableStateOf(false) }
            val window = androidx.compose.ui.platform.LocalWindowInfo.current
            val keys = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
            LaunchedEffect(lineTaps) {
                if (lineTaps == 0 || !working) return@LaunchedEffect
                repeat(LINE_FOCUS_TRIES) {
                    delay(LINE_FOCUS_LOOK_MS)
                    val held = lineFocused && window.isWindowFocused
                    if (!held) runCatching { focusRequester.requestFocus() }
                    keys?.show()
                    if (held) return@LaunchedEffect
                }
            }
            BasicTextField(
                value = text,
                onValueChange = onTextChanged,
                singleLine = true,
                textStyle = TextStyle(color = if(selectedGlass)Color.White else SignatureInk, fontSize = 18.sp, lineHeight = 22.sp, fontWeight = FontWeight.Normal),
                cursorBrush = SolidColor(AskCursor),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = {
                    if (text.isNotBlank()) { if (!working) onPrimary() else onSendWhileWorking?.invoke() }
                }),
                modifier = Modifier.weight(1f).focusRequester(focusRequester)
                    .onFocusChanged { lineFocused = it.isFocused; onFocusChanged(it.isFocused) }
                    .pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) if (awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial).type ==
                                androidx.compose.ui.input.pointer.PointerEventType.Press) lineTaps++
                        }
                    }
                    .heightIn(min = 46.dp).padding(horizontal = 9.dp, vertical = 12.dp)
                    .semantics { contentDescription = "Ask Cyclone" },
                decorationBox = { field ->
                    Box(contentAlignment = Alignment.CenterStart) {
                        if (text.isEmpty()) {
                            val label = if (placeholder.trimEnd('.', '…') == "Ask Cyclone") "Ask Cyclone…" else placeholder
                            // With large display or type settings the name was cut to "Ask Cyclo…": it gets a little smaller instead.
                            var step by remember(status, label) { mutableStateOf(0) }
                            Text(status?:label, color = if(selectedGlass)Color.White else AskPlaceholder, fontSize = (18 - step).sp, maxLines = 1,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                onTextLayout = { if (it.hasVisualOverflow && step < 4) step++ })
                        }
                        field()
                    }
                },
            )
            // Tap to talk, or hold while speaking and let go; a bounce or a quick second touch never stops it.
            VoiceOrbButton(
                listening = voiceListening, enabled = !working || onCorrect != null,
                description = if (onCorrect != null && !voiceListening) RunTalk.DESCRIPTION else if(status!=null)"Dictation. Tap to stop" else if (voiceListening) "Listening. Tap to stop" else "Dictate request. Tap, or hold while you speak",
                onStart = { if (onCorrect != null) onCorrect() else onDictate() }, onStop = onStopDictation, palette = GlassPalette.ASK_COBALT,
                dockWell=dockWell, wellStatus=status,
            ) { tint -> SignatureIcon(SignatureGlyph.MIC, color = tint) }
            OverlayRequestAction(working, paused, taskKey, text.isNotBlank(), onPrimary, onPause, onStop, onSendWhileWorking,
                premiumSendInk=selectedGlass, onLive = onLive?.takeIf { !voiceListening })
        }
    }
    if (voiceListening) ListeningPanel(text, onStopDictation, waiting = status ?: OverlayCopy.LISTENING)
    }
}

/** Attachments and model controls for the Ask Cyclone tools drawer. */
@Composable
internal fun OverlayAppleToolsContent(
    onCamera: () -> Unit,
    onPhotos: () -> Unit,
    onFiles: () -> Unit,
    onModelAndIntelligence: () -> Unit,
    modifier: Modifier = Modifier,
) {
    run {
        Column(
            modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OverlayAppleToolTile(CycloneIcons.PhotoLibrary, "Photos", onPhotos, Modifier.weight(1f))
                OverlayAppleToolTile(CycloneIcons.CameraAlt, "Camera", onCamera, Modifier.weight(1f))
            }
            Column(
                Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                OverlayAppleMenuRow(CycloneIcons.AttachFile, "Files", onFiles)
                OverlayAppleMenuRow(CycloneIcons.Tune, "Model & intelligence", onModelAndIntelligence)
            }
        }
    }
}

/** Photos / Camera: a lit glass capsule, like the working card's buttons (Tilt Glass). */
@Composable
private fun OverlayAppleToolTile(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    GlassToolTile(icon, label, onClick, modifier)
}

/** One drawer row: the icon on a lit round glass button, the label beside it. */
@Composable
private fun OverlayAppleMenuRow(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
) {
    GlassToolRow(icon, label, onClick, enabled = enabled)
}

@Composable
internal fun OverlayAppleStatusPill(
    text: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    OverlayAppleGlass(
        modifier = modifier.fillMaxWidth().heightIn(min = 46.dp),
        cornerRadius = 23.dp,
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 15.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(text, color = OverlayText, fontSize = 14.sp, modifier = Modifier.weight(1f))
            if (actionLabel != null && onAction != null) {
                Text(
                    actionLabel,
                    color = OverlayBlue,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.clickable(role = Role.Button, onClick = onAction),
                )
            }
        }
    }
}

@Composable
internal fun OverlayRequestAction(
    working: Boolean, paused: Boolean, taskKey: String, canSend: Boolean,
    onSend: () -> Unit, onPauseOrResume: () -> Unit, onStop: () -> Unit,
    onSendWhileWorking: (() -> Unit)? = null,
    onLive: (() -> Unit)? = null,
    premiumSendInk:Boolean=false,
) {
    // Plan 38: with typed text the button is Send even while working (it opens the options); empty, it is pause and
    // the two-tap stop.
    if (working && canSend && onSendWhileWorking != null) {
        Box(Modifier.size(OverlayStackGeometry.BAR_BUTTON_DP.dp).askSendFace()
            .clickable(role = Role.Button, onClick = onSendWhileWorking)
            .semantics { contentDescription = "Send. Choose steer, queue or parallel" }, contentAlignment = Alignment.Center) {
            SignatureIcon(SignatureGlyph.SEND, color = SignatureInk)
        }
        return
    }
    val gesture = remember(taskKey, working) { ComposerStopGesture() }
    val pauseState by rememberUpdatedState(paused)
    val pauseAction by rememberUpdatedState(onPauseOrResume)
    val stopAction by rememberUpdatedState(onStop)
    var progress by remember(taskKey, working) { mutableFloatStateOf(0f) }
    // Alpha.134: the ring asks for frames only while a press is held or the first tap is armed. Before, this loop
    // asked for every frame for the whole task, keeping the screen at its highest refresh rate.
    var touches by remember(taskKey, working) { mutableIntStateOf(0) }
    LaunchedEffect(gesture, touches) {
        while (working && gesture.live(android.os.SystemClock.uptimeMillis())) {
            withFrameNanos { progress = gesture.progress(android.os.SystemClock.uptimeMillis()) }
        }
        progress = 0f
    }
    fun accessibleTap() {
        val now = android.os.SystemClock.uptimeMillis()
        if (gesture.armed(now)) { gesture.reset(); stopAction() }
        else if (pauseState) { gesture.reset(); pauseAction() }
        else { gesture.press(now); gesture.release(now); pauseAction() }
        touches++
    }
    val action = if (working) Modifier
        .pointerInput(gesture) {
            detectTapGestures(onPress = {
                coroutineScope {
                    val wasPaused = pauseState
                    val wasArmed = gesture.armed(android.os.SystemClock.uptimeMillis())
                    gesture.press(android.os.SystemClock.uptimeMillis())
                    touches++
                    if (!wasPaused) pauseAction()
                    val hold = launch {
                        delay(ComposerStopGesture.HOLD_MS)
                        if (gesture.hold(android.os.SystemClock.uptimeMillis())) stopAction()
                    }
                    try {
                        if (tryAwaitRelease()) {
                            when (gesture.release(android.os.SystemClock.uptimeMillis())) {
                                ComposerStopGesture.Release.STOP -> stopAction()
                                ComposerStopGesture.Release.FIRST_TAP -> if (wasPaused && !wasArmed) {
                                    gesture.reset(); pauseAction()
                                }
                                else -> Unit
                            }
                        } else gesture.cancel()
                    } finally { hold.cancel(); touches++ }
                }
            })
        }
        .semantics {
            contentDescription = if (paused) "Resume request. Hold two seconds or tap twice to stop" else "Pause request. Hold two seconds or tap twice to stop"
            onClick { accessibleTap(); true }
            customActions = listOf(CustomAccessibilityAction("Stop request") { gesture.reset(); stopAction(); true })
        }
    else if (!canSend && onLive != null) Modifier.clickable(role = Role.Button, onClick = onLive)
        // Live voice: with nothing typed, the button talks with Cyclone instead of sending.
        .semantics { contentDescription = "Live voice. Talk with Cyclone" }
    else Modifier.clickable(enabled = canSend, role = Role.Button, onClick = onSend)
        .semantics { contentDescription = "Send request" }
    Box(Modifier.size(OverlayStackGeometry.BAR_BUTTON_DP.dp).askSendFace()
        .then(action), contentAlignment = Alignment.Center) {
        val glyph = if (working) { if (paused) SignatureGlyph.PLAY else SignatureGlyph.PAUSE }
            else if (!canSend && onLive != null) SignatureGlyph.LIVE else SignatureGlyph.SEND
        androidx.compose.animation.Crossfade(glyph, animationSpec = androidx.compose.animation.core.tween(160), label = "RequestGlyph") { g ->
            val ink=if(premiumSendInk && g==SignatureGlyph.SEND && canSend)Color.White else SignatureInk
            SignatureIcon(g, color = ink.copy(alpha = if (working || canSend || g == SignatureGlyph.LIVE) 1f else .50f))
        }
        if (progress > 0f) Canvas(Modifier.size(48.dp)) {
            drawArc(OverlayBlue, -90f, progress * 360f, false,
                style = Stroke(width = 3.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round))
        }
    }
}
