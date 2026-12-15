package pl.darknespl.starkhud

import android.Manifest
import android.animation.ObjectAnimator
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.ContactsContract
import android.speech.RecognizerIntent
import android.telephony.SmsManager
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import android.graphics.RectF
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.speech.RecognitionListener
import android.speech.SpeechRecognizer
import androidx.activity.result.contract.ActivityResultContracts
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/** Stark style SMS terminal: conversations as holograms, J.A.R.V.I.S. reads, summarises and suggests replies. */
class CommsActivity : ComponentActivity(), SensorEventListener {

    companion object {
        const val REQ_PERMS = 61
        private const val INBOX = 1
    }

    class Msg(val id: Long, val thread: Long, val address: String, val body: String, val date: Long, val incoming: Boolean, val read: Boolean)
    class Chan(val id: Long, val address: String, val last: Msg, val unread: Int)
    class Who(val name: String, val photo: Bitmap?)

    private lateinit var prefs: Prefs
    private lateinit var voice: Voice
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private val who = java.util.concurrent.ConcurrentHashMap<String, Who>()
    private val pl = Locale("pl", "PL")

    private lateinit var root: FrameLayout
    private lateinit var body: FrameLayout
    private lateinit var title: TextView
    private lateinit var subtitle: TextView
    private lateinit var banner: TextView

    // chat state
    private var openThread: Long = -1
    private var openAddress = ""
    private var chatList: LinearLayout? = null
    private var chatScroll: ScrollView? = null
    private var input: EditText? = null
    private var suggestRow: LinearLayout? = null
    private var messages: List<Msg> = emptyList()
    private var lastMaxId = -1L
    private val seen = HashSet<Long>()
    private var firstRender = true
    private var inputBar: View? = null
    private var wave: CommsFx.Wave? = null
    private var recognizer: SpeechRecognizer? = null
    private var sm: SensorManager? = null
    private var tiltX = 0f
    private var tiltY = 0f
    private var overlay: View? = null

    private val observer = object : ContentObserver(main) {
        override fun onChange(selfChange: Boolean) {
            main.removeCallbacks(reload)
            main.postDelayed(reload, 600)
        }
    }
    private val reload = Runnable { refresh(true) }

