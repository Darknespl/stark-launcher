package pl.darknespl.starkhud

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RectF
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import java.util.Locale

object Icons {

    /**
     * Icon styles: oryginalne (app icon), hud (themed glyph + ring),
     * mono (desaturated) and kontur (original icon in a HUD frame).
     */
    fun render(
        d: Drawable?,
        label: String,
        size: Int,
        style: String = "hud",
        accent: Int = Holo.CYAN
    ): Bitmap {
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val normalized = MegaLogic.normalizeIconStyle(style)
        if (normalized == "hud" || d == null) {
            drawHud(canvas, d, label, size, accent)
            return bitmap
        }
        val pad = if (normalized == "kontur") (size * 0.14f).toInt() else (size * 0.04f).toInt()
        val icon = d.constantState?.newDrawable()?.mutate() ?: d
        icon.setBounds(pad, pad, size - pad, size - pad)
        icon.colorFilter = if (normalized == "mono") {
            ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0f) })
        } else null
        icon.draw(canvas)
        if (normalized == "kontur") {
            val frame = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                this.style = Paint.Style.STROKE
                strokeWidth = size * 0.035f
                color = accent
            }
            val inset = size * 0.045f
            canvas.drawRoundRect(RectF(inset, inset, size - inset, size - inset), size * 0.16f, size * 0.16f, frame)
            val tick = size * 0.14f
            canvas.drawLine(inset, inset + tick, inset, inset, frame)
            canvas.drawLine(inset, inset, inset + tick, inset, frame)
            canvas.drawLine(size - inset - tick, size - inset, size - inset, size - inset, frame)
            canvas.drawLine(size - inset, size - inset, size - inset, size - inset - tick, frame)
        }
        return bitmap
    }

    private fun drawHud(canvas: Canvas, d: Drawable?, label: String, size: Int, accent: Int) {
        val mono: Drawable? = if (Build.VERSION.SDK_INT >= 33 && d is AdaptiveIconDrawable) d.monochrome else null
        if (mono != null) {
            val themed = mono.constantState?.newDrawable()?.mutate() ?: mono
            val pad = size / 4
            themed.setBounds(-pad, -pad, size + pad, size + pad)
            themed.colorFilter = PorterDuffColorFilter(accent, PorterDuff.Mode.SRC_IN)
            themed.draw(canvas)
        } else {
            val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = size * 0.045f
                color = accent
            }
            canvas.drawCircle(size / 2f, size / 2f, size * 0.38f, ring)
            val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = accent
                textAlign = Paint.Align.CENTER
                textSize = size * 0.40f
                typeface = Fonts.display
            }
            val ch = label.trim().take(1).uppercase(Locale.getDefault()).ifEmpty { "?" }
            val y = size / 2f - (text.descent() + text.ascent()) / 2f
            canvas.drawText(ch, size / 2f, y, text)
        }
    }
}
