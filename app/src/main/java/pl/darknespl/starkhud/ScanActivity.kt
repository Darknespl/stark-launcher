package pl.darknespl.starkhud

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.RectF
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.mlkit.vision.MlKitAnalyzer
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import com.google.mlkit.vision.barcode.BarcodeScanner
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.label.ImageLabeler
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import com.google.mlkit.vision.objects.ObjectDetection
import com.google.mlkit.vision.objects.ObjectDetector
import com.google.mlkit.vision.objects.defaults.ObjectDetectorOptions
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class ScanActivity : ComponentActivity() {

    companion object {
        const val REQ_CAMERA = 31
        val MODES = listOf("OBIEKTY", "DOKUMENT", "KODY")
        private val PL = mapOf(
            "fashion good" to "ubranie", "food" to "jedzenie", "home good" to "przedmiot", "place" to "miejsce", "plant" to "roślina",
            "person" to "osoba", "dog" to "pies", "cat" to "kot", "car" to "samochód", "bicycle" to "rower", "bird" to "ptak",
            "table" to "stół", "chair" to "krzesło", "computer" to "komputer", "laptop" to "laptop", "mobile phone" to "telefon",
            "cup" to "kubek", "bottle" to "butelka", "hand" to "dłoń", "smile" to "uśmiech", "sky" to "niebo", "tree" to "drzewo",
            "building" to "budynek", "flower" to "kwiat", "shoe" to "but", "glasses" to "okulary", "sunglasses" to "okulary przeciwsłoneczne",
            "jacket" to "kurtka", "bag" to "torba", "book" to "książka", "television" to "telewizor", "monitor" to "monitor",
            "keyboard" to "klawiatura", "desk" to "biurko", "bed" to "łóżko", "window" to "okno", "room" to "pokój", "couch" to "kanapa",
            "musical instrument" to "instrument", "guitar" to "gitara", "toy" to "zabawka", "dress" to "sukienka", "jeans" to "dżinsy",
            "watch" to "zegarek", "pizza" to "pizza", "bread" to "chleb", "cake" to "ciasto", "coffee" to "kawa", "drink" to "napój",
            "fruit" to "owoc", "vegetable" to "warzywo", "hair" to "włosy", "beard" to "broda", "selfie" to "selfie", "screenshot" to "zrzut ekranu",
            "paper" to "papier", "poster" to "plakat", "pattern" to "wzór", "skin" to "skóra", "tableware" to "zastawa", "wheel" to "koło",
            "vehicle" to "pojazd", "road" to "droga", "snow" to "śnieg", "water" to "woda", "sea" to "morze", "mountain" to "góra",
            "cloud" to "chmura", "sunset" to "zachód słońca", "light" to "światło", "lamp" to "lampa", "shelf" to "półka", "box" to "pudełko",
            "money" to "pieniądze", "flag" to "flaga", "pet" to "zwierzę", "event" to "wydarzenie", "team" to "drużyna", "sports" to "sport",
            "headphones" to "słuchawki", "camera" to "aparat", "cushion" to "poduszka", "curtain" to "zasłona", "jersey" to "koszulka",
            "cap" to "czapka", "hat" to "kapelusz", "nail" to "paznokieć", "eyelash" to "rzęsy", "tattoo" to "tatuaż", "goggles" to "gogle"
        )

        fun pl(s: String): String = PL[s.lowercase(Locale.ROOT)] ?: s.lowercase(Locale.ROOT)
    }

    private lateinit var prefs: Prefs
    private lateinit var preview: PreviewView
    private lateinit var overlay: ScanOverlay
    private lateinit var result: TextView
    private lateinit var modeRow: LinearLayout
    private lateinit var actions: LinearLayout
    private var controller: LifecycleCameraController? = null
    private val bg: ExecutorService = Executors.newSingleThreadExecutor()
    private var mode = 0
    private var objDet: ObjectDetector? = null
    private var labeler: ImageLabeler? = null
    private var textRec: TextRecognizer? = null
    private var barcode: BarcodeScanner? = null
    private var lastText = ""
    private var lastCode: Barcode? = null
    private var voice: Voice? = null
    private var generation = 0
    private val translator by lazy {
        com.google.mlkit.nl.translate.Translation.getClient(
            com.google.mlkit.nl.translate.TranslatorOptions.Builder()
                .setSourceLanguage(com.google.mlkit.nl.translate.TranslateLanguage.ENGLISH)
                .setTargetLanguage(com.google.mlkit.nl.translate.TranslateLanguage.POLISH)
                .build()
        )
    }
    private var translatorReady = false
    private val trCache = HashMap<String, String>()
    private val trPending = HashSet<String>()

    private fun plName(s: String): String {
        val k = s.lowercase(Locale.ROOT)
        val fixed = pl(s)
        if (fixed != k) return fixed
        trCache[k]?.let { return it }
        if (translatorReady && trPending.add(k)) {
            translator.translate(s).addOnSuccessListener { out -> trCache[k] = out.lowercase(Locale.ROOT) }
        }
        return k
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Fonts.init(this)
        prefs = Prefs(this)
        Holo.apply(prefs.theme)
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
        window.statusBarColor = Color.TRANSPARENT
        voice = Voice(this, prefs)
        applyStatusBar(prefs.hideStatusBar)
        try {
            translator.downloadModelIfNeeded().addOnSuccessListener { translatorReady = true }
        } catch (_: Exception) {
        }

        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        preview = PreviewView(this).apply { scaleType = PreviewView.ScaleType.FILL_CENTER }
        root.addView(preview, FrameLayout.LayoutParams(Holo.MATCH, Holo.MATCH))
        overlay = ScanOverlay(this)
        root.addView(overlay, FrameLayout.LayoutParams(Holo.MATCH, Holo.MATCH))

        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(40), dp(12), dp(8))
        }
        top.addView(Holo.label(this, "SKANER  //  J.A.R.V.I.S.", 13f, Holo.WHITE).apply { letterSpacing = 0.12f }, LinearLayout.LayoutParams(0, Holo.WRAP, 1f))
        top.addView(Holo.label(this, "[ X ]", 16f).apply {
            setPadding(dp(12), dp(8), dp(8), dp(8))
            setOnClickListener { finish() }
        })
        root.addView(top, FrameLayout.LayoutParams(Holo.MATCH, Holo.WRAP, Gravity.TOP))

        val bottom = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Holo.dock(this@ScanActivity)
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        modeRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        bottom.addView(modeRow)
        result = Holo.label(this, "Inicjalizacja skanera…", 14f, Holo.WHITE).apply {
            maxLines = 6
            setPadding(dp(2), dp(10), dp(2), dp(8))
        }
        bottom.addView(result, LinearLayout.LayoutParams(Holo.MATCH, Holo.WRAP))
        actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        bottom.addView(actions)
        val blp = FrameLayout.LayoutParams(Holo.MATCH, Holo.WRAP, Gravity.BOTTOM)
        blp.setMargins(dp(12), 0, dp(12), dp(24))
        root.addView(bottom, blp)

        setContentView(root)
        root.setOnApplyWindowInsetsListener { _, insets ->
            @Suppress("DEPRECATION")
            overlay.topInset = insets.systemWindowInsetTop.toFloat()
            insets
        }

        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            startCamera()
        } else {
            requestPermissions(arrayOf(Manifest.permission.CAMERA), REQ_CAMERA)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_CAMERA) {
            if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                startCamera()
            } else {
                result.text = "Bez dostępu do aparatu skaner nie zadziała, sir."
            }
        }
    }

    override fun onDestroy() {
        closeDetectors()
        bg.shutdown()
        voice?.shutdown()
        try {
            translator.close()
        } catch (_: Exception) {
        }
        super.onDestroy()
    }

    private fun startCamera() {
        val c = LifecycleCameraController(this)
        c.cameraSelector = CameraSelector.DEFAULT_BACK_CAMERA
        c.bindToLifecycle(this)
        preview.controller = c
        controller = c
        setMode(0)
    }

    private fun closeDetectors() {
        try {
            objDet?.close()
            labeler?.close()
            textRec?.close()
            barcode?.close()
        } catch (_: Exception) {
        }
        objDet = null
        labeler = null
        textRec = null
        barcode = null
    }

    private fun setMode(m: Int) {
        mode = m
        lastText = ""
        lastCode = null
        overlay.boxes = emptyList()
        buildModeRow()
        buildActions()
        val c = controller ?: return
        val gen = ++generation
        c.clearImageAnalysisAnalyzer()
        closeDetectors()
        val detectors: List<com.google.mlkit.vision.interfaces.Detector<*>> = when (m) {
            0 -> {
                val od = ObjectDetection.getClient(
                    ObjectDetectorOptions.Builder()
                        .setDetectorMode(ObjectDetectorOptions.STREAM_MODE)
                        .enableMultipleObjects()
                        .enableClassification()
                        .build()
                )
                val lb = ImageLabeling.getClient(ImageLabelerOptions.Builder().setConfidenceThreshold(0.65f).build())
                objDet = od
                labeler = lb
                result.text = "Celuj w obiekt, sir…"
                listOf(od, lb)
            }
            1 -> {
                val tr = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
                textRec = tr
                result.text = "Celuj w tekst, sir…"
                listOf(tr)
            }
            else -> {
                val bs = BarcodeScanning.getClient()
                barcode = bs
                result.text = "Celuj w kod QR lub kreskowy, sir…"
                listOf(bs)
            }
        }
        c.setImageAnalysisAnalyzer(
            bg,
            MlKitAnalyzer(detectors, ImageAnalysis.COORDINATE_SYSTEM_VIEW_REFERENCED, ContextCompat.getMainExecutor(this)) { r ->
                if (gen == generation && !isFinishing) {
                    try {
                        onResult(r)
                    } catch (_: Exception) {
                    }
                }
            }
        )
    }

    private fun onResult(r: MlKitAnalyzer.Result) {
        when (mode) {
            0 -> {
                val objs = objDet?.let { r.getValue(it) } ?: emptyList()
                val labels = labeler?.let { r.getValue(it) } ?: emptyList()
                overlay.boxes = objs.map { o ->
                    val best = o.labels.maxByOrNull { it.confidence }
                    ScanOverlay.Box(
                        RectF(o.boundingBox),
                        best?.let { plName(it.text) } ?: "obiekt",
                        best?.let { "${(it.confidence * 100).toInt()}%" } ?: ""
                    )
                }
                val top = labels.sortedByDescending { it.confidence }.take(4)
                if (top.isNotEmpty()) {
                    lastText = top.joinToString(", ") { plName(it.text) }
                    result.text = "ANALIZA:  " + top.joinToString("  ·  ") { "${plName(it.text)} ${(it.confidence * 100).toInt()}%" }
                }
            }
            1 -> {
                val t = textRec?.let { r.getValue(it) }
                overlay.boxes = t?.textBlocks?.mapNotNull { b -> b.boundingBox?.let { ScanOverlay.Box(RectF(it), "", "") } } ?: emptyList()
                val txt = t?.text?.trim() ?: ""
                if (txt.isNotEmpty()) {
                    lastText = txt
                    result.text = txt.take(500)
                }
            }
            else -> {
                val codes = barcode?.let { r.getValue(it) } ?: emptyList()
                overlay.boxes = codes.mapNotNull { c -> c.boundingBox?.let { ScanOverlay.Box(RectF(it), typeName(c), "") } }
                val c = codes.firstOrNull()
                if (c != null && c.rawValue != lastCode?.rawValue) {
                    lastCode = c
                    lastText = c.rawValue ?: ""
                    result.text = describe(c)
                    overlay.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                    buildActions()
                }
            }
        }
    }

    private fun typeName(c: Barcode): String = when (c.valueType) {
        Barcode.TYPE_URL -> "link"
        Barcode.TYPE_WIFI -> "wi-fi"
        Barcode.TYPE_CONTACT_INFO -> "kontakt"
        Barcode.TYPE_PHONE -> "telefon"
        Barcode.TYPE_EMAIL -> "e-mail"
        Barcode.TYPE_PRODUCT, Barcode.TYPE_ISBN -> "produkt"
        else -> "kod"
    }

    private fun describe(c: Barcode): String = when (c.valueType) {
        Barcode.TYPE_URL -> "LINK:  " + (c.url?.url ?: c.rawValue ?: "")
        Barcode.TYPE_WIFI -> "WI-FI:  " + (c.wifi?.ssid ?: "") + "\nHASŁO:  " + (c.wifi?.password ?: "(brak)")
        Barcode.TYPE_PRODUCT, Barcode.TYPE_ISBN -> "KOD PRODUKTU:  " + (c.rawValue ?: "")
        else -> "KOD:  " + (c.displayValue ?: c.rawValue ?: "")
    }

    private fun buildModeRow() {
        modeRow.removeAllViews()
        for ((i, name) in MODES.withIndex()) {
            val sel = i == mode
            val chip = Holo.label(this, name, 13f, if (sel) Holo.WHITE else Holo.SOFT).apply {
                gravity = Gravity.CENTER
                background = Holo.frame(this@ScanActivity, if (sel) 0x44 else 0x0C, if (sel) Holo.CYAN else Holo.LINE)
                setPadding(dp(8), dp(9), dp(8), dp(9))
                setOnClickListener {
                    performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    setMode(i)
                }
            }
            val lp = LinearLayout.LayoutParams(0, Holo.WRAP, 1f)
            lp.marginEnd = dp(6)
            modeRow.addView(chip, lp)
        }
    }

    private fun action(name: String, block: () -> Unit) {
        val b = Holo.label(this, name, 12f).apply {
            gravity = Gravity.CENTER
            background = Holo.frame(this@ScanActivity, 0x14, Holo.CYAN)
            setPadding(dp(8), dp(10), dp(8), dp(10))
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                block()
            }
        }
        val lp = LinearLayout.LayoutParams(0, Holo.WRAP, 1f)
        lp.marginEnd = dp(6)
        actions.addView(b, lp)
    }

    private fun buildActions() {
        actions.removeAllViews()
        when (mode) {
            0 -> {
                action("POWIEDZ") { if (lastText.isNotEmpty()) voice?.speak("Widzę: $lastText.") }
                action("ZAPYTAJ JARVIS") {
                    if (lastText.isNotEmpty()) askJarvis("Aparat rozpoznał: $lastText. Powiedz krótko, co to może być i coś ciekawego na ten temat.")
                }
            }
            1 -> {
                action("KOPIUJ") { copy(lastText) }
                action("CZYTAJ") { if (lastText.isNotEmpty()) voice?.speak(lastText.take(600)) }
                action("ZAPYTAJ JARVIS") {
                    if (lastText.isNotEmpty()) askJarvis("Zeskanowałem tekst: \"${lastText.take(800)}\". Wyjaśnij krótko, o co chodzi, a jeśli jest w obcym języku, przetłumacz na polski.")
                }
            }
            else -> {
                val c = lastCode
                if (c?.valueType == Barcode.TYPE_URL) {
                    action("OTWÓRZ") {
                        val u = c.url?.url ?: c.rawValue ?: ""
                        try {
                            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u)))
                        } catch (_: Exception) {
                        }
                    }
                }
                if (c?.valueType == Barcode.TYPE_PRODUCT || c?.valueType == Barcode.TYPE_ISBN) {
                    action("SZUKAJ") {
                        try {
                            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=" + Uri.encode(c.rawValue ?: ""))))
                        } catch (_: Exception) {
                        }
                    }
                }
                action("KOPIUJ") { copy(if (c?.valueType == Barcode.TYPE_WIFI) c.wifi?.password ?: "" else lastText) }
            }
        }
    }

    private fun copy(s: String) {
        if (s.isEmpty()) return
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("Stark HUD", s))
        result.text = "Skopiowano, sir.\n" + s.take(200)
    }

    private fun askJarvis(q: String) {
        val i = Intent(this, MainActivity::class.java)
            .putExtra("jarvis_ask", q)
            .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        startActivity(i)
        finish()
    }
}
