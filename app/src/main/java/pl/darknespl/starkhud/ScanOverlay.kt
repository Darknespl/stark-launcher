package pl.darknespl.starkhud

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.SystemClock
import android.view.View

class ScanOverlay(ctx: Context) : View(ctx) {

    class Box(val r: RectF, val label: String, val sub: String)

    var boxes: List<Box> = emptyList()
    var topInset = 0f

    private val d = resources.displayMetrics.density
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Fonts.label }
    private val oval = RectF()
    private val frame = RectF()
    private val t0 = SystemClock.uptimeMillis()

    private fun corners(c: Canvas, r: RectF, k: Float) {
        c.drawLine(r.left, r.top, r.left + k, r.top, line)
        c.drawLine(r.left, r.top, r.left, r.top + k, line)
        c.drawLine(r.right, r.top, r.right - k, r.top, line)
        c.drawLine(r.right, r.top, r.right, r.top + k, line)
        c.drawLine(r.left, r.bottom, r.left + k, r.bottom, line)
        c.drawLine(r.left, r.bottom, r.left, r.bottom - k, line)
        c.drawLine(r.right, r.bottom, r.right - k, r.bottom, line)
        c.drawLine(r.right, r.bottom, r.right, r.bottom - k, line)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        val t = (SystemClock.uptimeMillis() - t0) / 1000f

        // screen frame
        line.color = Holo.withAlpha(Holo.CYAN, 0x99)
        line.strokeWidth = 3 * d
        val m = 18 * d
        frame.set(m, topInset + m, w - m, h - m)
        corners(canvas, frame, 34 * d)

        // reticle
        val cx = w / 2f
        val cy = h * 0.42f
        val r = 46 * d
        line.color = Holo.withAlpha(Holo.CYAN, 0x80)
        line.strokeWidth = 1.5f * d
        canvas.drawCircle(cx, cy, r, line)
        oval.set(cx - r * 1.35f, cy - r * 1.35f, cx + r * 1.35f, cy + r * 1.35f)
        line.color = Holo.CYAN
        line.strokeWidth = 2.5f * d
        for (k in 0 until 3) canvas.drawArc(oval, t * 60f + k * 120f, 50f, false, line)
        line.strokeWidth = 1.5f * d
        canvas.drawLine(cx - r * 0.4f, cy, cx + r * 0.4f, cy, line)
        canvas.drawLine(cx, cy - r * 0.4f, cx, cy + r * 0.4f, line)

        // scan line
        val sy = topInset + ((t % 3f) / 3f) * (h - topInset)
        line.color = Holo.withAlpha(Holo.CYAN, 0x55)
        line.strokeWidth = 2 * d
        canvas.drawLine(m, sy, w - m, sy, line)

        // detections
        for (b in boxes) {
            fill.color = Holo.withAlpha(Holo.CYAN, 0x18)
            canvas.drawRect(b.r, fill)
            line.color = Holo.CYAN
            line.strokeWidth = 2.5f * d
            line.setShadowLayer(8 * d, 0f, 0f, Holo.withAlpha(Holo.CYAN, 0xCC))
            corners(canvas, b.r, minOf(18 * d, b.r.width() / 3f, b.r.height() / 3f))
            line.clearShadowLayer()
            if (b.label.isNotEmpty()) {
                txt.textSize = 14 * d
                val label = b.label.uppercase() + if (b.sub.isNotEmpty()) "  " + b.sub else ""
                val tw = txt.measureText(label)
                val ty = (b.r.top - 8 * d).coerceAtLeast(topInset + 22 * d)
                fill.color = Holo.withAlpha(Holo.BG, 0xD9)
                canvas.drawRect(b.r.left, ty - 18 * d, b.r.left + tw + 16 * d, ty + 6 * d, fill)
                fill.color = Holo.CYAN
                canvas.drawRect(b.r.left, ty - 18 * d, b.r.left + 3 * d, ty + 6 * d, fill)
                txt.color = Holo.WHITE
                canvas.drawText(label, b.r.left + 9 * d, ty, txt)
            }
        }
        postInvalidateDelayed(33)
    }
}
