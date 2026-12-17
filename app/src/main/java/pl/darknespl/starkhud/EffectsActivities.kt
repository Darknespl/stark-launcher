package pl.darknespl.starkhud

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.camera.core.CameraSelector
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/** Camera radar: compass-projected OpenStreetMap POIs over the live preview. */
class RadarActivity : ComponentActivity(), SensorEventListener {
    companion object {
        private const val REQ_CAMERA_LOCATION = 81
    }

    private lateinit var prefs: Prefs
    private lateinit var preview: PreviewView
    private lateinit var overlay: RadarOverlay
    private lateinit var status: TextView
    private var controller: LifecycleCameraController? = null
    private var sensorManager: SensorManager? = null
    private val rotation = FloatArray(9)
    private val remapped = FloatArray(9)
    private val orientation = FloatArray(3)
    @Volatile private var heading = 0.0
    @Volatile private var location: Location? = null
    @Volatile private var pois: List<MegaLogic.Poi> = emptyList()
    @Volatile private var fetching = false
    private var lastFetchAt = 0L
    private var lastFetchLocation: Location? = null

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
        overlay = RadarOverlay(this) { heading to (location to pois) }
        root.addView(overlay, FrameLayout.LayoutParams(Holo.MATCH, Holo.MATCH))

        val top = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(18), dp(16), dp(10))
            setBackgroundColor(Holo.withAlpha(Holo.BG, 0xB8))
        }
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(Holo.label(this, "RADAR OKOLICY", 21f, Holo.WHITE, Fonts.display), LinearLayout.LayoutParams(0, Holo.WRAP, 1f))
        head.addView(Holo.label(this, "[ X ]", 16f).apply {
            setPadding(dp(12), dp(10), dp(4), dp(10))
            setOnClickListener { finish() }
        })
        top.addView(head)
        status = Holo.label(this, "Uruchamiam kamerę, kompas i lokalizację…", 13f, Holo.CYAN, Fonts.mono)
        top.addView(status)
        top.addView(Holo.label(this, "Miejsca: © OpenStreetMap contributors (ODbL). Radar jest podpowiedzią, nie nawigacją.", 10f, Holo.SOFT).apply {
            setPadding(0, dp(4), 0, 0)
        })
        root.addView(top, FrameLayout.LayoutParams(Holo.MATCH, Holo.WRAP, Gravity.TOP))

        val bottom = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(12), dp(10), dp(12), dp(26))
            setBackgroundColor(Holo.withAlpha(Holo.BG, 0xB8))
        }
        bottom.addView(action("ODŚWIEŻ MIEJSCA") { fetchPois(force = true) }, LinearLayout.LayoutParams(0, Holo.WRAP, 1f).apply { marginEnd = dp(6) })
        bottom.addView(action("PROMIEŃ: ${prefs.radarRadiusM} m") {
            prefs.radarRadiusM = when (prefs.radarRadiusM) {
                300 -> 500
                500 -> 1000
                1000 -> 2000
                2000 -> 3000
                else -> 300
            }
            recreate()
        }, LinearLayout.LayoutParams(0, Holo.WRAP, 1f).apply { marginStart = dp(6) })
        root.addView(bottom, FrameLayout.LayoutParams(Holo.MATCH, Holo.WRAP, Gravity.BOTTOM))
        setContentView(root)

        sensorManager = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        ensurePermissionsAndStart()
    }

    private fun action(text: String, click: () -> Unit): TextView = Holo.label(this, text, 13f, Holo.CYAN, Fonts.display).apply {
        gravity = Gravity.CENTER
        background = Holo.frame(this@RadarActivity, 0x20)
        setPadding(dp(10), dp(13), dp(10), dp(13))
        setOnClickListener { click() }
    }

    private fun ensurePermissionsAndStart() {
        val missing = ArrayList<String>()
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) missing.add(Manifest.permission.CAMERA)
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED &&
            checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED
        ) missing.add(Manifest.permission.ACCESS_FINE_LOCATION)
        if (missing.isNotEmpty()) {
            status.text = "Radar wymaga kamery i lokalizacji. Bez nich nie pokaże miejsc."
            requestPermissions(missing.toTypedArray(), REQ_CAMERA_LOCATION)
        } else {
            startCamera()
            updateLocationAndFetch()
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQ_CAMERA_LOCATION) return
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) startCamera()
        else status.text = "BRAK ZGODY NA KAMERĘ — radar nie może pokazać obrazu."
        if (hasLocationPermission()) updateLocationAndFetch()
        else status.text = "BRAK ZGODY NA LOKALIZACJĘ — kompas działa, ale nie pobiorę miejsc."
    }

    private fun hasLocationPermission(): Boolean =
        checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun startCamera() {
        if (controller != null) return
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            status.text = "BRAK ZGODY NA KAMERĘ — radar nie może pokazać obrazu."
            return
        }
        try {
            val c = LifecycleCameraController(this)
            c.cameraSelector = CameraSelector.DEFAULT_BACK_CAMERA
            c.bindToLifecycle(this)
            preview.controller = c
            controller = c
        } catch (e: Exception) {
            status.text = "BŁĄD KAMERY: ${(e.message ?: "").take(80)}"
        }
    }

    private fun updateLocationAndFetch() {
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED &&
            checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED
        ) return
        val manager = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val providers = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER)
        var best: Location? = null
        for (provider in providers) {
            try {
                val candidate = manager.getLastKnownLocation(provider) ?: continue
                if (best == null || candidate.time > best.time) best = candidate
            } catch (_: Exception) {
            }
        }
        if (best != null) {
            location = best
            fetchPois(force = false)
        } else {
            status.text = "CZEKAM NA LOKALIZACJĘ GPS/sieci… Wyjdź na zewnątrz albo włącz lokalizację."
            try {
                manager.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 2_000L, 5f, { loc ->
                    location = loc
                    fetchPois(force = false)
                }, Looper.getMainLooper())
            } catch (_: Exception) {
            }
        }
    }

    private fun fetchPois(force: Boolean) {
        val loc = location
        if (loc == null) {
            updateLocationAndFetch()
            return
        }
        val now = System.currentTimeMillis()
        val moved = lastFetchLocation?.distanceTo(loc) ?: Float.MAX_VALUE
        if (!force && fetching) return
        if (!force && now - lastFetchAt < 10 * 60_000 && moved < 200f && pois.isNotEmpty()) {
            status.text = "RADAR: ${pois.size} miejsc · promień ${prefs.radarRadiusM} m · dane z pamięci podręcznej"
            return
        }
        fetching = true
        status.text = "POBIERAM MIEJSCA Z OPENSTREETMAP…"
        Thread {
            val result = try {
                queryOverpass(loc.latitude, loc.longitude, prefs.radarRadiusM)
            } catch (e: Exception) {
                null to e
            }
            runOnUiThread {
                fetching = false
                if (isDestroyed) return@runOnUiThread
                val list = result.first
                if (list == null) {
                    status.text = "BRAK DANYCH RADARU: sprawdź internet. ${(result.second?.message ?: "").take(70)}"
                } else {
                    pois = list
                    lastFetchAt = System.currentTimeMillis()
                    lastFetchLocation = Location(loc)
                    status.text = if (list.isEmpty()) {
                        "BRAK MIEJSC w promieniu ${prefs.radarRadiusM} m w OpenStreetMap."
                    } else {
                        "RADAR: ${list.size} miejsc · promień ${prefs.radarRadiusM} m · obracaj telefonem"
                    }
                    overlay.invalidate()
                }
            }
        }.start()
    }

    private fun queryOverpass(lat: Double, lon: Double, radius: Int): Pair<List<MegaLogic.Poi>?, Exception?> {
        val query = """
            [out:json][timeout:20];
            (
              nwr["amenity"~"cafe|restaurant|fast_food|pharmacy|bank|atm|hospital|clinic|police|post_office"](around:$radius,$lat,$lon);
              nwr["shop"](around:$radius,$lat,$lon);
              nwr["tourism"~"attraction|museum|hotel|viewpoint"](around:$radius,$lat,$lon);
              nwr["public_transport"="station"](around:$radius,$lat,$lon);
              nwr["railway"="station"](around:$radius,$lat,$lon);
            );
            out center tags 80;
        """.trimIndent()
        val url = URL("https://overpass-api.de/api/interpreter")
        val conn = url.openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.connectTimeout = 10_000
        conn.readTimeout = 25_000
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
        conn.setRequestProperty("User-Agent", "StarkHUD/1.0 (personal Android launcher; OpenStreetMap radar)")
        try {
            val body = "data=" + URLEncoder.encode(query, "UTF-8")
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val text = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code == 429 || code == 504) throw IllegalStateException("Overpass jest chwilowo przeciążony (HTTP $code).")
            if (code !in 200..299) throw IllegalStateException("HTTP $code")
            val elements = JSONObject(text).optJSONArray("elements") ?: return emptyList<MegaLogic.Poi>() to null
            val out = ArrayList<MegaLogic.Poi>()
            for (i in 0 until elements.length()) {
                val el = elements.optJSONObject(i) ?: continue
                val tags = el.optJSONObject("tags") ?: continue
                val name = tags.optString("name").trim()
                if (name.isEmpty()) continue
                val center = el.optJSONObject("center")
                val pLat = if (center != null) center.optDouble("lat", Double.NaN) else el.optDouble("lat", Double.NaN)
                val pLon = if (center != null) center.optDouble("lon", Double.NaN) else el.optDouble("lon", Double.NaN)
                if (!pLat.isFinite() || !pLon.isFinite()) continue
                val kind = listOf("amenity", "shop", "tourism", "public_transport", "railway")
                    .firstNotNullOfOrNull { key -> tags.optString(key).takeIf { it.isNotBlank() } }
                    .orEmpty()
                out.add(MegaLogic.Poi(name.take(60), kind.take(30), pLat, pLon))
            }
            val sorted = out.distinctBy { it.name.lowercase() to it.kind }
                .sortedBy { MegaLogic.haversineMeters(lat, lon, it.lat, it.lon) }
                .take(MegaLogic.MAX_POIS)
            return sorted to null
        } finally {
            conn.disconnect()
        }
    }

    override fun onResume() {
        super.onResume()
        sensorManager?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)?.let {
            sensorManager?.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME)
        }
    }

    override fun onPause() {
        sensorManager?.unregisterListener(this)
        super.onPause()
    }

    override fun onDestroy() {
        try { controller?.unbind() } catch (_: Exception) {
        }
        super.onDestroy()
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (event.sensor.type != Sensor.TYPE_ROTATION_VECTOR) return
        SensorManager.getRotationMatrixFromVector(rotation, event.values)
        SensorManager.remapCoordinateSystem(rotation, SensorManager.AXIS_X, SensorManager.AXIS_Z, remapped)
        SensorManager.getOrientation(remapped, orientation)
        val raw = (Math.toDegrees(orientation[0].toDouble()) + 360.0) % 360.0
        val delta = MegaLogic.relativeBearing(heading, raw)
        heading = (heading + delta * 0.18 + 360.0) % 360.0
        overlay.invalidate()
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
}

