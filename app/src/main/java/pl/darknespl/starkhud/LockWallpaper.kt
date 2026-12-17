package pl.darknespl.starkhud

import android.app.WallpaperManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.Build
import android.view.WindowManager
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

object LockWallpaper {

    fun create(ctx: Context): Bitmap {
        var w = ctx.resources.displayMetrics.widthPixels
        var h = ctx.resources.displayMetrics.heightPixels
        if (Build.VERSION.SDK_INT >= 30) {
            val b = (ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager).currentWindowMetrics.bounds
            w = b.width()
            h = b.height()
        }
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val d = ctx.resources.displayMetrics.density
        c.drawColor(Holo.BG)

        val grid = Paint().apply { color = Holo.withAlpha(Holo.CYAN, 0x0C); strokeWidth = 1f }
        val step = 28 * d
        var x = 0f
        while (x < w) {
            c.drawLine(x, 0f, x, h.toFloat(), grid)
            x += step
        }
        var y = 0f
        while (y < h) {
            c.drawLine(0f, y, w.toFloat(), y, grid)
            y += step
        }

        val cx = w / 2f
        val cy = h * 0.6f
        val r = min(w, h) * 0.36f
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

        val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(cx, cy, r * 1.4f, intArrayOf(Holo.withAlpha(Holo.CYAN, 0x30), Holo.withAlpha(Holo.CYAN, 0x00)), null, Shader.TileMode.CLAMP)
        }
        c.drawCircle(cx, cy, r * 1.4f, glow)

        for (i in 0 until 72) {
            val a = Math.toRadians(i * 5.0)
            val major = i % 6 == 0
            p.color = if (major) Holo.CYAN else Holo.LINE
            p.strokeWidth = if (major) 2 * d else 1 * d
            val len = if (major) 12 * d else 6 * d
            c.drawLine(
                cx + (cos(a) * r).toFloat(), cy + (sin(a) * r).toFloat(),
                cx + (cos(a) * (r - len)).toFloat(), cy + (sin(a) * (r - len)).toFloat(), p
            )
        }
        val oval = RectF()
        val r1 = r * 0.88f
        oval.set(cx - r1, cy - r1, cx + r1, cy + r1)
        p.color = Holo.CYAN
        p.strokeWidth = 3 * d
        for (k in 0 until 3) c.drawArc(oval, 20f + k * 120f, 70f, false, p)

        p.color = Holo.withAlpha(Holo.CYAN, 0xB0)
        p.strokeWidth = 6 * d
        p.pathEffect = DashPathEffect(floatArrayOf(4 * d, 6 * d), 0f)
        c.drawCircle(cx, cy, r * 0.76f, p)
        p.pathEffect = null

        p.color = Holo.CYAN
        p.strokeWidth = 10 * d
        c.drawCircle(cx, cy, r * 0.62f, p)
        p.color = Holo.BG
        p.strokeWidth = 4 * d
        for (i in 0 until 10) {
            val a = Math.toRadians(i * 36.0)
            c.drawLine(
                cx + (cos(a) * r * 0.55f).toFloat(), cy + (sin(a) * r * 0.55f).toFloat(),
                cx + (cos(a) * r * 0.69f).toFloat(), cy + (sin(a) * r * 0.69f).toFloat(), p
            )
        }

        val core = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(cx, cy, r * 0.4f, intArrayOf(Holo.WHITE, Holo.withAlpha(Holo.CYAN, 0xAA), Holo.withAlpha(Holo.CYAN, 0x00)), floatArrayOf(0f, 0.35f, 1f), Shader.TileMode.CLAMP)
        }
        c.drawCircle(cx, cy, r * 0.4f, core)
        p.color = Holo.CYAN
        p.strokeWidth = 2 * d
        c.drawCircle(cx, cy, r * 0.4f, p)

        val t = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Holo.SOFT
            textAlign = Paint.Align.CENTER
            textSize = 13 * d
            letterSpacing = 0.3f
            typeface = Fonts.label
        }
        c.drawText("STARK INDUSTRIES  ·  J.A.R.V.I.S.", cx, h - 90 * d, t)
        return bmp
    }

    fun setLock(ctx: Context) = setWallpaper(ctx, home = false, lock = true)

    fun setWallpaper(ctx: Context, home: Boolean, lock: Boolean) {
        require(home || lock)
        val bmp = create(ctx)
        val flags = (if (home) WallpaperManager.FLAG_SYSTEM else 0) or
            (if (lock) WallpaperManager.FLAG_LOCK else 0)
        WallpaperManager.getInstance(ctx).setBitmap(bmp, null, true, flags)
    }
}
