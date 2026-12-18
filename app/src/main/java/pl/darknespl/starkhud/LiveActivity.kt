package pl.darknespl.starkhud

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.AudioDeviceInfo
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Gemini Live (BidiGenerateContent) over a raw WebSocket.
 *
 * Protocol follows Google's current Live API WebSocket guide:
 * 16 kHz little-endian PCM16 in, 24 kHz PCM16 out, JPEG video frames at
 * no more than 1 fps. Audio/video are streamed only while this screen is
 * open and are never written to storage by Stark HUD.
 */
class LiveActivity : ComponentActivity() {

    companion object {
        private const val REQ_MIC = 71
        private const val REQ_CAMERA = 72
        private const val INPUT_RATE = 16_000
        private const val OUTPUT_RATE = 24_000
        private const val ENDPOINT =
            "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"
    }

    private lateinit var prefs: Prefs
    private lateinit var status: TextView
    private lateinit var transcript: TextView
    private lateinit var transcriptScroll: ScrollView
    private lateinit var startStop: TextView
    private lateinit var interruptButton: TextView
    private lateinit var sensitivityButton: TextView
    private lateinit var cameraButton: TextView
    private lateinit var preview: PreviewView
    private lateinit var cameraBadge: TextView

    private val main = Handler(Looper.getMainLooper())
    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .build()

    @Volatile private var socket: WebSocket? = null
    @Volatile private var setupComplete = false
    @Volatile private var connecting = false
    @Volatile private var speaking = false
    @Volatile private var suppressCurrentTurn = false
    @Volatile private var playbackUntilMs = 0L
    @Volatile private var lastPlaybackEndMs = 0L
    @Volatile private var cameraOn = false
    @Volatile private var destroyed = false
    private var resumptionHandle: String? = null
    private var reconnectAttempted = false

    private var recorder: AudioRecord? = null
    private var recordThread: Thread? = null
    private val recording = AtomicBoolean(false)
    private var echoCanceler: AcousticEchoCanceler? = null
    private var noiseSuppressor: NoiseSuppressor? = null
    private var gainControl: AutomaticGainControl? = null
    @Volatile private var echoGate = LiveEchoGate()

    private var player: AudioTrack? = null
    private var playThread: Thread? = null
    private val playing = AtomicBoolean(false)
    private val audioQueue = LinkedBlockingQueue<ByteArray>(80)