private class RadarOverlay(
    context: Context,
    private val state: () -> Pair<Double, Pair<Location?, List<MegaLogic.Poi>>>
) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Fonts.label }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val (heading, rest) = state()
        val (loc, pois) = rest
        val w = width.toFloat()
        val h = height.toFloat()
        val density = resources.displayMetrics.density

        // Compass strip
        paint.style = Paint.Style.FILL
        paint.color = Holo.withAlpha(Holo.BG, 0x88)
        canvas.drawRect(0f, h * 0.18f, w, h * 0.18f + 42 * density, paint)
        textPaint.textAlign = Paint.Align.CENTER
        for (deg in 0 until 360 step 15) {
            val rel = MegaLogic.relativeBearing(heading, deg.toDouble())
            if (kotlin.math.abs(rel) > 55) continue
            val x = w * (0.5f + (rel / 110.0).toFloat())
            val cardinal = deg % 90 == 0
            paint.color = if (cardinal) Holo.CYAN else Holo.SOFT
            canvas.drawLine(x, h * 0.18f + 28 * density, x, h * 0.18f + (if (cardinal) 40 else 34) * density, paint)
            textPaint.color = paint.color
            textPaint.textSize = (if (cardinal) 15 else 10) * density
            val label = when (deg) {
                0 -> "N"; 90 -> "E"; 180 -> "S"; 270 -> "W"; else -> deg.toString()
            }
            canvas.drawText(label, x, h * 0.18f + 22 * density, textPaint)
        }
        paint.color = Holo.WARN
        canvas.drawLine(w / 2f, h * 0.18f, w / 2f, h * 0.18f + 42 * density, paint.apply { strokeWidth = 2 * density })

        // Reticle
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1.5f * density
        paint.color = Holo.withAlpha(Holo.CYAN, 0xCC)
        canvas.drawCircle(w / 2f, h / 2f, 54 * density, paint)
        canvas.drawLine(w / 2f - 72 * density, h / 2f, w / 2f - 34 * density, h / 2f, paint)
        canvas.drawLine(w / 2f + 34 * density, h / 2f, w / 2f + 72 * density, h / 2f, paint)

        if (loc == null) return
        val projected = pois.mapNotNull { poi ->
            val bearing = MegaLogic.bearingDegrees(loc.latitude, loc.longitude, poi.lat, poi.lon)
            val xFraction = MegaLogic.radarScreenX(heading, bearing, 70.0) ?: return@mapNotNull null
            val distance = MegaLogic.haversineMeters(loc.latitude, loc.longitude, poi.lat, poi.lon)
            Triple(poi, xFraction, distance)
        }.sortedBy { it.third }.take(10)

        projected.forEachIndexed { index, (poi, xFraction, distance) ->
            val x = w * xFraction
            val y = h * (0.38f + (index % 4) * 0.11f)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 1.5f * density
            paint.color = Holo.CYAN
            canvas.drawCircle(x, y, 9 * density, paint)
            canvas.drawLine(x, y + 9 * density, x, y + 28 * density, paint)
            val label = poi.name.take(24)
            val detail = MegaLogic.distanceLabel(distance) + if (poi.kind.isNotEmpty()) " · ${poi.kind}" else ""
            textPaint.textSize = 13 * density
            val boxW = maxOf(textPaint.measureText(label), textPaint.measureText(detail)) + 18 * density
            val left = (x - boxW / 2f).coerceIn(6 * density, w - boxW - 6 * density)
            val top = y + 30 * density
            paint.style = Paint.Style.FILL
            paint.color = Holo.withAlpha(Holo.BG, 0xC8)
            canvas.drawRoundRect(RectF(left, top, left + boxW, top + 48 * density), 6 * density, 6 * density, paint)
            paint.style = Paint.Style.STROKE
            paint.color = Holo.LINE
            canvas.drawRoundRect(RectF(left, top, left + boxW, top + 48 * density), 6 * density, 6 * density, paint)
            textPaint.color = Holo.WHITE
            canvas.drawText(label, left + boxW / 2f, top + 20 * density, textPaint)
            textPaint.color = Holo.CYAN
            textPaint.textSize = 11 * density
            canvas.drawText(detail, left + boxW / 2f, top + 38 * density, textPaint)
        }
    }
}

