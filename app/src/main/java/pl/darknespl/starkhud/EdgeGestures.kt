package pl.darknespl.starkhud

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager

/**
 * Optional inward edge swipes over other apps, owned by AgentService.
 * Left edge opens the app drawer; right edge opens the Stark control panel.
 * The strips are narrow and opt-in because they necessarily receive touches
 * that would otherwise reach the foreground app at the screen edge.
 */
class EdgeGestures(
    private val svc: AccessibilityService,
    private val overlayVisible: () -> Boolean
) {
    private val wm = svc.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val main = Handler(Looper.getMainLooper())
    private val prefs = Prefs(svc)
    private val views = ArrayList<View>()
    private var attached = false
    private var started = false

    private val tick = object : Runnable {
        override fun run() {
            evaluate()
            main.postDelayed(this, 2500L)
        }
    }

    fun start() {
        if (started) return
        started = true
        main.post(tick)
        evaluate()
    }

    fun stop() {
        started = false
        main.removeCallbacks(tick)
        detach()
    }

    fun onEvent() {
        main.removeCallbacks(evalRunnable)
        main.postDelayed(evalRunnable, 120L)
    }

    private val evalRunnable = Runnable { evaluate() }

    fun evaluate() {
        val want = started && prefs.fullHud && prefs.edgeGestures && overlayVisible()
        if (want) attach() else detach()
    }

    private fun attach() {
        if (attached) return
        val density = svc.resources.displayMetrics.density
        val width = (14 * density).toInt().coerceAtLeast(1)
        val height = (svc.resources.displayMetrics.heightPixels * 0.55f).toInt().coerceAtLeast(width)
        for (side in listOf("left", "right")) {
            val view = EdgeView(svc, side)
            val params = WindowManager.LayoutParams(
                width,
                height,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = (if (side == "left") Gravity.START else Gravity.END) or Gravity.CENTER_VERTICAL
                if (Build.VERSION.SDK_INT >= 28) {
                    layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
            }
            try {
                wm.addView(view, params)
                views.add(view)
            } catch (_: Exception) {
            }
        }
        attached = views.isNotEmpty()
        if (!attached) views.clear()
    }

    private fun detach() {
        for (view in views) {
            try {
                wm.removeView(view)
            } catch (_: Exception) {
            }
        }
        views.clear()
        attached = false
    }

    private fun openPanel(panel: String) {
        val intent = Intent(svc, MainActivity::class.java)
            .putExtra("open_panel", panel)
            .addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            )
        try {
            svc.startActivity(intent)
        } catch (_: Exception) {
        }
    }

    private inner class EdgeView(ctx: Context, private val side: String) : View(ctx) {
        private val density = resources.displayMetrics.density
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private var downX = 0f
        private var downY = 0f
        private var fired = false

        init {
            Holo.apply(prefs.theme)
            contentDescription = if (side == "left") {
                "Gest krawędziowy Stark HUD: przesuń w prawo, aby otworzyć aplikacje"
            } else {
                "Gest krawędziowy Stark HUD: przesuń w lewo, aby otworzyć panel kontrolny"
            }
            isClickable = true
        }

        override fun performClick(): Boolean {
            super.performClick()
            return true
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    downY = event.rawY
                    fired = false
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!fired) {
                        val panel = PackageLogic.edgeGesture(
                            side,
                            event.rawX - downX,
                            event.rawY - downY,
                            48f * density
                        )
                        if (panel != null) {
                            fired = true
                            performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
                            openPanel(panel)
                        }
                    }
                }
                MotionEvent.ACTION_UP -> if (!fired) performClick()
            }
            return true
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            Holo.apply(prefs.theme)
            paint.color = Holo.withAlpha(Holo.CYAN, 0x38)
            val lineWidth = 2f * density
            val x = if (side == "left") 0f else width - lineWidth
            val top = height * 0.42f
            val bottom = height * 0.58f
            canvas.drawRect(x, top, x + lineWidth, bottom, paint)
        }
    }
}
