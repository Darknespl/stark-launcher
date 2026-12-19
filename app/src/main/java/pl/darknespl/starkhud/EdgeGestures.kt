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
 * Optional inward edge/bottom swipes over other apps, owned by AgentService.
 * Each zone has a user-selected action. The strips are narrow, opt-in and
 * disappear entirely in apps on the user's exception list.
 */
class EdgeGestures(
    private val svc: AccessibilityService,
    private val overlayVisible: () -> Boolean,
    private val foregroundPackage: () -> String = { "" }
) {
    private val wm = svc.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val main = Handler(Looper.getMainLooper())
    private val prefs = Prefs(svc)
    private val views = ArrayList<View>()
    private var attached = false
    private var started = false
    private var attachedSignature = ""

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
        val mode = prefs.tylkoStark || prefs.fullHud
        val allowed = TylkoStarkLogic.gesturesAllowed(
            modeEnabled = mode,
            gesturesEnabled = prefs.edgeGestures,
            foregroundPackage = foregroundPackage(),
            ownPackage = svc.packageName,
            exceptions = prefs.gestureExceptions
        )
        val want = started && allowed && overlayVisible()
        val signature = TylkoStarkLogic.GestureZone.values()
            .joinToString("|") { prefs.gestureAction(it).id }
        if (want && attached && signature != attachedSignature) detach()
        if (want) attach(signature) else detach()
    }

    private fun attach(signature: String) {
        if (attached) return
        val density = svc.resources.displayMetrics.density
        val strip = (14 * density).toInt().coerceAtLeast(1)
        val sideHeight = (svc.resources.displayMetrics.heightPixels * 0.55f).toInt().coerceAtLeast(strip)
        val bottomWidth = (svc.resources.displayMetrics.widthPixels * 0.46f).toInt().coerceAtLeast(strip)

        for (zone in TylkoStarkLogic.GestureZone.values()) {
            if (prefs.gestureAction(zone) == TylkoStarkLogic.GestureAction.NONE) continue
            val view = EdgeView(svc, zone)
            val params = when (zone) {
                TylkoStarkLogic.GestureZone.LEFT,
                TylkoStarkLogic.GestureZone.RIGHT -> WindowManager.LayoutParams(
                    strip,
                    sideHeight,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                        WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT
                ).apply {
                    gravity = (if (zone == TylkoStarkLogic.GestureZone.LEFT) Gravity.START else Gravity.END) or
                        Gravity.CENTER_VERTICAL
                }
                TylkoStarkLogic.GestureZone.BOTTOM -> WindowManager.LayoutParams(
                    bottomWidth,
                    strip,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                        WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT
                ).apply {
                    gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                }
            }
            if (Build.VERSION.SDK_INT >= 28) {
                params.layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
            try {
                wm.addView(view, params)
                views.add(view)
            } catch (_: Exception) {
            }
        }
        attached = views.isNotEmpty()
        attachedSignature = if (attached) signature else ""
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
        attachedSignature = ""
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

    private fun perform(action: TylkoStarkLogic.GestureAction) {
        when (action) {
            TylkoStarkLogic.GestureAction.DRAWER -> openPanel("drawer")
            TylkoStarkLogic.GestureAction.SHADE -> openPanel("shade")
            TylkoStarkLogic.GestureAction.HOME ->
                svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
            TylkoStarkLogic.GestureAction.BACK ->
                svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
            TylkoStarkLogic.GestureAction.RECENTS ->
                svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_RECENTS)
            TylkoStarkLogic.GestureAction.NOTIFICATIONS ->
                svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS)
            TylkoStarkLogic.GestureAction.QUICK_SETTINGS ->
                svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS)
            TylkoStarkLogic.GestureAction.LOCK -> {
                if (Build.VERSION.SDK_INT >= 28) {
                    svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN)
                }
            }
            TylkoStarkLogic.GestureAction.SCREENSHOT -> {
                if (Build.VERSION.SDK_INT >= 28) {
                    svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT)
                }
            }
            TylkoStarkLogic.GestureAction.POWER ->
                svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_POWER_DIALOG)
            TylkoStarkLogic.GestureAction.NONE -> Unit
        }
    }

    private inner class EdgeView(
        ctx: Context,
        private val zone: TylkoStarkLogic.GestureZone
    ) : View(ctx) {
        private val density = resources.displayMetrics.density
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private var downX = 0f
        private var downY = 0f
        private var fired = false

        init {
            Holo.apply(prefs.theme)
            val action = prefs.gestureAction(zone)
            contentDescription = "Gest Starka: ${zone.label.lowercase()}, akcja ${action.label}"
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
                    if (!fired && TylkoStarkLogic.gestureFires(
                            zone,
                            event.rawX - downX,
                            event.rawY - downY,
                            48f * density
                        )
                    ) {
                        fired = true
                        performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
                        perform(prefs.gestureAction(zone))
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
            val line = 2f * density
            when (zone) {
                TylkoStarkLogic.GestureZone.LEFT -> {
                    val top = height * 0.42f
                    canvas.drawRect(0f, top, line, height * 0.58f, paint)
                }
                TylkoStarkLogic.GestureZone.RIGHT -> {
                    val top = height * 0.42f
                    canvas.drawRect(width - line, top, width.toFloat(), height * 0.58f, paint)
                }
                TylkoStarkLogic.GestureZone.BOTTOM -> {
                    val left = width * 0.42f
                    canvas.drawRect(left, height - line, width * 0.58f, height.toFloat(), paint)
                }
            }
        }
    }
}
