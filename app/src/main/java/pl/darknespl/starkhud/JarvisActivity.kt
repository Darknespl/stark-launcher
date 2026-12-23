package pl.darknespl.starkhud

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.io.File
import java.util.Locale

// Ekran „JARVIS”: rozmowa głosowa i tekstowa z Jarvis Core na serwerze
// Seweryna (nagrywanie -> STT serwera -> odpowiedź -> TTS serwera ->
// odtwarzanie, zapasowo głos telefonu). Wejście z pierwszego ekranu HUD
// (przycisk J.A.R.V.I.S. CORE w doku). Wygląd i motyw jak reszta HUD-a
// (Holo/Fonts), dotychczasowe ustawienia bez zmian.
class JarvisActivity : Activity() {

    private val handler = Handler(Looper.getMainLooper())
    private var state = JarvisCoreLogic.State.IDLE

    private lateinit var stateLabel: TextView
    private lateinit var brainLabel: TextView
    private lateinit var chatBox: LinearLayout
    private lateinit var chatScroll: ScrollView
    private lateinit var input: EditText
    private lateinit var micButton: TextView
    private lateinit var voiceButton: TextView
    private lateinit var tokenCard: LinearLayout
    private lateinit var tokenInput: EditText

    private var recorder: MediaRecorder? = null
    private var recordFile: File? = null
    private var player: MediaPlayer? = null
    private var phoneTts: TextToSpeech? = null
    private var phoneTtsReady = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Fonts.init(this)
        Holo.apply(Prefs(this).theme)
        window.statusBarColor = Holo.BG
        setContentView(buildUi())
        refreshTokenCard()
        refreshVoiceButton()
        if (JarvisCoreClient.hasToken(this)) {
            loadHistoryAndStatus()
        } else {
            addMessage(
                "Do usług, sir. Żeby rozmawiać ze mną przez serwer, wklej raz token " +
                    "Jarvisa z panelu na serwerze — instrukcja jest na karcie powyżej.",
                fromJarvis = true, brain = ""
            )
        }
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        stopRecorder(deleteFile = true)
        stopPlayer()
        try { phoneTts?.stop(); phoneTts?.shutdown() } catch (_: Exception) {}
        super.onDestroy()
    }

    // ---------- budowa ekranu (styl HUD-a: Holo + Fonts) ----------

    private fun buildUi(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Holo.BG)
            setPadding(dp(16), dp(18), dp(16), dp(14))
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(Holo.label(this, "◉", 34f, Holo.CYAN, Fonts.display))
        val titles = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        titles.addView(Holo.label(this, "J.A.R.V.I.S.", 22f, Holo.CYAN, Fonts.display))
        brainLabel = Holo.label(this, "STARK CORE · SERWER", 11f, Holo.SOFT)
        titles.addView(brainLabel)
        header.addView(titles)
        stateLabel = Holo.label(this, JarvisCoreLogic.stateLabel(state), 13f, Holo.SOFT, Fonts.display)
        header.addView(stateLabel)
        root.addView(header)

        tokenCard = buildTokenCard()
        root.addView(tokenCard)

        val chips = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(10), 0, dp(4))
        }
        for ((label, message) in JarvisCoreLogic.QUICK_COMMANDS) {
            chips.addView(chip(label) { sendMessage(message) })
        }
        root.addView(chips)

        chatScroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
            )
            isFillViewport = true
        }
        chatBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(8), 0, dp(8))
        }
        chatScroll.addView(chatBox)
        root.addView(chatScroll)

        val inputRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = Holo.dock(this@JarvisActivity)
            setPadding(dp(6), dp(4), dp(6), dp(4))
        }
        micButton = chip("🎙 MÓW") { toggleRecording() }
        inputRow.addView(micButton)
        input = EditText(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            hint = "Napisz do Jarvisa…"
            setHintTextColor(Holo.SOFT)
            setTextColor(Holo.WHITE)
            typeface = Fonts.mono
            textSize = 15f
            background = null
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = EditorInfo.IME_ACTION_SEND
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_SEND) { sendFromInput(); true } else false
            }
        }
        inputRow.addView(input)
        inputRow.addView(chip("WYŚLIJ") { sendFromInput() })
        root.addView(inputRow)

        val bottom = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(8), 0, 0)
        }
        voiceButton = chip("GŁOS: WŁ.") {
            JarvisCoreClient.setVoiceEnabled(this, !JarvisCoreClient.voiceEnabled(this))
            if (!JarvisCoreClient.voiceEnabled(this)) { stopPlayer(); setState(JarvisCoreLogic.State.IDLE) }
            refreshVoiceButton()
        }
        bottom.addView(voiceButton)
        bottom.addView(chip("TOKEN") {
            tokenCard.visibility = if (tokenCard.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        })
        bottom.addView(chip("ZAMKNIJ") { finish() })
        root.addView(bottom)
        return root
    }

    private fun buildTokenCard(): LinearLayout {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Holo.frame(this@JarvisActivity)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(12) }
        }
        card.addView(Holo.label(this, "TOKEN JARVISA (RAZ, NA STAŁE)", 13f, Holo.CYAN, Fonts.display))
        card.addView(Holo.label(
            this,
            "1. Otwórz panel Jarvisa na swoim serwerze i zaloguj się.\n" +
                "2. W USTAWIENIACH kliknij „TOKEN DLA TELEFONU/MALINKI”.\n" +
                "3. Skopiuj token (zaczyna się od jarvis_) i wklej go tutaj.\n" +
                "Token zapisuje się tylko w telefonie, zaszyfrowany. " +
                "Token urządzenia Stark Control tu nie działa — Jarvis ma własne tokeny.",
            13f, Holo.WHITE
        ).apply { setPadding(0, dp(6), 0, dp(8)) })
        tokenInput = EditText(this).apply {
            hint = "jarvis_…"
            setHintTextColor(Holo.SOFT)
            setTextColor(Holo.WHITE)
            typeface = Fonts.mono
            textSize = 14f
            background = Holo.frame(this@JarvisActivity)
            setPadding(dp(10), dp(10), dp(10), dp(10))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD or
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        }
        card.addView(tokenInput)
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(10), 0, 0)
        }
        row.addView(chip("ZAPISZ TOKEN") { saveToken() })
        row.addView(chip("OTWÓRZ PANEL JARVISA") {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(JarvisCoreClient.panelUrl())))
            } catch (_: Exception) {
                addMessage("Nie mogę otworzyć przeglądarki, sir. Panel: ${JarvisCoreClient.panelUrl()}", true, "")
            }
        })
        card.addView(row)
        return card
    }

    private fun chip(text: String, onClick: () -> Unit): TextView =
        Holo.label(this, text, 13f, Holo.CYAN, Fonts.display).apply {
            background = Holo.frame(this@JarvisActivity)
            setPadding(dp(12), dp(9), dp(12), dp(9))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(8) }
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }

    private fun addMessage(text: String, fromJarvis: Boolean, brain: String) {
        if (text.isBlank()) return
        val bubble = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Holo.frame(this@JarvisActivity, if (fromJarvis) 0x14 else 0x2A)
            setPadding(dp(12), dp(9), dp(12), dp(9))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(6)
                gravity = if (fromJarvis) Gravity.START else Gravity.END
                marginStart = if (fromJarvis) 0 else dp(48)
                marginEnd = if (fromJarvis) dp(48) else 0
            }
        }
        bubble.addView(Holo.label(this, if (fromJarvis) "JARVIS" else "TY", 10f, Holo.SOFT, Fonts.display))
        bubble.addView(Holo.label(this, text, 15f, Holo.WHITE).apply { setPadding(0, dp(3), 0, 0) })
        val brainText = JarvisCoreLogic.brainLabel(brain)
        if (fromJarvis && brainText.isNotEmpty()) {
            bubble.addView(Holo.label(this, brainText, 10f, Holo.SOFT).apply { setPadding(0, dp(4), 0, 0) })
        }
        chatBox.addView(bubble)
        chatScroll.post { chatScroll.fullScroll(View.FOCUS_DOWN) }
    }

    // ---------- stan i token ----------

    private fun setState(next: JarvisCoreLogic.State) {
        if (!JarvisCoreLogic.canTransition(state, next)) return
        state = next
        stateLabel.text = JarvisCoreLogic.stateLabel(next)
        stateLabel.setTextColor(
            if (next == JarvisCoreLogic.State.LISTENING) Holo.WARN else Holo.SOFT
        )
        micButton.text = if (next == JarvisCoreLogic.State.LISTENING) "⏹ STOP" else "🎙 MÓW"
    }

    private fun refreshTokenCard() {
        tokenCard.visibility = if (JarvisCoreClient.hasToken(this)) View.GONE else View.VISIBLE
    }

    private fun refreshVoiceButton() {
        voiceButton.text = if (JarvisCoreClient.voiceEnabled(this)) "GŁOS: WŁ." else "GŁOS: WYŁ."
    }

    private fun saveToken() {
        val raw = tokenInput.text.toString()
        if (!JarvisCoreClient.saveToken(this, raw)) {
            addMessage(
                "Ten token nie wygląda na token Jarvisa, sir — powinien zaczynać się od " +
                    "„jarvis_”. Wygeneruj go w panelu Jarvisa przyciskiem " +
                    "„TOKEN DLA TELEFONU/MALINKI” i wklej cały.",
                true, ""
            )
            return
        }
        tokenInput.setText("")
        refreshTokenCard()
        addMessage("Token zapisany, sir. Sprawdzam połączenie z Jarvis Core…", true, "")
        loadHistoryAndStatus()
    }

    private fun requireToken(): Boolean {
        if (JarvisCoreClient.hasToken(this)) return true
        tokenCard.visibility = View.VISIBLE
        addMessage("Najpierw wklej token Jarvisa na karcie powyżej, sir.", true, "")
        return false
    }

    // ---------- rozmowa tekstowa ----------

    private fun sendFromInput() {
        val text = input.text.toString().trim()
        if (text.isEmpty()) return
        input.setText("")
        sendMessage(text)
    }

    private fun sendMessage(text: String) {
        if (!requireToken()) return
        if (state == JarvisCoreLogic.State.LISTENING) return
        stopPlayer()
        addMessage(text, fromJarvis = false, brain = "")
        setState(JarvisCoreLogic.State.THINKING)
        Thread {
            try {
                val reply = JarvisCoreClient.chat(this, text)
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    addMessage(reply.reply, fromJarvis = true, brain = reply.brain)
                    speakReply(reply.reply)
                }
            } catch (e: JarvisCoreClient.JarvisException) {
                runOnUiThread { showError(e) }
            }
        }.start()
    }

    private fun showError(e: JarvisCoreClient.JarvisException) {
        if (isFinishing || isDestroyed) return
        setState(JarvisCoreLogic.State.IDLE)
        addMessage(e.message ?: JarvisCoreLogic.networkErrorMessage(), true, "")
        if (e.httpCode == 401 || e.httpCode == 403) tokenCard.visibility = View.VISIBLE
    }

    private fun loadHistoryAndStatus() {
        Thread {
            try {
                val status = JarvisCoreClient.status(this)
                val history = JarvisCoreClient.history(this)
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    if (status != null) {
                        brainLabel.text = "STARK CORE · ${status.brain}" +
                            if (status.version.isNotEmpty()) " · v${status.version}" else ""
                    }
                    if (chatBox.childCount == 0) {
                        history.takeLast(20).forEach { addMessage(it.text, it.fromJarvis, "") }
                        if (history.isEmpty()) {
                            addMessage(
                                "Do usług, sir. Jestem J.A.R.V.I.S. z Twojego serwera. " +
                                    "Zapytaj o status, briefing albo malinkę — głosem lub tekstem.",
                                true, ""
                            )
                        }
                    }
                }
            } catch (e: JarvisCoreClient.JarvisException) {
                runOnUiThread { showError(e) }
            }
        }.start()
    }

    // ---------- nagrywanie -> STT serwera ----------

    private fun toggleRecording() {
        if (state == JarvisCoreLogic.State.LISTENING) {
            finishRecording()
            return
        }
        if (!requireToken()) return
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC)
            return
        }
        startRecording()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_MIC) {
            if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) startRecording()
            else addMessage("Bez zgody na mikrofon nie usłyszę Cię, sir. Możesz pisać tekstem.", true, "")
        }
    }

    private fun startRecording() {
        stopPlayer()
        val file = File(cacheDir, "jarvis-recording.m4a")
        try {
            val rec = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(this) else @Suppress("DEPRECATION") MediaRecorder()
            rec.setAudioSource(MediaRecorder.AudioSource.MIC)
            rec.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            rec.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            rec.setAudioSamplingRate(44_100)
            rec.setAudioEncodingBitRate(64_000)
            rec.setOutputFile(file.absolutePath)
            rec.prepare()
            rec.start()
            recorder = rec
            recordFile = file
            setState(JarvisCoreLogic.State.LISTENING)
            handler.postDelayed({
                if (state == JarvisCoreLogic.State.LISTENING) finishRecording()
            }, JarvisCoreLogic.MAX_RECORDING_SECONDS * 1000L)
        } catch (_: Exception) {
            stopRecorder(deleteFile = true)
            setState(JarvisCoreLogic.State.IDLE)
            addMessage("Nie mogę uruchomić mikrofonu, sir. Sprawdź, czy inna aplikacja go nie używa.", true, "")
        }
    }

    private fun finishRecording() {
        val file = recordFile
        stopRecorder(deleteFile = false)
        if (file == null || !file.exists() || file.length() < 1024) {
            setState(JarvisCoreLogic.State.IDLE)
            addMessage("Nagranie było za krótkie, sir. Przytrzymaj rozmowę chwilę dłużej.", true, "")
            return
        }
        setState(JarvisCoreLogic.State.THINKING)
        Thread {
            try {
                val text = JarvisCoreClient.transcribe(this, file.readBytes(), "audio/mp4")
                file.delete()
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    if (text.isBlank()) {
                        setState(JarvisCoreLogic.State.IDLE)
                        addMessage("Nie rozpoznałem mowy, sir. Spróbuj jeszcze raz, bliżej mikrofonu.", true, "")
                    } else {
                        setState(JarvisCoreLogic.State.IDLE)
                        sendMessage(text)
                    }
                }
            } catch (e: JarvisCoreClient.JarvisException) {
                file.delete()
                runOnUiThread { showError(e) }
            }
        }.start()
    }

    private fun stopRecorder(deleteFile: Boolean) {
        try { recorder?.stop() } catch (_: Exception) {}
        try { recorder?.release() } catch (_: Exception) {}
        recorder = null
        if (deleteFile) {
            recordFile?.delete()
            recordFile = null
        }
    }

    // ---------- odpowiedź głosem: TTS serwera, zapasowo głos telefonu ----------

    private fun speakReply(text: String) {
        if (!JarvisCoreClient.voiceEnabled(this) || text.isBlank()) {
            setState(JarvisCoreLogic.State.IDLE)
            return
        }
        Thread {
            try {
                val wav = JarvisCoreClient.speakWav(this, text)
                val file = File(cacheDir, "jarvis-reply.wav")
                file.writeBytes(wav)
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    playWav(file, text)
                }
            } catch (_: Exception) {
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) speakWithPhone(text)
                }
            }
        }.start()
    }

    private fun playWav(file: File, fallbackText: String) {
        try {
            stopPlayer()
            val mp = MediaPlayer()
            mp.setDataSource(file.absolutePath)
            mp.setOnCompletionListener {
                stopPlayer()
                setState(JarvisCoreLogic.State.IDLE)
            }
            mp.setOnErrorListener { _, _, _ ->
                stopPlayer()
                speakWithPhone(fallbackText)
                true
            }
            mp.prepare()
            player = mp
            setState(JarvisCoreLogic.State.SPEAKING)
            mp.start()
        } catch (_: Exception) {
            speakWithPhone(fallbackText)
        }
    }

    private fun speakWithPhone(text: String) {
        if (!JarvisCoreClient.voiceEnabled(this)) {
            setState(JarvisCoreLogic.State.IDLE)
            return
        }
        setState(JarvisCoreLogic.State.SPEAKING)
        val tts = phoneTts
        if (tts != null && phoneTtsReady) {
            tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "jarvis")
            handler.postDelayed({
                if (state == JarvisCoreLogic.State.SPEAKING) setState(JarvisCoreLogic.State.IDLE)
            }, (text.length * 90L).coerceIn(2_000L, 30_000L))
            return
        }
        phoneTts = TextToSpeech(this) { status ->
            phoneTtsReady = status == TextToSpeech.SUCCESS
            if (phoneTtsReady) {
                phoneTts?.language = Locale("pl", "PL")
                runOnUiThread { speakWithPhone(text) }
            } else {
                runOnUiThread { setState(JarvisCoreLogic.State.IDLE) }
            }
        }
    }

    private fun stopPlayer() {
        try { player?.stop() } catch (_: Exception) {}
        try { player?.release() } catch (_: Exception) {}
        player = null
        try { phoneTts?.stop() } catch (_: Exception) {}
    }

    private companion object {
        const val REQ_MIC = 731
    }
}
