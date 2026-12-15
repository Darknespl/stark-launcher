package pl.darknespl.starkhud

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.RectF
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import android.graphics.Bitmap
import android.graphics.Matrix
import android.speech.RecognizerIntent
import android.util.Base64
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import java.io.ByteArrayOutputStream
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.mlkit.vision.MlKitAnalyzer
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import com.google.mlkit.vision.objects.ObjectDetection
import com.google.mlkit.vision.objects.ObjectDetector
import com.google.mlkit.vision.objects.defaults.ObjectDetectorOptions
import java.util.concurrent.Executors

/** "Tryb hełmu": camera view with an Iron Man style HUD (compass, horizon, altitude, object lock). */
class HelmetActivity : ComponentActivity(), SensorEventListener {

    companion object {
        const val REQ_CAMERA = 51
    }

    private lateinit var prefs: Prefs
    private lateinit var preview: PreviewView
    private lateinit var overlay: HelmetOverlay
    private var controller: LifecycleCameraController? = null
    private var detector: ObjectDetector? = null
    private val bg = Executors.newSingleThreadExecutor()
    private var sm: SensorManager? = null
    private val rot = FloatArray(9)
    private val remapped = FloatArray(9)
    private val orient = FloatArray(3)
    private var voice: Voice? = null
    private lateinit var answer: TextView
    private var busy = false
    private var pendingQuestion = ""