/** Pepper's-ghost hologram: four mirrored reactor cores for a plastic pyramid. */
class HologramActivity : ComponentActivity() {
    private lateinit var prefs: Prefs
    private lateinit var hologram: HologramView
    private var brightness = 1f

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Fonts.init(this)
        prefs = Prefs(this)
        Holo.apply(prefs.theme)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.statusBarColor = Color.BLACK
        applyStatusBar(true)

        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        hologram = HologramView(this, prefs.reducedMotion)
        root.addView(hologram, FrameLayout.LayoutParams(Holo.MATCH, Holo.MATCH))

        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(24))
            setBackgroundColor(Holo.withAlpha(Color.BLACK, 0xB8))
        }
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(Holo.label(this, "HOLOGRAM PEPPER’S GHOST", 16f, Holo.WHITE, Fonts.display), LinearLayout.LayoutParams(0, Holo.WRAP, 1f))
        head.addView(Holo.label(this, "[ X ]", 16f).apply {
            setPadding(dp(12), dp(10), dp(4), dp(10))
            setOnClickListener { finish() }
        })
        controls.addView(head)
        controls.addView(Holo.label(
            this,
            "Połóż telefon ekranem do góry, postaw piramidę na środku i przygaś światło. Stuknij ekran, aby ukryć/pokazać sterowanie.",
            12f, Holo.SOFT
        ))
        controls.addView(Holo.label(this, "JASNOŚĆ HOLOGRAMU", 11f, Holo.CYAN, Fonts.mono).apply {
            setPadding(0, dp(10), 0, 0)
        })
        controls.addView(SeekBar(this).apply {
            max = 100
            progress = 100
            contentDescription = "Jasność hologramu"
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    brightness = (progress / 100f).coerceIn(0.15f, 1f)
                    hologram.brightness = brightness
                    val attrs = window.attributes
                    attrs.screenBrightness = brightness
                    window.attributes = attrs
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
        })
        root.addView(controls, FrameLayout.LayoutParams(Holo.MATCH, Holo.WRAP, Gravity.BOTTOM))
        hologram.setOnClickListener {
            controls.visibility = if (controls.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }
        setContentView(root)
    }

    override fun onDestroy() {
        hologram.stop()
        super.onDestroy()
    }
}

