package pl.darknespl.starkhud

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.util.Base64
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.lang.ref.WeakReference
import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * J.A.R.V.I.S. agent: performs a task the user asked for inside other apps
 * (reads the screen, asks Gemini for the next step, taps / types). Every sending,
 * buying, deleting or calling step needs the user's confirmation.
 */
class AgentService : AccessibilityService() {

    companion object {
        @Volatile
        private var instanceRef: WeakReference<AgentService>? = null

        var instance: AgentService?
            get() = instanceRef?.get()
            set(value) {
                instanceRef = value?.let { WeakReference(it) }
            }
        const val MAX_STEPS = 18
        private val RISKY = Regex(
            "wyślij|wyslij|send|kup|zapłać|zaplac|płacę|zamów|zamow|usuń|usun|delete|opublikuj|publish|post\\b|udostępnij|potwierdź|potwierdz|pay|buy|order|zadzwoń|zadzwon|call",
            RegexOption.IGNORE_CASE
        )
    }

    private val main = Handler(Looper.getMainLooper())
    @Volatile
    private var running = false
    @Volatile
    private var cancelled = false
    private var bar: View? = null
    private var barText: TextView? = null
    private var buttons: LinearLayout? = null
    private var latch: CountDownLatch? = null
    @Volatile
    private var approved = false
    private var voice: Voice? = null
    var starkBar: StarkBar? = null
        private set
    var edgeGestures: EdgeGestures? = null
        private set