    private val speech = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val q = r.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (!q.isNullOrBlank()) look(q)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Fonts.init(this)
        prefs = Prefs(this)
        Holo.apply(prefs.theme)
        window.statusBarColor = Color.BLACK
        applyStatusBar(true)

        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        preview = PreviewView(this).apply { scaleType = PreviewView.ScaleType.FILL_CENTER }
        root.addView(preview, FrameLayout.LayoutParams(Holo.MATCH, Holo.MATCH))
        overlay = HelmetOverlay(this)
        root.addView(overlay, FrameLayout.LayoutParams(Holo.MATCH, Holo.MATCH))
        answer = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 15f
            typeface = Fonts.label
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(Holo.withAlpha(Holo.BG, 0xCC))
                setStroke(dp(1), Holo.CYAN)
                cornerRadius = dp(6).toFloat()
            }
            visibility = View.GONE
        }
        root.addView(answer, FrameLayout.LayoutParams(Holo.MATCH, Holo.WRAP, Gravity.BOTTOM).apply {
            setMargins(dp(16), 0, dp(16), dp(130))
        })
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), 0, dp(8), dp(60))
        }
        bar.addView(Holo.label(this, "[ CO TO? ]", 15f).apply {
            setPadding(dp(12), dp(14), dp(12), dp(14))
            setOnClickListener { look("Co widzisz przed sobą? Skup się na obiekcie w centrum kadru.") }
        })
        bar.addView(Holo.label(this, "[ ZAPYTAJ ]", 15f).apply {
            setPadding(dp(12), dp(14), dp(12), dp(14))
            setOnClickListener { ask() }
        })
        bar.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        bar.addView(Holo.label(this, "[ X ]", 16f).apply {
            setPadding(dp(16), dp(14), dp(16), dp(14))
            setOnClickListener { finish() }
        })
        root.addView(bar, FrameLayout.LayoutParams(Holo.MATCH, Holo.WRAP, Gravity.BOTTOM))
        setContentView(root)
        voice = Voice(this, prefs)

        sm = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        val filter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
        val bi = if (Build.VERSION.SDK_INT >= 33) registerReceiver(null, filter, Context.RECEIVER_NOT_EXPORTED) else registerReceiver(null, filter)
        if (bi != null) {
            overlay.battery = bi.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) * 100 / maxOf(1, bi.getIntExtra(BatteryManager.EXTRA_SCALE, 100))
        }
        overlay.weather = intent.getStringExtra("weather") ?: ""

        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            startCamera()
        } else {
            requestPermissions(arrayOf(Manifest.permission.CAMERA), REQ_CAMERA)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_CAMERA && checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) startCamera()
    }

    override fun onResume() {
        super.onResume()
        val s = sm ?: return
        s.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)?.let { s.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
        (s.getDefaultSensor(Sensor.TYPE_GRAVITY) ?: s.getDefaultSensor(Sensor.TYPE_ACCELEROMETER))?.let {
            s.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME)
        }
        s.getDefaultSensor(Sensor.TYPE_PRESSURE)?.let { s.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL) }
    }

    override fun onPause() {
        super.onPause()
        sm?.unregisterListener(this)
    }

    private fun ask() {
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "pl-PL")
            .putExtra(RecognizerIntent.EXTRA_PROMPT, "O co chodzi, sir?")
        try {
            speech.launch(i)
        } catch (_: Exception) {
            show("Rozpoznawanie mowy niedostępne.")
        }
    }

    private fun show(msg: String, speak: Boolean = false) {
        answer.text = msg
        answer.visibility = View.VISIBLE
        if (speak && prefs.voiceReplies) voice?.speak(msg)
    }

    /** Capture a frame and ask Gemini about it (falls back to on-device object labels). */
    private fun look(question: String) {
        if (busy) return
        val c = controller ?: run {
            show("Kamera jeszcze się uruchamia.")
            return
        }
        val key = prefs.geminiKey
        if (key.isEmpty()) {
            val seen = overlay.boxes.map { it.label }.distinct()
            show(
                (if (seen.isEmpty()) "Nie rozpoznaję obiektów w kadrze." else "Widzę: " + seen.joinToString(", ") + ".") +
                    " Dodaj klucz Gemini w opcjach, a opiszę wszystko dokładnie, sir.", true
            )
            return
        }
        busy = true
        pendingQuestion = question
        overlay.scanning = true
        show("Analiza obrazu…")
        voice?.ping()
        c.takePicture(ContextCompat.getMainExecutor(this), object : ImageCapture.OnImageCapturedCallback() {
            override fun onCaptureSuccess(image: ImageProxy) {
                Thread { process(image) }.start()
            }

            override fun onError(exception: ImageCaptureException) {
                done("Błąd kamery, sir.")
            }
        })
    }

    private fun process(image: ImageProxy) {
        val question = pendingQuestion
        val key = prefs.geminiKey
                val b64 = try {
                    encode(image)
                } catch (_: Throwable) {
                    null
                } finally {
                    image.close()
                }
                if (b64 == null) {
                    runOnUiThread { if (!isDestroyed) done("Nie udało się zrobić zdjęcia, sir.") }
                    return
                }
                val ans = try {
                    JarvisAI.askVision(
                        key, prefs.geminiModel,
                        "Jesteś J.A.R.V.I.S. z filmów o Iron Manie i patrzysz przez kamerę hełmu użytkownika. " +
                            "Odpowiadasz po polsku, zwięźle (najwyżej 3 krótkie zdania), zwracasz się „sir”, bez list i markdown, bo odpowiedź jest czytana na głos. " +
                            "Jeśli widzisz tekst, możesz go odczytać lub przetłumaczyć. Jeśli pytają o cenę, podaj orientacyjny zakres i zaznacz, że to szacunek.",
                        question, b64
                    ).replace("*", "").trim()
                } catch (e: Exception) {
                    "Błąd analizy: " + (e.message ?: "").take(100)
                }
                try {
                    Journal.add(this, "U", "[hełm] $question")
                    Journal.add(this, "J", ans)
                } catch (_: Exception) {
                }
                runOnUiThread { if (!isDestroyed) done(ans) }
    }

    private fun done(msg: String) {
        busy = false
        overlay.scanning = false
        show(msg.ifEmpty { "Nic nie widzę, sir." }, true)
    }

    private fun encode(image: ImageProxy): String {
        val src = image.toBitmap()
        val rot = image.imageInfo.rotationDegrees
        val k = minOf(1f, 1024f / maxOf(src.width, src.height))
        val m = Matrix().apply {
            postScale(k, k)
            postRotate(rot.toFloat())
        }
        val bmp = Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, 82, out)
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }

    override fun onDestroy() {
        try {
            voice?.shutdown()
        } catch (_: Exception) {
        }
        try {
            controller?.clearImageAnalysisAnalyzer()
            controller?.unbind()
        } catch (_: Exception) {
        }
        try {
            detector?.close()
        } catch (_: Exception) {
        }
        bg.shutdown()
        super.onDestroy()
    }

    private fun startCamera() {
        val c = LifecycleCameraController(this)
        c.cameraSelector = CameraSelector.DEFAULT_BACK_CAMERA
        c.bindToLifecycle(this)
        preview.controller = c
        controller = c
        val od = ObjectDetection.getClient(
            ObjectDetectorOptions.Builder()
                .setDetectorMode(ObjectDetectorOptions.STREAM_MODE)
                .enableMultipleObjects()
                .enableClassification()
                .build()
        )
        detector = od
        c.setImageAnalysisAnalyzer(
            bg,
            MlKitAnalyzer(listOf(od), ImageAnalysis.COORDINATE_SYSTEM_VIEW_REFERENCED, ContextCompat.getMainExecutor(this)) { r ->
                try {
                    val objs = r.getValue(od) ?: emptyList()
                    overlay.boxes = objs.map { o ->
                        val best = o.labels.maxByOrNull { it.confidence }
                        ScanOverlay.Box(RectF(o.boundingBox), best?.let { ScanActivity.pl(it.text) } ?: "obiekt", "")
                    }
                } catch (_: Exception) {
                }
            }
        )
    }

    override fun onSensorChanged(event: SensorEvent) {
        when (event.sensor.type) {
            Sensor.TYPE_ROTATION_VECTOR -> {
                SensorManager.getRotationMatrixFromVector(rot, event.values)
                SensorManager.remapCoordinateSystem(rot, SensorManager.AXIS_X, SensorManager.AXIS_Z, remapped)
                SensorManager.getOrientation(remapped, orient)
                overlay.heading = ((Math.toDegrees(orient[0].toDouble()).toFloat() + 360f) % 360f)
            }
            Sensor.TYPE_GRAVITY, Sensor.TYPE_ACCELEROMETER -> {
                val k = if (event.sensor.type == Sensor.TYPE_ACCELEROMETER) 0.15f else 1f
                overlay.gx += (event.values[0] - overlay.gx) * k
                overlay.gy += (event.values[1] - overlay.gy) * k
                overlay.gz += (event.values[2] - overlay.gz) * k
            }
            Sensor.TYPE_PRESSURE -> {
                val alt = SensorManager.getAltitude(SensorManager.PRESSURE_STANDARD_ATMOSPHERE, event.values[0])
                overlay.altitude = if (overlay.altitude.isNaN()) alt else overlay.altitude + (alt - overlay.altitude) * 0.1f
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
}
