package pl.darknespl.starkhud

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Rect
import android.graphics.RectF
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Experimental: a Stark style status bar drawn over the system one in every app
 * (accessibility overlay, owned by AgentService). Hides itself for the notification
 * shade, the lock screen, landscape, full-screen apps and Stark HUD's own screens.
 */
class StarkBar(private val svc: AccessibilityService) {

    private val wm = svc.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val main = Handler(Looper.getMainLooper())
    private val prefs = Prefs(svc)
    private var view: BarView? = null
    private var attached = false
    private var activePkg = ""
    private var shadeUntil = 0L
    private var battery = -1
    private var charging = false

    private val sbh: Int = run {
        val id = svc.resources.getIdentifier("status_bar_height", "dimen", "android")
        if (id > 0) svc.resources.getDimensionPixelSize(id) else (28 * svc.resources.displayMetrics.density).toInt()
    }

    private val batteryRx = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val l = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val s = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
            battery = if (l >= 0) l * 100 / maxOf(1, s) else -1
            val st = i.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
            charging = st == BatteryManager.BATTERY_STATUS_CHARGING || st == BatteryManager.BATTERY_STATUS_FULL
            view?.invalidate()
        }
    }

    private val notif: () -> Unit = { view?.invalidate() }

    private var ticks = 0
    private val tick = object : Runnable {
        override fun run() {
            val pm = svc.getSystemService(Context.POWER_SERVICE) as android.os.PowerManager
            if (pm.isInteractive) {
                evaluate()
                if (ticks++ % 6 == 0) view?.invalidate()
            }
            main.postDelayed(this, if (pm.isInteractive) 2500L else 10_000L)
        }
    }

    fun start() {
        if (Build.VERSION.SDK_INT >= 33) svc.registerReceiver(batteryRx, IntentFilter(Intent.ACTION_BATTERY_CHANGED), Context.RECEIVER_NOT_EXPORTED)
        else svc.registerReceiver(batteryRx, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        NotifService.listen(notif)
        main.post(tick)
        evaluate()
    }

    fun stop() {
        try {
            svc.unregisterReceiver(batteryRx)
        } catch (_: Exception) {
        }
        NotifService.unlisten(notif)
        main.removeCallbacks(tick)
        detach()
    }

    fun onEvent(e: AccessibilityEvent) {
        if (e.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && e.eventType != AccessibilityEvent.TYPE_WINDOWS_CHANGED) return
        val pkg = e.packageName?.toString() ?: return
        if (e.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && pkg != "com.android.systemui") activePkg = pkg
        main.removeCallbacks(evalRunnable)
        main.postDelayed(evalRunnable, 120)
    }

    private val evalRunnable = Runnable { evaluate() }

    fun activePackage(): String = activePkg

    /** Shared visibility decision for StarkBar and edge-gesture overlays. */
    fun overlayVisible(): Boolean =
        android.os.SystemClock.uptimeMillis() > shadeUntil &&
            activePkg != svc.packageName &&
            svc.resources.configuration.orientation != Configuration.ORIENTATION_LANDSCAPE &&
            systemBarVisible()

    fun evaluate() {
        val want = (prefs.tylkoStark || prefs.fullHud || prefs.globalBar) && overlayVisible()
        if (want) attach() else detach()
    }

    /** True when the system status bar window is on screen (not full-screen / not locked). */
    private fun systemBarVisible(): Boolean {
        return try {
            val ws = svc.windows
            val sys = ws.filter { it.type == AccessibilityWindowInfo.TYPE_SYSTEM }
            if (sys.isEmpty()) return true
            val r = Rect()
            val w = svc.resources.displayMetrics.widthPixels
            // expanded notification shade or lock screen = a big system window
            if (sys.any {
                    it.getBoundsInScreen(r)
                    r.height() > sbh * 4
                }
            ) return false
            sys.any {
                it.getBoundsInScreen(r)
                r.top <= 0 && r.height() in 1..(sbh * 2) && r.width() >= w * 0.8f
            }
        } catch (_: Exception) {
            true
        }
    }

    private fun attach() {
        if (attached) {
            view?.invalidate()
            return
        }
        val v = BarView(svc)
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, sbh,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP
            if (Build.VERSION.SDK_INT >= 28) layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        try {
            wm.addView(v, lp)
            view = v
            attached = true
            v.alpha = 0f
            v.animate().alpha(1f).setDuration(180).start()
        } catch (_: Exception) {
        }
    }

    private fun detach() {
        val v = view ?: return
        try {
            wm.removeView(v)
        } catch (_: Exception) {
        }
        view = null
        attached = false
    }

    private fun openShade() {
        if (prefs.tylkoStark || prefs.fullHud) {
            shadeUntil = android.os.SystemClock.uptimeMillis() + 1200
            detach()
            val intent = Intent(svc, MainActivity::class.java)
                .putExtra("open_panel", "shade")
                .addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP
                )
            try {
                svc.startActivity(intent)
                return
            } catch (_: Exception) {
            }
        }
        openSystemShade()
    }

    private fun openSystemShade() {
        shadeUntil = android.os.SystemClock.uptimeMillis() + 1200
        detach()
        svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS)
    }

    private fun network(): String = try {
        val cm = svc.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = cm.getNetworkCapabilities(cm.activeNetwork)
        when {
            caps == null -> "OFFLINE"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "WI-FI"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "LTE/5G"
            else -> "SIEĆ"
        }
    } catch (_: Exception) {
        ""
    }

    private inner class BarView(ctx: Context) : View(ctx) {
        private val d = resources.displayMetrics.density
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val ip = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val dst = RectF()
        private val fmt = SimpleDateFormat("HH:mm", Locale.getDefault())
        private val nowDate = Date()
        private var iconFilter: android.graphics.ColorFilter? =
            PorterDuffColorFilter(Holo.CYAN, PorterDuff.Mode.SRC_IN)
        private var iconFilterColor = Holo.CYAN
        private var iconFilterStyle = ""
        private var downY = 0f
        private var fired = false
        private val longPress = Runnable {
            if (!fired) {
                fired = true
                performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                openSystemShade()
            }
        }

        init {
            Holo.apply(prefs.theme)
            contentDescription = "Pasek Starka. Stuknij, aby otworzyć panel kontrolny. Przytrzymaj, aby otworzyć panel systemowy."
            isClickable = true
        }

        override fun performClick(): Boolean {
            super.performClick()
            return true
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downY = e.rawY
                    fired = false
                    main.postDelayed(longPress, 550L)
                }
                MotionEvent.ACTION_UP -> {
                    main.removeCallbacks(longPress)
                    if (!fired) {
                        fired = true
                        performClick()
                        openShade()
                    }
                }
                MotionEvent.ACTION_CANCEL -> main.removeCallbacks(longPress)
                MotionEvent.ACTION_MOVE -> if (!fired && e.rawY - downY > 12 * d) {
                    fired = true
                    main.removeCallbacks(longPress)
                    openShade()
                }
            }
            return true
        }

        private fun t(c: Canvas, s: String, x: Float, size: Float, color: Int, align: Paint.Align, face: android.graphics.Typeface): Float {
            p.typeface = face
            p.textSize = size * d
            p.color = color
            p.textAlign = align
            p.setShadowLayer(6 * d, 0f, 0f, Holo.withAlpha(Holo.CYAN, 0x88))
            val y = height / 2f + p.textSize * 0.36f
            c.drawText(s, x, y, p)
            p.clearShadowLayer()
            return p.measureText(s)
        }

        override fun onDraw(c: Canvas) {
            Holo.apply(prefs.theme)
            val style = prefs.iconStyle
            if (iconFilterColor != Holo.CYAN || iconFilterStyle != style) {
                iconFilterColor = Holo.CYAN
                iconFilterStyle = style
                iconFilter = when (style) {
                    "hud" -> PorterDuffColorFilter(Holo.CYAN, PorterDuff.Mode.SRC_IN)
                    "mono" -> ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0f) })
                    else -> null // oryginalne / kontur keep their own colours
                }
            }
            val w = width.toFloat()
            val h = height.toFloat()
            p.style = Paint.Style.FILL
            p.color = Holo.BG
            c.drawRect(0f, 0f, w, h, p)
            p.color = Holo.withAlpha(Holo.CYAN, 0x55)
            c.drawRect(0f, h - 1 * d, w, h, p)

            val m = 16 * d
            val centerGap = 46 * d // keep the camera punch-hole free
            // left: time + notification icons
            var x = m
            nowDate.time = System.currentTimeMillis()
            x += t(c, fmt.format(nowDate), x, 13f, Holo.WHITE, Paint.Align.LEFT, Fonts.display) + 10 * d
            val items = NotifService.items
            val icons = items.distinctBy { it.pkg }.mapNotNull { it.icon }
            ip.colorFilter = iconFilter
            val sz = 13 * d
            val limit = w / 2f - centerGap / 2f
            var shown = 0
            for (b: Bitmap in icons) {
                if (x + sz > limit - 18 * d) break
                dst.set(x, h / 2f - sz / 2f, x + sz, h / 2f + sz / 2f)
                c.drawBitmap(b, null, dst, ip)
                x += sz + 6 * d
                shown++
            }
            if (icons.size > shown && x < limit) t(c, "+${icons.size - shown}", x, 10f, Holo.CYAN, Paint.Align.LEFT, Fonts.display)

            // right: network + battery
            var rx = w - m
            val bat = if (battery >= 0) "$battery%" else "--"
            val batColor = when {
                battery in 0..15 && !charging -> Holo.WARN
                charging -> Holo.CYAN
                else -> Holo.WHITE
            }
            // battery glyph
            val bw = 20 * d
            val bh = 10 * d
            val by = h / 2f - bh / 2f
            p.style = Paint.Style.STROKE
            p.strokeWidth = 1.2f * d
            p.color = batColor
            c.drawRect(rx - bw, by, rx, by + bh, p)
            p.style = Paint.Style.FILL
            c.drawRect(rx - bw - 2.5f * d, by + bh * 0.3f, rx - bw, by + bh * 0.7f, p)
            val fillW = (bw - 3 * d) * (maxOf(0, battery) / 100f)
            c.drawRect(rx - 1.5f * d - fillW, by + 1.5f * d, rx - 1.5f * d, by + bh - 1.5f * d, p)
            rx -= bw + 8 * d
            rx -= t(c, bat + if (charging) " ⚡" else "", rx, 12f, batColor, Paint.Align.RIGHT, Fonts.display) + 10 * d
            if (rx > w / 2f + centerGap / 2f + 40 * d) t(c, network(), rx, 10f, Holo.SOFT, Paint.Align.RIGHT, Fonts.label)
        }
    }
}
