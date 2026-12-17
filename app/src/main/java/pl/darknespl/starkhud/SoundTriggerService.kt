package pl.darknespl.starkhud

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.RingtoneManager
import android.media.ToneGenerator
import android.os.Build
import android.os.IBinder
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Optional local "find my phone" listener.
 *
 * It is off by default, can only be started from the visible Stark HUD UI,
 * shows a permanent microphone notification and never stores or uploads PCM.
 * A double whistle/clap is required to reduce false alarms from TV/music.
 */
class SoundTriggerService : Service() {

    companion object {
        const val ACTION_START = "pl.darknespl.starkhud.SOUND_START"
        const val ACTION_STOP = "pl.darknespl.starkhud.SOUND_STOP"
        const val ACTION_TEST = "pl.darknespl.starkhud.SOUND_TEST"
        const val ACTION_CALIBRATE = "pl.darknespl.starkhud.SOUND_CALIBRATE"
        private const val CHANNEL = "stark_find_phone"
        private const val NOTIF_ID = 7319
        private const val SAMPLE_RATE = 16_000
        private const val FRAME = 2_048

        @Volatile var running: Boolean = false
            private set
        @Volatile var status: String = "WYŁĄCZONE"
            private set
        @Volatile var lastRms: Double = 0.0
            private set
        @Volatile var noiseFloor: Double = 0.008
            private set

        fun start(ctx: Context, action: String = ACTION_START) {
            val intent = Intent(ctx, SoundTriggerService::class.java).setAction(action)
            if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(intent) else ctx.startService(intent)
        }

        fun stop(ctx: Context) {
            ctx.startService(Intent(ctx, SoundTriggerService::class.java).setAction(ACTION_STOP))
        }
    }

