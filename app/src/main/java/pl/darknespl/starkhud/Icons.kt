package pl.darknespl.starkhud

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import java.util.Locale

object Icons {

    fun render(d: Drawable?, label: String, size: Int): Bitmap {
        val b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val mono: Drawable? = if (Build.VERSION.SDK_INT >= 33 && d is AdaptiveIconDrawable) d.monochrome else null
        if (mono != null) {
            val m = mono.constantState?.newDrawable()?.mutate() ?: mono
            val pad = size / 4
            m.setBounds(-pad, -pad, size + pad, size + pad)
            m.colorFilter = PorterDuffColorFilter(Holo.CYAN, PorterDuff.Mode.SRC_IN)
            m.draw(c)
        } else {
            val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = size * 0.045f
                color = Holo.CYAN
            }
            c.drawCircle(size / 2f, size / 2f, size * 0.38f, ring)
            val t = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Holo.CYAN
                textAlign = Paint.Align.CENTER
                textSize = size * 0.40f
                typeface = Fonts.display
            }
            val ch = label.trim().take(1).uppercase(Locale.getDefault()).ifEmpty { "?" }
            val y = size / 2f - (t.descent() + t.ascent()) / 2f
            c.drawText(ch, size / 2f, y, t)
        }
        return b
    }
}
