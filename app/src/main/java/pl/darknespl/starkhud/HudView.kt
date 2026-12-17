package pl.darknespl.starkhud

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.SystemClock
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

class HudView(context: Context, attrs: AttributeSet?) : View(context, attrs) {

    interface Listener {
        fun onFavorite(index: Int)
        fun onBox(index: Int)
        fun onReactorTap()
        fun onVoice()
        fun onDoubleTap()
        fun onSwipeUp()
        fun onSwipeDown()
        fun onStatusBar() {}
        fun onFavoriteLong(index: Int) {}
        fun onEdgeSwipe(panel: String) {}
    }

    companion object {
        const val BOOT_MS = 1900L
    }

    var listener: Listener? = null

    var battery = 0
    /** Notification icons for the Stark status bar (drawn tinted). */
    var barIcons: List<android.graphics.Bitmap> = emptyList()
    var barCount = 0
    var barIconStyle: String = MegaLogic.DEFAULT_ICON_STYLE
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val barDst = android.graphics.RectF()
    private val nowDate = Date()
    private var barFilterAlpha = -1f
    private var barFilterStyle = ""
    private var barFilter: android.graphics.ColorFilter? = null
    var charging = false
    var ramUsed = 0f
    var ramTotal = 0f
    var diskUsed = 0f
    var diskTotal = 0f
    var lowPower = false
    var night = false
    var listening = false
    var markLabel = "STARK OS"
    /** 0 idle, 1 listening, 2 thinking / speaking */
    var voiceState = 0
    var voiceLevel = 0f
    private var levelSmooth = 0f
    var topInset = 0f
    var fullHud = false
    var networkLabel = "OFFLINE"
    var soundLabel = ""
    var animationPaused = false
    var reducedMotion = false
    var bootAnimationEnabled = true

    var weatherTemp = "--"
    var weatherDesc = "ładowanie"
    var steps = "--"
    var stepsSub = "brak zgody"
    var notifCount = "--"
    var notifSub = ""
    var nextEvent = ""
    var noteLine = ""
    var tiltTargetX = 0f
    var tiltTargetY = 0f
    private var tiltX = 0f
    private var tiltY = 0f
    private var lastTouch = SystemClock.uptimeMillis()
    private var coreColor = 0

    private var favIcons: List<Bitmap> = emptyList()
    private var favLabels: List<String> = emptyList()
    private var orbitAngle = 0f
    private var lastOrbitMs = 0L
    private var orbitPauseUntil = 0L
    private var greetingCache = ""
    private var greetingHour = -1

    fun setFavorites(icons: List<Bitmap>, labels: List<String> = emptyList()) {
        favIcons = icons
        favLabels = labels
    }

