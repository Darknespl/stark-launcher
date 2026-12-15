package pl.darknespl.starkhud

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.os.SystemClock
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

/** Tony Stark's workshop: rotatable 3D wireframe holograms, controlled by hand gestures or touch. */
class HoloLabView(ctx: Context) : View(ctx) {

    class Seg(val x1: Float, val y1: Float, val z1: Float, val x2: Float, val y2: Float, val z2: Float, val hot: Boolean = false)

    // ---- data shown on the holograms ----
    var lat = 52.23f
    var lon = 21.01f
    var city = ""
    var weather = ""
    var battery = 0f
    var storage = 0f
    var ram = 0f
    var temp = 0f

    // ---- hand tracking (normalized 0..1, already mirrored), written from a background thread ----
    @Volatile
    var hand: FloatArray? = null
    @Volatile
    var handStatus = "KAMERA: START"

    private val d = resources.displayMetrics.density
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG)

    private var index = 0
    private val names = listOf("GLOBUS", "REAKTOR ŁUKOWY", "RDZEŃ SYSTEMU")
    private var yaw = 0.4f
    private var pitch = -0.35f
    private var vYaw = 0.25f
    private var vPitch = 0f
    private var zoom = 1f
    private var last = SystemClock.uptimeMillis()
    private var switchAnim = 1f

    private var grab = false
    private var grabX = 0f
    private var grabY = 0f
    private var swipeX = Float.NaN
    private var swipeT = 0L
    private var lastSwitch = 0L

    private val models = HashMap<Int, List<Seg>>()

    // ---------- models ----------

    private fun globe(): List<Seg> {
        val out = ArrayList<Seg>()
        fun p(la: Double, lo: Double): FloatArray {
            val a = la * PI / 180
            val b = lo * PI / 180
            return floatArrayOf((cos(a) * sin(b)).toFloat(), (-sin(a)).toFloat(), (cos(a) * cos(b)).toFloat())
        }
        for (la in -60..60 step 30) for (lo in 0 until 360 step 10) {
            val a = p(la.toDouble(), lo.toDouble())
            val b = p(la.toDouble(), (lo + 10).toDouble())
            out.add(Seg(a[0], a[1], a[2], b[0], b[1], b[2]))
        }
        for (lo in 0 until 360 step 30) for (la in -90 until 90 step 10) {
            val a = p(la.toDouble(), lo.toDouble())
            val b = p((la + 10).toDouble(), lo.toDouble())
            out.add(Seg(a[0], a[1], a[2], b[0], b[1], b[2]))
        }
        // location marker: a spike out of the surface
        val m = p(lat.toDouble(), lon.toDouble())
        out.add(Seg(m[0], m[1], m[2], m[0] * 1.35f, m[1] * 1.35f, m[2] * 1.35f, true))
        for (k in 0 until 12) {
            val a1 = k * PI / 6
            val a2 = (k + 1) * PI / 6
            val r = 0.06
            val e1 = p(lat + r * 180 / PI * cos(a1), lon + r * 180 / PI * sin(a1))
            val e2 = p(lat + r * 180 / PI * cos(a2), lon + r * 180 / PI * sin(a2))
            out.add(Seg(e1[0], e1[1], e1[2], e2[0], e2[1], e2[2], true))
        }
        return out
    }

    private fun torus(R: Float, r: Float, nu: Int, nv: Int): List<Seg> {
        val out = ArrayList<Seg>()
        fun p(u: Double, v: Double) = floatArrayOf(
            ((R + r * cos(v)) * cos(u)).toFloat(), (r * sin(v)).toFloat(), ((R + r * cos(v)) * sin(u)).toFloat()
        )
        for (i in 0 until nu) for (j in 0 until nv) {
            val u1 = 2 * PI * i / nu
            val u2 = 2 * PI * (i + 1) / nu
            val v1 = 2 * PI * j / nv
            val v2 = 2 * PI * (j + 1) / nv
            val a = p(u1, v1)
            val b = p(u2, v1)
            val c = p(u1, v2)
            out.add(Seg(a[0], a[1], a[2], b[0], b[1], b[2], j % 3 == 0))
            out.add(Seg(a[0], a[1], a[2], c[0], c[1], c[2]))
        }
        return out
    }

    private fun reactor(): List<Seg> {
        val out = ArrayList<Seg>()
        out.addAll(torus(0.85f, 0.22f, 30, 8))
        // core ring and spokes
        for (k in 0 until 24) {
            val a1 = 2 * PI * k / 24
            val a2 = 2 * PI * (k + 1) / 24
            out.add(Seg((0.35 * cos(a1)).toFloat(), 0f, (0.35 * sin(a1)).toFloat(), (0.35 * cos(a2)).toFloat(), 0f, (0.35 * sin(a2)).toFloat(), true))
        }
        for (k in 0 until 10) {
            val a = 2 * PI * k / 10
            out.add(Seg((0.38 * cos(a)).toFloat(), 0f, (0.38 * sin(a)).toFloat(), (0.62 * cos(a)).toFloat(), 0f, (0.62 * sin(a)).toFloat()))
        }
        out.add(Seg(0f, -0.25f, 0f, 0f, 0.25f, 0f, true))
        return out
    }

    private fun core(): List<Seg> {
        val out = ArrayList<Seg>()
        val t = ((1 + sqrt(5.0)) / 2).toFloat()
        val v = listOf(
            floatArrayOf(-1f, t, 0f), floatArrayOf(1f, t, 0f), floatArrayOf(-1f, -t, 0f), floatArrayOf(1f, -t, 0f),
            floatArrayOf(0f, -1f, t), floatArrayOf(0f, 1f, t), floatArrayOf(0f, -1f, -t), floatArrayOf(0f, 1f, -t),
            floatArrayOf(t, 0f, -1f), floatArrayOf(t, 0f, 1f), floatArrayOf(-t, 0f, -1f), floatArrayOf(-t, 0f, 1f)
        ).map { p -> val n = sqrt(p[0] * p[0] + p[1] * p[1] + p[2] * p[2]) * 2.2f; floatArrayOf(p[0] / n, p[1] / n, p[2] / n) }
        for (i in v.indices) for (j in i + 1 until v.size) {
            val dx = v[i][0] - v[j][0]
            val dy = v[i][1] - v[j][1]
            val dz = v[i][2] - v[j][2]
            if (sqrt(dx * dx + dy * dy + dz * dz) < 0.55f) out.add(Seg(v[i][0], v[i][1], v[i][2], v[j][0], v[j][1], v[j][2]))
        }
        // three gauge rings: battery (horizontal), storage (vertical), RAM (tilted)
        fun ring(radius: Float, frac: Float, axis: Int) {
            val n = 60
            for (k in 0 until n) {
                val a1 = 2 * PI * k / n
                val a2 = 2 * PI * (k + 1) / n
                fun pt(a: Double): FloatArray {
                    val c = (radius * cos(a)).toFloat()
                    val s = (radius * sin(a)).toFloat()
                    return when (axis) {
                        0 -> floatArrayOf(c, 0f, s)
                        1 -> floatArrayOf(c, s, 0f)
                        else -> floatArrayOf(c, s * 0.7f, s * 0.7f)
                    }
                }
                val p1 = pt(a1)
                val p2 = pt(a2)
                out.add(Seg(p1[0], p1[1], p1[2], p2[0], p2[1], p2[2], k < frac * n))
            }
        }
        ring(0.75f, battery / 100f, 0)
        ring(0.9f, storage / 100f, 1)
        ring(1.05f, ram / 100f, 2)
        return out
    }

    private fun model(i: Int): List<Seg> = models.getOrPut(i) {
        when (i) {
            0 -> globe()
            1 -> reactor()
            else -> core()
        }
    }

    fun refresh() {
        models.clear()
    }

    // ---------- input ----------

    fun next(dir: Int) {
        val now = SystemClock.uptimeMillis()
        if (now - lastSwitch < 700) return
        lastSwitch = now
        index = (index + dir + names.size) % names.size
        switchAnim = 0f
        vYaw = 0.25f * if (dir > 0) 1 else -1
    }

    private val scaler = ScaleGestureDetector(ctx, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            zoom = (zoom * detector.scaleFactor).coerceIn(0.5f, 2.5f)
            return true
        }
    })
    private var tx = 0f
    private var ty = 0f
    private var downX = 0f
    private var downT = 0L

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        scaler.onTouchEvent(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                tx = e.x
                ty = e.y
                downX = e.x
                downT = SystemClock.uptimeMillis()
                vYaw = 0f
                vPitch = 0f
            }
            MotionEvent.ACTION_MOVE -> if (e.pointerCount == 1 && !scaler.isInProgress) {
                val dx = e.x - tx
                val dy = e.y - ty
                yaw += dx / width * 4f
                pitch = (pitch + dy / height * 4f).coerceIn(-1.4f, 1.4f)
                vYaw = dx / width * 40f
                vPitch = dy / height * 40f
                tx = e.x
                ty = e.y
            }
            MotionEvent.ACTION_UP -> {
                val dt = SystemClock.uptimeMillis() - downT
                val dx = e.x - downX
                if (dt < 300 && abs(dx) > width * 0.3f) next(if (dx < 0) 1 else -1)
            }
        }
        return true
    }

    /** Hand gesture logic: pinch (thumb + index) = grab and rotate, quick open-hand swipe = next hologram. */
    private fun handleHand(h: FloatArray, now: Long) {
        fun x(i: Int) = h[i * 2]
        fun y(i: Int) = h[i * 2 + 1]
        val palm = maxOf(0.02f, hypot(x(0) - x(9), y(0) - y(9)))
        val pinchD = hypot(x(4) - x(8), y(4) - y(8)) / palm
        val px = (x(4) + x(8)) / 2f
        val py = (y(4) + y(8)) / 2f
        val pinching = if (grab) pinchD < 0.5f else pinchD < 0.32f
        if (pinching) {
            if (!grab) {
                grab = true
                grabX = px
                grabY = py
                vYaw = 0f
                vPitch = 0f
            } else {
                val dx = px - grabX
                val dy = py - grabY
                yaw += dx * 5f
                pitch = (pitch + dy * 5f).coerceIn(-1.4f, 1.4f)
                vYaw = dx * 50f
                vPitch = dy * 50f
                grabX = px
                grabY = py
            }
            swipeX = Float.NaN
        } else {
            grab = false
            val cx = x(9)
            if (swipeX.isNaN() || now - swipeT > 350) {
                swipeX = cx
                swipeT = now
            } else if (abs(cx - swipeX) > 0.35f) {
                next(if (cx < swipeX) 1 else -1)
                swipeX = Float.NaN
            }
        }
    }

    // ---------- drawing ----------

    private fun text(c: Canvas, s: String, x: Float, y: Float, size: Float, color: Int, align: Paint.Align = Paint.Align.LEFT, face: android.graphics.Typeface = Fonts.label) {
        txt.typeface = face
        txt.textSize = size * d
        txt.color = color
        txt.textAlign = align
        c.drawText(s, x, y, txt)
    }

    private val BONES = intArrayOf(0, 1, 1, 2, 2, 3, 3, 4, 0, 5, 5, 6, 6, 7, 7, 8, 5, 9, 9, 10, 10, 11, 11, 12, 9, 13, 13, 14, 14, 15, 15, 16, 13, 17, 17, 18, 18, 19, 19, 20, 0, 17)

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val now = SystemClock.uptimeMillis()
        val dt = ((now - last) / 1000f).coerceIn(0f, 0.1f)
        last = now
        val w = width.toFloat()
        val h = height.toFloat()
        val cx = w / 2f
        val cy = h * 0.45f
        val accent = Holo.CYAN

        val hd = hand
        if (hd != null) handleHand(hd, now) else grab = false
        if (!grab) {
            yaw += vYaw * dt
            pitch = (pitch + vPitch * dt).coerceIn(-1.4f, 1.4f)
            vYaw += (0.25f - vYaw) * dt * 0.8f
            vPitch *= (1f - dt * 2f)
        }
        switchAnim = minOf(1f, switchAnim + dt * 2.5f)

        // floor grid
        line.strokeWidth = 1f * d
        line.color = Holo.withAlpha(accent, 0x22)
        for (k in -6..6) {
            val y = cy + h * 0.32f
            canvas.drawLine(cx + k * w * 0.04f, y, cx + k * w * 0.12f, h, line)
        }
        for (k in 0..6) {
            val y = cy + h * 0.32f + k * k * h * 0.006f
            canvas.drawLine(0f, y, w, y, line)
        }

        // projector beam
        fill.shader = android.graphics.RadialGradient(cx, cy + h * 0.32f, w * 0.5f, Holo.withAlpha(accent, 0x30), 0, android.graphics.Shader.TileMode.CLAMP)
        canvas.drawOval(cx - w * 0.45f, cy + h * 0.3f, cx + w * 0.45f, cy + h * 0.36f, fill)
        fill.shader = null

        // model
        val scale = minOf(w, h) * 0.36f * zoom * (0.2f + 0.8f * switchAnim)
        val cyw = cos(yaw)
        val syw = sin(yaw)
        val cp = cos(pitch)
        val sp = sin(pitch)
        val cam = 3.2f
        fun proj(x: Float, y: Float, z: Float, out: FloatArray) {
            val x1 = x * cyw + z * syw
            val z1 = -x * syw + z * cyw
            val y2 = y * cp - z1 * sp
            val z2 = y * sp + z1 * cp
            val s = cam / (cam + z2)
            out[0] = cx + x1 * s * scale
            out[1] = cy + y2 * s * scale
            out[2] = z2
        }
        val a = FloatArray(3)
        val b = FloatArray(3)
        val flick = if ((now / 90) % 23 == 0L) 0.5f else 1f
        for (s in model(index)) {
            proj(s.x1, s.y1, s.z1, a)
            proj(s.x2, s.y2, s.z2, b)
            val depth = ((a[2] + b[2]) / 2f).coerceIn(-1.2f, 1.2f)
            val alpha = ((0.75f - depth * 0.45f) * 255 * flick * switchAnim).toInt().coerceIn(20, 255)
            line.color = Holo.withAlpha(if (s.hot) Holo.AMBER else accent, alpha)
            line.strokeWidth = (if (s.hot) 2.2f else 1.2f) * d
            canvas.drawLine(a[0], a[1], b[0], b[1], line)
        }

        // scan ring
        val sr = (now % 2400) / 2400f
        line.color = Holo.withAlpha(accent, ((1 - sr) * 120).toInt())
        line.strokeWidth = 1.5f * d
        canvas.drawCircle(cx, cy, scale * (0.3f + sr * 1.1f), line)

        // header
        text(canvas, "WARSZTAT  //  HOLOGRAM ${index + 1}/${names.size}", 20 * d, 60 * d, 11f, Holo.SOFT)
        text(canvas, names[index], 20 * d, 86 * d, 22f, Holo.WHITE, face = Fonts.display)
        val info = when (index) {
            0 -> listOf("LOKALIZACJA" to city.ifEmpty { "--" }, "ATMOSFERA" to weather.ifEmpty { "--" }, "WSP." to String.format(java.util.Locale.US, "%.2f, %.2f", lat, lon))
            1 -> listOf("MOC" to "${battery.toInt()}%", "TEMP. RDZENIA" to "${temp.toInt()}°C", "STATUS" to if (battery > 20) "STABILNY" else "NISKA MOC")
            else -> listOf("BATERIA" to "${battery.toInt()}%", "PAMIĘĆ MASOWA" to "${storage.toInt()}%", "RAM" to "${ram.toInt()}%")
        }
        var iy = h * 0.78f
        for ((k, v) in info) {
            text(canvas, k, 24 * d, iy, 10f, Holo.SOFT)
            text(canvas, v, w - 24 * d, iy, 15f, Holo.WHITE, Paint.Align.RIGHT, Fonts.display)
            iy += 26 * d
        }

        // hand skeleton
        if (hd != null) {
            line.color = Holo.withAlpha(accent, 0xAA)
            line.strokeWidth = 2f * d
            var i = 0
            while (i < BONES.size) {
                val p1 = BONES[i]
                val p2 = BONES[i + 1]
                canvas.drawLine(hd[p1 * 2] * w, hd[p1 * 2 + 1] * h, hd[p2 * 2] * w, hd[p2 * 2 + 1] * h, line)
                i += 2
            }
            fill.color = Holo.WHITE
            for (k in 0 until 21) canvas.drawCircle(hd[k * 2] * w, hd[k * 2 + 1] * h, 3f * d, fill)
            fill.color = if (grab) Holo.AMBER else accent
            canvas.drawCircle((hd[8] + hd[16]) / 2f * w, (hd[9] + hd[17]) / 2f * h, (if (grab) 12f else 6f) * d, fill)
        }
        text(canvas, if (grab) "HOLOGRAM CHWYCONY" else handStatus, w / 2f, h - 56 * d, 11f, if (grab) Holo.AMBER else Holo.SOFT, Paint.Align.CENTER)
        text(canvas, "SZCZYPNIJ I OBRACAJ  ·  MACHNIJ DŁONIĄ = NASTĘPNY", w / 2f, h - 36 * d, 10f, Holo.SOFT, Paint.Align.CENTER)

        postInvalidateOnAnimation()
    }
}
