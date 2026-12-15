package pl.darknespl.starkhud

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import java.util.Locale

class WakeWord(private val a: MainActivity) : RecognitionListener {

    private var sr: SpeechRecognizer? = null
    var active = false
        private set
    private val h = Handler(Looper.getMainLooper())
    private var awaitingCommandUntil = 0L
    private val wakeRe = Regex("(jarvis|jarwis|dżarwis|dżarvis|dzarwis|darwis|jarvisie|jarvisa)")

    fun start() {
        if (active) return
        if (!SpeechRecognizer.isRecognitionAvailable(a)) return
        active = true
        listen()
    }

    fun stop() {
        active = false
        h.removeCallbacksAndMessages(null)
        try {
            sr?.cancel()
            sr?.destroy()
        } catch (_: Exception) {
        }
        sr = null
    }

    private fun listen() {
        if (!active) return
        if (sr == null) {
            sr = SpeechRecognizer.createSpeechRecognizer(a)
            sr?.setRecognitionListener(this)
        }
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "pl-PL")
            .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
        try {
            sr?.startListening(i)
        } catch (_: Exception) {
            restart(1500)
        }
    }

    private fun restart(ms: Long) {
        if (!active) return
        h.removeCallbacksAndMessages(null)
        h.postDelayed({ listen() }, ms)
    }

    private fun handle(results: List<String>) {
        if (results.isEmpty()) return
        val now = System.currentTimeMillis()
        if (now < awaitingCommandUntil) {
            awaitingCommandUntil = 0L
            a.onWakeCommand(results[0])
            return
        }
        for (text in results) {
            val low = text.lowercase(Locale.ROOT)
            val m = wakeRe.find(low) ?: continue
            val rest = text.substring(m.range.last + 1).trim().trim(',', '.', '!', '?').trim()
            if (rest.isNotEmpty()) {
                a.onWakeCommand(rest)
            } else {
                awaitingCommandUntil = now + 8000
                a.onWakeOnly()
            }
            return
        }
    }

    override fun onResults(results: Bundle?) {
        handle(results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION) ?: arrayListOf())
        restart(300)
    }

    override fun onError(error: Int) {
        restart(if (error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY || error == SpeechRecognizer.ERROR_CLIENT) 1500 else 400)
    }

    override fun onReadyForSpeech(params: Bundle?) {}
    override fun onBeginningOfSpeech() {}
    override fun onRmsChanged(rmsdB: Float) {}
    override fun onBufferReceived(buffer: ByteArray?) {}
    override fun onEndOfSpeech() {}
    override fun onPartialResults(partialResults: Bundle?) {}
    override fun onEvent(eventType: Int, params: Bundle?) {}
}
