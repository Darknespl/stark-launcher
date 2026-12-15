package pl.darknespl.starkhud

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

/** Continuous voice conversation without the Google dialog: listen → answer → listen again. */
class Conversation(private val a: MainActivity) : RecognitionListener {

    var active = false
        private set
    var listening = false
        private set
    private var sr: SpeechRecognizer? = null
    private val h = Handler(Looper.getMainLooper())
    private var busyRetries = 0

    fun available(): Boolean = SpeechRecognizer.isRecognitionAvailable(a)

    /** Start a conversation and listen right away. */
    fun start() {
        active = true
        listen()
    }

    /** Mark the conversation active; listening resumes after JARVIS finishes speaking. */
    fun arm() {
        active = true
    }

    fun stop() {
        active = false
        listening = false
        h.removeCallbacksAndMessages(null)
        try {
            sr?.cancel()
            sr?.destroy()
        } catch (_: Exception) {
        }
        sr = null
        a.onConvState(0)
    }

    fun continueAfterSpeech() {
        if (!active) return
        h.removeCallbacksAndMessages(null)
        h.postDelayed({ listen() }, 250)
    }

    private fun listen() {
        if (!active) return
        if (sr == null) {
            sr = SpeechRecognizer.createSpeechRecognizer(a)
            sr?.setRecognitionListener(this)
        }
        if (a.isFinishing || a.isDestroyed) return
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "pl-PL")
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        try {
            listening = true
            a.onConvState(1)
            sr?.startListening(i)
        } catch (_: Exception) {
            stop()
        }
    }

    override fun onRmsChanged(rmsdB: Float) {
        a.onVoiceLevel(((rmsdB + 2f) / 12f).coerceIn(0f, 1f))
    }

    override fun onPartialResults(partialResults: Bundle?) {
        val t = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull() ?: return
        if (t.isNotBlank()) a.onPartialSpeech(t)
    }

    override fun onResults(results: Bundle?) {
        listening = false
        val t = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim() ?: ""
        if (t.isEmpty()) {
            stop()
            a.onConversationEnd(false)
            return
        }
        a.onConvState(2)
        a.onConversationInput(t)
    }

    override fun onError(error: Int) {
        listening = false
        if (!active) return
        if (error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY && busyRetries++ < 4) {
            try {
                sr?.cancel()
            } catch (_: Exception) {
            }
            h.postDelayed({ listen() }, 800)
            return
        }
        stop()
        a.onConversationEnd(error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT)
    }

    override fun onReadyForSpeech(params: Bundle?) {
        busyRetries = 0
    }
    override fun onBeginningOfSpeech() {}
    override fun onBufferReceived(buffer: ByteArray?) {}
    override fun onEndOfSpeech() {
        a.onVoiceLevel(0f)
    }

    override fun onEvent(eventType: Int, params: Bundle?) {}
}