    private var cameraController: LifecycleCameraController? = null
    private val cameraExecutor = Executors.newSingleThreadExecutor()
    @Volatile private var lastFrameAt = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Fonts.init(this)
        prefs = Prefs(this)
        Holo.apply(prefs.theme)
        window.statusBarColor = Holo.BG
        applyStatusBar(prefs.hideStatusBar)
        buildUi()
        when {
            prefs.geminiKey.isEmpty() -> setStatus("BRAK KLUCZA GEMINI — dodaj go w Ustawieniach albo użyj trybu komend.")
            !hasNetwork() -> setStatus("BRAK SIECI — Live wymaga internetu. Tryb komend działa lokalnie.")
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED -> {
                setStatus("MIKROFON: wymagana zgoda")
                requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC)
            }
            else -> setStatus("GOTOWY — stuknij START LIVE")
        }
    }

    private fun buildUi() {
        val root = FrameLayout(this).apply { setBackgroundColor(Holo.BG) }
        preview = PreviewView(this).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
            visibility = View.GONE
        }
        root.addView(preview, FrameLayout.LayoutParams(Holo.MATCH, Holo.MATCH))

        val shade = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(20), dp(16), dp(18))
            setBackgroundColor(Holo.withAlpha(Holo.BG, 0xD9))
        }
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        head.addView(Holo.label(this, "JARVIS NA ŻYWO", 22f, Holo.WHITE, Fonts.display), LinearLayout.LayoutParams(0, Holo.WRAP, 1f))
        head.addView(button("[ X ]") { finish() })
        shade.addView(head)
        shade.addView(Holo.label(this, "GEMINI LIVE  //  ROZMOWA W CZASIE RZECZYWISTYM", 11f, Holo.SOFT).apply {
            letterSpacing = 0.12f
            setPadding(0, dp(2), 0, dp(8))
        })
        status = Holo.label(this, "", 14f, Holo.CYAN, Fonts.mono).apply {
            background = Holo.frame(this@LiveActivity, 0x18)
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        shade.addView(status, LinearLayout.LayoutParams(Holo.MATCH, Holo.WRAP))
        cameraBadge = Holo.label(this, "● KAMERA WYSYŁA OBRAZ DO GEMINI LIVE", 12f, Holo.WARN, Fonts.mono).apply {
            gravity = Gravity.CENTER
            visibility = View.GONE
            setPadding(0, dp(8), 0, 0)
        }
        shade.addView(cameraBadge)

        transcript = Holo.label(this, "Transkrypcja pojawi się tutaj. Podczas mówienia Jarvisa mikrofon jest przygaszony przeciw echu; przerwij go głośno i wyraźnie albo przyciskiem PRZERWIJ.", 15f, Holo.WHITE).apply {
            setPadding(dp(4), dp(10), dp(4), dp(10))
        }
        transcriptScroll = ScrollView(this).apply { addView(transcript) }
        shade.addView(transcriptScroll, LinearLayout.LayoutParams(Holo.MATCH, 0, 1f))

        val row1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        startStop = button("START LIVE") { toggleSession() }
        row1.addView(startStop, LinearLayout.LayoutParams(0, Holo.WRAP, 1f).apply { marginEnd = dp(6) })
        cameraButton = button("KAMERA: WYŁ.") { toggleCamera() }
        row1.addView(cameraButton, LinearLayout.LayoutParams(0, Holo.WRAP, 1f).apply { marginStart = dp(6) })
        shade.addView(row1)

        val rowInterrupt = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(8), 0, 0)
        }
        interruptButton = button("PRZERWIJ") { interruptJarvis() }
        rowInterrupt.addView(interruptButton, LinearLayout.LayoutParams(0, Holo.WRAP, 1f).apply { marginEnd = dp(6) })
        sensitivityButton = button("PRZERYWANIE: ${prefs.liveBargeSensitivity.uppercase(Locale.ROOT)}") { cycleSensitivity() }
        rowInterrupt.addView(sensitivityButton, LinearLayout.LayoutParams(0, Holo.WRAP, 1f).apply { marginStart = dp(6) })
        shade.addView(rowInterrupt)

        val row2 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(8), 0, 0)
        }
        row2.addView(button("CO WIDZISZ?") { visualPrompt("Co widzisz? Opisz najważniejsze rzeczy w kadrze.") }, LinearLayout.LayoutParams(0, Holo.WRAP, 1f).apply { marginEnd = dp(4) })
        row2.addView(button("PRZECZYTAJ TO") { visualPrompt("Przeczytaj widoczny tekst. Jeśli jest nieczytelny, powiedz to wprost.") }, LinearLayout.LayoutParams(0, Holo.WRAP, 1f).apply { marginStart = dp(4); marginEnd = dp(4) })
        row2.addView(button("PRZETŁUMACZ NAPIS") { visualPrompt("Przetłumacz widoczny napis na polski.") }, LinearLayout.LayoutParams(0, Holo.WRAP, 1f).apply { marginStart = dp(4) })
        shade.addView(row2)

        shade.addView(button("TRYB KOMEND (FALLBACK)") { fallbackToCommands() }.apply {
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(Holo.MATCH, Holo.WRAP).apply { topMargin = dp(8) })
        shade.addView(Holo.label(
            this,
            "Mikrofon działa tylko po START LIVE. Kamera działa tylko po jej włączeniu. Stark HUD nie zapisuje audio ani wideo; strumień trafia do Gemini przez twój klucz API.",
            11f, Holo.SOFT
        ).apply { setPadding(dp(2), dp(8), dp(2), 0) })

        root.addView(shade, FrameLayout.LayoutParams(Holo.MATCH, Holo.MATCH))
        setContentView(root)
    }

    private fun button(text: String, action: () -> Unit): TextView = Holo.label(this, text, 13f, Holo.CYAN, Fonts.display).apply {
        gravity = Gravity.CENTER
        background = Holo.frame(this@LiveActivity, 0x18)
        setPadding(dp(10), dp(13), dp(10), dp(13))
        isClickable = true
        setOnClickListener {
            performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
            action()
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        when (requestCode) {
            REQ_MIC -> setStatus(
                if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
                    "GOTOWY — stuknij START LIVE"
                else "MIKROFON ODRZUCONY — Live nie zadziała bez zgody."
            )
            REQ_CAMERA -> {
                if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) startCamera()
                else setStatus("KAMERA ODRZUCONA — rozmowa głosowa nadal działa.")
            }
        }
    }

    private fun hasNetwork(): Boolean {
        val cm = getSystemService(ConnectivityManager::class.java) ?: return false
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    private fun toggleSession() {
        if (socket != null || connecting) stopSession("Zatrzymałem Live, sir.") else startSession()
    }

    private fun startSession() {
        if (connecting || socket != null) return
        val key = prefs.geminiKey
        when {
            key.isEmpty() -> { setStatus("BRAK KLUCZA GEMINI — dodaj go w Ustawieniach."); return }
            !hasNetwork() -> { setStatus("BRAK SIECI — sprawdź internet albo użyj trybu komend."); return }
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED -> {
                requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC); return
            }
        }
        connecting = true
        setupComplete = false
        startStop.text = "STOP"
        setStatus("ŁĄCZENIE Z GEMINI LIVE…")
        val url = "$ENDPOINT?key=${android.net.Uri.encode(key)}"
        val request = Request.Builder().url(url).build()
        socket = http.newWebSocket(request, listener)
    }

    private val listener = object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            if (destroyed) { webSocket.close(1000, "closed"); return }
            webSocket.send(setupJson().toString())
            main.post { setStatus("POŁĄCZONO — konfiguruję sesję…") }
        }

        override fun onMessage(webSocket: WebSocket, text: String) = handleServerMessage(text)

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) =
            handleServerMessage(bytes.utf8())

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(1000, null)
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            main.post {
                if (socket === webSocket) socket = null
                connecting = false
                setupComplete = false
                stopAudio()
                startStop.text = "START LIVE"
                if (!destroyed) setStatus(closeMessage(code, reason))
            }
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            val code = response?.code
            main.post {
                if (socket === webSocket) socket = null
                connecting = false
                setupComplete = false
                stopAudio()
                startStop.text = "START LIVE"
                if (!destroyed) setStatus(failureMessage(code, t))
            }
        }
    }

    private fun setupJson(): JSONObject {
        val memory = prefs.memory.takeLast(10).joinToString("; ")
        val tasks = MegaLogic.decodeTasks(prefs.tasks).filter { !it.done }.take(5).joinToString("; ") { it.title }
        val system = buildString {
            append("Jesteś J.A.R.V.I.S., asystent głosowy Stark HUD. Odpowiadaj po polsku, naturalnie i zwięźle, zwracając się do użytkownika „sir”. ")
            append("Gdy kamera jest włączona, możesz opisywać obraz, czytać tekst i tłumaczyć napisy. Nie twierdź, że widzisz obraz, jeśli go nie otrzymałeś. ")
            if (memory.isNotEmpty()) append("Fakty o użytkowniku: $memory. ")
            if (tasks.isNotEmpty()) append("Otwarte zadania: $tasks. ")
            append("Nie wykonuj działań w telefonie w tej sesji; jeśli użytkownik o nie prosi, powiedz, że może użyć trybu komend Stark HUD.")
        }
        val setup = JSONObject()
            .put("model", "models/${prefs.liveModel.removePrefix("models/")}")
            .put(
                "generationConfig", JSONObject()
                    .put("responseModalities", JSONArray().put("AUDIO"))
                    .put(
                        "speechConfig", JSONObject().put(
                            "voiceConfig", JSONObject().put(
                                "prebuiltVoiceConfig", JSONObject().put("voiceName", prefs.liveVoice.ifBlank { "Charon" })
                            )
                        )
                    )
            )
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
            .put("inputAudioTranscription", JSONObject())
            .put("outputAudioTranscription", JSONObject())
            .put(
                "realtimeInputConfig", JSONObject()
                    .put("activityHandling", "START_OF_ACTIVITY_INTERRUPTS")
                    .put(
                        "automaticActivityDetection", JSONObject()
                            .put("disabled", false)
                            .put("startOfSpeechSensitivity", "START_SENSITIVITY_LOW")
                            .put("endOfSpeechSensitivity", "END_SENSITIVITY_LOW")
                            .put("prefixPaddingMs", 300)
                            .put("silenceDurationMs", 700)
                    )
            )
            .put("contextWindowCompression", JSONObject()
                .put("triggerTokens", 25_000)
                .put("slidingWindow", JSONObject().put("targetTokens", 12_500)))
        resumptionHandle?.let { setup.put("sessionResumption", JSONObject().put("handle", it)) }
        return JSONObject().put("setup", setup)
    }

    private fun handleServerMessage(raw: String) {
        val root = try { JSONObject(raw) } catch (_: Exception) { return }
        if (root.has("setupComplete")) {
            setupComplete = true
            connecting = false
            main.post {
                setStatus("● SŁUCHAM — mów śmiało, sir")
                startAudio()
                appendTranscript("System", "Sesja Live aktywna (${prefs.liveModel}).")
            }
            return
        }
        root.optJSONObject("sessionResumptionUpdate")?.let { update ->
            val handle = update.optString("newHandle")
            if (handle.isNotEmpty()) resumptionHandle = handle
        }
        if (root.has("goAway")) {
            main.post {
                setStatus("Serwer kończy sesję — próbuję wznowić…")
                if (!reconnectAttempted && resumptionHandle != null) {
                    reconnectAttempted = true
                    stopSocketOnly()
                    main.postDelayed({ if (!destroyed) startSession() }, 600)
                }
            }
            return
        }
        val content = root.optJSONObject("serverContent") ?: return
        if (content.optBoolean("interrupted", false)) {
            clearPlayback()
            speaking = false
            suppressCurrentTurn = false
            echoGate.reset()
            main.post { setStatus("● PRZERWANO — słucham, sir") }
        }
        content.optJSONObject("inputTranscription")?.optString("text")?.takeIf { it.isNotBlank() }?.let {
            main.post { appendTranscript("Ty", it.trim()) }
        }
        content.optJSONObject("outputTranscription")?.optString("text")?.takeIf { it.isNotBlank() }?.let {
            main.post { appendTranscript("J.A.R.V.I.S.", it.trim()) }
        }
        val parts = content.optJSONObject("modelTurn")?.optJSONArray("parts")
        if (parts != null) {
            for (i in 0 until parts.length()) {
                val part = parts.optJSONObject(i) ?: continue
                part.optString("text").takeIf { it.isNotBlank() }?.let { text ->
                    main.post { appendTranscript("J.A.R.V.I.S.", text.trim()) }
                }
                val inline = part.optJSONObject("inlineData") ?: continue
                val mime = inline.optString("mimeType")
                val data = inline.optString("data")
                if (data.isNotEmpty() && mime.startsWith("audio/pcm")) {
                    try {
                        val pcm = Base64.decode(data, Base64.DEFAULT)
                        if (pcm.isNotEmpty() && !suppressCurrentTurn) {
                            speaking = true
                            val durationMs = pcm.size * 1000L / (OUTPUT_RATE * 2L)
                            val now = System.currentTimeMillis()
                            playbackUntilMs = maxOf(now, playbackUntilMs) + durationMs
                            if (!audioQueue.offer(pcm)) {
                                audioQueue.poll()
                                audioQueue.offer(pcm)
                            }
                            main.post { setStatus("● J.A.R.V.I.S. MÓWI — mikrofon przygaszony przeciw echu") }
                        }
                    } catch (_: Exception) {
                    }
                }
            }
        }
        if (content.optBoolean("turnComplete", false)) {
            speaking = false
            suppressCurrentTurn = false
            val waitMs = (playbackUntilMs + LiveEchoGate.HANGOVER_MS - System.currentTimeMillis()).coerceAtLeast(0L)
            main.postDelayed({
                if (setupComplete && !isPlaybackActive()) setStatus("● SŁUCHAM — mów śmiało, sir")
            }, waitMs)
        }
    }

    private fun startAudio() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            setStatus("BRAK ZGODY NA MIKROFON.")
            return
        }
        startPlayer()
        if (recording.get()) return
        val minBuffer = AudioRecord.getMinBufferSize(
            INPUT_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuffer <= 0) {
            setStatus("MIKROFON NIEDOSTĘPNY na tym telefonie.")
            return
        }
        val rec = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                INPUT_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                maxOf(minBuffer, INPUT_RATE / 5)
            )
        } catch (_: SecurityException) {
            setStatus("BRAK ZGODY NA MIKROFON.")
            return
        }
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            rec.release()
            setStatus("MIKROFON NIEDOSTĘPNY — zamknij inne aplikacje nagrywające.")
            return
        }
        recorder = rec
        echoGate = LiveEchoGate(prefs.liveBargeSensitivity)
        try {
            if (AcousticEchoCanceler.isAvailable()) {
                echoCanceler = AcousticEchoCanceler.create(rec.audioSessionId)?.apply { enabled = true }
            }
            if (NoiseSuppressor.isAvailable()) {
                noiseSuppressor = NoiseSuppressor.create(rec.audioSessionId)?.apply { enabled = true }
            }
            if (AutomaticGainControl.isAvailable()) {
                // AGC would amplify the speaker echo back into the microphone.
                gainControl = AutomaticGainControl.create(rec.audioSessionId)?.apply { enabled = false }
            }
        } catch (_: Exception) {
        }
        val audioManager = getSystemService(AudioManager::class.java)
        audioManager?.mode = AudioManager.MODE_IN_COMMUNICATION
        val headset = audioManager?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)?.any {
            it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                it.type == AudioDeviceInfo.TYPE_USB_HEADSET
        } == true
        @Suppress("DEPRECATION")
        audioManager?.isSpeakerphoneOn = !headset
        recording.set(true)
        rec.startRecording()
        recordThread = Thread {
            val buffer = ByteArray(640) // 20 ms at 16 kHz PCM16 mono
            while (recording.get() && !destroyed) {
                val read = try { rec.read(buffer, 0, buffer.size) } catch (_: Exception) { -1 }
                if (read > 0 && setupComplete) {
                    val chunk = if (read == buffer.size) buffer.copyOf() else buffer.copyOf(read)
                    val now = System.currentTimeMillis()
                    val playbackActive = isPlaybackActive(now)
                    val playbackEndedAt = maxOf(lastPlaybackEndMs, playbackUntilMs)
                    val hangoverActive = !playbackActive && playbackEndedAt > 0L &&
                        now - playbackEndedAt < LiveEchoGate.HANGOVER_MS
                    val result = echoGate.process(chunk, playbackActive, hangoverActive)
                    when (result.decision) {
                        LiveEchoGate.Decision.SEND_RAW -> sendMicChunk(chunk)
                        LiveEchoGate.Decision.SEND_SILENCE -> sendMicChunk(ByteArray(chunk.size))
                        LiveEchoGate.Decision.BARGE_IN -> {
                            suppressCurrentTurn = true
                            clearPlayback()
                            speaking = false
                            main.post { setStatus("● PRZERWANO — słucham, sir") }
                            result.preRoll.forEach { sendMicChunk(it) }
                        }
                    }
                } else if (read < 0) {
                    break
                }
            }
        }.apply { name = "stark-live-mic"; start() }
    }

    private fun startPlayer() {
        if (playing.get()) return
        val minBuffer = AudioTrack.getMinBufferSize(
            OUTPUT_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuffer <= 0) return
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(OUTPUT_RATE)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(maxOf(minBuffer, OUTPUT_RATE / 2))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        player = track
        playing.set(true)
        track.play()
        playThread = Thread {
            while (playing.get() && !destroyed) {
                val chunk = try { audioQueue.poll(250, TimeUnit.MILLISECONDS) } catch (_: InterruptedException) { null }
                if (chunk != null) {
                    try { track.write(chunk, 0, chunk.size) } catch (_: Exception) { break }
                }
            }
        }.apply { name = "stark-live-speaker"; start() }
    }

    private fun isPlaybackActive(now: Long = System.currentTimeMillis()): Boolean =
        audioQueue.isNotEmpty() || now < playbackUntilMs

    private fun sendMicChunk(chunk: ByteArray) {
        sendRealtime(JSONObject().put(
            "audio", JSONObject()
                .put("data", Base64.encodeToString(chunk, Base64.NO_WRAP))
                .put("mimeType", "audio/pcm;rate=16000")
        ))
    }

    private fun interruptJarvis() {
        if (!setupComplete) {
            setStatus("Najpierw uruchom START LIVE, sir.")
            return
        }
        suppressCurrentTurn = true
        clearPlayback()
        speaking = false
        echoGate.reset()
        setStatus("● PRZERWANO — słucham, sir")
    }

    private fun cycleSensitivity() {
        prefs.liveBargeSensitivity = LiveEchoGate.nextSensitivity(prefs.liveBargeSensitivity)
        echoGate = LiveEchoGate(prefs.liveBargeSensitivity)
        sensitivityButton.text = "PRZERYWANIE: ${prefs.liveBargeSensitivity.uppercase(Locale.ROOT)}"
        setStatus("Czułość przerywania: ${prefs.liveBargeSensitivity}. Na głośniku zalecana normalna lub niska.")
    }

    private fun clearPlayback() {
        audioQueue.clear()
        playbackUntilMs = 0L
        lastPlaybackEndMs = System.currentTimeMillis()
        try {
            player?.pause()
            player?.flush()
            player?.play()
        } catch (_: Exception) {
        }
    }

    private fun stopAudio() {
        recording.set(false)
        try { recorder?.stop() } catch (_: Exception) {
        }
        try { recorder?.release() } catch (_: Exception) {
        }
        recorder = null
        try { echoCanceler?.release() } catch (_: Exception) {
        }
        echoCanceler = null
        try { noiseSuppressor?.release() } catch (_: Exception) {
        }
        noiseSuppressor = null
        try { gainControl?.release() } catch (_: Exception) {
        }
        gainControl = null
        echoGate.reset()
        suppressCurrentTurn = false
        speaking = false
        playbackUntilMs = 0L
        lastPlaybackEndMs = 0L
        playing.set(false)
        audioQueue.clear()
        try { player?.pause(); player?.flush(); player?.stop(); player?.release() } catch (_: Exception) {
        }
        player = null
        val audioManager = getSystemService(AudioManager::class.java)
        audioManager?.mode = AudioManager.MODE_NORMAL
        @Suppress("DEPRECATION")
        audioManager?.isSpeakerphoneOn = false
    }

    private fun sendRealtime(payload: JSONObject): Boolean {
        val ws = socket ?: return false
        if (!setupComplete) return false
        return try {
            ws.send(JSONObject().put("realtimeInput", payload).toString())
        } catch (_: Exception) {
            false
        }
    }

    private fun sendText(text: String) {
        if (!setupComplete) {
            setStatus("Najpierw uruchom START LIVE, sir.")
            return
        }
        suppressCurrentTurn = true
        clearPlayback()
        sendRealtime(JSONObject().put("text", text))
        appendTranscript("Ty", text)
        setStatus("● J.A.R.V.I.S. ANALIZUJE…")
    }

    private fun visualPrompt(text: String) {
        if (!setupComplete) {
            setStatus("Najpierw uruchom START LIVE, sir.")
            return
        }
        if (!cameraOn) {
            toggleCamera()
            main.postDelayed({ if (cameraOn) sendText(text) }, 1_200)
        } else {
            sendText(text)
        }
    }

    private fun toggleCamera() {
        if (cameraOn) stopCamera() else {
            if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(arrayOf(Manifest.permission.CAMERA), REQ_CAMERA)
            } else startCamera()
        }
    }

    private fun startCamera() {
        if (cameraOn) return
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.CAMERA), REQ_CAMERA)
            return
        }
        try {
            val controller = LifecycleCameraController(this)
            controller.cameraSelector = CameraSelector.DEFAULT_BACK_CAMERA
            controller.imageAnalysisBackpressureStrategy = ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST
            controller.setImageAnalysisAnalyzer(cameraExecutor) { image -> analyzeFrame(image) }
            controller.bindToLifecycle(this)
            preview.controller = controller
            cameraController = controller
            cameraOn = true
            preview.visibility = View.VISIBLE
            cameraBadge.visibility = View.VISIBLE
            cameraButton.text = "KAMERA: WŁ."
            if (!setupComplete) setStatus("KAMERA GOTOWA — obraz pójdzie do Live dopiero po START LIVE.")
        } catch (e: Exception) {
            cameraOn = false
            setStatus("NIE UDAŁO SIĘ URUCHOMIĆ KAMERY: ${(e.message ?: "").take(80)}")
        }
    }

    private fun analyzeFrame(image: ImageProxy) {
        try {
            val now = System.currentTimeMillis()
            if (!cameraOn || !setupComplete || now - lastFrameAt < 1_000) return
            lastFrameAt = now
            val src = image.toBitmap()
            val scale = minOf(1f, 768f / maxOf(src.width, src.height).toFloat())
            val matrix = Matrix().apply {
                postScale(scale, scale)
                postRotate(image.imageInfo.rotationDegrees.toFloat())
            }
            val bmp = Bitmap.createBitmap(src, 0, 0, src.width, src.height, matrix, true)
            val out = ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.JPEG, 68, out)
            if (bmp !== src) bmp.recycle()
            src.recycle()
            val bytes = out.toByteArray()
            if (bytes.isNotEmpty()) {
                sendRealtime(JSONObject().put(
                    "video", JSONObject()
                        .put("data", Base64.encodeToString(bytes, Base64.NO_WRAP))
                        .put("mimeType", "image/jpeg")
                ))
            }
        } catch (_: Exception) {
        } finally {
            image.close()
        }
    }

    private fun stopCamera() {
        cameraOn = false
        try { cameraController?.clearImageAnalysisAnalyzer() } catch (_: Exception) {
        }
        try { cameraController?.unbind() } catch (_: Exception) {
        }
        cameraController = null
        preview.controller = null
        preview.visibility = View.GONE
        cameraBadge.visibility = View.GONE
        cameraButton.text = "KAMERA: WYŁ."
    }

    private fun stopSocketOnly() {
        if (setupComplete) {
            try { sendRealtime(JSONObject().put("audioStreamEnd", true)) } catch (_: Exception) {
            }
        }
        try { socket?.close(1000, "restart") } catch (_: Exception) {
        }
        socket = null
        connecting = false
        setupComplete = false
        stopAudio()
    }

    private fun stopSession(message: String) {
        reconnectAttempted = false
        stopSocketOnly()
        startStop.text = "START LIVE"
        setStatus(message)
    }

    private fun fallbackToCommands() {
        stopSession("Przełączam na tryb komend, sir.")
        val intent = Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra("jarvis_conversation", true)
        startActivity(intent)
        finish()
    }

    private fun appendTranscript(who: String, text: String) {
        val clean = text.replace(Regex("\\s+"), " ").trim().take(1_200)
        if (clean.isEmpty()) return
        val current = transcript.text.toString()
        val next = if (current.startsWith("Transkrypcja pojawi")) "$who: $clean" else "$current\n\n$who: $clean"
        transcript.text = next.takeLast(8_000)
        transcriptScroll.post { transcriptScroll.fullScroll(View.FOCUS_DOWN) }
    }

    private fun setStatus(text: String) {
        status.text = text
        status.setTextColor(if (text.startsWith("BRAK") || text.startsWith("BŁĄD") || text.contains("ODRZUCON")) Holo.WARN else Holo.CYAN)
    }

    private fun closeMessage(code: Int, reason: String): String = when (code) {
        1000 -> "SESJA LIVE ZAKOŃCZONA"
        1008 -> "BŁĄD LIVE: sesja wygasła przez brak aktywności. Uruchom ją ponownie."
        1011 -> "BŁĄD LIVE: serwer przerwał sesję. Spróbuj ponownie albo użyj trybu komend."
        else -> "POŁĄCZENIE LIVE ZAMKNIĘTE ($code) ${reason.take(80)}".trim()
    }

    private fun failureMessage(code: Int?, t: Throwable): String = when (code) {
        400 -> "BŁĄD LIVE: nieprawidłowa konfiguracja lub model ${prefs.liveModel}. Sprawdź model w ustawieniach."
        401, 403 -> "BŁĄD LIVE: klucz Gemini odrzucony albo Live niedostępne dla tego klucza/projektu."
        404 -> "BŁĄD LIVE: model ${prefs.liveModel} jest niedostępny dla tego klucza."
        429 -> "BŁĄD LIVE: przekroczono limit Gemini. Poczekaj albo użyj trybu komend."
        else -> if (!hasNetwork()) "BRAK SIECI — Live wymaga internetu."
        else "BŁĄD POŁĄCZENIA LIVE: ${(t.message ?: t.javaClass.simpleName).take(100)}"
    }

    override fun onPause() {
        super.onPause()
        if (cameraOn) stopCamera()
    }

    override fun onDestroy() {
        destroyed = true
        stopCamera()
        stopSocketOnly()
        cameraExecutor.shutdownNow()
        http.dispatcher.executorService.shutdown()
        super.onDestroy()
    }

}