private class HologramView(context: Context, private val reducedMotion: Boolean) : View(context) {
    var brightness: Float = 1f
        set(value) {
            field = value.coerceIn(0.15f, 1f)
            invalidate()
        }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val startedAt = System.currentTimeMillis()
    private var running = true
    private val ticker = object : Runnable {
        override fun run() {
            if (!running) return
            invalidate()
            postDelayed(this, if (reducedMotion) 250 else 33)
        }
    }

    init {
        setBackgroundColor(Color.BLACK)
        post(ticker)
    }

    fun stop() {
        running = false
        removeCallbacks(ticker)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawColor(Color.BLACK)
        val w = width.toFloat()
        val h = height.toFloat()
        val cx = w / 2f
        val cy = h / 2f
        val size = min(w, h) * 0.34f
        val t = if (reducedMotion) 0f else (System.currentTimeMillis() - startedAt) / 1000f
        val pulse = 1f + sin(t * 2.2f) * 0.045f

        // Four reflections: top, right, bottom, left. Each is rotated so the
        // pyramid reflection appears upright from that side.
        drawCore(canvas, cx, cy - size * 0.72f, size * 0.42f * pulse, 180f, t)
        drawCore(canvas, cx + size * 0.72f, cy, size * 0.42f * pulse, -90f, t)
        drawCore(canvas, cx, cy + size * 0.72f, size * 0.42f * pulse, 0f, t)
        drawCore(canvas, cx - size * 0.72f, cy, size * 0.42f * pulse, 90f, t)

        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1f * resources.displayMetrics.density
        paint.color = Holo.withAlpha(Holo.CYAN, (0x55 * brightness).toInt())
        canvas.drawCircle(cx, cy, size * 0.18f, paint)
    }

