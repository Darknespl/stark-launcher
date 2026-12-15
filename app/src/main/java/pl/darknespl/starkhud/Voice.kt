package pl.darknespl.starkhud

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.SoundPool
import android.media.audiofx.PresetReverb
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice as TtsVoice
import java.io.File
import java.util.Locale

class Voice(private val ctx: Context, private val prefs: Prefs) {

    private var tts: TextToSpeech? = null
    var ready = false
        private set
    private val main = Handler(Looper.getMainLooper())
    private var player: MediaPlayer? = null
    private var reverb: PresetReverb? = null
    private var pending: String? = null
    private val wav = File(ctx.cacheDir, "jarvis_voice.wav")
    var onSpeakDone: (() -> Unit)? = null
    @Volatile
    var speaking = false
        private set
    private var cloudGen = 0
    private var track: android.media.AudioTrack? = null

    private fun finished() {
        speaking = false
        main.post { onSpeakDone?.invoke() }
    }

    private val pool: SoundPool = SoundPool.Builder()
        .setMaxStreams(2)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
        )
        .build()
    private val pingId = pool.load(ctx, R.raw.ping, 1)
    private val bootId = pool.load(ctx, R.raw.boot, 1)

    init {
        tts = TextToSpeech(ctx) { status ->
            if (status == TextToSpeech.SUCCESS) {
                setup()
                ready = true
            }
        }
    }

    private fun setup() {
        val t = tts ?: return
        t.setLanguage(Locale("pl", "PL"))
        t.setPitch(0.82f)
        t.setSpeechRate(1.02f)
        val list = voices()
        val chosen = list.getOrNull(prefs.voiceIndex) ?: list.firstOrNull { isMale(it) }
        if (chosen != null) {
            try {
                t.setVoice(chosen)
            } catch (_: Exception) {
            }
        }
        t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}

            override fun onDone(utteranceId: String?) {
                if (utteranceId == "fx") main.post { playWav() } else if (utteranceId == "plain") finished()
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                if (utteranceId == "fx") main.post { pending?.let { speakPlain(it) } } else if (utteranceId == "plain") finished()
            }
        })
    }

    fun voices(): List<TtsVoice> {
        return try {
            (tts?.voices ?: emptySet())
                .filter { it.locale.language == "pl" }
                .sortedWith(compareBy<TtsVoice>({ it.isNetworkConnectionRequired }, { it.name }))
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun isMale(v: TtsVoice): Boolean {
        val n = v.name.lowercase(Locale.ROOT)
        if (n.contains("female")) return false
        return n.contains("male") || n.contains("bmg") || n.contains("jmk") || Regex("[_-]m\\d").containsMatchIn(n)
    }

    fun currentVoiceName(): String {
        val v = try {
            tts?.voice
        } catch (_: Exception) {
            null
        } ?: return "domyślny"
        val list = voices()
        val idx = list.indexOfFirst { it.name == v.name }
        val gender = if (isMale(v)) "męski" else "głos"
        return if (idx >= 0) "$gender ${idx + 1}/${list.size}" else v.name
    }

    fun nextVoice(): String {
        val list = voices()
        if (list.isEmpty()) return "Brak polskich głosów. Zainstaluj je w ustawieniach syntezatora mowy."
        val cur = try {
            tts?.voice?.name
        } catch (_: Exception) {
            null
        }
        val curIdx = list.indexOfFirst { it.name == cur }
        val next = (curIdx + 1) % list.size
        prefs.voiceIndex = next
        try {
            tts?.setVoice(list[next])
        } catch (_: Exception) {
        }
        return "Głos ${next + 1} z ${list.size}. Tak brzmię teraz, sir."
    }

    fun ping() {
        if (prefs.ping) pool.play(pingId, 0.55f, 0.55f, 1, 0, 1f)
    }

    fun bootSound() {
        if (prefs.sounds) pool.play(bootId, 0.5f, 0.5f, 1, 0, 1f)
    }

    fun speak(text: String) {
        if (prefs.cloudVoice && prefs.geminiKey.isNotEmpty()) {
            ping()
            speakCloud(text)
            return
        }
        val t = tts ?: return
        if (!ready) return
        ping()
        speaking = true
        if (prefs.voiceFx) {
            pending = text
            stopPlayer()
            val r = try {
                t.synthesizeToFile(text, null, wav, "fx")
            } catch (_: Exception) {
                TextToSpeech.ERROR
            }
            if (r != TextToSpeech.SUCCESS) speakPlain(text)
        } else {
            speakPlain(text)
        }
    }

    private fun speakPlain(text: String) {
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "plain")
    }

    private fun playWav() {
        try {
            stopPlayer()
            val mp = MediaPlayer()
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            mp.setDataSource(wav.absolutePath)
            mp.prepare()
            try {
                val rv = PresetReverb(1, 0)
                rv.preset = PresetReverb.PRESET_SMALLROOM
                rv.enabled = true
                mp.attachAuxEffect(rv.id)
                mp.setAuxEffectSendLevel(0.35f)
                reverb = rv
            } catch (_: Exception) {
            }
            mp.setOnCompletionListener {
                if (player === mp) stopPlayer() else mp.release()
                finished()
            }
            player = mp
            mp.start()
        } catch (_: Exception) {
            pending?.let { speakPlain(it) }
        }
    }

    private fun stopPlayer() {
        try {
            player?.release()
        } catch (_: Exception) {
        }
        player = null
        try {
            reverb?.release()
        } catch (_: Exception) {
        }
        reverb = null
    }

    fun stop() {
        cloudGen++
        tts?.stop()
        stopPlayer()
        try {
            track?.stop()
            track?.release()
        } catch (_: Exception) {
        }
        track = null
        speaking = false
    }

    private fun speakCloud(text: String) {
        stop()
        speaking = true
        val gen = ++cloudGen
        val key = prefs.geminiKey
        val model = prefs.ttsModel
        val name = prefs.ttsVoice
        Thread {
            try {
                val pcm = GeminiTts.synth(key, model, name, text)
                main.post { if (gen == cloudGen) playPcm(pcm, gen) }
            } catch (_: Exception) {
                main.post {
                    if (gen == cloudGen) {
                        val t = tts
                        if (t != null && ready) {
                            t.speak(text, TextToSpeech.QUEUE_FLUSH, null, "plain")
                        } else {
                            finished()
                        }
                    }
                }
            }
        }.start()
    }

    private fun playPcm(pcm: ByteArray, gen: Int) {
        try {
            val fmt = android.media.AudioFormat.Builder()
                .setEncoding(android.media.AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(24000)
                .setChannelMask(android.media.AudioFormat.CHANNEL_OUT_MONO)
                .build()
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANT)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
            val at = android.media.AudioTrack(attrs, fmt, maxOf(pcm.size, 4096), android.media.AudioTrack.MODE_STATIC, android.media.AudioManager.AUDIO_SESSION_ID_GENERATE)
            at.write(pcm, 0, pcm.size)
            track = at
            at.play()
            val ms = pcm.size / 48L
            main.postDelayed({
                if (gen == cloudGen) {
                    try {
                        at.stop()
                        at.release()
                    } catch (_: Exception) {
                    }
                    if (track === at) track = null
                    finished()
                }
            }, ms + 150)
        } catch (_: Exception) {
            finished()
        }
    }

    fun shutdown() {
        stop()
        tts?.shutdown()
        pool.release()
    }
}
