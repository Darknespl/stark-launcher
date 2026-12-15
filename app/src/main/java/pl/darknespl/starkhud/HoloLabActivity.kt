package pl.darknespl.starkhud

import android.Manifest
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.StatFs
import android.os.SystemClock
import android.view.Gravity
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.framework.image.MPImage
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarkerResult
import java.util.concurrent.Executors

/** Holographic workshop: 3D holograms controlled with hand gestures (front camera + MediaPipe). */
class HoloLabActivity : ComponentActivity() {

    companion object {
        const val REQ_CAMERA = 52
    }

    private lateinit var view: HoloLabView
    private lateinit var preview: PreviewView
    private var landmarker: HandLandmarker? = null
    private val bg = Executors.newSingleThreadExecutor()
    private var provider: ProcessCameraProvider? = null
    @Volatile
    private var lastHandAt = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Fonts.init(this)
        val prefs = Prefs(this)
        Holo.apply(prefs.theme)
        window.statusBarColor = Color.BLACK
        applyStatusBar(true)

        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        preview = PreviewView(this).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
            alpha = 0.18f
        }
        root.addView(preview, FrameLayout.LayoutParams(Holo.MATCH, Holo.MATCH))
        view = HoloLabView(this)
        root.addView(view, FrameLayout.LayoutParams(Holo.MATCH, Holo.MATCH))
        root.addView(Holo.label(this, "[ X ]", 16f).apply {
            setPadding(dp(16), dp(16), dp(16), dp(16))
            setOnClickListener { finish() }
        }, FrameLayout.LayoutParams(Holo.WRAP, Holo.WRAP, Gravity.TOP or Gravity.END).apply { topMargin = dp(30) })
        setContentView(root)

        view.lat = prefs.lat
        view.lon = prefs.lon
        view.city = prefs.city
        view.weather = intent.getStringExtra("weather") ?: ""
        readSystem()

        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            startTracking()
        } else {
            requestPermissions(arrayOf(Manifest.permission.CAMERA), REQ_CAMERA)
        }
    }

    private fun readSystem() {
        try {
            val f = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
            val bi = if (Build.VERSION.SDK_INT >= 33) registerReceiver(null, f, Context.RECEIVER_NOT_EXPORTED) else registerReceiver(null, f)
            if (bi != null) {
                view.battery = bi.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) * 100f / maxOf(1, bi.getIntExtra(BatteryManager.EXTRA_SCALE, 100))
                view.temp = bi.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10f
            }
            val st = StatFs(Environment.getDataDirectory().path)
            view.storage = 100f * (1f - st.availableBytes.toFloat() / maxOf(1L, st.totalBytes).toFloat())
            val am = getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val mi = ActivityManager.MemoryInfo()
            am.getMemoryInfo(mi)
            view.ram = 100f * (1f - mi.availMem.toFloat() / maxOf(1L, mi.totalMem).toFloat())
            view.refresh()
        } catch (_: Exception) {
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_CAMERA) {
            if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) startTracking()
            else view.handStatus = "BEZ KAMERY – STERUJ DOTYKIEM"
        }
    }

    private fun startTracking() {
        if (bg.isShutdown) return
        bg.execute {
            try {
                val base = BaseOptions.builder().setModelAssetPath("hand_landmarker.task").build()
                val opts = HandLandmarker.HandLandmarkerOptions.builder()
                    .setBaseOptions(base)
                    .setNumHands(1)
                    .setMinHandDetectionConfidence(0.5f)
                    .setMinHandPresenceConfidence(0.5f)
                    .setMinTrackingConfidence(0.5f)
                    .setRunningMode(RunningMode.LIVE_STREAM)
                    .setResultListener { result: HandLandmarkerResult, _: MPImage -> onHand(result) }
                    .setErrorListener { _: RuntimeException -> }
                    .build()
                landmarker = HandLandmarker.createFromOptions(this, opts)
                view.handStatus = "POKAŻ DŁOŃ PRZEDNIEJ KAMERZE"
            } catch (_: Throwable) {
                view.handStatus = "ŚLEDZENIE DŁONI NIEDOSTĘPNE – STERUJ DOTYKIEM"
            }
            runOnUiThread { if (!isDestroyed && !isFinishing) bindCamera() }
        }
    }

    private fun bindCamera() {
        val fut = ProcessCameraProvider.getInstance(this)
        fut.addListener({
            if (isDestroyed || bg.isShutdown) return@addListener
            try {
                val p = fut.get()
                provider = p
                val pv = Preview.Builder().build()
                pv.setSurfaceProvider(preview.surfaceProvider)
                val an = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                    .build()
                an.setAnalyzer(bg) { img -> analyze(img) }
                p.unbindAll()
                p.bindToLifecycle(this, CameraSelector.DEFAULT_FRONT_CAMERA, pv, an)
            } catch (_: Exception) {
                view.handStatus = "KAMERA NIEDOSTĘPNA – STERUJ DOTYKIEM"
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun analyze(img: ImageProxy) {
        val lm = landmarker
        if (lm == null) {
            img.close()
            return
        }
        try {
            val src = img.toBitmap()
            val rot = img.imageInfo.rotationDegrees
            val bmp = if (rot != 0) {
                val m = Matrix().apply { postRotate(rot.toFloat()) }
                Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
            } else src
            lm.detectAsync(BitmapImageBuilder(bmp).build(), SystemClock.uptimeMillis())
        } catch (_: Throwable) {
        } finally {
            img.close()
        }
        if (SystemClock.uptimeMillis() - lastHandAt > 600) view.hand = null
    }

    private fun onHand(r: HandLandmarkerResult) {
        val hands = r.landmarks()
        if (hands.isEmpty()) {
            if (SystemClock.uptimeMillis() - lastHandAt > 400) {
                view.hand = null
                view.handStatus = "POKAŻ DŁOŃ PRZEDNIEJ KAMERZE"
            }
            return
        }
        val pts = hands[0]
        val arr = FloatArray(42)
        for (i in 0 until minOf(21, pts.size)) {
            arr[i * 2] = 1f - pts[i].x() // mirror: front camera
            arr[i * 2 + 1] = pts[i].y()
        }
        lastHandAt = SystemClock.uptimeMillis()
        view.hand = arr
        view.handStatus = "DŁOŃ NAMIERZONA"
    }

    override fun onDestroy() {
        try {
            provider?.unbindAll()
        } catch (_: Exception) {
        }
        bg.execute {
            try {
                landmarker?.close()
            } catch (_: Throwable) {
            }
        }
        bg.shutdown()
        super.onDestroy()
    }
}