    private fun drawCore(canvas: Canvas, cx: Float, cy: Float, r: Float, rotation: Float, t: Float) {
        val density = resources.displayMetrics.density
        canvas.save()
        canvas.translate(cx, cy)
        canvas.rotate(rotation)
        val alpha = (255 * brightness).toInt().coerceIn(0, 255)

        paint.style = Paint.Style.FILL
        paint.color = Holo.withAlpha(Holo.CYAN, (0x28 * brightness).toInt())
        canvas.drawCircle(0f, 0f, r * 1.25f, paint)

        paint.style = Paint.Style.STROKE
        paint.strokeCap = Paint.Cap.ROUND
        for (ring in 0..2) {
            val rr = r * (1f - ring * 0.22f)
            paint.strokeWidth = (if (ring == 0) 3f else 2f) * density
            paint.color = Holo.withAlpha(if (ring == 1) Holo.WHITE else Holo.CYAN, alpha)
            val start = t * (35f + ring * 22f) * if (ring % 2 == 0) 1f else -1f
            for (arc in 0 until 3) {
                canvas.drawArc(RectF(-rr, -rr, rr, rr), start + arc * 120f, 72f, false, paint)
            }
        }
        for (i in 0 until 36) {
            val angle = Math.toRadians((i * 10f + t * 12f).toDouble())
            val inner = r * 1.08f
            val outer = r * if (i % 3 == 0) 1.22f else 1.16f
            paint.strokeWidth = 1.4f * density
            paint.color = Holo.withAlpha(Holo.CYAN, alpha)
            canvas.drawLine(
                (cos(angle) * inner).toFloat(), (sin(angle) * inner).toFloat(),
                (cos(angle) * outer).toFloat(), (sin(angle) * outer).toFloat(), paint
            )
        }
        paint.style = Paint.Style.FILL
        paint.color = Holo.withAlpha(Holo.WHITE, alpha)
        canvas.drawCircle(0f, 0f, r * 0.24f, paint)
        paint.color = Holo.withAlpha(Holo.CYAN, alpha)
        canvas.drawCircle(0f, 0f, r * 0.16f, paint)
        canvas.restore()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_UP) performClick()
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}
