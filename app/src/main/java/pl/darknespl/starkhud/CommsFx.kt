package pl.darknespl.starkhud

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Build
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.View
import android.view.animation.LinearInterpolator
import android.widget.TextView
import java.util.Calendar
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/** Visual, sound and haptic effects for the Stark communications terminal. */
object CommsFx {

    // ---------------------------------------------------------------- glass + glow

    /** Frosted-glass style panel: light top edge, cyan tint, thin bright border. */
    fun glass(ctx: Context, color: Int = Holo.CYAN, radius: Float = 8f, strong: Boolean = false): GradientDrawable =
        GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(
                Holo.withAlpha(0xFFFFFFFF.toInt(), if (strong) 0x22 else 0x14),
                Holo.withAlpha(color, if (strong) 0x20 else 0x10),
                Holo.withAlpha(color, 0x06)
            )
        ).apply {
            cornerRadius = radius * ctx.resources.displayMetrics.density
            setStroke(ctx.dp(1), Holo.withAlpha(color, if (strong) 0xCC else 0x77))
        }

    fun glow(v: TextView, color: Int = Holo.CYAN, radius: Float = 10f) {
        val d = v.resources.displayMetrics.density
        v.setShadowLayer(radius * d, 0f, 0f, Holo.withAlpha(color, 0xAA))
    }

    // ---------------------------------------------------------------- decrypt text

    private const val NOISE = "▓▒░#%&@$01ABCDEF<>/\\|=+*"

    /** Random glyphs resolving left-to-right into the real text. */
    fun decrypt(v: TextView, text: String, duration: Long = 700L, onTick: (() -> Unit)? = null) {
        if (text.isEmpty()) {
            v.text = text
            return
        }
        val a = ValueAnimator.ofFloat(0f, 1f).setDuration(duration + min(900L, text.length * 6L))
        a.interpolator = LinearInterpolator()
        a.addUpdateListener {
            val f = it.animatedValue as Float
            val shown = (text.length * f).toInt()
            val sb = StringBuilder(text.length)
            sb.append(text, 0, shown)
            for (i in shown until text.length) {
                val c = text[i]
                sb.append(if (c == ' ' || c == '\n') c else NOISE[Random.nextInt(NOISE.length)])
            }
            v.text = sb
            onTick?.invoke()
        }
        a.addListener(object : android.animation.AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: android.animation.Animator) {
                v.text = text
            }
        })
        a.start()
    }

    // ---------------------------------------------------------------- sound

    private const val RATE = 22050

    private fun play(pcm: ShortArray) {
        Thread {
            try {
                val t = AudioTrack.Builder()
                    .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                    .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                    .setBufferSizeInBytes(pcm.size * 2)
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .build()
                t.write(pcm, 0, pcm.size)
                t.play()
                Thread.sleep(pcm.size * 1000L / RATE + 80)
                t.release()
            } catch (_: Exception) {
            }
        }.start()
    }

    private fun gen(ms: Int, f: (t: Double, k: Double) -> Double): ShortArray {
        val n = RATE * ms / 1000
        return ShortArray(n) { i ->
            val t = i.toDouble() / RATE
            val k = i.toDouble() / n
            (f(t, k).coerceIn(-1.0, 1.0) * 32767 * 0.35).toInt().toShort()
        }
    }

    private val clickPcm by lazy { gen(28) { t, k -> sin(2 * PI * 2600 * t) * exp(-k * 9) } }
    private val openPcm by lazy {
        gen(260) { t, k ->
            val f = 300 + 900 * k
            (sin(2 * PI * f * t) * 0.6 + (Random.nextDouble() * 2 - 1) * 0.25) * sin(PI * k)
        }
    }
    private val sendPcm by lazy {
        var lp = 0.0
        gen(420) { _, k ->
            val noise = Random.nextDouble() * 2 - 1
            val a = 0.05 + 0.6 * k
            lp += (noise - lp) * a
            lp * sin(PI * k) * 1.4
        }
    }
    private val incomingPcm by lazy {
        gen(520) { t, k ->
            val f = if (k < 0.33) 880.0 else if (k < 0.66) 1175.0 else 1568.0
            val local = (k * 3) % 1.0
            sin(2 * PI * f * t) * exp(-local * 5) * 0.8
        }
    }

    fun click(p: Prefs) = if (p.sounds) play(clickPcm) else Unit
    fun open(p: Prefs) = if (p.sounds) play(openPcm) else Unit
    fun sent(p: Prefs) = if (p.sounds) play(sendPcm) else Unit
    fun incoming(p: Prefs) = if (p.sounds) play(incomingPcm) else Unit

    // ---------------------------------------------------------------- haptics

    @Suppress("DEPRECATION")
    private fun legacyVibrator(ctx: Context): Vibrator = ctx.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator

    private fun vibrator(ctx: Context): Vibrator? = try {
        if (Build.VERSION.SDK_INT >= 31) (ctx.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
        else legacyVibrator(ctx)
    } catch (_: Exception) {
        null
    }

    private fun buzz(ctx: Context, times: LongArray, amps: IntArray) {
        try {
            vibrator(ctx)?.vibrate(VibrationEffect.createWaveform(times, amps, -1))
        } catch (_: Exception) {
        }
    }

    fun hapticTick(ctx: Context) = buzz(ctx, longArrayOf(0, 12), intArrayOf(0, 90))
    fun hapticSent(ctx: Context) = buzz(ctx, longArrayOf(0, 18, 60, 40), intArrayOf(0, 120, 0, 220))
    fun hapticIncoming(ctx: Context) = buzz(ctx, longArrayOf(0, 30, 70, 30, 70, 80), intArrayOf(0, 160, 0, 160, 0, 255))

    // ---------------------------------------------------------------- views

    /** Scanlines, a slow bright sweep and an occasional projector flicker. Not clickable. */
    class ScanFx(ctx: Context) : View(ctx) {
        private val p = Paint()
        private val t0 = SystemClock.uptimeMillis()
        private var nextFlicker = 0L

        init {
            isClickable = false
            isFocusable = false
        }

        override fun onDraw(c: Canvas) {
            val d = resources.displayMetrics.density
            val w = width.toFloat()
            val h = height.toFloat()
            p.shader = null
            p.color = Holo.withAlpha(0xFF000000.toInt(), 0x22)
            var y = 0f
            while (y < h) {
                c.drawRect(0f, y, w, y + 1f * d, p)
                y += 3.2f * d
            }
            val now = SystemClock.uptimeMillis()
            val sy = ((now - t0) % 5200L) / 5200f * (h + 200 * d) - 100 * d
            p.shader = LinearGradient(0f, sy - 60 * d, 0f, sy + 60 * d,
                intArrayOf(0, Holo.withAlpha(Holo.CYAN, 0x14), 0), null, Shader.TileMode.CLAMP)
            c.drawRect(0f, sy - 60 * d, w, sy + 60 * d, p)
            p.shader = null
            if (now > nextFlicker) {
                nextFlicker = now + 2500 + Random.nextLong(6000)
                (parent as? View)?.let { root ->
                    root.animate().alpha(0.82f).setDuration(40).withEndAction {
                        root.animate().alpha(1f).setDuration(70).start()
                    }.start()
                }
            }
            postInvalidateDelayed(40)
        }
    }

    /** Message dissolving into glowing particles that fly up. */
    class ParticleFx(ctx: Context, private val from: RectF, private val done: () -> Unit) : View(ctx) {
        private class P(var x: Float, var y: Float, var vx: Float, var vy: Float, val r: Float, val hot: Boolean)
        private val ps = ArrayList<P>()
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val t0 = SystemClock.uptimeMillis()
        private var last = t0
        private val d = resources.displayMetrics.density

        init {
            isClickable = false
            repeat(160) {
                ps.add(
                    P(
                        from.left + Random.nextFloat() * from.width(), from.top + Random.nextFloat() * from.height(),
                        (Random.nextFloat() - 0.5f) * 220 * d, -(80 + Random.nextFloat() * 520) * d,
                        (0.8f + Random.nextFloat() * 2.2f) * d, Random.nextInt(5) == 0
                    )
                )
            }
        }

        override fun onDraw(c: Canvas) {
            val now = SystemClock.uptimeMillis()
            val dt = ((now - last) / 1000f).coerceIn(0f, 0.05f)
            last = now
            val life = (now - t0) / 900f
            if (life >= 1f) {
                post { done() }
                return
            }
            for (q in ps) {
                q.x += q.vx * dt
                q.y += q.vy * dt
                q.vy -= 300 * d * dt
                q.vx *= 0.98f
                p.color = Holo.withAlpha(if (q.hot) Holo.WHITE else Holo.CYAN, ((1f - life) * 255).toInt())
                c.drawCircle(q.x, q.y, q.r, p)
            }
            postInvalidateOnAnimation()
        }
    }

    /** Live microphone waveform. */
    class Wave(ctx: Context) : View(ctx) {
        private val levels = FloatArray(48)
        private var head = 0
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }

        fun push(rmsDb: Float) {
            levels[head] = ((rmsDb + 2f) / 12f).coerceIn(0.05f, 1f)
            head = (head + 1) % levels.size
            invalidate()
        }

        override fun onDraw(c: Canvas) {
            val d = resources.displayMetrics.density
            val n = levels.size
            val step = width.toFloat() / n
            val mid = height / 2f
            p.strokeWidth = step * 0.55f
            for (i in 0 until n) {
                val v = levels[(head + i) % n]
                val h = max(2 * d, v * height * 0.45f)
                p.color = Holo.withAlpha(Holo.CYAN, (90 + 165 * v).toInt())
                val x = i * step + step / 2
                c.drawLine(x, mid - h, x, mid + h, p)
            }
        }
    }

    /** Full-screen "incoming transmission" sequence. */
    class IncomingFx(ctx: Context, private val name: String, private val photo: Bitmap?, private val number: String) : View(ctx) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val t0 = SystemClock.uptimeMillis()
        private val d = resources.displayMetrics.density
        private val signal = 91 + Random.nextInt(9)

        private fun txt(c: Canvas, s: String, x: Float, y: Float, size: Float, color: Int, face: android.graphics.Typeface) {
            p.style = Paint.Style.FILL
            p.shader = null
            p.typeface = face
            p.textSize = size * d
            p.color = color
            p.textAlign = Paint.Align.CENTER
            p.setShadowLayer(8 * d, 0f, 0f, Holo.withAlpha(Holo.CYAN, 0x99))
            c.drawText(s, x, y, p)
            p.clearShadowLayer()
        }

        override fun onDraw(c: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            val t = (SystemClock.uptimeMillis() - t0) / 1000f
            val appear = min(1f, t * 3f)
            p.style = Paint.Style.FILL
            p.shader = null
            p.color = Holo.withAlpha(Holo.BG, (0xE8 * appear).toInt())
            c.drawRect(0f, 0f, w, h, p)
            val cx = w / 2f
            val cy = h * 0.38f
            val r = min(w, h) * 0.17f * (0.6f + 0.4f * appear)

            // rings
            p.style = Paint.Style.STROKE
            p.color = Holo.CYAN
            for (k in 0 until 3) {
                val rr = r + (14 + k * 16) * d
                p.strokeWidth = (3 - k) * d
                p.alpha = 220 - k * 60
                val start = (t * (if (k % 2 == 0) 90 else -140) + k * 40) % 360
                for (s in 0 until 3) c.drawArc(cx - rr, cy - rr, cx + rr, cy + rr, start + s * 120, 70f, false, p)
            }
            // pulse
            val pulse = (t % 1.2f) / 1.2f
            p.strokeWidth = 2 * d
            p.alpha = ((1 - pulse) * 180).toInt()
            c.drawCircle(cx, cy, r + 70 * d * pulse + 50 * d, p)

            // avatar
            p.style = Paint.Style.FILL
            p.alpha = 255
            if (photo != null) {
                val sh = BitmapShader(photo, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
                val k = 2 * r / min(photo.width, photo.height)
                sh.setLocalMatrix(Matrix().apply {
                    postScale(k, k)
                    postTranslate(cx - photo.width * k / 2f, cy - photo.height * k / 2f)
                })
                p.shader = sh
                c.drawCircle(cx, cy, r, p)
                p.shader = null
            } else {
                p.color = Holo.withAlpha(Holo.CYAN, 0x33)
                c.drawCircle(cx, cy, r, p)
                val ini = name.split(' ').filter { it.isNotEmpty() && it[0].isLetter() }.take(2).joinToString("") { it.take(1).uppercase() }.ifEmpty { "#" }
                txt(c, ini, cx, cy + r * 0.25f, r / d * 0.7f, Holo.WHITE, Fonts.display)
            }

            // waveform
            val wy = cy + r + 110 * d
            p.style = Paint.Style.STROKE
            p.strokeWidth = 2 * d
            p.color = Holo.CYAN
            val path = android.graphics.Path()
            val span = w * 0.7f
            for (i in 0..80) {
                val x = cx - span / 2 + span * i / 80f
                val env = sin(PI * i / 80.0).toFloat()
                val y = wy + env * 18 * d * sin(i * 0.5f + t * 12f) * (0.6f + 0.4f * sin(t * 3f + i * 0.13f))
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            c.drawPath(path, p)

            txt(c, "PRZYCHODZĄCA TRANSMISJA", cx, h * 0.12f, 18f, Holo.CYAN, Fonts.display)
            txt(c, name.uppercase(), cx, wy + 52 * d, 22f, Holo.WHITE, Fonts.display)
            if (number != name) txt(c, number, cx, wy + 76 * d, 12f, Holo.SOFT, Fonts.mono)
            val stage = when {
                t < 0.9f -> "NAMIERZANIE SYGNAŁU…"
                t < 1.8f -> "SYGNAŁ $signal%  //  KANAŁ SZYFROWANY"
                else -> "DESZYFROWANIE ZAKOŃCZONE  //  STUKNIJ, BY OTWORZYĆ"
            }
            txt(c, stage, cx, wy + 110 * d, 11f, if (t < 1.8f) Holo.AMBER else Holo.CYAN, Fonts.mono)
            postInvalidateOnAnimation()
        }
    }

    // ---------------------------------------------------------------- dossier

    class Stats(
        val total: Int, val incoming: Int, val outgoing: Int, val first: Long, val last: Long,
        val hours: IntArray, val avgReplyMin: Int, val theirReplyMin: Int, val longest: Int, val days: Int
    )

    fun stats(msgs: List<CommsActivity.Msg>): Stats {
        val hours = IntArray(24)
        val cal = Calendar.getInstance()
        var myReplies = 0L
        var myN = 0
        var theirReplies = 0L
        var theirN = 0
        var prev: CommsActivity.Msg? = null
        val days = HashSet<Long>()
        for (m in msgs) {
            cal.timeInMillis = m.date
            hours[cal.get(Calendar.HOUR_OF_DAY)]++
            days.add(m.date / 86_400_000L)
            val pr = prev
            if (pr != null && pr.incoming != m.incoming) {
                val gap = m.date - pr.date
                if (gap in 0..(12 * 3_600_000L)) {
                    if (!m.incoming) {
                        myReplies += gap
                        myN++
                    } else {
                        theirReplies += gap
                        theirN++
                    }
                }
            }
            prev = m
        }
        return Stats(
            msgs.size, msgs.count { it.incoming }, msgs.count { !it.incoming },
            msgs.firstOrNull()?.date ?: 0L, msgs.lastOrNull()?.date ?: 0L, hours,
            if (myN > 0) (myReplies / myN / 60000L).toInt() else -1,
            if (theirN > 0) (theirReplies / theirN / 60000L).toInt() else -1,
            msgs.maxOfOrNull { it.body.length } ?: 0, days.size
        )
    }

    /** Dossier panel drawn like a S.H.I.E.L.D. file. */
    class Dossier(ctx: Context, private val name: String, private val number: String, private val photo: Bitmap?, private val s: Stats) : View(ctx) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val t0 = SystemClock.uptimeMillis()
        private val d = resources.displayMetrics.density
        private val fmt = java.text.SimpleDateFormat("d MMM yyyy", java.util.Locale("pl", "PL"))

        private fun txt(c: Canvas, s: String, x: Float, y: Float, size: Float, color: Int, face: android.graphics.Typeface = Fonts.label, align: Paint.Align = Paint.Align.LEFT) {
            p.style = Paint.Style.FILL
            p.shader = null
            p.typeface = face
            p.textSize = size * d
            p.color = color
            p.textAlign = align
            c.drawText(s, x, y, p)
        }

        private fun mins(m: Int): String = when {
            m < 0 -> "--"
            m < 60 -> "$m min"
            else -> "${m / 60} h ${m % 60} min"
        }

        override fun onDraw(c: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            val t = min(1f, (SystemClock.uptimeMillis() - t0) / 700f)
            val m = 22 * d
            p.style = Paint.Style.FILL
            p.shader = null
            p.color = Holo.withAlpha(Holo.BG, 0xF2)
            c.drawRect(0f, 0f, w, h, p)

            txt(c, "KARTOTEKA  //  POUFNE", m, 70 * d, 11f, Holo.AMBER, Fonts.mono)
            // photo
            val pr = 40 * d
            val pcx = m + pr
            val pcy = 120 * d + pr
            if (photo != null) {
                val sh = BitmapShader(photo, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
                val k = 2 * pr / min(photo.width, photo.height)
                sh.setLocalMatrix(Matrix().apply { postScale(k, k); postTranslate(pcx - photo.width * k / 2f, pcy - photo.height * k / 2f) })
                p.shader = sh
                c.drawRect(pcx - pr, pcy - pr, pcx + pr, pcy + pr, p)
                p.shader = null
            } else {
                p.color = Holo.withAlpha(Holo.CYAN, 0x22)
                c.drawRect(pcx - pr, pcy - pr, pcx + pr, pcy + pr, p)
                txt(c, "BRAK ZDJĘCIA", pcx, pcy + 4 * d, 9f, Holo.SOFT, Fonts.mono, Paint.Align.CENTER)
            }
            p.style = Paint.Style.STROKE
            p.strokeWidth = 1.5f * d
            p.color = Holo.CYAN
            c.drawRect(pcx - pr, pcy - pr, pcx + pr, pcy + pr, p)
            val sy = pcy - pr + (2 * pr) * ((SystemClock.uptimeMillis() % 1800) / 1800f)
            c.drawLine(pcx - pr, sy, pcx + pr, sy, p)

            val tx = pcx + pr + 16 * d
            txt(c, name.uppercase(), tx, 140 * d, 18f, Holo.WHITE, Fonts.display)
            txt(c, number, tx, 162 * d, 12f, Holo.SOFT, Fonts.mono)
            txt(c, "PIERWSZY KONTAKT: " + (if (s.first > 0) fmt.format(java.util.Date(s.first)) else "--"), tx, 186 * d, 10f, Holo.SOFT, Fonts.mono)
            txt(c, "DNI ROZMÓW: ${s.days}", tx, 202 * d, 10f, Holo.SOFT, Fonts.mono)

            // numbers
            val rows = listOf(
                "TRANSMISJE ŁĄCZNIE" to "${(s.total * t).toInt()}",
                "OD KONTAKTU / OD CIEBIE" to "${(s.incoming * t).toInt()} / ${(s.outgoing * t).toInt()}",
                "TWÓJ ŚR. CZAS ODPOWIEDZI" to mins(s.avgReplyMin),
                "JEGO/JEJ ŚR. CZAS ODPOWIEDZI" to mins(s.theirReplyMin),
                "NAJDŁUŻSZA WIADOMOŚĆ" to "${s.longest} znaków"
            )
            var y = 250 * d
            for ((k, v) in rows) {
                txt(c, k, m, y, 10f, Holo.SOFT, Fonts.mono)
                txt(c, v, w - m, y, 15f, Holo.WHITE, Fonts.display, Paint.Align.RIGHT)
                p.style = Paint.Style.STROKE
                p.strokeWidth = 1f
                p.color = Holo.withAlpha(Holo.CYAN, 0x33)
                c.drawLine(m, y + 10 * d, w - m, y + 10 * d, p)
                y += 34 * d
            }

            // hours histogram
            y += 16 * d
            txt(c, "AKTYWNOŚĆ WG GODZIN", m, y, 10f, Holo.AMBER, Fonts.mono)
            val top = y + 12 * d
            val bh = 110 * d
            val bw = (w - 2 * m) / 24f
            val mx = max(1, s.hours.maxOrNull() ?: 1)
            val peak = s.hours.indices.maxByOrNull { s.hours[it] } ?: 0
            p.style = Paint.Style.FILL
            for (i in 0 until 24) {
                val v = s.hours[i].toFloat() / mx * t
                p.color = if (i == peak) Holo.AMBER else Holo.withAlpha(Holo.CYAN, 0xBB)
                c.drawRect(m + i * bw + bw * 0.15f, top + bh * (1 - v), m + (i + 1) * bw - bw * 0.15f, top + bh, p)
                if (i % 6 == 0) txt(c, "$i", m + i * bw + bw / 2, top + bh + 14 * d, 9f, Holo.SOFT, Fonts.mono, Paint.Align.CENTER)
            }
            txt(c, "SZCZYT AKTYWNOŚCI: GODZ. $peak:00", m, top + bh + 36 * d, 11f, Holo.WHITE, Fonts.mono)
            txt(c, "STUKNIJ, BY ZAMKNĄĆ", w / 2, h - 40 * d, 10f, Holo.SOFT, Fonts.mono, Paint.Align.CENTER)
            postInvalidateOnAnimation()
        }
    }

}