    val busy: Boolean get() = running

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        try {
            Fonts.init(this)
        } catch (_: Exception) {
        }
        try {
            val bar = StarkBar(this).also { it.start() }
            starkBar = bar
            edgeGestures = EdgeGestures(this, { bar.overlayVisible() }, { bar.activePackage().ifBlank { rootInActiveWindow?.packageName?.toString().orEmpty() } }).also { it.start() }
        } catch (_: Exception) {
        }
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        starkBar?.evaluate()
        edgeGestures?.evaluate()
    }

    override fun onDestroy() {
        try {
            edgeGestures?.stop()
            starkBar?.stop()
        } catch (_: Exception) {
        }
        cancelled = true
        instance = null
        main.post { removeBar() }
        try {
            voice?.shutdown()
        } catch (_: Exception) {
        }
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event != null) {
            starkBar?.onEvent(event)
            edgeGestures?.onEvent()
        }
    }

    fun refreshOverlays() {
        starkBar?.evaluate()
        edgeGestures?.evaluate()
    }

    override fun onInterrupt() {}

    // ---------- public ----------

    fun run(goal: String, key: String, model: String) {
        if (running) return
        running = true
        cancelled = false
        main.post { showBar("Przyjąłem zadanie: $goal") }
        Thread { loop(goal, key, model) }.start()
    }

    fun cancel() {
        cancelled = true
        approved = false
        latch?.countDown()
    }


    data class VisibleScreen(val packageName: String, val text: String)

    /**
     * Reads only text already exposed through Android accessibility.
     * Password fields are skipped. The caller must redact and ask the user
     * before sending anything to Gemini.
     */
    fun visibleScreenText(): VisibleScreen {
        val root = rootInActiveWindow ?: return VisibleScreen("", "")
        val lines = LinkedHashSet<String>()
        fun walk(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || depth > 40 || lines.size >= 220) return
            if (!node.isVisibleToUser || node.isPassword) return
            val label = nodeLabel(node).replace(Regex("\\s+"), " ").trim()
            if (label.length >= 2) lines.add(label.take(500))
            for (i in 0 until node.childCount) walk(node.getChild(i), depth + 1)
        }
        walk(root, 0)
        return VisibleScreen(root.packageName?.toString().orEmpty(), lines.joinToString("\n"))
    }

    /**
     * Optional screenshot for screen understanding. Android 11+ only and
     * only when the accessibility service declares canTakeScreenshot.
     * Secure windows fail by design; that protection is not bypassed.
     */
    @SuppressLint("NewApi")
    fun takeScreenJpegBase64(callback: (String?, String?) -> Unit) {
        if (Build.VERSION.SDK_INT < 30) {
            callback(null, "Zrzut ekranu wymaga Androida 11 lub nowszego.")
            return
        }
        try {
            takeScreenshot(
                android.view.Display.DEFAULT_DISPLAY,
                mainExecutor,
                object : TakeScreenshotCallback {
                    override fun onSuccess(result: ScreenshotResult) {
                        Thread {
                            try {
                                val hardware = Bitmap.wrapHardwareBuffer(result.hardwareBuffer, result.colorSpace)
                                    ?: throw IllegalStateException("empty screenshot")
                                val copy = hardware.copy(Bitmap.Config.ARGB_8888, false)
                                hardware.recycle()
                                val scale = minOf(1f, 1024f / maxOf(copy.width, copy.height).toFloat())
                                val bmp = if (scale < 1f) {
                                    val m = Matrix().apply { postScale(scale, scale) }
                                    Bitmap.createBitmap(copy, 0, 0, copy.width, copy.height, m, true)
                                } else copy
                                val out = ByteArrayOutputStream()
                                bmp.compress(Bitmap.CompressFormat.JPEG, 72, out)
                                if (bmp !== copy) bmp.recycle()
                                copy.recycle()
                                val encoded = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
                                main.post { callback(encoded, null) }
                            } catch (e: Exception) {
                                main.post { callback(null, "Nie udało się przygotować zrzutu ekranu.") }
                            } finally {
                                try { result.hardwareBuffer.close() } catch (_: Exception) {}
                            }
                        }.start()
                    }

                    override fun onFailure(errorCode: Int) {
                        val msg = when (errorCode) {
                            ERROR_TAKE_SCREENSHOT_SECURE_WINDOW -> "Ta aplikacja blokuje zrzuty ekranu (okno zabezpieczone)."
                            ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT -> "Poczekaj chwilę przed kolejnym zrzutem ekranu."
                            ERROR_TAKE_SCREENSHOT_NO_ACCESSIBILITY_ACCESS -> "Agent nie ma dostępu do zrzutu ekranu. Włącz go ponownie w ułatwieniach dostępu."
                            else -> "Android odmówił zrzutu ekranu (kod $errorCode)."
                        }
                        callback(null, msg)
                    }
                }
            )
        } catch (_: Exception) {
            callback(null, "Nie udało się wykonać zrzutu ekranu.")
        }
    }

    // ---------- loop ----------

    private fun loop(goal: String, key: String, model: String) {
        val log = ArrayList<String>()
        var result = "Zadanie przerwane, sir."
        try {
            Thread.sleep(900)
            for (step in 1..MAX_STEPS) {
                if (cancelled) break
                val nodes = ArrayList<AccessibilityNodeInfo>()
                val screen = describeScreen(nodes)
                val prompt = buildString {
                    append("CEL UŻYTKOWNIKA: ").append(goal).append("\n")
                    append("KROK: ").append(step).append(" z ").append(MAX_STEPS).append("\n")
                    if (log.isNotEmpty()) append("DOTYCHCZASOWE KROKI:\n").append(log.takeLast(8).joinToString("\n")).append("\n")
                    append("EKRAN:\n").append(screen)
                }
                val raw = JarvisAI.askCloud(key, model, SYSTEM, emptyList(), prompt, 1200, true)
                val js = parseJson(raw) ?: run {
                    log.add("$step. (niezrozumiała odpowiedź modelu)")
                    null
                } ?: continue
                val action = js.optString("action").lowercase(Locale.ROOT)
                val say = js.optString("say").ifBlank { action }
                val id = js.optInt("id", -1)
                val text = js.optString("text")
                val node = nodes.getOrNull(id)
                status("Krok $step: $say")
                if (action == "done") {
                    result = say
                    break
                }
                if (action == "fail") {
                    result = "Nie dałem rady: $say"
                    break
                }
                val label = node?.let { nodeLabel(it) } ?: ""
                val risky = js.optBoolean("sensitive", false) ||
                    (action == "click" && RISKY.containsMatchIn(label))
                if (risky) {
                    if (!confirm("$say\n„${label.take(40)}”")) {
                        result = "Anulowano na twoje polecenie, sir."
                        break
                    }
                }
                val ok = execute(action, node, text, js.optString("app"))
                log.add("$step. $action ${if (id >= 0) "[$id]" else ""} ${label.take(40)} ${if (text.isNotEmpty()) "„${text.take(40)}”" else ""} → ${if (ok) "OK" else "NIE UDAŁO SIĘ"}")
                Thread.sleep(if (action == "open_app") 2200 else 1300)
                if (step == MAX_STEPS) result = "Przekroczyłem limit kroków, sir. Dokończ proszę ręcznie."
            }
        } catch (e: Exception) {
            result = "Błąd agenta: " + (e.message ?: e.javaClass.simpleName).take(100)
        }
        if (cancelled && result.startsWith("Zadanie")) result = "Zatrzymałem agenta, sir."
        val r = result
        main.post {
            status(r)
            hideButtons()
            speak(r)
            main.postDelayed({ removeBar() }, 4500)
        }
        try {
            Journal.add(this, "J", "Agent: $r")
        } catch (_: Exception) {
        }
        running = false
    }

    private val SYSTEM = """
Jesteś J.A.R.V.I.S. i obsługujesz telefon z Androidem w imieniu użytkownika (przez ułatwienia dostępu).
W każdej turze dostajesz cel, poprzednie kroki i aktualny ekran jako listę elementów z numerami [id].
Odpowiedz WYŁĄCZNIE jednym obiektem JSON:
{"say": "krótki status po polsku, max 8 słów", "action": "open_app|click|type|scroll_down|scroll_up|back|home|wait|done|fail", "id": numer elementu (dla click/type/scroll), "text": "tekst do wpisania (dla type)", "app": "nazwa aplikacji (dla open_app)", "sensitive": true/false}
Zasady:
- Jeśli potrzebna aplikacja nie jest otwarta, zacznij od open_app.
- Aby wpisać tekst, użyj type na polu edytowalnym (edit). Pisz po polsku, naturalnie, tak jak napisałby użytkownik.
- sensitive=true dla akcji, która wysyła wiadomość, publikuje, kupuje, płaci, usuwa, dzwoni lub zmienia ustawienia konta.
- Gdy cel jest osiągnięty, action=done, a say to krótkie podsumowanie po polsku (np. "Wysłałem wiadomość do Kacpra.").
- Jeśli cel jest niemożliwy (np. brak aplikacji, wymagane logowanie), action=fail i powód w say.
- Nigdy nie wpisuj haseł, kodów ani danych kart płatniczych. Nie rób nic poza celem użytkownika.
- Nie powtarzaj w kółko tej samej nieudanej akcji – spróbuj inaczej (przewiń, wróć, wybierz inny element).
""".trimIndent()

    private fun parseJson(raw: String): JSONObject? {
        val a = raw.indexOf('{')
        val b = raw.lastIndexOf('}')
        if (a < 0 || b <= a) return null
        return try {
            JSONObject(raw.substring(a, b + 1))
        } catch (_: Exception) {
            null
        }
    }

    // ---------- screen ----------

    private fun nodeLabel(n: AccessibilityNodeInfo): String {
        val t = n.text?.toString()?.trim().orEmpty()
        val d = n.contentDescription?.toString()?.trim().orEmpty()
        val h = if (android.os.Build.VERSION.SDK_INT >= 26) n.hintText?.toString()?.trim().orEmpty() else ""
        return listOf(t, d, h).filter { it.isNotEmpty() }.distinct().joinToString(" / ")
    }

    private fun describeScreen(out: MutableList<AccessibilityNodeInfo>): String {
        val root = rootInActiveWindow ?: return "(brak dostępu do ekranu – może trwa ładowanie)"
        val sb = StringBuilder()
        sb.append("aplikacja: ").append(root.packageName ?: "?").append("\n")
        val r = Rect()
        fun walk(n: AccessibilityNodeInfo?, depth: Int) {
            if (n == null || depth > 40 || out.size >= 160) return
            if (!n.isVisibleToUser) return
            val label = nodeLabel(n)
            val kinds = ArrayList<String>()
            if (n.isEditable) kinds.add("edit")
            if (n.isClickable) kinds.add("click")
            if (n.isScrollable) kinds.add("scroll")
            if (n.isCheckable) kinds.add(if (n.isChecked) "zaznaczone" else "niezaznaczone")
            if (n.isPassword) kinds.add("HASŁO")
            if (label.isNotEmpty() || kinds.isNotEmpty()) {
                n.getBoundsInScreen(r)
                if (r.width() > 2 && r.height() > 2) {
                    val id = out.size
                    out.add(n)
                    val cls = n.className?.toString()?.substringAfterLast('.') ?: ""
                    sb.append('[').append(id).append("] ").append(cls)
                    if (label.isNotEmpty()) sb.append(" \"").append(label.take(80)).append('"')
                    if (kinds.isNotEmpty()) sb.append(" (").append(kinds.joinToString(",")).append(')')
                    sb.append(" y=").append(r.centerY()).append('\n')
                }
            }
            for (i in 0 until n.childCount) walk(n.getChild(i), depth + 1)
        }
        walk(root, 0)
        if (sb.length > 9000) sb.setLength(9000)
        return sb.toString()
    }

    // ---------- actions ----------

    private fun clickableParent(n: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var c: AccessibilityNodeInfo? = n
        var k = 0
        while (c != null && k < 6) {
            if (c.isClickable) return c
            c = c.parent
            k++
        }
        return null
    }

    private fun tap(n: AccessibilityNodeInfo): Boolean {
        val r = Rect()
        n.getBoundsInScreen(r)
        if (r.isEmpty) return false
        val p = Path().apply { moveTo(r.exactCenterX(), r.exactCenterY()) }
        val g = GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(p, 0, 60)).build()
        return dispatchGesture(g, null, null)
    }

    private fun execute(action: String, node: AccessibilityNodeInfo?, text: String, app: String): Boolean {
        return try {
            when (action) {
                "click" -> {
                    val n = node ?: return false
                    val c = clickableParent(n)
                    (c?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true) || tap(n)
                }
                "type" -> {
                    val n = node ?: return false
                    if (n.isPassword) return false
                    n.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                    val b = Bundle()
                    b.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
                    n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b)
                }
                "scroll_down", "scroll_up" -> {
                    val fwd = action == "scroll_down"
                    val target = node?.let { n ->
                        var c: AccessibilityNodeInfo? = n
                        while (c != null && !c.isScrollable) c = c.parent
                        c
                    } ?: findScrollable(rootInActiveWindow)
                    target?.performAction(if (fwd) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD) == true
                }
                "back" -> performGlobalAction(GLOBAL_ACTION_BACK)
                "home" -> performGlobalAction(GLOBAL_ACTION_HOME)
                "open_app" -> openApp(app)
                "wait" -> true
                else -> false
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun findScrollable(n: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (n == null) return null
        if (n.isScrollable && n.isVisibleToUser) return n
        for (i in 0 until n.childCount) findScrollable(n.getChild(i))?.let { return it }
        return null
    }

    private fun simplify(s: String): String =
        Normalizer.normalize(s.lowercase(Locale.ROOT).replace("ł", "l"), Normalizer.Form.NFD).replace(Regex("\\p{M}"), "").trim()

    private fun openApp(name: String): Boolean {
        val q = simplify(name)
        if (q.isEmpty()) return false
        val pm = packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        @Suppress("DEPRECATION")
        val list = pm.queryIntentActivities(intent, 0)
        val best = list.firstOrNull { simplify(it.loadLabel(pm).toString()) == q }
            ?: list.firstOrNull { simplify(it.loadLabel(pm).toString()).startsWith(q) }
            ?: list.firstOrNull { simplify(it.loadLabel(pm).toString()).contains(q) }
            ?: list.firstOrNull { it.activityInfo.packageName.contains(q.replace(" ", "")) }
            ?: return false
        val launch = pm.getLaunchIntentForPackage(best.activityInfo.packageName) ?: return false
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        startActivity(launch)
        return true
    }

    // ---------- confirmation ----------

    private fun confirm(question: String): Boolean {
        val l = CountDownLatch(1)
        latch = l
        approved = false
        main.post {
            status("POTWIERDŹ: $question")
            showButtons()
            speak("Potwierdzasz, sir?")
        }
        val answered = l.await(90, TimeUnit.SECONDS)
        main.post { hideButtons() }
        return answered && approved && !cancelled
    }

    // ---------- overlay ----------

    private fun speak(s: String) {
        try {
            val fresh = voice == null
            if (fresh) voice = Voice(this, Prefs(this))
            main.postDelayed({ voice?.speak(s) }, if (fresh) 1500L else 50L)
        } catch (_: Exception) {
        }
    }

    private fun d(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()

    private fun btn(text: String, color: Int, onClick: () -> Unit): TextView = TextView(this).apply {
        this.text = text
        setTextColor(color)
        textSize = 15f
        typeface = Fonts.display
        setPadding(d(18), d(10), d(18), d(10))
        background = android.graphics.drawable.GradientDrawable().apply {
            setStroke(d(1), color)
            cornerRadius = d(4).toFloat()
        }
        setOnClickListener { onClick() }
    }

    private fun showBar(msg: String) {
        if (bar != null) {
            status(msg)
            return
        }
        try {
            Holo.apply(Prefs(this).theme)
            val root = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(d(16), d(36), d(16), d(12))
                background = android.graphics.drawable.GradientDrawable().apply {
                    setColor(Holo.withAlpha(Holo.BG, 0xEE))
                    setStroke(d(1), Holo.CYAN)
                }
            }
            val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            head.addView(TextView(this).apply {
                text = "J.A.R.V.I.S.  //  AGENT"
                setTextColor(Holo.CYAN)
                textSize = 12f
                typeface = Fonts.display
                letterSpacing = 0.15f
            }, LinearLayout.LayoutParams(0, -2, 1f))
            head.addView(btn("STOP", Holo.WARN) { cancel() })
            root.addView(head)
            val t = TextView(this).apply {
                setTextColor(Color.WHITE)
                textSize = 14f
                typeface = Fonts.label
                setPadding(0, d(8), 0, 0)
                text = msg
            }
            root.addView(t)
            val bs = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.END
                visibility = View.GONE
                setPadding(0, d(10), 0, 0)
            }
            bs.addView(btn("ANULUJ", Holo.WARN) {
                approved = false
                latch?.countDown()
            })
            bs.addView(View(this), LinearLayout.LayoutParams(d(12), 1))
            bs.addView(btn("TAK, WYKONAJ", Holo.CYAN) {
                approved = true
                latch?.countDown()
            })
            root.addView(bs)
            val lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply { gravity = Gravity.TOP }
            (getSystemService(WINDOW_SERVICE) as WindowManager).addView(root, lp)
            bar = root
            barText = t
            buttons = bs
        } catch (_: Exception) {
        }
    }

    private fun status(msg: String) {
        main.post { barText?.text = msg }
    }

    private fun showButtons() {
        buttons?.visibility = View.VISIBLE
    }

    private fun hideButtons() {
        buttons?.visibility = View.GONE
    }

    private fun removeBar() {
        val b = bar ?: return
        try {
            (getSystemService(WINDOW_SERVICE) as WindowManager).removeView(b)
        } catch (_: Exception) {
        }
        bar = null
        barText = null
        buttons = null
    }
}
