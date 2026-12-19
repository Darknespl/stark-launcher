package pl.darknespl.starkhud

import android.app.Activity
import android.content.Intent
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.view.Gravity
import android.view.MotionEvent
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

/**
 * Optional Stark screen shown only after Android's keyguard has already been
 * unlocked. It is a shell surface, not a security lock: PIN, pattern and
 * biometrics remain owned by Android and always come first.
 */
class StarkLockActivity : Activity() {

    private lateinit var clock: TextView
    private lateinit var date: TextView
    private lateinit var notifs: LinearLayout
    private var torchOn = false
    private var downY = 0f
    private val handler = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            render()
            handler.postDelayed(this, 20_000L)
        }
    }
    private val notifListener: () -> Unit = { renderNotifs() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Fonts.init(this)
        val prefs = Prefs(this)
        Holo.apply(prefs.theme)

        val scroll = ScrollView(this).apply { setBackgroundColor(Holo.BG) }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(22), dp(42), dp(22), dp(28))
        }
        scroll.addView(root)
        root.addView(Holo.label(this, "STARK HUD", 13f, Holo.SOFT, Fonts.display).apply {
            letterSpacing = 0.28f
            gravity = Gravity.CENTER
        })
        clock = Holo.label(this, "", 64f, Holo.WHITE, Fonts.display).apply { gravity = Gravity.CENTER }
        root.addView(clock)
        date = Holo.label(this, "", 15f, Holo.SOFT).apply { gravity = Gravity.CENTER }
        root.addView(date)
        root.addView(Holo.label(this, "Android odblokowany · to jest ekran Starka, nie zastępczy PIN", 11f, Holo.SOFT).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(8), 0, dp(18))
        })

        notifs = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(notifs, LinearLayout.LayoutParams(Holo.MATCH, Holo.WRAP))

        val row1 = buttonRow()
        row1.addView(actionButton("JARVIS") {
            startActivity(
                Intent(this, MainActivity::class.java)
                    .putExtra("jarvis_conversation", true)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            )
            finish()
        }, weightParams())
        row1.addView(actionButton("LATARKA") { toggleTorch() }, weightParams())
        row1.addView(actionButton("APARAT") {
            try {
                startActivity(Intent(MediaStore.ACTION_IMAGE_CAPTURE))
            } catch (_: Exception) {
            }
        }, weightParams())
        root.addView(row1)

        val row2 = buttonRow()
        row2.addView(actionButton("ALARMOWE / TELEFON") {
            // The system dialer owns emergency calling; Stark never intercepts it.
            try {
                startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:")))
            } catch (_: Exception) {
            }
        }, weightParams())
        row2.addView(actionButton("ODBLOKUJ STARKA") { finish() }, weightParams())
        root.addView(row2)

        root.addView(Holo.label(this, "Przesuń w górę, aby wejść do HUD-a", 12f, Holo.CYAN).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(28), 0, 0)
        })
        setContentView(scroll)
        NotifService.listen(notifListener)
        render()
    }

    override fun onResume() {
        super.onResume()
        handler.removeCallbacks(tick)
        handler.post(tick)
    }

    override fun onPause() {
        handler.removeCallbacks(tick)
        super.onPause()
    }

    override fun onDestroy() {
        NotifService.unlisten(notifListener)
        if (torchOn) toggleTorch()
        super.onDestroy()
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> downY = event.rawY
            MotionEvent.ACTION_UP -> {
                val dy = event.rawY - downY
                if (dy < -90f * resources.displayMetrics.density && abs(dy) > 60f) {
                    finish()
                    return true
                }
            }
        }
        return super.dispatchTouchEvent(event)
    }

    private fun buttonRow(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutParams = LinearLayout.LayoutParams(Holo.MATCH, Holo.WRAP).apply { topMargin = dp(10) }
    }

    private fun weightParams(): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(0, dp(58), 1f).apply {
            marginStart = dp(4)
            marginEnd = dp(4)
        }

    private fun actionButton(text: String, action: () -> Unit): TextView =
        Holo.label(this, text, 12f, Holo.CYAN, Fonts.display).apply {
            gravity = Gravity.CENTER
            background = Holo.frame(this@StarkLockActivity, 0x14)
            contentDescription = text
            setOnClickListener { action() }
        }

    private fun render() {
        val now = Date()
        clock.text = SimpleDateFormat("HH:mm", Locale.getDefault()).format(now)
        date.text = SimpleDateFormat("EEEE, d MMMM", Locale("pl", "PL")).format(now)
            .replaceFirstChar { it.uppercase() }
        renderNotifs()
    }

    private fun renderNotifs() {
        if (!::notifs.isInitialized) return
        notifs.removeAllViews()
        if (!NotifService.enabled(this)) {
            notifs.addView(card("Powiadomienia", "Włącz dostęp w panelu TYLKO STARK, aby widzieć je tutaj."))
            return
        }
        val items = NotifService.items
        if (items.isEmpty()) {
            notifs.addView(card("Powiadomienia", "Brak nowych powiadomień, sir."))
            return
        }
        for (item in items.take(5)) {
            val body = listOf(item.title, item.text).filter { it.isNotBlank() }.joinToString("\n")
            notifs.addView(card(item.app, body).apply {
                setOnClickListener {
                    NotifService.open(this@StarkLockActivity, item)
                    finish()
                }
            })
        }
        if (items.size > 5) {
            notifs.addView(Holo.label(this, "+ ${items.size - 5} więcej w panelu Starka", 12f, Holo.SOFT).apply {
                gravity = Gravity.CENTER
                setPadding(0, dp(6), 0, 0)
            })
        }
    }

    private fun card(title: String, body: String): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = Holo.frame(this@StarkLockActivity, 0x10)
        setPadding(dp(14), dp(10), dp(14), dp(10))
        layoutParams = LinearLayout.LayoutParams(Holo.MATCH, Holo.WRAP).apply { bottomMargin = dp(7) }
        addView(Holo.label(this@StarkLockActivity, title.uppercase(Locale("pl", "PL")), 11f, Holo.SOFT, Fonts.display))
        if (body.isNotBlank()) addView(Holo.label(this@StarkLockActivity, body, 14f, Holo.WHITE).apply {
            maxLines = 3
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(0, dp(3), 0, 0)
        })
    }

    private fun toggleTorch() {
        try {
            val cm = getSystemService(CAMERA_SERVICE) as CameraManager
            val id = cm.cameraIdList.firstOrNull {
                cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            } ?: return
            torchOn = !torchOn
            cm.setTorchMode(id, torchOn)
        } catch (_: Exception) {
            torchOn = false
        }
    }
}
