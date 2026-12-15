package pl.darknespl.starkhud

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.SystemClock
import android.view.View
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.roundToInt

/** Iron Man helmet view drawn over the camera preview. */
class HelmetOverlay(ctx: Context) : View(ctx) {

    var heading = 0f
    var gx = 0f
    var gy = 9.81f
    var gz = 0f
    var altitude = Float.NaN
    var battery = -1
    var weather = ""
    var boxes: List<ScanOverlay.Box> = emptyList()
    var scanning = false

    private val d = resources.displayMetrics.density
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG)
    private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
    private val t0 = SystemClock.uptimeMillis()
    private var hSmooth = Float.NaN

    private fun text(c: Canvas, s: String, x: Float, y: Float, size: Float, color: Int, align: Paint.Align = Paint.Align.LEFT, face: android.graphics.Typeface = Fonts.label) {
        txt.typeface = face
        txt.textSize = size * d
        txt.color = color
        txt.textAlign = align
        txt.setShadowLayer(6 * d, 0f, 0f, Holo.withAlpha(Holo.BG, 0xCC))
        c.drawText(s, x, y, txt)
        txt.clearShadowLayer()
    }

    private fun cardinal(deg: Int): String? = when (((deg % 360) + 360) % 360) {
        0 -> "N"
        45 -> "NE"
        90 -> "E"
        135 -> "SE"
        180 -> "S"
        225 -> "SW"
        270 -> "W"
        315 -> "NW"
        else -> null
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        val t = (SystemClock.uptimeMillis() - t0) / 1000f
        val cx = w / 2f
        val cy = h * 0.46f
        val accent = Holo.CYAN

        // smooth heading (wrap-aware)
        if (hSmooth.isNaN()) hSmooth = heading
        var diff = heading - hSmooth
        if (diff > 180) diff -= 360
        if (diff < -180) diff += 360
        hSmooth = (hSmooth + diff * 0.15f + 360f) % 360f

        // ---- horizon & pitch ladder (from gravity) ----
        val g = maxOf(0.1f, hypot(hypot(gx, gy), gz))
        val nxy = maxOf(0.001f, hypot(gx, gy))
        val ux = gx / nxy
        val uy = gy / nxy
        val elev = Math.toDegrees(Math.asin((-gz / g).toDouble().coerceIn(-1.0, 1.0))).toFloat()
        val roll = Math.toDegrees(atan2(ux.toDouble(), uy.toDouble())).toFloat()
        val ppd = h / 70f
        for (k in -30..30 step 10) {
            val off = (elev - k) * ppd
            val px = cx - ux * off
            val py = cy + uy * off
            val len = if (k == 0) w * 0.42f else w * 0.12f
            line.color = Holo.withAlpha(accent, if (k == 0) 0xDD else 0x77)
            line.strokeWidth = (if (k == 0) 2.5f else 1.5f) * d
            val dx = uy * len
            val dy = ux * len
            if (k == 0) {
                val gap = 0.18f
                canvas.drawLine(px - dx, py - dy, px - dx * gap, py - dy * gap, line)
                canvas.drawLine(px + dx * gap, py + dy * gap, px + dx, py + dy, line)
            } else {
                canvas.drawLine(px - dx, py - dy, px + dx, py + dy, line)
                text(canvas, "$k°", px + dx + 6 * d, py + dy + 4 * d, 10f, Holo.withAlpha(accent, 0xAA))
            }
        }

        // ---- reticle ----
        line.color = accent
        line.strokeWidth = 1.5f * d
        val rr = 26 * d
        canvas.drawCircle(cx, cy, rr, line)
        for (k in 0 until 4) {
            val a = Math.toRadians((k * 90 + t * 30).toDouble())
            val c1 = Math.cos(a).toFloat()
            val s1 = Math.sin(a).toFloat()
            canvas.drawLine(cx + c1 * rr * 1.3f, cy + s1 * rr * 1.3f, cx + c1 * rr * 1.8f, cy + s1 * rr * 1.8f, line)
        }
        fill.color = accent
        canvas.drawCircle(cx, cy, 2.5f * d, fill)

        if (scanning) {
            val sy = ((t * 0.9f) % 1f) * h
            line.color = Holo.withAlpha(Holo.AMBER, 0xAA)
            line.strokeWidth = 2f * d
            canvas.drawLine(0f, sy, w, sy, line)
            text(canvas, "ANALIZA OBRAZU", cx, cy - rr - 20 * d, 12f, Holo.AMBER, Paint.Align.CENTER)
        }

        // ---- compass tape ----
        val tapeY = 70 * d
        val tapeW = w * 0.8f
        val left = cx - tapeW / 2f
        val ppdH = tapeW / 90f
        fill.color = Holo.withAlpha(Holo.BG, 0x88)
        canvas.drawRect(left, tapeY - 26 * d, left + tapeW, tapeY + 8 * d, fill)
        line.color = Holo.withAlpha(accent, 0xAA)
        line.strokeWidth = 1 * d
        val base = hSmooth.roundToInt()
        for (deg in (base - 45)..(base + 45)) {
            if (deg % 5 != 0) continue
            val x = cx + (deg - hSmooth) * ppdH
            if (x < left || x > left + tapeW) continue
            val major = deg % 15 == 0
            canvas.drawLine(x, tapeY, x, tapeY - (if (major) 12 else 6) * d, line)
            val card = cardinal(deg)
            if (card != null) {
                text(canvas, card, x, tapeY - 15 * d, 13f, Holo.WHITE, Paint.Align.CENTER, Fonts.display)
            } else if (major) {
                text(canvas, "${((deg % 360) + 360) % 360}", x, tapeY - 15 * d, 9f, Holo.SOFT, Paint.Align.CENTER, Fonts.mono)
            }
        }
        fill.color = accent
        canvas.drawRect(cx - 1 * d, tapeY - 26 * d, cx + 1 * d, tapeY + 8 * d, fill)
        text(canvas, String.format(Locale.US, "%03d°", ((hSmooth.roundToInt() % 360) + 360) % 360), cx, tapeY + 26 * d, 16f, Holo.WHITE, Paint.Align.CENTER, Fonts.display)

        // ---- side data ----
        val ly = h * 0.30f
        text(canvas, "POCH.", 18 * d, ly, 10f, Holo.SOFT)
        text(canvas, String.format(Locale.US, "%+.0f°", elev), 18 * d, ly + 18 * d, 16f, Holo.WHITE, face = Fonts.display)
        text(canvas, "PRZECH.", 18 * d, ly + 44 * d, 10f, Holo.SOFT)
        text(canvas, String.format(Locale.US, "%+.0f°", roll), 18 * d, ly + 62 * d, 16f, Holo.WHITE, face = Fonts.display)
        text(canvas, "WYS.", 18 * d, ly + 88 * d, 10f, Holo.SOFT)
        text(canvas, if (altitude.isNaN()) "--" else "${altitude.roundToInt()} m", 18 * d, ly + 106 * d, 16f, Holo.WHITE, face = Fonts.display)

        val rx = w - 18 * d
        text(canvas, "CZAS", rx, ly, 10f, Holo.SOFT, Paint.Align.RIGHT)
        text(canvas, timeFmt.format(Date()), rx, ly + 18 * d, 16f, Holo.WHITE, Paint.Align.RIGHT, Fonts.display)
        text(canvas, "REAKTOR", rx, ly + 44 * d, 10f, Holo.SOFT, Paint.Align.RIGHT)
        text(canvas, if (battery >= 0) "$battery%" else "--", rx, ly + 62 * d, 16f, if (battery in 0..15) Holo.WARN else Holo.WHITE, Paint.Align.RIGHT, Fonts.display)
        if (weather.isNotEmpty()) {
            text(canvas, "ATMOSFERA", rx, ly + 88 * d, 10f, Holo.SOFT, Paint.Align.RIGHT)
            text(canvas, weather, rx, ly + 106 * d, 16f, Holo.WHITE, Paint.Align.RIGHT, Fonts.display)
        }

        // ---- tracked objects ----
        var locked: ScanOverlay.Box? = null
        for (b in boxes) if (b.r.contains(cx, cy)) locked = b
        for (b in boxes) {
            val isLock = b === locked
            line.color = if (isLock) Holo.AMBER else accent
            line.strokeWidth = (if (isLock) 3f else 2f) * d
            val k = minOf(16 * d, b.r.width() / 3f, b.r.height() / 3f)
            val r = b.r
            canvas.drawLine(r.left, r.top, r.left + k, r.top, line)
            canvas.drawLine(r.left, r.top, r.left, r.top + k, line)
            canvas.drawLine(r.right, r.top, r.right - k, r.top, line)
            canvas.drawLine(r.right, r.top, r.right, r.top + k, line)
            canvas.drawLine(r.left, r.bottom, r.left + k, r.bottom, line)
            canvas.drawLine(r.left, r.bottom, r.left, r.bottom - k, line)
            canvas.drawLine(r.right, r.bottom, r.right - k, r.bottom, line)
            canvas.drawLine(r.right, r.bottom, r.right, r.bottom - k, line)
            val label = (if (isLock) "CEL  ·  " else "") + b.label.uppercase(Locale.getDefault())
            text(canvas, label, r.left, r.top - 6 * d, 12f, if (isLock) Holo.AMBER else Holo.WHITE)
        }
        if (locked != null) {
            text(canvas, "CEL ZABLOKOWANY", cx, cy + rr + 26 * d, 12f, Holo.AMBER, Paint.Align.CENTER)
        }

        // ---- frame ----
        line.color = Holo.withAlpha(accent, 0x88)
        line.strokeWidth = 3 * d
        val m = 14 * d
        val fr = RectF(m, m, w - m, h - m)
        val kk = 40 * d
        canvas.drawLine(fr.left, fr.top, fr.left + kk, fr.top, line)
        canvas.drawLine(fr.left, fr.top, fr.left, fr.top + kk, line)
        canvas.drawLine(fr.right, fr.top, fr.right - kk, fr.top, line)
        canvas.drawLine(fr.right, fr.top, fr.right, fr.top + kk, line)
        canvas.drawLine(fr.left, fr.bottom, fr.left + kk, fr.bottom, line)
        canvas.drawLine(fr.left, fr.bottom, fr.left, fr.bottom - kk, line)
        canvas.drawLine(fr.right, fr.bottom, fr.right - kk, fr.bottom, line)
        canvas.drawLine(fr.right, fr.bottom, fr.right, fr.bottom - kk, line)
        if (abs(roll) > 25) text(canvas, "UWAGA: PRZECHYŁ", cx, h - 120 * d, 13f, Holo.AMBER, Paint.Align.CENTER)
        text(canvas, "MARK HUD  //  TRYB HEŁMU", cx, h - 40 * d, 11f, Holo.SOFT, Paint.Align.CENTER)

        postInvalidateDelayed(33)
    }
}