    private lateinit var prefs: Prefs
    private val listening = AtomicBoolean(false)
    private var thread: Thread? = null
    private var recorder: AudioRecord? = null
    @Volatile private var calibrateUntil = 0L
    @Volatile private var lastAlarmAt = 0L

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        createChannel()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                prefs.findPhoneEnabled = false
                stopListening()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_TEST -> {
                startForegroundCompat("Test alarmu „gdzie jest telefon”")
                alarm(test = true)
                if (!prefs.findPhoneEnabled) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
                return START_NOT_STICKY
            }
            ACTION_CALIBRATE -> {
                prefs.findPhoneEnabled = true
                calibrateUntil = System.currentTimeMillis() + 5_000
                status = "KALIBRACJA — zachowaj ciszę przez 5 sekund"
                startForegroundCompat(status)
                startListening()
            }
            else -> {
                prefs.findPhoneEnabled = true
                status = "NASŁUCH: ${prefs.findPhoneMode.uppercase()} ×2"
                startForegroundCompat(status)
                startListening()
            }
        }
        return START_NOT_STICKY
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT < 26) return
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "Gdzie jest telefon", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Widoczny nasłuch podwójnego gwizdu lub klaśnięcia"
            }
        )
    }

    private fun startForegroundCompat(text: String) {
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).putExtra("open_panel", "findphone"),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this, 1,
            Intent(this, SoundTriggerService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification: Notification = if (Build.VERSION.SDK_INT >= 26) {
            Notification.Builder(this, CHANNEL)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }.apply {
            setSmallIcon(android.R.drawable.ic_btn_speak_now)
            setContentTitle("Stark HUD słucha lokalnie")
            setContentText(text)
            setContentIntent(open)
            setOngoing(true)
            addAction(Notification.Action.Builder(android.graphics.drawable.Icon.createWithResource(this@SoundTriggerService, android.R.drawable.ic_menu_close_clear_cancel), "STOP", stop).build())
        }.build()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(NOTIF_ID, notification)
        }
    }

    private fun startListening() {
        if (listening.get()) return
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            status = "BRAK ZGODY NA MIKROFON"
            prefs.findPhoneEnabled = false
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }
        val minBuffer = AudioRecord.getMinBufferSize(
            SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuffer <= 0) {
            status = "MIKROFON NIEDOSTĘPNY"
            return
        }
        val rec = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                max(minBuffer, FRAME * 4)
            )
        } catch (_: SecurityException) {
            status = "BRAK ZGODY NA MIKROFON"
            return
        }
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            rec.release()
            status = "MIKROFON NIEDOSTĘPNY"
            return
        }
        recorder = rec
        listening.set(true)
        running = true
        rec.startRecording()
        thread = Thread { listenLoop(rec) }.apply {
            name = "stark-find-phone"
            start()
        }
    }

    private fun listenLoop(rec: AudioRecord) {
        val samples = ShortArray(FRAME)
        val gate = MegaLogic.DoubleEventGate()
        var previousRms = 0.0
        var calibrationSum = 0.0
        var calibrationCount = 0
        while (listening.get()) {
            val read = try { rec.read(samples, 0, samples.size) } catch (_: Exception) { -1 }
            if (read <= 0) break
            val features = features(samples, read)
            lastRms = features.rms
            val now = System.currentTimeMillis()
            if (now < calibrateUntil) {
                calibrationSum += features.rms
                calibrationCount++
                status = "KALIBRACJA… RMS ${formatRms(features.rms)}"
                continue
            }
            if (calibrationCount > 0) {
                noiseFloor = (calibrationSum / calibrationCount).coerceIn(0.002, 0.08)
                calibrationSum = 0.0
                calibrationCount = 0
                status = "NASŁUCH: ${prefs.findPhoneMode.uppercase()} ×2 · tło ${formatRms(noiseFloor)}"
                startForegroundCompat(status)
            }
            // Slowly adapt to a quiet room, but do not learn loud music/TV as background.
            if (features.rms < noiseFloor * 1.8) {
                noiseFloor = (noiseFloor * 0.995 + features.rms * 0.005).coerceIn(0.002, 0.08)
            }
            val sensitivity = prefs.findPhoneSensitivity.toDouble().coerceIn(0.5, 2.0)
            val adjusted = features.copy(rms = features.rms * sensitivity)
            val hit = when (prefs.findPhoneMode) {
                "klaskanie" -> MegaLogic.isClapFrame(adjusted, previousRms * sensitivity, noiseFloor)
                "oba" -> MegaLogic.isWhistleFrame(adjusted, noiseFloor) ||
                    MegaLogic.isClapFrame(adjusted, previousRms * sensitivity, noiseFloor)
                else -> MegaLogic.isWhistleFrame(adjusted, noiseFloor)
            }
            previousRms = features.rms
            if (hit && now - lastAlarmAt > 12_000 && gate.onHit(now)) {
                lastAlarmAt = now
                gate.reset()
                status = "WYKRYTO SYGNAŁ — gram alarm"
                alarm(test = false)
            }
        }
        running = false
    }

    private fun features(samples: ShortArray, count: Int): MegaLogic.AudioFeatures {
        val n = minOf(count, FRAME)
        var sumSquares = 0.0
        val windowed = DoubleArray(FRAME)
        for (i in 0 until n) {
            val v = samples[i] / 32768.0
            sumSquares += v * v
            val hann = 0.5 - 0.5 * cos(2.0 * PI * i / max(1, n - 1))
            windowed[i] = v * hann
        }
        val rms = sqrt(sumSquares / max(1, n))
        val magnitudes = fftMagnitudes(windowed)
        val binHz = SAMPLE_RATE.toDouble() / FRAME
        var peak = 0.0
        var peakBin = 0
        var totalEnergy = 0.0
        var highEnergy = 0.0
        val band = ArrayList<Double>()
        for (bin in 1 until magnitudes.size) {
            val hz = bin * binHz
            val mag = magnitudes[bin]
            val energy = mag * mag
            totalEnergy += energy
            if (hz >= 2_000) highEnergy += energy
            if (hz in 500.0..5_000.0) {
                band.add(mag)
                if (mag > peak) {
                    peak = mag
                    peakBin = bin
                }
            }
        }
        val median = if (band.isEmpty()) 0.0 else band.sorted()[band.size / 2]
        return MegaLogic.AudioFeatures(
            rms = rms,
            peakRatio = if (median > 0) peak / median else 0.0,
            dominantHz = peakBin * binHz,
            highBandRatio = if (totalEnergy > 0) highEnergy / totalEnergy else 0.0
        )
    }

    private fun fftMagnitudes(input: DoubleArray): DoubleArray {
        val n = input.size
        val re = input.copyOf()
        val im = DoubleArray(n)
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j or bit
            if (i < j) {
                val tr = re[i]; re[i] = re[j]; re[j] = tr
                val ti = im[i]; im[i] = im[j]; im[j] = ti
            }
        }
        var len = 2
        while (len <= n) {
            val angle = -2.0 * PI / len
            val wr = cos(angle)
            val wi = sin(angle)
            var i = 0
            while (i < n) {
                var cwr = 1.0
                var cwi = 0.0
                for (k in 0 until len / 2) {
                    val ur = re[i + k]
                    val ui = im[i + k]
                    val vr = re[i + k + len / 2] * cwr - im[i + k + len / 2] * cwi
                    val vi = re[i + k + len / 2] * cwi + im[i + k + len / 2] * cwr
                    re[i + k] = ur + vr
                    im[i + k] = ui + vi
                    re[i + k + len / 2] = ur - vr
                    im[i + k + len / 2] = ui - vi
                    val nextWr = cwr * wr - cwi * wi
                    cwi = cwr * wi + cwi * wr
                    cwr = nextWr
                }
                i += len
            }
            len = len shl 1
        }
        return DoubleArray(n / 2) { sqrt(re[it] * re[it] + im[it] * im[it]) }
    }

    private fun alarm(test: Boolean) {
        try {
            val vibrator = if (Build.VERSION.SDK_INT >= 31) {
                getSystemService(VibratorManager::class.java)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
            vibrator?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 350, 150, 350, 150, 600), -1))
        } catch (_: Exception) {
        }
        Thread {
            try {
                val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                    ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
                val ringtone = RingtoneManager.getRingtone(this, uri)
                if (Build.VERSION.SDK_INT >= 28) {
                    ringtone?.audioAttributes = android.media.AudioAttributes.Builder()
                        .setUsage(android.media.AudioAttributes.USAGE_ALARM)
                        .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                }
                ringtone?.play()
                Thread.sleep(if (test) 2_500 else 6_000)
                ringtone?.stop()
            } catch (_: Exception) {
                try {
                    val tone = ToneGenerator(AudioManager.STREAM_ALARM, 100)
                    repeat(if (test) 3 else 8) {
                        tone.startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 450)
                        Thread.sleep(650)
                    }
                    tone.release()
                } catch (_: Exception) {
                }
            }
            if (!test && listening.get()) {
                status = "NASŁUCH: ${prefs.findPhoneMode.uppercase()} ×2"
                startForegroundCompat(status)
            }
        }.start()
    }

    private fun stopListening() {
        listening.set(false)
        running = false
        status = "WYŁĄCZONE"
        try { recorder?.stop() } catch (_: Exception) {
        }
        try { recorder?.release() } catch (_: Exception) {
        }
        recorder = null
        thread = null
    }

    override fun onDestroy() {
        stopListening()
        super.onDestroy()
    }

    private fun formatRms(v: Double): String = String.format(java.util.Locale.US, "%.3f", v)
}
