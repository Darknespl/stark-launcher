package pl.darknespl.starkhud

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.widget.TextView

class Theme(
    val id: String,
    val name: String,
    val accent: Int,
    val soft: Int,
    val dim: Int,
    val line: Int,
    val white: Int,
    val bg: Int
)

object Holo {
    val THEMES = listOf(
        Theme("jarvis", "J.A.R.V.I.S.", 0xFF00E5FF.toInt(), 0xFF7FEFFF.toInt(), 0xFF0B3A44.toInt(), 0xFF0B5562.toInt(), 0xFFE6FCFF.toInt(), 0xFF03070B.toInt()),
        Theme("mark42", "MARK 42", 0xFFFFB300.toInt(), 0xFFFFD27F.toInt(), 0xFF3D1A08.toInt(), 0xFF6E2A10.toInt(), 0xFFFFF3E0.toInt(), 0xFF0A0403.toInt()),
        Theme("warmachine", "WAR MACHINE", 0xFFB0C4D0.toInt(), 0xFFD5E1E8.toInt(), 0xFF22303A.toInt(), 0xFF3A4C58.toInt(), 0xFFF2F6F8.toInt(), 0xFF05080A.toInt()),
        Theme("stealth", "STEALTH", 0xFFE8E8E8.toInt(), 0xFF9E9E9E.toInt(), 0xFF262626.toInt(), 0xFF3A3A3A.toInt(), 0xFFFFFFFF.toInt(), 0xFF050505.toInt()),
        Theme("hulkbuster", "HULKBUSTER", 0xFFFF5722.toInt(), 0xFFFFAB91.toInt(), 0xFF3E1408.toInt(), 0xFF6E2A10.toInt(), 0xFFFFF3E0.toInt(), 0xFF0D0300.toInt()),
        Theme("mark3", "MARK III", 0xFFFFD54F.toInt(), 0xFFFFECB3.toInt(), 0xFF4A0E0E.toInt(), 0xFF7F1D1D.toInt(), 0xFFFFF8E1.toInt(), 0xFF0D0202.toInt()),
        Theme("friday", "F.R.I.D.A.Y.", 0xFF69F0AE.toInt(), 0xFFB9F6CA.toInt(), 0xFF0B3524.toInt(), 0xFF14532D.toInt(), 0xFFE8FFF3.toInt(), 0xFF020A06.toInt())
    )

    var theme: Theme = THEMES[0]
        private set

    var CYAN = THEMES[0].accent
    var SOFT = THEMES[0].soft
    var DIM = THEMES[0].dim
    var LINE = THEMES[0].line
    var WHITE = THEMES[0].white
    var BG = THEMES[0].bg
    var PANEL = withAlpha(THEMES[0].bg, 0xF5)
    val WARN = 0xFFFF5252.toInt()
    val AMBER = 0xFFFFB300.toInt()
    const val MATCH = -1
    const val WRAP = -2

    fun apply(id: String) {
        val t = THEMES.firstOrNull { it.id == id } ?: THEMES[0]
        theme = t
        CYAN = t.accent
        SOFT = t.soft
        DIM = t.dim
        LINE = t.line
        WHITE = t.white
        BG = t.bg
        PANEL = withAlpha(t.bg, 0xF5)
    }

    fun withAlpha(c: Int, a: Int): Int = (c and 0x00FFFFFF) or ((a and 0xFF) shl 24)

    fun frame(ctx: Context, fillAlpha: Int = 0x14, stroke: Int = LINE): GradientDrawable =
        GradientDrawable().apply {
            setColor(withAlpha(CYAN, fillAlpha))
            setStroke(ctx.dp(1), stroke)
            cornerRadius = 6f * ctx.resources.displayMetrics.density
        }

    fun dock(ctx: Context, radius: Float = 14f, stroke: Int = LINE): GradientDrawable =
        GradientDrawable().apply {
            setColor(withAlpha(BG, 0xE6))
            setStroke(ctx.dp(1), stroke)
            cornerRadius = radius * ctx.resources.displayMetrics.density
        }

    fun label(ctx: Context, text: String, sp: Float, color: Int = CYAN, face: Typeface = Fonts.label): TextView =
        TextView(ctx).apply {
            this.text = text
            setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
            setTextColor(color)
            typeface = face
        }
}

fun android.app.Activity.applyStatusBar(hide: Boolean) {
    applySystemBars(fullHud = false, hideStatusBar = hide)
}

/**
 * Full-HUD mode hides both system bars inside Stark HUD. A swipe from an edge
 * still reveals them transiently, which is the built-in escape route back to
 * Android. Outside full-HUD mode only the previous status-bar preference applies.
 */
fun android.app.Activity.applySystemBars(fullHud: Boolean, hideStatusBar: Boolean) {
    if (android.os.Build.VERSION.SDK_INT >= 28) {
        val attrs = window.attributes
        attrs.layoutInDisplayCutoutMode = if (fullHud) {
            android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        } else {
            android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT
        }
        window.attributes = attrs
    }
    if (android.os.Build.VERSION.SDK_INT >= 30) {
        val c = window.insetsController ?: return
        c.systemBarsBehavior = android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        when {
            fullHud -> c.hide(
                android.view.WindowInsets.Type.statusBars() or
                    android.view.WindowInsets.Type.navigationBars()
            )
            hideStatusBar -> {
                c.hide(android.view.WindowInsets.Type.statusBars())
                c.show(android.view.WindowInsets.Type.navigationBars())
            }
            else -> c.show(
                android.view.WindowInsets.Type.statusBars() or
                    android.view.WindowInsets.Type.navigationBars()
            )
        }
    } else {
        @Suppress("DEPRECATION")
        val flags = android.view.View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
            android.view.View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
            android.view.View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = when {
            fullHud -> flags or
                android.view.View.SYSTEM_UI_FLAG_FULLSCREEN or
                android.view.View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                android.view.View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            hideStatusBar -> flags or android.view.View.SYSTEM_UI_FLAG_FULLSCREEN
            else -> android.view.View.SYSTEM_UI_FLAG_LAYOUT_STABLE
        }
        @Suppress("DEPRECATION")
        if (fullHud || hideStatusBar) {
            window.addFlags(android.view.WindowManager.LayoutParams.FLAG_FULLSCREEN)
        } else {
            window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_FULLSCREEN)
        }
    }
}

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()