    private val speech = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val t = r.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (!t.isNullOrBlank()) input?.setText(t)
    }

    private val pickContact = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val uri = r.data?.data ?: return@registerForActivityResult
        try {
            contentResolver.query(uri, arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER), null, null, null)?.use { c ->
                if (c.moveToFirst()) openChat(-1, c.getString(0) ?: "")
            }
        } catch (_: Exception) {
        }
    }

    // ---------------------------------------------------------------- lifecycle

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Fonts.init(this)
        prefs = Prefs(this)
        Holo.apply(prefs.theme)
        window.statusBarColor = Holo.BG
        window.navigationBarColor = Holo.BG
        applyStatusBar(prefs.hideStatusBar)
        voice = Voice(this, prefs)

        root = FrameLayout(this).apply { setBackgroundColor(Holo.BG) }
        root.addView(GridBg(this), FrameLayout.LayoutParams(Holo.MATCH, Holo.MATCH))
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(if (prefs.hideStatusBar) 20 else 36), dp(16), dp(8))
        }
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        subtitle = Holo.label(this, "ŁĄCZNOŚĆ  //  TERMINAL SMS", 10f, Holo.SOFT).apply { letterSpacing = 0.2f }
        title = Holo.label(this, "TRANSMISJE", 24f, Holo.WHITE, Fonts.display)
        texts.addView(subtitle)
        texts.addView(title)
        head.addView(texts, LinearLayout.LayoutParams(0, Holo.WRAP, 1f))
        head.addView(Holo.label(this, "[ X ]", 16f).apply {
            setPadding(dp(12), dp(10), dp(4), dp(10))
            setOnClickListener { onBackPressedCompat() }
        })
        col.addView(head)
        col.addView(View(this).apply { setBackgroundColor(Holo.LINE) }, LinearLayout.LayoutParams(Holo.MATCH, dp(1)).apply { topMargin = dp(10); bottomMargin = dp(6) })
        body = FrameLayout(this)
        col.addView(body, LinearLayout.LayoutParams(Holo.MATCH, 0, 1f))
        root.addView(col, FrameLayout.LayoutParams(Holo.MATCH, Holo.MATCH))

        banner = Holo.label(this, "", 13f, Holo.BG, Fonts.display).apply {
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(10), dp(12), dp(10))
            letterSpacing = 0.15f
            background = GradientDrawable().apply { setColor(Holo.CYAN); cornerRadius = dp(4).toFloat() }
            visibility = View.GONE
        }
        root.addView(CommsFx.ScanFx(this), FrameLayout.LayoutParams(Holo.MATCH, Holo.MATCH))
        root.addView(banner, FrameLayout.LayoutParams(Holo.MATCH, Holo.WRAP, Gravity.TOP).apply { setMargins(dp(24), dp(14), dp(24), 0) })
        setContentView(root)
        CommsFx.glow(title)
        title.setOnClickListener { if (openAddress.isNotEmpty()) showDossier() }
        body.cameraDistance = 9000 * resources.displayMetrics.density
        sm = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        CommsFx.open(prefs)

        onBackPressedDispatcher.addCallback(this, object : androidx.activity.OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = onBackPressedCompat()
        })

        val need = listOf(Manifest.permission.READ_SMS, Manifest.permission.SEND_SMS, Manifest.permission.READ_CONTACTS)
            .filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (need.isEmpty()) start() else {
            showInfo("Jarvis potrzebuje dostępu do SMS-ów i kontaktów, aby otworzyć terminal łączności.")
            requestPermissions(need.toTypedArray(), REQ_PERMS)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQ_PERMS) return
        if (checkSelfPermission(Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED) start()
        else showInfo("Bez dostępu do SMS-ów terminal nie zadziała, sir. Możesz go nadać w ustawieniach aplikacji.")
    }

    private fun start() {
        try {
            contentResolver.registerContentObserver(Uri.parse("content://sms"), true, observer)
        } catch (_: Exception) {
        }
        val target = intent.getStringExtra("address")
        if (!target.isNullOrBlank()) openChat(-1, target) else showThreads()
    }

    override fun onResume() {
        super.onResume()
        val s = sm ?: return
        (s.getDefaultSensor(Sensor.TYPE_GRAVITY) ?: s.getDefaultSensor(Sensor.TYPE_ACCELEROMETER))?.let {
            s.registerListener(this, it, SensorManager.SENSOR_DELAY_UI)
        }
    }

    override fun onPause() {
        super.onPause()
        sm?.unregisterListener(this)
        stopDictation()
    }

    override fun onSensorChanged(e: SensorEvent) {
        tiltX += (e.values[0] - tiltX) * 0.08f
        tiltY += (e.values[1] - 6.5f - tiltY) * 0.08f
        body.rotationY = (-tiltX * 0.55f).coerceIn(-5f, 5f)
        body.rotationX = (tiltY * 0.45f).coerceIn(-4f, 4f)
        body.translationX = (-tiltX * 1.2f * resources.displayMetrics.density).coerceIn(-12f * resources.displayMetrics.density, 12f * resources.displayMetrics.density)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    /** Runs on the worker thread unless the screen is already closing (avoids RejectedExecutionException). */
    private fun bg(block: () -> Unit) {
        if (isDestroyed || io.isShutdown) return
        try {
            io.execute {
                try {
                    block()
                } catch (_: Exception) {
                }
            }
        } catch (_: Exception) {
        }
    }

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        try {
            recognizer?.destroy()
        } catch (_: Exception) {
        }
        try {
            contentResolver.unregisterContentObserver(observer)
        } catch (_: Exception) {
        }
        scope.cancel()
        io.shutdown()
        voice.shutdown()
        super.onDestroy()
    }

    private fun onBackPressedCompat() {
        if (overlay != null) {
            closeOverlay()
            if (chatList == null) {
                openAddress = ""
                openThread = -1
            }
            return
        }
        if (openThread != -1L || openAddress.isNotEmpty()) {
            openThread = -1
            openAddress = ""
            showThreads()
        } else finish()
    }

    // ---------------------------------------------------------------- data

    private fun loadAll(limit: Int, selection: String? = null, args: Array<String>? = null, asc: Boolean = false): List<Msg> {
        val out = ArrayList<Msg>()
        try {
            contentResolver.query(
                Uri.parse("content://sms"),
                arrayOf("_id", "thread_id", "address", "body", "date", "type", "read"),
                selection, args, "date " + (if (asc) "ASC" else "DESC")
            )?.use { c ->
                while (c.moveToNext() && out.size < limit) {
                    val type = c.getInt(5)
                    if (type != 1 && type != 2) continue // inbox / sent only
                    out.add(Msg(c.getLong(0), c.getLong(1), c.getString(2) ?: "", c.getString(3) ?: "", c.getLong(4), type == INBOX, c.getInt(6) == 1))
                }
            }
        } catch (_: Exception) {
        }
        return out
    }

    private fun threads(): List<Chan> {
        val all = loadAll(3000)
        val map = LinkedHashMap<Long, MutableList<Msg>>()
        for (m in all) map.getOrPut(m.thread) { ArrayList() }.add(m)
        return map.map { (id, list) -> Chan(id, list.first().address, list.first(), list.count { it.incoming && !it.read }) }
    }

    private fun resolve(address: String): Who {
        who[address]?.let { return it }
        var name = address
        var photo: Bitmap? = null
        try {
            val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(address))
            contentResolver.query(uri, arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME, ContactsContract.PhoneLookup.PHOTO_THUMBNAIL_URI), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    name = c.getString(0) ?: address
                    c.getString(1)?.let { p ->
                        contentResolver.openInputStream(Uri.parse(p))?.use { photo = BitmapFactory.decodeStream(it) }
                    }
                }
            }
        } catch (_: Exception) {
        }
        return Who(name, photo).also { who[address] = it }
    }

    private fun time(t: Long): String {
        val now = Calendar.getInstance()
        val c = Calendar.getInstance().apply { timeInMillis = t }
        return when {
            now.get(Calendar.YEAR) == c.get(Calendar.YEAR) && now.get(Calendar.DAY_OF_YEAR) == c.get(Calendar.DAY_OF_YEAR) ->
                SimpleDateFormat("HH:mm", pl).format(Date(t))
            now.get(Calendar.YEAR) == c.get(Calendar.YEAR) && now.get(Calendar.DAY_OF_YEAR) - c.get(Calendar.DAY_OF_YEAR) == 1 -> "wczoraj"
            else -> SimpleDateFormat("d MMM", pl).format(Date(t))
        }
    }

    private fun refresh(fromObserver: Boolean) {
        bg {
            val newest = loadAll(1).firstOrNull()
            main.post {
                if (newest != null && fromObserver && lastMaxId >= 0 && newest.id > lastMaxId && newest.incoming) {
                    showIncoming(newest)
                }
                if (newest != null) lastMaxId = maxOf(lastMaxId, newest.id)
                if (openThread != -1L || openAddress.isNotEmpty()) loadChat() else showThreads()
            }
        }
    }

    // ---------------------------------------------------------------- UI: list

    private fun showInfo(msg: String) {
        body.removeAllViews()
        body.addView(Holo.label(this, msg, 15f, Holo.SOFT).apply { setPadding(dp(8), dp(24), dp(8), 0) })
    }

    private fun showThreads() {
        title.text = "TRANSMISJE"
        subtitle.text = "ŁĄCZNOŚĆ  //  TERMINAL SMS"
        chatList = null
        input = null
        bg {
            val ts = threads()
            for (t in ts.take(60)) resolve(t.address)
            if (lastMaxId < 0) lastMaxId = ts.maxOfOrNull { it.last.id } ?: 0L
            main.post { renderThreads(ts) }
        }
    }

    private fun renderThreads(ts: List<Chan>) {
        if (openThread != -1L || openAddress.isNotEmpty()) return
        body.removeAllViews()
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(Holo.label(this, "[ + NOWA TRANSMISJA ]", 14f).apply {
            setPadding(dp(4), dp(10), dp(4), dp(14))
            setOnClickListener { newMessage() }
        })
        val unreadTotal = ts.sumOf { it.unread }
        subtitle.text = "ŁĄCZNOŚĆ  //  ${ts.size} KANAŁÓW" + if (unreadTotal > 0) "  //  $unreadTotal NOWYCH" else ""
        if (ts.isEmpty()) col.addView(Holo.label(this, "Brak wiadomości SMS.", 15f, Holo.SOFT))
        ts.forEachIndexed { i, t ->
            val w = who[t.address] ?: Who(t.address, null)
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10), dp(10), dp(10), dp(10))
                background = CommsFx.glass(this@CommsActivity, Holo.CYAN, 8f, t.unread > 0)
                setOnClickListener {
                    CommsFx.click(prefs)
                    CommsFx.hapticTick(this@CommsActivity)
                    openChat(t.id, t.address)
                }
                setOnLongClickListener {
                    openAddress = t.address
                    openThread = t.id
                    showDossier(backToList = true)
                    true
                }
                alpha = 0f
                translationX = dp(30).toFloat()
                animate().alpha(1f).translationX(0f).setStartDelay(minOf(i, 12) * 35L).setDuration(260).start()
            }
            row.addView(Avatar(this, w.name, w.photo, t.unread > 0), LinearLayout.LayoutParams(dp(46), dp(46)))
            val mid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, dp(8), 0) }
            mid.addView(Holo.label(this, w.name.uppercase(pl), 14f, Holo.WHITE, Fonts.display).apply {
                maxLines = 1
                if (t.unread > 0) CommsFx.glow(this)
            })
            mid.addView(Holo.label(this, (if (t.last.incoming) "" else "Ty: ") + t.last.body.replace('\n', ' '), 13f, if (t.unread > 0) Holo.WHITE else Holo.SOFT).apply {
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
            })
            row.addView(mid, LinearLayout.LayoutParams(0, Holo.WRAP, 1f))
            val right = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.END }
            right.addView(Holo.label(this, time(t.last.date), 11f, Holo.SOFT, Fonts.mono))
            if (t.unread > 0) right.addView(Holo.label(this, " ${t.unread} ", 11f, Holo.BG, Fonts.display).apply {
                background = GradientDrawable().apply { setColor(Holo.CYAN); cornerRadius = dp(9).toFloat() }
                setPadding(dp(6), dp(1), dp(6), dp(1))
            }, LinearLayout.LayoutParams(Holo.WRAP, Holo.WRAP).apply { topMargin = dp(6) })
            row.addView(right)
            col.addView(row, LinearLayout.LayoutParams(Holo.MATCH, Holo.WRAP).apply { bottomMargin = dp(8) })
        }
        body.addView(ScrollView(this).apply { addView(col); isVerticalScrollBarEnabled = false })
    }

    private fun newMessage() {
        val et = EditText(this).apply {
            hint = "Numer telefonu"
            inputType = InputType.TYPE_CLASS_PHONE
        }
        android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Nowa transmisja")
            .setView(et)
            .setPositiveButton("Otwórz kanał") { _, _ -> if (et.text.isNotBlank()) openChat(-1, et.text.toString().trim()) }
            .setNeutralButton("Z kontaktów") { _, _ ->
                try {
                    pickContact.launch(Intent(Intent.ACTION_PICK, ContactsContract.CommonDataKinds.Phone.CONTENT_URI))
                } catch (_: Exception) {
                }
            }
            .setNegativeButton("Anuluj", null)
            .show()
    }

    // ---------------------------------------------------------------- UI: chat

    private fun openChat(thread: Long, address: String) {
        openThread = thread
        openAddress = address
        body.removeAllViews()
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val chips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun chip(t: String, f: () -> Unit) = chips.addView(Holo.label(this, t, 12f).apply {
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = CommsFx.glass(this@CommsActivity)
            setOnClickListener {
                CommsFx.click(prefs)
                CommsFx.hapticTick(this@CommsActivity)
                f()
            }
        }, LinearLayout.LayoutParams(Holo.WRAP, Holo.WRAP).apply { marginEnd = dp(8) })
        chip("‹ KANAŁY") { onBackPressedCompat() }
        chip("CZYTAJ") { readAloud() }
        chip("STREŚĆ") { summarize() }
        chip("PODPOWIEDZ") { suggest() }
        chip("KARTOTEKA") { showDossier() }
        chip("ZADZWOŃ") {
            try {
                startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(openAddress))))
            } catch (_: Exception) {
            }
        }
        col.addView(HorizontalScrollView(this).apply { addView(chips); isHorizontalScrollBarEnabled = false })

        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(8), 0, dp(8)) }
        val sc = ScrollView(this).apply { addView(list); isVerticalScrollBarEnabled = false }
        col.addView(sc, LinearLayout.LayoutParams(Holo.MATCH, 0, 1f))
        chatList = list
        chatScroll = sc

        val sug = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        col.addView(sug)
        suggestRow = sug

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = Holo.dock(this@CommsActivity, 10f)
            setPadding(dp(10), dp(4), dp(6), dp(4))
        }
        val et = EditText(this).apply {
            hint = "Treść transmisji…"
            setHintTextColor(Holo.SOFT)
            setTextColor(Holo.WHITE)
            typeface = Fonts.label
            textSize = 15f
            background = null
            maxLines = 5
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            imeOptions = EditorInfo.IME_ACTION_SEND
        }
        bar.addView(et, LinearLayout.LayoutParams(0, Holo.WRAP, 1f))
        bar.addView(Holo.label(this, "MIK", 12f).apply {
            setPadding(dp(10), dp(12), dp(10), dp(12))
            setOnClickListener { dictate() }
        })
        bar.addView(Holo.label(this, "NADAJ", 14f, Holo.BG, Fonts.display).apply {
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = GradientDrawable().apply { setColor(Holo.CYAN); cornerRadius = dp(6).toFloat() }
            setOnClickListener { send() }
        })
        val wv = CommsFx.Wave(this).apply { visibility = View.GONE }
        col.addView(wv, LinearLayout.LayoutParams(Holo.MATCH, dp(44)).apply { topMargin = dp(6) })
        wave = wv
        bar.background = CommsFx.glass(this, Holo.CYAN, 10f, true)
        col.addView(bar, LinearLayout.LayoutParams(Holo.MATCH, Holo.WRAP).apply { topMargin = dp(6) })
        input = et
        inputBar = bar
        firstRender = true
        seen.clear()
        body.addView(col)

        bg {
            val w = resolve(address)
            val unread = loadAll(500, "address = ? AND read = 0 AND type = 1", arrayOf(address)).size
            main.post {
                if (unread > 0 && prefs.voiceReplies) {
                    val word = when {
                        unread == 1 -> "nowa wiadomość"
                        unread % 10 in 2..4 && unread % 100 !in 12..14 -> "nowe wiadomości"
                        else -> "nowych wiadomości"
                    }
                    voice.speak("Kanał z ${w.name}. $unread $word, sir.")
                }
                title.text = w.name.uppercase(pl)
                subtitle.text = "KANAŁ  //  ${if (w.name != address) address else "NIEZNANY NADAWCA"}"
            }
        }
        loadChat()
    }

    private fun loadChat() {
        bg {
            var tid = openThread
            if (tid == -1L && openAddress.isNotEmpty()) {
                // find the thread by number (last 9 digits)
                val key = openAddress.filter { it.isDigit() }.takeLast(9)
                tid = threads().firstOrNull { it.address.filter { c -> c.isDigit() }.takeLast(9) == key }?.id ?: -1L
            }
            val msgs = if (tid == -1L) emptyList() else loadAll(400, "thread_id = ?", arrayOf(tid.toString()), asc = false).reversed()
            main.post {
                if (tid != -1L) openThread = tid
                messages = msgs
                renderChat()
            }
        }
    }

    private fun renderChat() {
        val list = chatList ?: return
        list.removeAllViews()
        if (messages.isEmpty()) {
            list.addView(Holo.label(this, "Kanał otwarty. Brak wcześniejszych transmisji.", 13f, Holo.SOFT).apply { setPadding(0, dp(20), 0, 0) })
        }
        var lastDay = ""
        for (m in messages) {
            val day = SimpleDateFormat("EEEE, d MMMM", pl).format(Date(m.date)).uppercase(pl)
            if (day != lastDay) {
                lastDay = day
                list.addView(Holo.label(this, "—  $day  —", 10f, Holo.SOFT, Fonts.mono).apply {
                    gravity = Gravity.CENTER
                    setPadding(0, dp(12), 0, dp(6))
                }, LinearLayout.LayoutParams(Holo.MATCH, Holo.WRAP))
            }
            val color = if (m.incoming) Holo.CYAN else Holo.AMBER
            val animate = if (firstRender) m === messages.lastOrNull { it.incoming } && m === messages.last() else m.id !in seen
            val b = TextView(this).apply {
                text = m.body
                setTextColor(Holo.WHITE)
                typeface = Fonts.label
                textSize = 15f
                setTextIsSelectable(true)
                setPadding(dp(12), dp(8), dp(12), dp(8))
                background = CommsFx.glass(this@CommsActivity, color, 10f).apply {
                    val r = dp(10).toFloat()
                    val s = dp(2).toFloat()
                    cornerRadii = if (m.incoming) floatArrayOf(s, s, r, r, r, r, r, r) else floatArrayOf(r, r, s, s, r, r, r, r)
                }
                setShadowLayer(6 * resources.displayMetrics.density, 0f, 0f, Holo.withAlpha(color, 0x77))
            }
            if (animate) {
                b.alpha = 0f
                b.animate().alpha(1f).setDuration(200).start()
                CommsFx.decrypt(b, m.body)
            }
            val wrap = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = if (m.incoming) Gravity.START else Gravity.END
                setPadding(if (m.incoming) 0 else dp(48), dp(3), if (m.incoming) dp(48) else 0, dp(3))
            }
            wrap.addView(b, LinearLayout.LayoutParams(Holo.WRAP, Holo.WRAP))
            wrap.addView(Holo.label(this, (if (m.incoming) "◂ " else "") + SimpleDateFormat("HH:mm", pl).format(Date(m.date)) + (if (m.incoming) "" else " ▸"), 9f, Holo.SOFT, Fonts.mono).apply {
                setPadding(dp(4), dp(2), dp(4), 0)
            })
            list.addView(wrap, LinearLayout.LayoutParams(Holo.MATCH, Holo.WRAP))
        }
        for (m in messages) seen.add(m.id)
        firstRender = false
        chatScroll?.post { chatScroll?.fullScroll(View.FOCUS_DOWN) }
    }

    // ---------------------------------------------------------------- actions

    private fun dictate() {
        if (recognizer != null) {
            stopDictation()
            return
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED ||
            !SpeechRecognizer.isRecognitionAvailable(this)
        ) {
            dictateDialog()
            return
        }
        val before = input?.text?.toString()?.trim().orEmpty()
        val r = SpeechRecognizer.createSpeechRecognizer(this)
        recognizer = r
        wave?.visibility = View.VISIBLE
        flash("NASŁUCH AKTYWNY")
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {
                wave?.push(rmsdB)
            }
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onError(error: Int) = stopDictation()
            override fun onResults(results: Bundle?) {
                val t = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                if (!t.isNullOrBlank()) {
                    val full = if (before.isEmpty()) t.replaceFirstChar { it.uppercase() } else "$before $t"
                    input?.setText(full)
                    input?.setSelection(full.length)
                }
                stopDictation()
            }
            override fun onPartialResults(partial: Bundle?) {
                val t = partial?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull() ?: return
                input?.setText(if (before.isEmpty()) t else "$before $t")
            }
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        r.startListening(
            Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "pl-PL")
                .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        )
    }

    private fun stopDictation() {
        val r = recognizer ?: return
        recognizer = null
        try {
            r.destroy()
        } catch (_: Exception) {
        }
        wave?.visibility = View.GONE
    }

    private fun dictateDialog() {
        try {
            speech.launch(
                Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "pl-PL")
                    .putExtra(RecognizerIntent.EXTRA_PROMPT, "Dyktuj transmisję, sir")
            )
        } catch (_: Exception) {
        }
    }

    private fun send() {
        val et = input ?: return
        val text = et.text.toString().trim()
        if (text.isEmpty() || openAddress.isEmpty()) return
        if (checkSelfPermission(Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.SEND_SMS), REQ_PERMS)
            return
        }
        try {
            val sm: SmsManager = if (Build.VERSION.SDK_INT >= 31) getSystemService(SmsManager::class.java) else legacySms()
            val parts = sm.divideMessage(text)
            if (parts.size > 1) sm.sendMultipartTextMessage(openAddress, null, parts, null, null)
            else sm.sendTextMessage(openAddress, null, text, null, null)
            dissolve()
            et.setText("")
            suggestRow?.visibility = View.GONE
            CommsFx.sent(prefs)
            CommsFx.hapticSent(this)
            flash("NADANO  //  TRANSMISJA WYSŁANA")
            Journal.add(this, "U", "SMS do ${who[openAddress]?.name ?: openAddress}: $text")
            main.postDelayed({ loadChat() }, 1200)
        } catch (e: Exception) {
            flash("BŁĄD NADAWANIA")
        }
    }

    private fun dissolve() {
        val bar = inputBar ?: return
        val a = IntArray(2)
        val b = IntArray(2)
        bar.getLocationInWindow(a)
        root.getLocationInWindow(b)
        val r = RectF((a[0] - b[0]).toFloat(), (a[1] - b[1]).toFloat(), (a[0] - b[0] + bar.width).toFloat(), (a[1] - b[1] + bar.height).toFloat())
        val holder = arrayOfNulls<View>(1)
        val fx = CommsFx.ParticleFx(this, r) { holder[0]?.let { root.removeView(it) } }
        holder[0] = fx
        root.addView(fx, FrameLayout.LayoutParams(Holo.MATCH, Holo.MATCH))
    }

    // ---------------------------------------------------------------- overlays

    private fun closeOverlay() {
        val o = overlay ?: return
        overlay = null
        o.animate().alpha(0f).setDuration(220).withEndAction { root.removeView(o) }.start()
    }

    private fun showOverlay(v: View) {
        overlay?.let { root.removeView(it) }
        overlay = v
        v.alpha = 0f
        root.addView(v, FrameLayout.LayoutParams(Holo.MATCH, Holo.MATCH))
        v.animate().alpha(1f).setDuration(220).start()
    }

    private fun showIncoming(m: Msg) {
        bg {
            val w = resolve(m.address)
            main.post {
                if (openThread == m.thread) {
                    // already in this channel: just decrypt it in place
                    CommsFx.incoming(prefs)
                    CommsFx.hapticIncoming(this)
                    flash("PRZYCHODZĄCA TRANSMISJA")
                    return@post
                }
                CommsFx.incoming(prefs)
                CommsFx.hapticIncoming(this)
                val v = CommsFx.IncomingFx(this, w.name, w.photo, m.address).apply {
                    setOnClickListener {
                        closeOverlay()
                        openChat(m.thread, m.address)
                    }
                }
                showOverlay(v)
                main.postDelayed({ if (overlay === v) closeOverlay() }, 6000)
            }
        }
    }

    private fun showDossier(backToList: Boolean = false) {
        val address = openAddress
        val tid = openThread
        if (address.isEmpty()) return
        CommsFx.click(prefs)
        bg {
            val w = resolve(address)
            val msgs = if (tid != -1L) loadAll(20000, "thread_id = ?", arrayOf(tid.toString()), asc = true)
            else loadAll(20000, "address = ?", arrayOf(address), asc = true)
            val st = CommsFx.stats(msgs)
            main.post {
                val v = CommsFx.Dossier(this, w.name, address, w.photo, st).apply {
                    setOnClickListener {
                        closeOverlay()
                        if (backToList) {
                            openAddress = ""
                            openThread = -1
                        }
                    }
                }
                showOverlay(v)
                if (prefs.voiceReplies && st.total > 0) {
                    voice.speak("Kartoteka: ${w.name}. ${st.total} transmisji, najwięcej o godzinie ${st.hours.indices.maxByOrNull { st.hours[it] } ?: 0}.")
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun legacySms(): SmsManager = SmsManager.getDefault()

    private fun contactName(): String = who[openAddress]?.name ?: openAddress

    private fun transcript(n: Int): String {
        val name = contactName()
        return messages.takeLast(n).joinToString("\n") { (if (it.incoming) name else "Ja") + ": " + it.body.replace('\n', ' ') }
    }

    private fun readAloud() {
        val incoming = messages.filter { it.incoming }
        if (incoming.isEmpty()) {
            voice.speak("Brak wiadomości do odczytania, sir.")
            return
        }
        val unread = incoming.filter { !it.read }
        val pick = (if (unread.isNotEmpty()) unread else incoming.takeLast(2)).takeLast(4)
        voice.speak("${contactName()} pisze: " + pick.joinToString(". ") { it.body })
    }

    private suspend fun ai(system: String, q: String): String? {
        val key = prefs.geminiKey
        if (key.isNotEmpty() && prefs.aiMode != "nano") {
            try {
                return withContext(Dispatchers.IO) { JarvisAI.askCloud(key, prefs.geminiModel, system, emptyList(), q, 700) }
            } catch (_: Exception) {
            }
        }
        if (prefs.aiMode == "auto" || prefs.aiMode == "nano") {
            return try {
                JarvisAI.askNano(system, emptyList(), q)
            } catch (_: Exception) {
                null
            }
        }
        return null
    }

    private fun summarize() {
        if (messages.isEmpty()) return
        flash("ANALIZA KANAŁU")
        scope.launch {
            val r = ai(
                "Jesteś J.A.R.V.I.S. Streść po polsku rozmowę SMS w 2–3 krótkich zdaniach, zwracając się do użytkownika „sir”. " +
                    "Wskaż, czy rozmówca na coś czeka lub o coś prosi. Bez list i markdown – tekst będzie czytany na głos.",
                transcript(40)
            )?.replace("*", "")?.trim()
            if (r.isNullOrEmpty()) {
                voice.speak("Do streszczenia potrzebuję włączonej sztucznej inteligencji, sir.")
                return@launch
            }
            showSuggestions(listOf("STRESZCZENIE: $r"), clickable = false)
            voice.speak(r)
        }
    }

    private fun suggest() {
        flash("JARVIS UKŁADA ODPOWIEDŹ")
        scope.launch {
            val r = ai(
                "Jesteś J.A.R.V.I.S. i pomagasz użytkownikowi odpisać na SMS. Zaproponuj 3 różne krótkie odpowiedzi po polsku, " +
                    "w naturalnym, potocznym stylu użytkownika (tak jak on pisze w tej rozmowie), bez podpisu i bez cudzysłowów. " +
                    "Każda w osobnej linii, bez numeracji.",
                transcript(25)
            )?.replace("*", "")
            val opts = r?.lines()?.map { it.trim().trimStart('-', '•', '1', '2', '3', '.', ')', ' ').trim('"', '„', '”') }?.filter { it.isNotEmpty() }?.take(3)
            if (opts.isNullOrEmpty()) {
                voice.speak("Do podpowiedzi potrzebuję włączonej sztucznej inteligencji, sir.")
                return@launch
            }
            showSuggestions(opts, clickable = true)
        }
    }

    private fun showSuggestions(items: List<String>, clickable: Boolean) {
        val row = suggestRow ?: return
        row.removeAllViews()
        for (s in items) {
            row.addView(Holo.label(this, s, 13f, if (clickable) Holo.WHITE else Holo.SOFT).apply {
                setPadding(dp(12), dp(8), dp(12), dp(8))
                background = Holo.frame(this@CommsActivity, 0x10, Holo.withAlpha(Holo.CYAN, 0x88))
                if (clickable) setOnClickListener {
                    input?.setText(s)
                    input?.setSelection(s.length)
                }
            }, LinearLayout.LayoutParams(Holo.MATCH, Holo.WRAP).apply { topMargin = dp(6) })
        }
        row.addView(Holo.label(this, "ukryj", 11f, Holo.SOFT).apply {
            gravity = Gravity.END
            setPadding(0, dp(4), dp(4), dp(2))
            setOnClickListener { row.visibility = View.GONE }
        }, LinearLayout.LayoutParams(Holo.MATCH, Holo.WRAP))
        row.visibility = View.VISIBLE
    }

    private fun flash(msg: String) {
        banner.text = msg
        banner.visibility = View.VISIBLE
        banner.alpha = 0f
        banner.translationY = -dp(20).toFloat()
        banner.animate().alpha(1f).translationY(0f).setDuration(220).withEndAction {
            banner.animate().alpha(0f).setStartDelay(1400).setDuration(300).withEndAction { banner.visibility = View.GONE }.start()
        }.start()
    }

    private fun incoming(name: String) {
        voice.ping()
        flash("PRZYCHODZĄCA TRANSMISJA  //  ${name.uppercase(pl)}")
        ObjectAnimator.ofFloat(banner, "scaleX", 0.9f, 1.04f, 1f).setDuration(400).start()
    }

    // ---------------------------------------------------------------- views

    /** Contact avatar as a mini arc reactor. */
    class Avatar(ctx: Context, name: String, private val photo: Bitmap?, private val hot: Boolean) : View(ctx) {
        private val initials = name.split(' ').filter { it.isNotEmpty() && it[0].isLetter() }.take(2).joinToString("") { it.take(1).uppercase() }.ifEmpty { "#" }
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val t0 = SystemClock.uptimeMillis()

        override fun onDraw(c: Canvas) {
            val w = width.toFloat()
            val r = w / 2f
            val d = resources.displayMetrics.density
            p.style = Paint.Style.FILL
            p.shader = null
            p.color = Holo.withAlpha(Holo.CYAN, 0x22)
            c.drawCircle(r, r, r - 3 * d, p)
            if (photo != null) {
                val sh = BitmapShader(photo, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
                val k = (2 * (r - 5 * d)) / minOf(photo.width, photo.height)
                sh.setLocalMatrix(Matrix().apply {
                    postScale(k, k)
                    postTranslate(r - photo.width * k / 2f, r - photo.height * k / 2f)
                })
                p.shader = sh
                c.drawCircle(r, r, r - 5 * d, p)
                p.shader = null
            } else {
                p.color = Holo.WHITE
                p.textAlign = Paint.Align.CENTER
                p.typeface = Fonts.display
                p.textSize = r * 0.75f
                c.drawText(initials, r, r + p.textSize * 0.36f, p)
            }
            p.style = Paint.Style.STROKE
            p.strokeWidth = 1.5f * d
            p.color = if (hot) Holo.CYAN else Holo.withAlpha(Holo.CYAN, 0x88)
            c.drawCircle(r, r, r - 2 * d, p)
            if (hot) {
                val a = ((SystemClock.uptimeMillis() - t0) / 6f) % 360f
                p.strokeWidth = 3f * d
                c.drawArc(2 * d, 2 * d, w - 2 * d, w - 2 * d, a, 70f, false, p)
                c.drawArc(2 * d, 2 * d, w - 2 * d, w - 2 * d, a + 180f, 70f, false, p)
                postInvalidateDelayed(33)
            }
        }
    }

    /** Faint holographic grid behind the terminal. */
    class GridBg(ctx: Context) : View(ctx) {
        private val p = Paint().apply { strokeWidth = 1f }
        override fun onDraw(c: Canvas) {
            p.color = Holo.withAlpha(Holo.CYAN, 0x0C)
            val s = 28 * resources.displayMetrics.density
            var x = 0f
            while (x < width) {
                c.drawLine(x, 0f, x, height.toFloat(), p)
                x += s
            }
            var y = 0f
            while (y < height) {
                c.drawLine(0f, y, width.toFloat(), y, p)
                y += s
            }
        }
    }
}
