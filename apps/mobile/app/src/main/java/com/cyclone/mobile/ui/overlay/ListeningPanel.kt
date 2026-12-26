package com.cyclone.mobile.ui.overlay

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.cyclone.mobile.voice.OrbMotion
import com.cyclone.mobile.voice.VoiceFace

/**
 * There is one way Cyclone looks when it listens: the voice panel ([AiModePanel]), whose bars move with the voice. Dictation
 * into an Ask bar wears it too. It covers the bar while it listens; the words are in the field when it is done.
 */
@Composable
internal fun ListeningPanel(heard: String, onDone: () -> Unit, modifier: Modifier = Modifier, waiting: String = OverlayCopy.LISTENING) {
    // The bar still lies underneath (a held microphone button must notice the finger leaving); it takes no new touches.
    Box(modifier.pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } } }) {
        AiModePanel(ListeningWords.face(heard, waiting), { DictationLevel.level.value }, onOrb = onDone, onStop = onDone, onNotNow = onDone, floating = false)
    }
}

internal object ListeningWords {
    /** Two lines on the panel: of a long sentence, the end is what the owner is saying now. */
    const val SHOWN = 64

    fun tail(heard: String): String {
        val words = heard.trim()
        if (words.length <= SHOWN) return words
        return "…" + words.takeLast(SHOWN).substringAfter(' ')
    }

    fun face(heard: String, waiting: String) = VoiceFace(OrbMotion.LISTEN, "Listening", you = "", cyclone = tail(heard).ifBlank { waiting },
        panel = true, dim = false, warm = false, stop = true, notNow = false, description = "Dictation. Tap to finish",
        stateDescription = "Listening", button = "Done")
}

/** Dictation for the Ask bars on Cyclone's own pages: the phone's recognizer, shown by [ListeningPanel]. */
internal class OwnDictation(private val context: Context) {
    var active by mutableStateOf(false)
        private set
    var heard by mutableStateOf("")
        private set
    private var recognizer: SpeechRecognizer? = null
    private var deliver: (String) -> Unit = {}

    /** False when the phone cannot listen here (no microphone permission, no recognizer): the caller uses the system's window. */
    fun start(onWords: (String) -> Unit): Boolean {
        if (active) return true
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED ||
            !SpeechRecognizer.isRecognitionAvailable(context)) return false
        val ear = runCatching { SpeechRecognizer.createSpeechRecognizer(context) }.getOrNull() ?: return false
        recognizer = ear
        deliver = onWords
        heard = ""
        DictationLevel.clear()
        ear.setRecognitionListener(Listener(ear))
        return runCatching {
            ear.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true).putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1))
            active = true
        }.onFailure { close(ear) }.isSuccess
    }

    /** The owner is finished: the recognizer still delivers what it heard. */
    fun done() { recognizer?.stopListening() }

    /** The page went away: nothing listens on, and nothing is delivered. */
    fun drop() { deliver = {}; recognizer?.let(::close) }

    private fun close(ear: SpeechRecognizer) {
        if (recognizer !== ear) return
        recognizer = null
        active = false
        DictationLevel.clear()
        runCatching { ear.destroy() }
    }

    private inner class Listener(private val ear: SpeechRecognizer) : RecognitionListener {
        private fun words(results: Bundle?) = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.takeIf { it.isNotBlank() }
        private fun end(text: String?) {
            if (recognizer !== ear) return
            close(ear)
            text?.takeIf { it.isNotBlank() }?.let(deliver)
        }
        override fun onReadyForSpeech(params: Bundle?) = Unit
        override fun onBeginningOfSpeech() = Unit
        override fun onRmsChanged(rmsdB: Float) { if (recognizer === ear) DictationLevel.rms(rmsdB) }
        override fun onBufferReceived(buffer: ByteArray?) = Unit
        override fun onEndOfSpeech() { if (recognizer === ear) DictationLevel.clear() }
        override fun onPartialResults(partialResults: Bundle?) { if (recognizer === ear) words(partialResults)?.let { heard = it } }
        override fun onResults(results: Bundle?) = end(words(results) ?: heard)
        // Words already understood are never thrown away because the ending went wrong.
        override fun onError(error: Int) = end(heard)
        override fun onEvent(eventType: Int, params: Bundle?) = Unit
    }
}

@Composable
internal fun rememberOwnDictation(): OwnDictation {
    val context = LocalContext.current
    val dictation = remember(context) { OwnDictation(context) }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner, dictation) {
        val watch = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) dictation.drop() }
        owner.lifecycle.addObserver(watch)
        onDispose { owner.lifecycle.removeObserver(watch); dictation.drop() }
    }
    return dictation
}