    private val d = resources.displayMetrics.density
    private val pl = Locale("pl", "PL")

    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val solid = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG)
    private val grid = Paint().apply { strokeWidth = 1f }
    private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val coreFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val dashRing = DashPathEffect(floatArrayOf(3 * d, 5 * d), 0f)
    private val dashOrbit = DashPathEffect(floatArrayOf(2 * d, 8 * d), 0f)
    private val oval = RectF()
    private val iconDst = RectF()
    private var coreR = -1f

    private val timeFmt = SimpleDateFormat("HH:mm", pl)
    private val secFmt = SimpleDateFormat("ss", pl)
    private val dateFmt = SimpleDateFormat("EEEE · d MMMM", pl)
    private val t0 = SystemClock.uptimeMillis()
    private var shown = 0f
    private var flickA = 1f
    private var secA = 1f
    private var bootStart = -1L

    private val favX = FloatArray(8)
    private val favY = FloatArray(8)
    private var favR = 0f
    private var favN = 0
    private val boxes = Array(3) { RectF() }
    private var reactorX = 0f
    private var reactorY = 0f
    private var reactorR = 0f

    fun boot() {
        bootStart = if (bootAnimationEnabled && !reducedMotion) SystemClock.uptimeMillis() else -1L
        invalidate()
    }

    private val gd = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean = true

        override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
            handleTap(e.x, e.y)
            return true
        }

        override fun onDoubleTap(e: MotionEvent): Boolean {
            listener?.onDoubleTap()
            return true
        }

        override fun onLongPress(e: MotionEvent) {
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            for (i in 0 until favN) {
                if (hypot(e.x - favX[i], e.y - favY[i]) < favR * 1.5f) {
                    listener?.onFavoriteLong(i)
                    return
                }
            }
            listener?.onVoice()
        }

        override fun onFling(e1: MotionEvent?, e2: MotionEvent, velocityX: Float, velocityY: Float): Boolean {
            val start = e1 ?: return false
            val dy = e2.y - start.y
            val dx = e2.x - start.x
            if (fullHud && start.x < 28 * d) {
                PackageLogic.edgeGesture("left", dx, dy, 48 * d)?.let {
                    listener?.onEdgeSwipe(it)
                    return true
                }
            }
            if (fullHud && start.x > width - 28 * d) {
                PackageLogic.edgeGesture("right", dx, dy, 48 * d)?.let {
                    listener?.onEdgeSwipe(it)
                    return true
                }
            }
            if (abs(dy) > abs(dx) && abs(dy) > 60 * d) {
                if (dy < 0) listener?.onSwipeUp() else listener?.onSwipeDown()
                return true
            }
            return false
        }
    })

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        lastTouch = SystemClock.uptimeMillis()
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> orbitPauseUntil = Long.MAX_VALUE
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                orbitPauseUntil = SystemClock.uptimeMillis() + 2000L
        }
        gd.onTouchEvent(event)
        return true
    }

    private fun handleTap(x: Float, y: Float) {
        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        if (y < topInset + 40 * d) {
            listener?.onStatusBar()
            return
        }
        for (i in 0 until favN) {
            if (hypot(x - favX[i], y - favY[i]) < favR * 1.5f) {
                listener?.onFavorite(i)
                return
            }
        }
        for (i in boxes.indices) {
            if (boxes[i].contains(x, y)) {
                listener?.onBox(i)
                return
            }
        }
        if (hypot(x - reactorX, y - reactorY) < reactorR) listener?.onReactorTap()
    }

    // ---------- helpers ----------

    private fun col(c: Int, extra: Float = 1f): Int {
        val a = (Color.alpha(c) * secA * extra).toInt().coerceIn(0, 255)
        return (c and 0x00FFFFFF) or (a shl 24)
    }

    private fun text(
        c: Canvas, s: String, x: Float, y: Float, size: Float, color: Int,
        face: Typeface = Fonts.label, align: Paint.Align = Paint.Align.LEFT,
        glow: Boolean = false, spacing: Float = 0f
    ) {
        txt.typeface = face
        txt.textSize = size * d
        txt.letterSpacing = spacing
        txt.color = col(color, flickA)
        txt.textAlign = align
        if (glow && !night) txt.setShadowLayer(10 * d, 0f, 0f, col(Holo.CYAN, 0.8f)) else txt.clearShadowLayer()
        c.drawText(s, x, y, txt)
        txt.clearShadowLayer()
    }

    private fun measure(s: String, size: Float, face: Typeface, spacing: Float = 0f): Float {
        txt.typeface = face
        txt.textSize = size * d
        txt.letterSpacing = spacing
        return txt.measureText(s)
    }

    private fun fit(s: String, maxW: Float, size: Float, face: Typeface): String {
        if (measure(s, size, face) <= maxW) return s
        var e = s
        while (e.isNotEmpty() && txt.measureText("$e…") > maxW) e = e.dropLast(1)
        return "$e…"
    }

    private fun stroke(color: Int, width: Float, glow: Boolean = false) {
        line.pathEffect = null
        line.strokeCap = Paint.Cap.BUTT
        line.color = col(color)
        line.strokeWidth = width
        if (glow && !night && !lowPower) line.setShadowLayer(8 * d, 0f, 0f, col(Holo.CYAN, 0.9f)) else line.clearShadowLayer()
    }

    private fun greeting(): String {
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        if (hour == greetingHour && greetingCache.isNotEmpty()) return greetingCache
        greetingHour = hour
        greetingCache = when (hour) {
            in 5..11 -> "Dzień dobry, sir."
            in 12..17 -> "Witaj ponownie, sir."
            in 18..22 -> "Dobry wieczór, sir."
            else -> "Późno już, sir. Odpocznij."
        }
        return greetingCache
    }

    // ---------- drawing ----------

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val now = SystemClock.uptimeMillis()
        val w = width.toFloat()
        val h = height.toFloat()
        val t = (now - t0) / 1000f

        if (bootStart >= 0 && now - bootStart < BOOT_MS) {
            secA = 1f
            flickA = 1f
            drawBoot(canvas, w, h, now - bootStart)
            postInvalidateDelayed(16)
            return
        }
        val intro = if (reducedMotion || bootStart < 0) 1f else ((now - bootStart - BOOT_MS) / 900f).coerceIn(0f, 1f)
        fun stage(i: Int): Float = ((intro * 1.8f) - i * 0.2f).coerceIn(0f, 1f)

        flickA = if (!reducedMotion && !lowPower && !night && sin(t * 37f) > 0.985f) 0.6f else 1f
        shown += (battery - shown) * if (reducedMotion) 1f else 0.06f

        secA = 1f
        if (reducedMotion) {
            tiltX = 0f
            tiltY = 0f
        } else {
            tiltX += (tiltTargetX - tiltX) * 0.08f
            tiltY += (tiltTargetY - tiltY) * 0.08f
        }
        drawGrid(canvas, w, h)
        if (fullHud) drawFullHudFrame(canvas, w, h)

        val left = 22 * d
        var y = topInset + 22 * d

        // header
        secA = stage(0)
        val blink = if ((t * 2).toInt() % 2 == 0) Holo.CYAN else Holo.LINE
        solid.color = col(blink)
        canvas.drawCircle(left + 3 * d, y - 4 * d, 3 * d, solid)
        val mode = when {
            lowPower -> "OSZCZĘDZANIE"
            night -> "TRYB NOCNY"
            voiceState == 1 -> "SŁUCHAM, SIR"
            voiceState == 2 -> "J.A.R.V.I.S. MÓWI"
            listening -> "NASŁUCH: JARVIS"
            charging -> "ZASILANIE"
            else -> markLabel
        }
        val modeW = measure(mode, 10f, Fonts.label, 0.12f)
        val batTxt = "$battery%" + if (charging) " ⚡" else ""
        val batW = measure(batTxt, 11f, Fonts.display)
        val rightLimit = w - left - modeW - 14 * d - batW - 12 * d
        var contentEnd = left + 12 * d
        if (barCount > 0) {
            val style = MegaLogic.normalizeIconStyle(barIconStyle)
            if (barFilterAlpha != flickA || barFilterStyle != style) {
                barFilterAlpha = flickA
                barFilterStyle = style
                barFilter = when (style) {
                    "hud" -> android.graphics.PorterDuffColorFilter(
                        col(Holo.CYAN, flickA), android.graphics.PorterDuff.Mode.SRC_IN
                    )
                    "mono" -> ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0f) })
                    else -> null // oryginalne / kontur keep their own colours
                }
            }
            barPaint.colorFilter = barFilter
            barPaint.alpha = if (style == "hud") 255 else (255 * flickA).toInt().coerceIn(0, 255)
            val sz = 15 * d
            val gap = 7 * d
            val maxIcons = 5
            val availableIcons = minOf(maxIcons, barIcons.size)
            var shown = 0
            var ix = left + 12 * d
            while (shown < availableIcons) {
                val remaining = barCount - (shown + 1)
                val moreW = if (remaining > 0) measure("+$remaining", 11f, Fonts.display) + 4 * d else 0f
                if (ix + sz + moreW > rightLimit) break
                barDst.set(ix, y - sz + 1 * d, ix + sz, y + 1 * d)
                canvas.drawBitmap(barIcons[shown], null, barDst, barPaint)
                ix += sz + gap
                shown++
            }
            val more = barCount - shown
            if (more > 0 && ix + measure("+$more", 11f, Fonts.display) <= rightLimit) {
                text(canvas, "+$more", ix, y, 11f, Holo.CYAN, face = Fonts.display)
                ix += measure("+$more", 11f, Fonts.display) + gap
            }
            contentEnd = ix
        }
        val statusCandidates = if (fullHud) {
            nowDate.time = System.currentTimeMillis()
            val time = timeFmt.format(nowDate)
            if (barCount > 0) {
                listOf(
                    listOf(networkLabel, soundLabel).filter { it.isNotBlank() }.joinToString(" · "),
                    networkLabel,
                    soundLabel
                )
            } else {
                listOf(
                    listOf(time, networkLabel, soundLabel).filter { it.isNotBlank() }.joinToString("  ·  "),
                    listOf(time, networkLabel).filter { it.isNotBlank() }.joinToString("  ·  "),
                    time
                )
            }
        } else {
            listOf("J.A.R.V.I.S.  //  ONLINE", "J.A.R.V.I.S.")
        }
        val statusSize = if (barCount > 0) 10f else 11f
        val statusX = contentEnd + if (barCount > 0) 5 * d else 0f
        val status = statusCandidates.firstOrNull {
            it.isNotBlank() && statusX + measure(it, statusSize, Fonts.label, 0.08f) <= rightLimit
        }
        if (status != null) {
            text(canvas, status, statusX, y, statusSize, Holo.SOFT, spacing = 0.08f)
        }
        text(canvas, mode, w - left, y, 10f, if (lowPower) Holo.AMBER else Holo.LINE, align = Paint.Align.RIGHT, spacing = 0.12f)
        text(canvas, batTxt, w - left - modeW - 14 * d, y, 11f, if (battery in 1..15) Holo.WARN else Holo.WHITE, face = Fonts.display, align = Paint.Align.RIGHT)
        solid.color = col(Holo.withAlpha(Holo.CYAN, 0x44))
        canvas.drawRect(left, y + 8 * d, w - left, y + 8 * d + 1f, solid)
        y += 28 * d
        text(canvas, greeting(), left, y, 19f, Holo.CYAN)
        y += 62 * d
        nowDate.time = System.currentTimeMillis()
        val clock = timeFmt.format(nowDate)
        text(canvas, clock, left - 2 * d, y, 56f, Holo.WHITE, face = Fonts.display, glow = true)
        val clockW = measure(clock, 56f, Fonts.display)
        text(canvas, secFmt.format(nowDate), left + clockW + 8 * d, y, 16f, Holo.SOFT, face = Fonts.display)
        y += 24 * d
        text(canvas, dateFmt.format(nowDate).uppercase(pl), left, y, 14f, Holo.SOFT, spacing = 0.08f)
        if (nextEvent.isNotEmpty()) {
            y += 20 * d
            solid.color = col(Holo.CYAN)
            canvas.drawRect(left, y - 9 * d, left + 3 * d, y + 1 * d, solid)
            text(canvas, fit(nextEvent, w - 2 * left - 12 * d, 13f, Fonts.label), left + 10 * d, y, 13f, Holo.WHITE)
        }
        if (noteLine.isNotEmpty()) {
            y += 18 * d
            solid.color = col(Holo.SOFT)
            canvas.drawRect(left, y - 9 * d, left + 3 * d, y + 1 * d, solid)
            text(canvas, fit("NOTATKA  ·  $noteLine", w - 2 * left - 12 * d, 12f, Fonts.label), left + 10 * d, y, 12f, Holo.SOFT)
        }
        y += 16 * d

        // panels
        secA = stage(1)
        val gap = 10 * d
        val bw = (w - 2 * left - 2 * gap) / 3f
        val bh = 62 * d
        val titles = arrayOf("POGODA", "KROKI", "SIEĆ")
        val networkValue = if (notifCount == "MOBILNE") "MOBILNA" else notifCount
        val values = arrayOf(weatherTemp, steps, networkValue)
        val subs = arrayOf(weatherDesc, stepsSub, notifSub)
        for (i in 0 until 3) {
            val bx = left + i * (bw + gap)
            boxes[i].set(bx, y, bx + bw, y + bh)
            panel(canvas, boxes[i])
            text(canvas, titles[i], bx + 10 * d, y + 17 * d, 10f, Holo.SOFT, spacing = 0.15f)
            var valueSize = 17f
            while (valueSize > 11f && measure(values[i], valueSize, Fonts.display) > bw - 20 * d) {
                valueSize -= 1f
            }
            text(
                canvas,
                fit(values[i], bw - 20 * d, valueSize, Fonts.display),
                bx + 10 * d, y + 39 * d, valueSize, Holo.WHITE, face = Fonts.display
            )
            text(canvas, fit(subs[i], bw - 20 * d, 11f, Fonts.label), bx + 10 * d, y + 54 * d, 11f, Holo.SOFT)
        }
        y += bh

        // reactor + orbit
        val statsH = 54 * d
        val areaTop = y + 8 * d
        val avail = h - statsH - areaTop
        val orbitPad = 32 * d
        favR = 22 * d
        val rMax = min(w / 2f - orbitPad - favR - 6 * d, avail / 2f - orbitPad - favR - 2 * d)
        val e2 = stage(2)
        val r = rMax * (0.7f + 0.3f * (1f - (1f - e2) * (1f - e2)))
        reactorX = w / 2f + tiltX * 14 * d
        reactorY = areaTop + avail / 2f + tiltY * 10 * d
        reactorR = r
        if (r > 30 * d) {
            secA = e2
            drawReactor(canvas, reactorX, reactorY, r, t)
            secA = stage(3)
            drawOrbit(canvas, reactorX, reactorY, r + orbitPad, t, secA)
        } else {
            favN = 0
        }

        // stats
        secA = stage(4)
        val sy = h - 40 * d
        val barW = w / 2f - left - 12 * d
        bar(canvas, "RAM", ramUsed, ramTotal, left, sy, barW)
        bar(canvas, "PAMIĘĆ", diskUsed, diskTotal, w / 2f + 12 * d, sy, barW)
        secA = 1f

        if (night) canvas.drawColor(0x55000000)
        val idleMs = now - lastTouch

        if (!reducedMotion && !lowPower && !night && !animationPaused) {
            val scanY = ((t % 7f) / 7f) * h
            stroke(Holo.CYAN, 2 * d)
            line.alpha = 22
            canvas.drawLine(0f, scanY, w, scanY, line)
        }

        postInvalidateDelayed(
            when {
                animationPaused || reducedMotion -> 250L
                lowPower -> 120L
                idleMs > 120_000L -> 100L
                night || idleMs > 15_000L -> 66L
                else -> 33L
            }
        )
    }

    private fun drawFullHudFrame(c: Canvas, w: Float, h: Float) {
        val inset = 10 * d
        val len = 34 * d
        stroke(Holo.CYAN, 1.5f * d, glow = true)
        // Corner brackets make the launcher read as one continuous helmet HUD.
        c.drawLine(inset, inset + len, inset, inset, line)
        c.drawLine(inset, inset, inset + len, inset, line)
        c.drawLine(w - inset - len, inset, w - inset, inset, line)
        c.drawLine(w - inset, inset, w - inset, inset + len, line)
        c.drawLine(inset, h - inset - len, inset, h - inset, line)
        c.drawLine(inset, h - inset, inset + len, h - inset, line)
        c.drawLine(w - inset - len, h - inset, w - inset, h - inset, line)
        c.drawLine(w - inset, h - inset - len, w - inset, h - inset, line)
        line.clearShadowLayer()
        stroke(Holo.LINE, 1f * d)
        c.drawLine(inset, h * 0.36f, inset, h * 0.64f, line)
        c.drawLine(w - inset, h * 0.36f, w - inset, h * 0.64f, line)
        text(c, "FULL HUD", inset + 6 * d, h - inset - 6 * d, 9f, Holo.LINE, spacing = 0.16f)
        text(c, Holo.theme.name, w - inset - 6 * d, h - inset - 6 * d, 9f, Holo.LINE, align = Paint.Align.RIGHT, spacing = 0.16f)
    }

    private fun drawGrid(c: Canvas, w: Float, h: Float) {
        grid.color = Holo.withAlpha(Holo.CYAN, 0x0A)
        val step = 28 * d
        var x = ((-tiltX * 6 * d) % step + step) % step
        while (x < w) {
            c.drawLine(x, 0f, x, h, grid)
            x += step
        }
        var y = ((-tiltY * 6 * d) % step + step) % step
        while (y < h) {
            c.drawLine(0f, y, w, y, grid)
            y += step
        }
    }

    private fun drawBoot(c: Canvas, w: Float, h: Float, e: Long) {
        val p = e / BOOT_MS.toFloat()
        drawGrid(c, w, h)
        val lines = listOf(
            "STARK INDUSTRIES",
            "INICJALIZACJA SYSTEMÓW",
            "REAKTOR ŁUKOWY  ·  ONLINE",
            "MODUŁY HUD  ·  OK",
            "J.A.R.V.I.S.  ·  GOTOWY"
        )
        var y = h * 0.34f
        for ((i, s) in lines.withIndex()) {
            val start = i * 0.15f
            if (p > start) {
                val chars = (((p - start) / 0.12f) * s.length).toInt().coerceIn(0, s.length)
                if (i == 0) {
                    text(c, s.substring(0, chars), w / 2f, y, 20f, Holo.WHITE, face = Fonts.display, align = Paint.Align.CENTER, glow = true, spacing = 0.1f)
                } else {
                    text(c, s.substring(0, chars), w / 2f, y, 14f, Holo.SOFT, align = Paint.Align.CENTER, spacing = 0.12f)
                }
            }
            y += if (i == 0) 40 * d else 26 * d
        }
        val bw = w * 0.55f
        val bx = (w - bw) / 2f
        val by = y + 18 * d
        val segs = 30
        val sw = bw / segs
        for (i in 0 until segs) {
            solid.color = if (i < (p * segs).toInt()) Holo.CYAN else Holo.DIM
            c.drawRect(bx + i * sw + 1 * d, by, bx + (i + 1) * sw - 1 * d, by + 4 * d, solid)
        }
        text(c, "${(p * 100).toInt()}%", w / 2f, by + 24 * d, 12f, Holo.SOFT, face = Fonts.display, align = Paint.Align.CENTER)

        val scanY = h * ((p * 2f) % 1f)
        stroke(Holo.CYAN, 2 * d)
        line.alpha = 90
        c.drawLine(0f, scanY, w, scanY, line)
    }

    private fun panel(c: Canvas, r: RectF) {
        solid.color = col(Holo.withAlpha(Holo.CYAN, 0x10))
        c.drawRect(r, solid)
        stroke(Holo.DIM, 1 * d)
        c.drawRect(r, line)
        stroke(Holo.CYAN, 2 * d)
        val k = 10 * d
        c.drawLine(r.left, r.top, r.left + k, r.top, line)
        c.drawLine(r.left, r.top, r.left, r.top + k, line)
        c.drawLine(r.right, r.bottom, r.right - k, r.bottom, line)
        c.drawLine(r.right, r.bottom, r.right, r.bottom - k, line)
        solid.color = col(Holo.CYAN)
        c.drawRect(r.right - 6 * d, r.top + 6 * d, r.right - 3 * d, r.top + 9 * d, solid)
    }

    private fun drawOrbit(c: Canvas, cx: Float, cy: Float, orbit: Float, t: Float, ease: Float) {
        stroke(Holo.LINE, 1 * d)
        line.pathEffect = dashOrbit
        c.drawCircle(cx, cy, orbit, line)
        line.pathEffect = null

        val n = min(favIcons.size, 8)
        favN = n
        if (n == 0) return
        val nowMs = SystemClock.uptimeMillis()
        if (lastOrbitMs > 0L && !reducedMotion && !lowPower && !night && !animationPaused && nowMs > orbitPauseUntil) {
            orbitAngle = (orbitAngle + (nowMs - lastOrbitMs) * 0.003f) % 360f
        }
        lastOrbitMs = nowMs
        val base = orbitAngle
        iconPaint.alpha = (255 * secA).toInt()
        for (i in 0 until n) {
            val a = Math.toRadians((base + i * 360f / n - 90f).toDouble())
            val dist = orbit * (0.85f + 0.15f * ease)
            val x = cx + (cos(a) * dist).toFloat()
            val y = cy + (sin(a) * dist).toFloat()
            favX[i] = x
            favY[i] = y
            solid.color = col(Holo.BG)
            c.drawCircle(x, y, favR, solid)
            stroke(Holo.CYAN, 1.5f * d, glow = true)
            c.drawCircle(x, y, favR, line)
            line.clearShadowLayer()
            val ir = favR * 0.68f
            iconDst.set(x - ir, y - ir, x + ir, y + ir)
            c.drawBitmap(favIcons[i], null, iconDst, iconPaint)
            val label = favLabels.getOrNull(i).orEmpty()
            if (label.isNotEmpty()) {
                val short = fit(label, 68 * d, 9f, Fonts.label)
                val labelW = measure(short, 9f, Fonts.label)
                val labelY = y + favR + 15 * d
                // A dark plate keeps labels readable where orbit rings pass behind them.
                solid.color = col(Holo.withAlpha(Holo.BG, 0xD9))
                c.drawRoundRect(
                    RectF(x - labelW / 2f - 5 * d, labelY - 10 * d, x + labelW / 2f + 5 * d, labelY + 4 * d),
                    4 * d, 4 * d, solid
                )
                text(c, short, x, labelY, 9f, Holo.WHITE, align = Paint.Align.CENTER)
            }
        }
    }

    private fun drawReactor(c: Canvas, cx: Float, cy: Float, r: Float, t: Float) {
        levelSmooth += (voiceLevel - levelSmooth) * 0.25f
        val spinMul = when (voiceState) {
            1 -> 0.6f
            2 -> 2.6f
            else -> 1f
        }
        val spin = if (reducedMotion || lowPower || night) 0f else t * spinMul

        // outer ticks
        for (i in 0 until 72) {
            val a = Math.toRadians(i * 5.0).toFloat()
            val major = i % 6 == 0
            stroke(if (major) Holo.CYAN else Holo.LINE, if (major) 2 * d else 1 * d)
            val len = if (major) 10 * d else 5 * d
            c.drawLine(cx + cos(a) * r, cy + sin(a) * r, cx + cos(a) * (r - len), cy + sin(a) * (r - len), line)
        }

        // rotating arc segments
        val r1 = r * 0.88f
        oval.set(cx - r1, cy - r1, cx + r1, cy + r1)
        stroke(Holo.CYAN, 2.5f * d, glow = true)
        for (k in 0 until 3) c.drawArc(oval, spin * 18f + k * 120f, 70f, false, line)
        line.clearShadowLayer()
        stroke(Holo.LINE, 1 * d)
        for (k in 0 until 3) c.drawArc(oval, spin * 18f + k * 120f + 78f, 34f, false, line)

        // counter-rotating dashed ring
        c.save()
        c.rotate(-spin * 30f, cx, cy)
        stroke(Holo.withAlpha(Holo.CYAN, 0xB0), 5 * d)
        line.pathEffect = dashRing
        c.drawCircle(cx, cy, r * 0.77f, line)
        line.pathEffect = null
        c.restore()

        // battery arc
        val br = r * 0.64f
        oval.set(cx - br, cy - br, cx + br, cy + br)
        stroke(Holo.DIM, 8 * d)
        c.drawCircle(cx, cy, br, line)
        val levelColor = when {
            battery in 1..10 -> Holo.WARN
            battery in 11..20 -> Holo.AMBER
            else -> Holo.CYAN
        }
        stroke(levelColor, 8 * d, glow = true)
        line.strokeCap = Paint.Cap.ROUND
        val sweep = 360f * shown / 100f
        c.drawArc(oval, -90f, sweep, false, line)
        line.clearShadowLayer()
        if (charging && !reducedMotion && !lowPower) {
            val pos = (t * 120f) % 360f
            stroke(Holo.WHITE, 8 * d, glow = true)
            line.strokeCap = Paint.Cap.ROUND
            c.drawArc(oval, -90f + pos, 14f, false, line)
            line.clearShadowLayer()
        }
        val endA = Math.toRadians((-90f + sweep).toDouble())
        solid.color = col(Holo.WHITE)
        c.drawCircle(cx + (cos(endA) * br).toFloat(), cy + (sin(endA) * br).toFloat(), 3.5f * d, solid)

        // inner notch ring
        c.save()
        c.rotate(spin * 8f, cx, cy)
        val r2 = r * 0.5f
        stroke(Holo.LINE, 1 * d)
        c.drawCircle(cx, cy, r2, line)
        stroke(Holo.CYAN, 2 * d)
        for (i in 0 until 12) {
            val a = Math.toRadians(i * 30.0).toFloat()
            c.drawLine(cx + cos(a) * r2, cy + sin(a) * r2, cx + cos(a) * (r2 - 6 * d), cy + sin(a) * (r2 - 6 * d), line)
        }
        c.restore()

        // core
        val cr = r * 0.36f
        if (abs(cr - coreR) > 1f || coreColor != Holo.CYAN) {
            coreR = cr
            coreColor = Holo.CYAN
            coreFill.shader = RadialGradient(
                0f, 0f, cr,
                intArrayOf(Holo.withAlpha(Holo.CYAN, 0x66), Holo.withAlpha(Holo.CYAN, 0x22), Holo.withAlpha(Holo.CYAN, 0x00)),
                floatArrayOf(0f, 0.6f, 1f), Shader.TileMode.CLAMP
            )
        }
        val pulse = when (voiceState) {
            1 -> 0.4f + 0.6f * levelSmooth
            2 -> (sin(t * 9f) + 1f) / 2f
            else -> (sin(t * 2.5f) + 1f) / 2f
        }
        val coreScale = if (voiceState == 1) 1f + 0.28f * levelSmooth else 1f
        coreFill.alpha = ((150 + 105 * pulse) * secA).toInt()
        c.save()
        c.translate(cx, cy)
        c.scale(coreScale, coreScale)
        c.drawCircle(0f, 0f, cr, coreFill)
        c.restore()
        if (voiceState == 1) {
            stroke(Holo.CYAN, 2 * d, glow = true)
            line.alpha = (90 + 160 * levelSmooth).toInt()
            c.drawCircle(cx, cy, cr * (1.08f + 0.35f * levelSmooth), line)
            line.clearShadowLayer()
        }
        stroke(Holo.CYAN, 1.5f * d, glow = true)
        c.drawCircle(cx, cy, cr, line)
        line.clearShadowLayer()

        text(c, "${shown.roundToInt()}%", cx, cy + 8 * d, 24f, Holo.WHITE, face = Fonts.display, align = Paint.Align.CENTER, glow = true)
        val sub = when {
            voiceState == 1 -> "SŁUCHAM"
            voiceState == 2 -> "ANALIZA"
            charging -> "ŁADOWANIE"
            else -> "MOC REAKTORA"
        }
        text(c, sub, cx, cy + 24 * d, 9f, if (charging && voiceState == 0) Holo.AMBER else Holo.SOFT, align = Paint.Align.CENTER, spacing = 0.15f)
    }

    private fun bar(c: Canvas, label: String, used: Float, total: Float, x: Float, y: Float, bw: Float) {
        text(c, label, x, y, 10f, Holo.SOFT, spacing = 0.15f)
        text(c, String.format(Locale.US, "%.1f/%.0f GB", used, total), x + bw, y, 10f, Holo.CYAN, face = Fonts.mono, align = Paint.Align.RIGHT)
        val by = y + 8 * d
        val frac = if (total > 0f) (used / total).coerceIn(0f, 1f) else 0f
        val segs = 24
        val sw = bw / segs
        val on = (frac * segs).roundToInt()
        for (i in 0 until segs) {
            solid.color = col(if (i < on) Holo.CYAN else Holo.DIM)
            c.drawRect(x + i * sw, by, x + (i + 1) * sw - 2 * d, by + 6 * d, solid)
        }
    }
}
