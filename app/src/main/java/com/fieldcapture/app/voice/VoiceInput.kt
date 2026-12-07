package com.fieldcapture.app.voice

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import java.util.Locale

/**
 * Phone-mic speech-to-text for the three hands-free commands, wrapping Android's
 * [SpeechRecognizer]. The parsing/validation lives in the pure-Kotlin CommandParser;
 * this adapter only turns speech into a raw transcript string.
 *
 * Why the phone mic and not the glasses: the DAT Mock Device Kit simulates the camera
 * only — it has no audio path — and DAT's own Speech APIs are dev/beta and unpublishable.
 * The brief permits phone-mic STT. On a device with no recognizer (e.g. a bare emulator),
 * [available] is false and the UI falls back to typed / tapped commands — the same
 * injectable transcript seam the eval harness uses, so the loop stays reproducible.
 */
class VoiceInput(private val context: Context) {

    /** True only when the device actually has a speech-recognition service. */
    val available: Boolean get() = SpeechRecognizer.isRecognitionAvailable(context)

    private var recognizer: SpeechRecognizer? = null

    /** Start listening. Callbacks arrive on the main thread; [onFinal] carries the best transcript. */
    fun start(onPartial: (String) -> Unit, onFinal: (String) -> Unit, onError: (String) -> Unit) {
        if (!available) {
            onError("Voice input isn't available on this device — type or tap a command.")
            return
        }
        stop()
        val r = SpeechRecognizer.createSpeechRecognizer(context).also { recognizer = it }
        r.setRecognitionListener(object : RecognitionListener {
            override fun onResults(results: Bundle) {
                best(results)?.let(onFinal) ?: onError("Didn't catch that — try again.")
                destroy()
            }

            override fun onPartialResults(partial: Bundle) {
                best(partial)?.let(onPartial)
            }

            override fun onError(error: Int) {
                onError(errorText(error))
                destroy()
            }

            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault())
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }
        r.startListening(intent)
    }

    /** Cancel any in-flight recognition. */
    fun stop() = destroy()

    private fun destroy() {
        recognizer?.apply { cancel(); destroy() }
        recognizer = null
    }

    private fun best(bundle: Bundle): String? =
        bundle.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
            ?.firstOrNull()
            ?.trim()
            ?.takeIf { it.isNotEmpty() }

    private fun errorText(error: Int): String = when (error) {
        SpeechRecognizer.ERROR_NO_MATCH -> "Didn't catch that — try again."
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "No speech heard — try again."
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission is needed for voice."
        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Voice recognition needs a network."
        else -> "Voice input error ($error)."
    }
}
