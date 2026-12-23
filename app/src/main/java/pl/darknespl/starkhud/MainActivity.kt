package pl.darknespl.starkhud

import android.Manifest
import android.app.Activity
import android.app.ActivityManager
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.app.AlertDialog
import android.app.SearchManager
import android.app.role.RoleManager
import android.app.admin.DevicePolicyManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.StatFs
import android.provider.AlarmClock
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.speech.RecognizerIntent
import android.content.ContentValues
import android.provider.MediaStore
import android.widget.FrameLayout
import android.graphics.PorterDuff
import android.graphics.drawable.GradientDrawable
import android.widget.ImageView
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import java.text.Collator
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : Activity(), HudView.Listener {

    companion object {
        const val REQ_HOME = 7
        const val REQ_VOICE = 11
        const val REQ_STEPS = 12
        const val REQ_PERMS = 13
        const val REQ_CONTACTS = 14
        const val REQ_IMPORT = 15
        const val REQ_ONBOARD = 16
        const val REQ_CALENDAR = 17
        const val REQ_MIC = 18
        const val REQ_LOCATION = 19
        const val REQ_BT = 20
        const val REQ_WIDGET_BIND = 731
        const val REQ_WIDGET_CONFIGURE = 732
        const val REQ_FIND_PHONE_MIC = 733
        const val REQ_SERVER_FILE = 734
        val OPEN_WORDS = setOf("open", "otwórz", "otworz", "uruchom", "odpal", "włącz", "wlacz", "run", "pokaż", "pokaz", "start")
        val DEFAULT_FAVS = listOf(
            "com.samsung.android.dialer", "com.google.android.dialer",
            "com.samsung.android.messaging", "com.google.android.apps.messaging",
            "com.sec.android.app.camera", "com.whatsapp", "com.android.chrome",
            "com.spotify.music", "com.google.android.youtube", "com.instagram.android",
            "com.facebook.orca", "com.zhiliaoapp.musically"
        )
    }

    lateinit var prefs: Prefs
    var apps: List<AppEntry> = emptyList()
    var icons: Map<String, Bitmap> = emptyMap()
    var torchOn = false

    private lateinit var hud: HudView
    private lateinit var input: EditText
    private lateinit var output: TextView
    private lateinit var drawer: Drawer
    private lateinit var shade: Shade
    private lateinit var shieldPanel: ShieldPanel
    private lateinit var permissionsPanel: PermissionsPanel
    private lateinit var protocolsPanel: ProtocolsPanel
    private lateinit var dayPanel: DayCenterPanel
    private lateinit var memoryPanel: MemoryPanel
    private lateinit var launcherPanel: LauncherPanel
    private lateinit var securityPanel: SecurityPanel
    private lateinit var screenPanel: ScreenPanel
    private lateinit var effectsPanel: EffectsPanel
    private lateinit var tvPanel: TvPanel
    private lateinit var findPhonePanel: FindPhonePanel
    private lateinit var tylkoStarkPanel: TylkoStarkPanel
    private lateinit var serverPanel: ServerPanel
    private lateinit var automationPanel: AutomationPanel
    private lateinit var diagnosticsPanel: DiagnosticsPanel
    private var pendingServerFilePick: ((android.net.Uri?) -> Unit)? = null
    lateinit var widgetHost: AppWidgetHost
    var pendingWidgetId: Int = -1
    private lateinit var suggestScroll: HorizontalScrollView
    private lateinit var suggestRow: LinearLayout
    private lateinit var musicState: TextView
    private var updateDialogShown = false
    private var pendingRelease: Updater.Release? = null
    private val handler = Handler(Looper.getMainLooper())
    lateinit var voice: Voice
    private lateinit var conversation: Conversation
    private var pendingConversation = false
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val history = ArrayList<Turn>()
    private var aiBusy = false
    private lateinit var options: Options
    private var pendingCommand: String? = null
    private var tomorrow: Weather.Day? = null
    private var events: List<Cal.Ev> = emptyList()
    private var fullWarned = false
    private var lastCharging: Boolean? = null
    private var screenWasOff = false
    // Stark lock screen state: armed only by a real lock cycle, consumed on launch.
    private var lockArmed = false
    private var lockShownForUnlock = false
    private var lockLaunchPending = false
    private var lockUnlockAtMs = 0L
    private var lastWeather = 0L
    private var favApps: List<AppEntry> = emptyList()
    private val appLoadGeneration = AtomicInteger(0)
    private var sensorManager: SensorManager? = null
    private val pl = Locale("pl", "PL")

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
            if (level >= 0 && scale > 0) hud.battery = level * 100 / scale
            val st = i.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
            val nowCharging = st == BatteryManager.BATTERY_STATUS_CHARGING || st == BatteryManager.BATTERY_STATUS_FULL
            hud.charging = nowCharging
            batteryReactions(nowCharging)
            val lvl = hud.battery
            if (lastBatteryLvl > 0 && !nowCharging) {
                for (r in rules) {
                    val th = r.value.toIntOrNull() ?: continue
                    if (r.enabled && r.trigger == Auto.BATTERY && lastBatteryLvl > th && lvl <= th) runRule(r)
                }
            }
            lastBatteryLvl = lvl
            // Automatyzacje Jarvisa: tylko propozycja trybu oszczędnego
            // (powiadomienie), bez zmiany ustawień telefonu.
            JarvisAutomations.checkBattery(this@MainActivity, lvl, nowCharging)
            updateWake()
        }
    }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    screenWasOff = true
                    // A new lock cycle re-arms the Stark screen exactly once.
                    lockArmed = true
                    lockShownForUnlock = false
                    lockLaunchPending = false
                    lockUnlockAtMs = 0L
                }
                Intent.ACTION_USER_PRESENT -> {
                    // Android PIN/fingerprint already succeeded at this point.
                    lockUnlockAtMs = System.currentTimeMillis()
                    maybeShowStarkLockScreen()
                }
            }
        }
    }

    private val packageReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            loadApps()
        }
    }

    private val stepListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            val total = event.values[0]
            val day = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())
            if (prefs.stepDay != day || total < prefs.stepBase) {
                prefs.stepDay = day
                prefs.stepBase = total
            }
            hud.steps = String.format(pl, "%,d", (total - prefs.stepBase).toInt())
            hud.stepsSub = "dziś"
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
    }

    // ---------- v10 state ----------
    private var rules: MutableList<Rule> = ArrayList()
    private lateinit var wake: WakeWord
    private var resumed = false
    private var startupAt = 0L
    private var lastBatteryLvl = -1
    private var headsetOn = false
    private var wifiOn = false

    private val autoReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                Intent.ACTION_TIME_TICK -> onMinuteTick()
                Intent.ACTION_POWER_CONNECTED -> fireTrigger(Auto.CHARGER_ON)
                Intent.ACTION_POWER_DISCONNECTED -> fireTrigger(Auto.CHARGER_OFF)
            }
        }
    }

    private val btReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val dev: android.bluetooth.BluetoothDevice? = try {
                if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(android.bluetooth.BluetoothDevice.EXTRA_DEVICE, android.bluetooth.BluetoothDevice::class.java)
                else legacyDevice(i)
            } catch (_: Exception) {
                null
            }
            val name = try {
                if (Build.VERSION.SDK_INT >= 31 &&
                    c.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
                ) "" else dev?.name ?: ""
            } catch (_: SecurityException) {
                ""
            }
            if (System.currentTimeMillis() - startupAt < 3000) return
            when (i.action) {
                android.bluetooth.BluetoothDevice.ACTION_ACL_CONNECTED -> fireTrigger(Auto.BT_ON, name)
                android.bluetooth.BluetoothDevice.ACTION_ACL_DISCONNECTED -> fireTrigger(Auto.BT_OFF, name)
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun legacyDevice(i: Intent): android.bluetooth.BluetoothDevice? =
        i.getParcelableExtra<android.bluetooth.BluetoothDevice>(android.bluetooth.BluetoothDevice.EXTRA_DEVICE)

    private val headsetTypes = setOf(
        android.media.AudioDeviceInfo.TYPE_WIRED_HEADSET, android.media.AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
        android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, android.media.AudioDeviceInfo.TYPE_USB_HEADSET,
        android.media.AudioDeviceInfo.TYPE_BLE_HEADSET
    )

    private val audioCallback = object : android.media.AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out android.media.AudioDeviceInfo>?) {
            val any = addedDevices?.any { it.isSink && it.type in headsetTypes } == true
            if (any && !headsetOn) {
                headsetOn = true
                if (System.currentTimeMillis() - startupAt > 3000) fireTrigger(Auto.HEADSET_ON)
            }
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out android.media.AudioDeviceInfo>?) {
            val any = removedDevices?.any { it.isSink && it.type in headsetTypes } == true
            if (any && headsetOn) {
                headsetOn = false
                fireTrigger(Auto.HEADSET_OFF)
            }
        }
    }

    private val netCallback = object : android.net.ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: android.net.Network) {
            handler.post {
                if (!wifiOn) {
                    wifiOn = true
                    if (System.currentTimeMillis() - startupAt > 3000) fireTrigger(Auto.WIFI_ON)
                }
            }
        }

        override fun onLost(network: android.net.Network) {
            handler.post {
                if (wifiOn) {
                    wifiOn = false
                    fireTrigger(Auto.WIFI_OFF)
                }
            }
        }
    }

    private var gravBaseX = Float.NaN
    private var gravBaseY = Float.NaN
    private val tiltListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            val gx = event.values[0]
            val gy = event.values[1]
            if (gravBaseX.isNaN()) {
                gravBaseX = gx
                gravBaseY = gy
            }
            gravBaseX += (gx - gravBaseX) * 0.005f
            gravBaseY += (gy - gravBaseY) * 0.005f
            hud.tiltTargetX = ((gravBaseX - gx) / 3.5f).coerceIn(-1f, 1f)
            hud.tiltTargetY = ((gy - gravBaseY) / 3.5f).coerceIn(-1f, 1f)
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
    }

    private val statsTick = object : Runnable {
        override fun run() {
            updateStats()
            handler.postDelayed(this, 5000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        installCrashHandler()
        Fonts.init(this)
        prefs = Prefs(this)
        Holo.apply(prefs.theme)
        setContentView(R.layout.activity_main)
        window.statusBarColor = Holo.BG
        hud = findViewById(R.id.hud)
        input = findViewById(R.id.input)
        output = findViewById(R.id.output)
        drawer = Drawer(this, findViewById(R.id.drawerHost))
        shade = Shade(this, findViewById(R.id.shadeHost))
        shieldPanel = ShieldPanel(this, findViewById(R.id.shieldHost))
        permissionsPanel = PermissionsPanel(this, findViewById(R.id.permissionsHost))
        protocolsPanel = ProtocolsPanel(this, findViewById(R.id.protocolsHost))
        dayPanel = DayCenterPanel(this, findViewById(R.id.dayHost))
        memoryPanel = MemoryPanel(this, findViewById(R.id.memoryHost))
        launcherPanel = LauncherPanel(this, findViewById(R.id.launcherHost))
        securityPanel = SecurityPanel(this, findViewById(R.id.securityHost))
        screenPanel = ScreenPanel(this, findViewById(R.id.screenHost))
        effectsPanel = EffectsPanel(this, findViewById(R.id.effectsHost))
        tvPanel = TvPanel(this, findViewById(R.id.tvHost))
        findPhonePanel = FindPhonePanel(this, findViewById(R.id.findPhoneHost))
        tylkoStarkPanel = TylkoStarkPanel(this, findViewById(R.id.tylkoStarkHost))
        serverPanel = ServerPanel(this, findViewById(R.id.serverHost))
        automationPanel = AutomationPanel(this, findViewById(R.id.automationsHost))
        diagnosticsPanel = DiagnosticsPanel(this, findViewById(R.id.diagnosticsHost))
        widgetHost = AppWidgetHost(this, 7319)
        options = Options(this, findViewById(R.id.optionsHost))
        voice = Voice(this, prefs)
        conversation = Conversation(this)
        voice.onSpeakDone = { onSpeechFinished() }
        NotifService.listen(notifListener)
        hud.listener = this
        hud.markLabel = Workshop.mark(this)
        hud.fullHud = prefs.fullHud
        hud.reducedMotion = prefs.reducedMotion
        hud.bootAnimationEnabled = prefs.bootAnimation
        hud.setOnApplyWindowInsetsListener { _, insets ->
            hud.topInset = if (Build.VERSION.SDK_INT >= 30) {
                insets.getInsets(android.view.WindowInsets.Type.systemBars()).top.toFloat()
            } else {
                @Suppress("DEPRECATION")
                insets.systemWindowInsetTop.toFloat()
            }
            insets
        }
        output.typeface = Fonts.label
        input.typeface = Fonts.mono
        findViewById<TextView>(R.id.prompt).typeface = Fonts.display
        findViewById<View>(R.id.drawerHost).setBackgroundColor(Holo.PANEL)
        findViewById<View>(R.id.shadeHost).setBackgroundColor(0x00000000)
        output.setOnClickListener { hideToast() }

        input.setOnEditorActionListener { _, actionId, event ->
            val isEnter = event != null && event.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN
            if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_DONE || isEnter) {
                val typed = input.text.toString()
                recordHistory(typed)
                runCommand(typed, false)
                true
            } else {
                false
            }
        }
        findViewById<View>(R.id.mic).setOnClickListener { startConversation() }
        // Widoczne wejście do rozmowy z Jarvis Core na serwerze (pierwszy ekran).
        findViewById<View>(R.id.jarvisCore).setOnClickListener {
            startActivity(Intent(this, JarvisActivity::class.java))
        }
        input.setOnFocusChangeListener { _, has ->
            if (has && input.text.isNullOrBlank()) {
                handler.postDelayed({ if (input.hasFocus() && input.text.isNullOrBlank()) showQuickCommands() }, 50)
            } else if (!has && input.text.isNullOrBlank()) {
                suggestScroll.visibility = View.GONE
            }
        }
        suggestScroll = findViewById(R.id.suggestScroll)
        suggestRow = findViewById(R.id.suggestRow)
        musicState = findViewById(R.id.musicState)
        applyThemeToViews()
        findViewById<View>(R.id.musicPrev).setOnClickListener { media(KeyEvent.KEYCODE_MEDIA_PREVIOUS) }
        findViewById<View>(R.id.musicPlay).setOnClickListener { media(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) }
        findViewById<View>(R.id.musicNext).setOnClickListener { media(KeyEvent.KEYCODE_MEDIA_NEXT) }
        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                updateSuggestions(s?.toString() ?: "")
            }
        })


        reg(screenReceiver, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_USER_PRESENT)
        })
        // Process (re)created behind the keyguard: arm for this unlock only.
        try {
            val keyguard = getSystemService(Context.KEYGUARD_SERVICE) as android.app.KeyguardManager
            if (keyguard.isKeyguardLocked) lockArmed = true
        } catch (_: Exception) {
        }
        startupAt = System.currentTimeMillis()
        rules = Auto.load(prefs.rules)
        wake = WakeWord(this)
        reg(batteryReceiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        reg(autoReceiver, IntentFilter().apply {
            addAction(Intent.ACTION_TIME_TICK)
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
        })
        reg(btReceiver, IntentFilter().apply {
            addAction(android.bluetooth.BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction(android.bluetooth.BluetoothDevice.ACTION_ACL_DISCONNECTED)
        })
        try {
            (getSystemService(Context.AUDIO_SERVICE) as AudioManager).registerAudioDeviceCallback(audioCallback, handler)
        } catch (_: Exception) {
        }
        try {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            cm.registerNetworkCallback(
                android.net.NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build(),
                netCallback
            )
        } catch (_: Exception) {
        }
        ensureChannel()
        reg(packageReceiver, IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addDataScheme("package")
        })
        sensorManager = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        loadApps()
        loadHistory()
        if (savedInstanceState == null) {
            if (!prefs.onboarded) {
                handler.postDelayed({ startOnboarding() }, 2600)
            } else {
                askForHomeRole()
            }
            handler.postDelayed({ checkCrashReport() }, 3000)
            handler.postDelayed({ checkWhatsNew() }, 3400)
        }
        handleOpenPanelIntent(intent)
        maybeAutoBackup()
    }

    override fun onResume() {
        super.onResume()
        updateNotifBar()
        resumed = true
        hud.fullHud = prefs.fullHud || prefs.tylkoStark
        applySystemBars(prefs.fullHud || prefs.tylkoStark, prefs.hideStatusBar)
        onPanelVisibilityChanged()
        if (::tylkoStarkPanel.isInitialized && tylkoStarkPanel.isShown) tylkoStarkPanel.refresh()
        if (::permissionsPanel.isInitialized && permissionsPanel.isShown) permissionsPanel.refresh()
        if (::shieldPanel.isInitialized && shieldPanel.isShown) shieldPanel.refresh()
        if (::dayPanel.isInitialized && dayPanel.isShown) dayPanel.refresh()
        if (::findPhonePanel.isInitialized && findPhonePanel.isShown) findPhonePanel.refresh()
        if (::serverPanel.isInitialized && serverPanel.isShown) serverPanel.refresh()
        if (::automationPanel.isInitialized && automationPanel.isShown) automationPanel.refresh()
        if (::diagnosticsPanel.isInitialized && diagnosticsPanel.isShown) diagnosticsPanel.refresh()
        // Połączenie z serwerem: okresowe sprawdzanie przy otwarciu aplikacji
        // (tylko po dobrowolnym sparowaniu; alarm co ok. 15 min ustawia ServerPoll).
        ServerLink.maybePollOnOpen(this)
        // Automatyzacje Jarvisa: alarmy reguł telefonu wracają po restarcie
        // telefonu przy pierwszym otwarciu HUD; tu też łapiemy niską baterię.
        JarvisAutomations.checkOnOpen(this)
        maybeAutoBackup()
        showPendingScreenPreviewIfAny()
        handler.post(statsTick)
        maybeShowStarkLockScreen()
        if (screenWasOff) {
            hud.boot()
            voice.bootSound()
            screenWasOff = false
            maybeBriefing()
            maybeEveningBriefing()
        }
        loadEvents()
        updateNetwork()
        registerSteps()
        registerTilt()
        updateNoteLine()
        refreshWeather(false)
        checkUpdates(false)
        updateWake()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && ::prefs.isInitialized) applySystemBars(prefs.fullHud || prefs.tylkoStark, prefs.hideStatusBar)
    }

    override fun onPause() {
        super.onPause()
        resumed = false
        if (::hud.isInitialized) hud.animationPaused = true
        wake.stop()
        if (::conversation.isInitialized) conversation.stop()
        handler.removeCallbacks(statsTick)
        sensorManager?.unregisterListener(stepListener)
        sensorManager?.unregisterListener(tiltListener)
        gravBaseX = Float.NaN
    }

    override fun onDestroy() {
        NotifService.unlisten(notifListener)
        shade.dispose()
        scope.cancel()
        wake.stop()
        for (r in listOf(screenReceiver, packageReceiver, batteryReceiver, autoReceiver, btReceiver)) {
            try {
                unregisterReceiver(r)
            } catch (_: Exception) {
            }
        }
        try {
            (getSystemService(Context.AUDIO_SERVICE) as AudioManager).unregisterAudioDeviceCallback(audioCallback)
            (getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager).unregisterNetworkCallback(netCallback)
        } catch (_: Exception) {
        }
        stopWidgetHost()
        voice.shutdown()
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        hideAllPanels()
        hideKeyboard(input)
        input.setText("")
        handleOpenPanelIntent(intent)
        if (intent?.getBooleanExtra("jarvis_conversation", false) == true) {
            intent.removeExtra("jarvis_conversation")
            handler.postDelayed({ startConversation() }, 450)
        }
        val ask = intent?.getStringExtra("jarvis_ask")
        if (!ask.isNullOrBlank()) {
            intent?.removeExtra("jarvis_ask")
            handler.postDelayed({ askAI(ask, true) }, 500)
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when {
            serverPanel.isShown -> serverPanel.hide()
            tylkoStarkPanel.isShown -> tylkoStarkPanel.hide()
            findPhonePanel.isShown -> findPhonePanel.hide()
            tvPanel.isShown -> tvPanel.hide()
            effectsPanel.isShown -> effectsPanel.hide()
            screenPanel.isShown -> screenPanel.hide()
            securityPanel.isShown -> securityPanel.hide()
            launcherPanel.isShown -> launcherPanel.hide()
            memoryPanel.isShown -> memoryPanel.hide()
            dayPanel.isShown -> dayPanel.hide()
            protocolsPanel.isShown -> protocolsPanel.hide()
            permissionsPanel.isShown -> permissionsPanel.hide()
            shieldPanel.isShown -> shieldPanel.hide()
            options.isShown -> options.hide()
            shade.isShown -> shade.hide()
            drawer.isShown -> drawer.hide()
            else -> hideKeyboard(input)
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_VOICE && resultCode == RESULT_OK) {
            val text = data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull() ?: return
            recordHistory(text)
            runCommand(text, true)
        }
        if (requestCode == REQ_IMPORT && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            try {
                val raw = contentResolver.openInputStream(uri)?.use { it.bufferedReader().readText() } ?: return
                importBackupText(raw)
            } catch (_: Exception) {
                say("To nie jest poprawna kopia ustawień, sir.")
            }
        }
        if (requestCode == REQ_WIDGET_BIND) {
            val id = pendingWidgetId
            if (resultCode != RESULT_OK || id < 0) {
                if (id >= 0) try { widgetHost.deleteAppWidgetId(id) } catch (_: Exception) {}
                pendingWidgetId = -1
                say("Nie dodano widżetu, sir.")
            } else {
                finishWidgetSetup(id)
            }
        }
        if (requestCode == REQ_WIDGET_CONFIGURE) {
            val id = pendingWidgetId
            pendingWidgetId = -1
            if (resultCode == RESULT_OK && id >= 0) {
                saveWidgetId(id)
                say("Widżet dodany do Studia launchera, sir.", true)
                if (::launcherPanel.isInitialized && launcherPanel.isShown) launcherPanel.refresh()
            } else if (id >= 0) {
                try { widgetHost.deleteAppWidgetId(id) } catch (_: Exception) {}
                say("Konfiguracja widżetu anulowana, sir.")
            }
        }
        if (requestCode == REQ_SERVER_FILE) {
            val callback = pendingServerFilePick
            pendingServerFilePick = null
            callback?.invoke(if (resultCode == RESULT_OK) data?.data else null)
        }
        if (requestCode == REQ_HOME && !prefs.onboarded) onboard(2)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (::permissionsPanel.isInitialized && permissionsPanel.isShown) permissionsPanel.refresh()
        if (requestCode == REQ_STEPS || requestCode == REQ_PERMS || requestCode == REQ_ONBOARD) {
            registerSteps()
            loadEvents()
            updateWake()
        }
        if (requestCode == REQ_CALENDAR) loadEvents()
        if (requestCode == REQ_CONTACTS) {
            val cmd = pendingCommand
            pendingCommand = null
            if (cmd != null && hasPerm(Manifest.permission.READ_CONTACTS)) runCommand(cmd, false)
        }
        if (requestCode == REQ_ONBOARD) onboard(3)
        if (requestCode == REQ_LOCATION) {
            val cmd = pendingCommand
            pendingCommand = null
            if (cmd != null && (hasPerm(Manifest.permission.ACCESS_FINE_LOCATION) || hasPerm(Manifest.permission.ACCESS_COARSE_LOCATION))) {
                runCommand(cmd, false)
            } else if (cmd != null) {
                say("Bez dostępu do lokalizacji nie zapamiętam miejsca, sir.")
            }
        }
        if (requestCode == REQ_FIND_PHONE_MIC) {
            if (hasPerm(Manifest.permission.RECORD_AUDIO)) say("Mikrofon gotowy. Włącz nasłuch w panelu „Gdzie jest telefon”.", true)
            else say("Bez mikrofonu wykrywanie gwizdu/klaskania nie zadziała, sir.", true)
            refreshFindPhonePanel()
        }
        if (requestCode == REQ_MIC && pendingConversation) {
            pendingConversation = false
            if (hasPerm(Manifest.permission.RECORD_AUDIO)) startConversation() else startVoice()
        }
    }

    private fun reg(r: BroadcastReceiver, f: IntentFilter) {
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(r, f, Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(r, f)
        }
    }

    // ---------- HUD callbacks ----------

    override fun onFavorite(index: Int) {
        favApps.getOrNull(index)?.let { launch(it) }
    }

    override fun onFavoriteLong(index: Int) {
        favApps.getOrNull(index)?.let { showAppMenu(it) }
    }

    override fun onEdgeSwipe(panel: String) {
        when (panel) {
            "drawer" -> drawer.show()
            "shade" -> shade.show()
        }
    }

    fun onPanelVisibilityChanged() {
        if (!::hud.isInitialized) return
        val panelOpen = (::drawer.isInitialized && drawer.isShown) ||
            (::shade.isInitialized && shade.isShown) ||
            (::options.isInitialized && options.isShown) ||
            (::shieldPanel.isInitialized && shieldPanel.isShown) ||
            (::permissionsPanel.isInitialized && permissionsPanel.isShown) ||
            (::protocolsPanel.isInitialized && protocolsPanel.isShown) ||
            (::dayPanel.isInitialized && dayPanel.isShown) ||
            (::memoryPanel.isInitialized && memoryPanel.isShown) ||
            (::launcherPanel.isInitialized && launcherPanel.isShown) ||
            (::securityPanel.isInitialized && securityPanel.isShown) ||
            (::screenPanel.isInitialized && screenPanel.isShown) ||
            (::effectsPanel.isInitialized && effectsPanel.isShown) ||
            (::tvPanel.isInitialized && tvPanel.isShown) ||
            (::findPhonePanel.isInitialized && findPhonePanel.isShown) ||
            (::tylkoStarkPanel.isInitialized && tylkoStarkPanel.isShown) ||
            (::serverPanel.isInitialized && serverPanel.isShown) ||
            (::automationPanel.isInitialized && automationPanel.isShown)
        hud.animationPaused = panelOpen || !resumed
    }

    private fun hideAllPanels() {
        if (::drawer.isInitialized && drawer.isShown) drawer.hide()
        if (::shade.isInitialized && shade.isShown) shade.hide()
        if (::options.isInitialized && options.isShown) options.hide()
        if (::shieldPanel.isInitialized && shieldPanel.isShown) shieldPanel.hide()
        if (::permissionsPanel.isInitialized && permissionsPanel.isShown) permissionsPanel.hide()
        if (::protocolsPanel.isInitialized && protocolsPanel.isShown) protocolsPanel.hide()
        if (::dayPanel.isInitialized && dayPanel.isShown) dayPanel.hide()
        if (::memoryPanel.isInitialized && memoryPanel.isShown) memoryPanel.hide()
        if (::launcherPanel.isInitialized && launcherPanel.isShown) launcherPanel.hide()
        if (::securityPanel.isInitialized && securityPanel.isShown) securityPanel.hide()
        if (::screenPanel.isInitialized && screenPanel.isShown) screenPanel.hide()
        if (::effectsPanel.isInitialized && effectsPanel.isShown) effectsPanel.hide()
        if (::tvPanel.isInitialized && tvPanel.isShown) tvPanel.hide()
        if (::findPhonePanel.isInitialized && findPhonePanel.isShown) findPhonePanel.hide()
        if (::tylkoStarkPanel.isInitialized && tylkoStarkPanel.isShown) tylkoStarkPanel.hide()
        if (::serverPanel.isInitialized && serverPanel.isShown) serverPanel.hide()
        if (::automationPanel.isInitialized && automationPanel.isShown) automationPanel.hide()
        onPanelVisibilityChanged()
    }

    private fun handleOpenPanelIntent(intent: Intent?) {
        val panel = intent?.getStringExtra("open_panel") ?: return
        intent.removeExtra("open_panel")
        handler.postDelayed({
            hideAllPanels()
            when (panel) {
                "drawer" -> drawer.show()
                "shade" -> shade.show()
                "options" -> options.show()
                "shield" -> shieldPanel.show()
                "permissions" -> permissionsPanel.show()
                "protocols" -> protocolsPanel.show()
                "day" -> dayPanel.show()
                "memory" -> openMemoryPanel()
                "launcher" -> launcherPanel.show()
                "security" -> openSecurityPanel()
                "screen" -> screenPanel.show()
                "effects" -> effectsPanel.show()
                "tv" -> tvPanel.show()
                "findphone" -> findPhonePanel.show()
                "tylkostark" -> tylkoStarkPanel.show()
                "server" -> openServerPanel()
                "automations" -> openAutomationsPanel()
                "diagnostics" -> openDiagnosticsPanel()
            }
        }, 120L)
    }

    fun openShieldPanel() {
        if (prefs.biometricLock) authenticateSensitive("Tarcza antyoszustwowa") { shieldPanel.show() }
        else shieldPanel.show()
    }
    fun openPermissionsPanel() = permissionsPanel.show()
    fun openProtocolsPanel() = protocolsPanel.show()
    fun openDayCenterPanel() = dayPanel.show()
    fun openMemoryPanel() {
        if (prefs.biometricLock) authenticateSensitive("Pamięć Jarvisa") { memoryPanel.show() }
        else memoryPanel.show()
    }
    fun openLauncherPanel() = launcherPanel.show()
    fun openSecurityPanel() {
        if (prefs.biometricLock) authenticateSensitive("Bezpieczeństwo") { securityPanel.show() }
        else securityPanel.show()
    }
    fun openScreenPanel() = screenPanel.show()
    fun openEffectsPanel() = effectsPanel.show()
    fun openTvPanel() = tvPanel.show()
    fun openFindPhonePanel() = findPhonePanel.show()
    fun openShadePanel() = shade.show()
    fun openTylkoStarkPanel() = tylkoStarkPanel.show()
    fun openServerPanel() {
        if (prefs.biometricLock) authenticateSensitive("Centrum serwera") { serverPanel.show() }
        else serverPanel.show()
    }
    fun openAutomationsPanel() = automationPanel.show()
    fun openDiagnosticsPanel() = diagnosticsPanel.show()

    // Systemowy picker pliku do wysyłki na serwer (SAF, bez nowych uprawnień).
    fun pickServerFile(callback: (android.net.Uri?) -> Unit) {
        pendingServerFilePick = callback
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("*/*")
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(intent, REQ_SERVER_FILE)
        } catch (_: Exception) {
            pendingServerFilePick = null
            say("Nie udało się otworzyć wyboru pliku, sir.")
        }
    }
    fun openDrawerPanel() = drawer.show()
    fun refreshLauncherPanel() { if (::launcherPanel.isInitialized && launcherPanel.isShown) launcherPanel.refresh() }
    fun refreshFindPhonePanel() { if (::findPhonePanel.isInitialized && findPhonePanel.isShown) findPhonePanel.refresh() }
    fun refreshMemoryPanel() { if (::memoryPanel.isInitialized && memoryPanel.isShown) memoryPanel.refresh() }
    fun dayEvents(): List<Cal.Ev> = events
    fun dayWeatherLabel(): String = if (hud.weatherTemp == "--") "BRAK DANYCH" else "${hud.weatherTemp} · ${hud.weatherDesc}"
    fun refreshDayData() {
        loadEvents()
        refreshWeather(true)
    }
    fun sayEventsPublic() = sayEvents(true)
    fun addRulePublic(rule: Rule) = addRule(rule, true)
    fun sortOrbitByUsage() {
        val sorted = prefs.favorites.sortedByDescending { prefs.count(it) }
        prefs.favorites = sorted
        refreshFavorites()
        say("Orbita uporządkowana według częstości użycia, sir.", true)
    }
    fun setReducedMotion(enabled: Boolean) {
        prefs.reducedMotion = enabled
        hud.reducedMotion = enabled
        say(if (enabled) "Ograniczone animacje włączone, sir." else "Pełne animacje włączone, sir.", true)
    }
    fun reloadAppsForIcons() {
        // Drop bitmaps rendered in the previous style immediately; the orbit,
        // drawer (including folders/pins) and both Stark bars then re-render
        // from the new style without needing a data clear or restart.
        icons = emptyMap()
        if (::hud.isInitialized) {
            hud.barIconStyle = prefs.iconStyle
            refreshFavorites()
            hud.invalidate()
        }
        if (::drawer.isInitialized && drawer.isShown) drawer.rebuild()
        AgentService.instance?.refreshOverlays()
        loadApps()
    }
    fun startWidgetHost() { try { widgetHost.startListening() } catch (_: Exception) {} }
    fun stopWidgetHost() { try { widgetHost.stopListening() } catch (_: Exception) {} }

    fun setFullHud(enabled: Boolean, voice: Boolean) {
        if (enabled == prefs.fullHud) {
            applySystemBars(prefs.fullHud, prefs.hideStatusBar)
            say(if (enabled) "Pełny HUD jest już aktywny, sir." else "Pełny HUD jest już wyłączony, sir.", voice)
            return
        }
        prefs.fullHud = enabled
        hud.fullHud = enabled
        if (enabled) prefs.globalBar = true
        applySystemBars(enabled, prefs.hideStatusBar)
        AgentService.instance?.refreshOverlays()
        if (!enabled) {
            say("Pełny HUD wyłączony. Przywróciłem poprzedni wygląd i systemowe paski, sir.", voice)
            return
        }
        say("Pełny HUD aktywny, sir. Przesuń od krawędzi, aby na chwilę zobaczyć paski Androida.", voice)
        if (!prefs.fullHudConfirmed) {
            var decided = false
            lateinit var dialog: AlertDialog
            val revert = Runnable {
                if (!decided && dialog.isShowing) {
                    decided = true
                    dialog.dismiss()
                    setFullHud(false, false)
                    say("Nie było potwierdzenia, więc cofnąłem pełny HUD, sir.", true)
                }
            }
            dialog = AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Zostawić pełny HUD?")
                .setMessage(
                    "Ekran główny, pasek stanu, panel kontrolny i orbita aplikacji są teraz w stylu Stark HUD.\n\n" +
                        "Bezpieczny powrót: Ustawienia → Tryb pełnego HUD-a, komenda „pełny hud wyłącz” albo przesunięcie od krawędzi, aby pokazać paski Androida.\n\n" +
                        "Bez potwierdzenia w ciągu 15 sekund tryb zostanie automatycznie cofnięty."
                )
                .setPositiveButton("Zostaw") { _, _ ->
                    decided = true
                    handler.removeCallbacks(revert)
                    prefs.fullHudConfirmed = true
                }
                .setNegativeButton("Cofnij") { _, _ ->
                    decided = true
                    handler.removeCallbacks(revert)
                    setFullHud(false, false)
                }
                .setOnDismissListener { handler.removeCallbacks(revert) }
                .show()
            handler.postDelayed(revert, 15_000L)
        }
    }

    fun setEdgeGestures(enabled: Boolean) {
        prefs.edgeGestures = enabled
        if (enabled && !prefs.fullHud && !prefs.tylkoStark) setFullHud(true, false)
        if (enabled && AgentService.instance == null) {
            agentSetup()
        } else {
            AgentService.instance?.refreshOverlays()
            say(
                if (enabled) "Gesty Starka aktywne. Akcje stref i wyjątki zmienisz w panelu TYLKO STARK."
                else "Gesty Starka wyłączone, sir.",
                true
            )
        }
    }

    /**
     * Opt-in shell mode. Enabling it composes the already-tested full HUD,
     * Stark bar and gestures; disabling it only leaves the mode and does not
     * silently undo unrelated user choices such as icon style or theme.
     */
    fun setTylkoStark(enabled: Boolean) {
        prefs.tylkoStark = enabled
        if (enabled) {
            prefs.globalBar = true
            prefs.edgeGestures = true
            if (!prefs.fullHud) setFullHud(true, false)
            hud.fullHud = true
            applySystemBars(true, prefs.hideStatusBar)
            AgentService.instance?.refreshOverlays()
            say(
                if (AgentService.instance == null) {
                    "Tryb TYLKO STARK włączony. Do paska i gestów włącz jeszcze agenta ułatwień dostępu z checklisty, sir."
                } else {
                    "Tryb TYLKO STARK aktywny, sir. Android zostaje tylko tam, gdzie system wymusza własne ekrany."
                },
                true
            )
        } else {
            applySystemBars(prefs.fullHud, prefs.hideStatusBar)
            hud.fullHud = prefs.fullHud
            AgentService.instance?.refreshOverlays()
            say("Tryb TYLKO STARK wyłączony. Pełny HUD możesz wyłączyć osobno w ustawieniach, sir.", true)
        }
        if (::tylkoStarkPanel.isInitialized && tylkoStarkPanel.isShown) tylkoStarkPanel.refresh()
    }

    /** Official RoleManager request; only roles with real support are offered. */
    fun requestStarkRole(role: String) {
        if (Build.VERSION.SDK_INT < 29) {
            when (role) {
                "home" -> safeStart(Intent(Settings.ACTION_HOME_SETTINGS))
                "browser" -> safeStart(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))
            }
            return
        }
        val roleName = when (role) {
            "home" -> RoleManager.ROLE_HOME
            "browser" -> RoleManager.ROLE_BROWSER
            else -> return
        }
        val rm = getSystemService(RoleManager::class.java)
        if (rm == null || !rm.isRoleAvailable(roleName)) {
            safeStart(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))
            return
        }
        if (rm.isRoleHeld(roleName)) {
            say("Stark HUD ma już tę rolę, sir.", true)
            return
        }
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(rm.createRequestRoleIntent(roleName), REQ_HOME)
        } catch (_: Exception) {
            safeStart(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))
        }
    }

    /**
     * Shows the Stark screen once per unlock, only after Android's own
     * PIN/fingerprint. Arming survives the keyguard resume (the old code
     * cleared it there, so the screen often never appeared), is consumed
     * before launch so it cannot return after entering the HUD, and expires
     * shortly after ACTION_USER_PRESENT.
     */
    private fun maybeShowStarkLockScreen() {
        if (!::prefs.isInitialized || lockLaunchPending) return
        val keyguard = getSystemService(Context.KEYGUARD_SERVICE) as android.app.KeyguardManager
        // Fallback if USER_PRESENT was missed while this process was recreated
        // behind the keyguard: first unlocked foreground resume starts the window.
        if (lockArmed && resumed && lockUnlockAtMs == 0L && !keyguard.isKeyguardLocked) {
            lockUnlockAtMs = System.currentTimeMillis()
        }
        if (!StarkLockLogic.shouldShow(
                enabled = prefs.starkLockScreen,
                armedByLockCycle = lockArmed,
                keyguardLocked = keyguard.isKeyguardLocked,
                alreadyShownForUnlock = lockShownForUnlock,
                lockVisible = false,
                hudResumed = resumed,
                unlockAtMs = lockUnlockAtMs,
                nowMs = System.currentTimeMillis()
            )
        ) return
        lockLaunchPending = true
        handler.postDelayed({
            lockLaunchPending = false
            val stillOk = StarkLockLogic.shouldShow(
                enabled = prefs.starkLockScreen,
                armedByLockCycle = lockArmed,
                keyguardLocked = keyguard.isKeyguardLocked,
                alreadyShownForUnlock = lockShownForUnlock,
                lockVisible = false,
                hudResumed = resumed,
                unlockAtMs = lockUnlockAtMs,
                nowMs = System.currentTimeMillis()
            )
            if (!stillOk) return@postDelayed
            // Consume before launch: one unlock, one Stark screen, no return.
            lockArmed = false
            lockShownForUnlock = true
            try {
                startActivity(
                    Intent(this, StarkLockActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                )
            } catch (_: Exception) {
                lockShownForUnlock = false
            }
        }, 350L)
    }

    fun batteryLabel(): String = "${hud.battery}%" + if (hud.charging) " ⚡" else ""

    fun bluetoothLabel(): String {
        if (Build.VERSION.SDK_INT >= 31 &&
            checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
        ) return "USTAWIENIA"
        return try {
            @Suppress("DEPRECATION")
            val adapter = android.bluetooth.BluetoothAdapter.getDefaultAdapter()
            when {
                adapter == null -> "BRAK"
                adapter.isEnabled -> "WŁ."
                else -> "WYŁ."
            }
        } catch (_: Exception) {
            "USTAWIENIA"
        }
    }

    fun hudBrightness(): Float {
        val current = window.attributes.screenBrightness
        if (current >= 0f) return current.coerceIn(0.01f, 1f)
        return try {
            (Settings.System.getInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS) / 255f)
                .coerceIn(0.01f, 1f)
        } catch (_: Exception) {
            0.7f
        }
    }

    fun setHudBrightness(value: Float) {
        val attrs = window.attributes
        attrs.screenBrightness = value.coerceIn(0.01f, 1f)
        window.attributes = attrs
    }

    override fun onBox(index: Int) {
        when (index) {
            0 -> {
                refreshWeather(true)
                say(weatherLine())
            }
            1 -> {
                if (Build.VERSION.SDK_INT >= 29 &&
                    checkSelfPermission(Manifest.permission.ACTIVITY_RECOGNITION) != PackageManager.PERMISSION_GRANTED
                ) {
                    requestPermissions(arrayOf(Manifest.permission.ACTIVITY_RECOGNITION), REQ_STEPS)
                } else {
                    say("Dziś zrobiłeś ${hud.steps} kroków, sir.")
                }
            }
            2 -> openWifi()
        }
    }

    override fun onReactorTap() {
        if (voice.speaking || conversation.listening) {
            voice.stop()
            startConversation()
            return
        }
        say("Moc reaktora ${hud.battery}%. Wszystkie systemy sprawne, sir.")
    }

    override fun onVoice() {
        startConversation()
    }

    // ---------- conversation ----------

    fun startConversation() {
        if (!conversation.available()) {
            startVoice()
            return
        }
        if (!hasPerm(Manifest.permission.RECORD_AUDIO)) {
            pendingConversation = true
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC)
            return
        }
        wake.stop()
        voice.stop()
        hideKeyboard(input)
        voice.ping()
        conversation.start()
    }

    fun onConvState(state: Int) {
        hud.voiceState = state
        if (state == 0) hud.voiceLevel = 0f
    }

    fun onVoiceLevel(level: Float) {
        hud.voiceLevel = level
    }

    fun onPartialSpeech(text: String) {
        say("›  $text")
    }

    fun onConversationInput(text: String) {
        val low = text.lowercase(Locale.ROOT).trim('.', '!', ' ')
        recordHistory(text)
        if (low in setOf("dziękuję", "dzięki", "to wszystko", "koniec", "nic", "nieważne", "stop") || low.startsWith("dziękuję")) {
            conversation.stop()
            say("Do usług, sir.", true)
            return
        }
        runCommand(text, true)
        handler.postDelayed({
            if (conversation.active && !voice.speaking && !aiBusy && !conversation.listening) conversation.continueAfterSpeech()
        }, 1800)
    }

    fun onConversationEnd(silent: Boolean) {
        hud.voiceState = 0
        if (silent) say("Do usług, sir.")
        updateWake()
    }

    private fun onSpeechFinished() {
        if (conversation.active && prefs.conversation) {
            hud.voiceState = 1
            conversation.continueAfterSpeech()
        } else {
            if (conversation.active) conversation.stop()
            hud.voiceState = 0
            updateWake()
        }
    }

    override fun onDoubleTap() {
        val dpm = getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
        if (dpm.isAdminActive(ComponentName(this, AdminReceiver::class.java))) {
            dpm.lockNow()
        } else {
            say("Do blokady podwójnym stuknięciem potrzebna jest zgoda. Wpisz: blokada")
        }
    }

    override fun onSwipeUp() {
        drawer.show()
    }

    private val notifListener: () -> Unit = { updateNotifBar() }

    private val scamWarned = HashSet<String>()

    private fun updateNotifBar() {
        val items = NotifService.items
        if (prefs.scamShield) {
            for (item in items) {
                val text = item.title + " " + item.text
                if (item.key !in scamWarned && Helpers.isLikelyScam(text)) {
                    scamWarned.add(item.key)
                    recordScamEntry(item.app, text, Helpers.scamScore(text), test = false)
                    say("Uwaga, sir. Podejrzana wiadomość w ${item.app} — wygląda na próbę oszustwa. Nie klikaj linku i nie podawaj kodów.", true)
                    break
                }
            }
        }
        hud.barCount = items.size
        hud.barIconStyle = prefs.iconStyle
        hud.barIcons = items.distinctBy { it.pkg }.mapNotNull { it.icon }.take(7)
        hud.invalidate()
    }

    override fun onStatusBar() {
        if (!NotifService.enabled(this) && !prefs.notifAsked) {
            prefs.notifAsked = true
            notifSetup()
            return
        }
        shade.show()
    }

    fun notifSetup() {
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Pasek Starka z powiadomieniami")
            .setMessage(
                "Żeby górny pasek nakładki pokazywał powiadomienia, J.A.R.V.I.S. potrzebuje dostępu do powiadomień.\n\n" +
                    "1. Jeśli opcja będzie wyszarzona: Informacje o aplikacji → menu ⋮ → „Zezwól na ustawienia z ograniczeniami”.\n\n" +
                    "2. Dostęp do powiadomień → Stark HUD → włącz.\n\n" +
                    "Powiadomienia zostają w telefonie – nigdzie ich nie wysyłam."
            )
            .setPositiveButton("Dostęp do powiadomień") { _, _ -> safeStart(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
            .setNeutralButton("Informacje o aplikacji") { _, _ ->
                safeStart(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
            }
            .setNegativeButton("Później", null)
            .show()
    }

    private fun readNotifications(voice: Boolean) {
        if (!NotifService.enabled(this)) {
            notifSetup()
            return
        }
        val items = NotifService.items
        if (items.isEmpty()) {
            say("Brak nowych powiadomień, sir.", voice)
            return
        }
        val top = items.take(5).joinToString(". ") { it.app + ": " + listOf(it.title, it.text.take(80)).filter { s -> s.isNotEmpty() }.joinToString(", ") }
        say("Masz ${items.size} powiadomień. $top.", voice)
    }

    override fun onSwipeDown() {
        shade.show()
    }

    // ---------- apps ----------

    private fun loadApps() {
        val generation = appLoadGeneration.incrementAndGet()
        val iconStyle = prefs.iconStyle
        Thread {
            val pm = packageManager
            val query = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val col = Collator.getInstance(pl)
            @Suppress("DEPRECATION")
            val found = pm.queryIntentActivities(query, 0)
                .filter { it.activityInfo.packageName != packageName }
                .map { ri ->
                    Pair(
                        AppEntry(
                            ri.loadLabel(pm).toString(), ri.activityInfo.packageName, ri.activityInfo.name,
                            categorize(ri.activityInfo.packageName, ri.activityInfo.applicationInfo?.category ?: -1)
                        ),
                        ri.loadIcon(pm)
                    )
                }
                .sortedWith(Comparator { x, y -> col.compare(x.first.label, y.first.label) })
            val list = found.map { it.first }
            val iconSize = dp(48)
            val iconMap = HashMap<String, Bitmap>()
            for ((app, icon) in found) {
                iconMap[app.key] = try {
                    Icons.render(icon, app.label, iconSize, iconStyle, Holo.CYAN)
                } catch (_: Exception) {
                    Icons.render(null, app.label, iconSize, iconStyle, Holo.CYAN)
                }
            }
            runOnUiThread {
                // A slower load started before a style change must not restore
                // bitmaps rendered in the old style.
                if (generation != appLoadGeneration.get()) return@runOnUiThread
                apps = list
                icons = iconMap
                if (!prefs.hasFavorites()) prefs.favorites = defaultFavorites()
                refreshFavorites()
                if (::drawer.isInitialized && drawer.isShown) drawer.rebuild()
            }
        }.start()
    }

    private fun defaultFavorites(): List<String> {
        val out = ArrayList<String>()
        for (p in DEFAULT_FAVS) {
            if (out.size >= 6) break
            val app = apps.firstOrNull { it.pkg == p } ?: continue
            if (app.key !in out) out.add(app.key)
        }
        if (out.size < 4) {
            for (app in apps) {
                if (out.size >= 6) break
                if (app.key !in out) out.add(app.key)
            }
        }
        return out
    }

    private fun refreshFavorites() {
        favApps = prefs.favorites.mapNotNull { k -> apps.firstOrNull { it.key == k } }
        hud.setFavorites(
            favApps.map { icons[it.key] ?: Icons.render(null, it.label, dp(48), prefs.iconStyle, Holo.CYAN) },
            favApps.map { it.label }
        )
    }

    fun launch(app: AppEntry) {
        val i = Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_LAUNCHER)
            .setClassName(app.pkg, app.cls)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        if (safeStart(i)) {
            hud.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
            prefs.bump(app.key)
            hideKeyboard(input)
            if (drawer.isShown) drawer.hide()
        }
    }

    fun openApp(pkg: String) {
        val i = packageManager.getLaunchIntentForPackage(pkg) ?: return
        safeStart(i)
    }

    fun appLabel(pkg: String): String {
        apps.firstOrNull { it.pkg == pkg }?.let { return it.label }
        return try {
            @Suppress("DEPRECATION")
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
        } catch (_: Exception) {
            pkg
        }
    }

    fun showAppMenu(app: AppEntry) {
        val isFav = prefs.favorites.contains(app.key)
        val isPinned = prefs.pinnedApps.contains(app.key)
        val opts = arrayOf(
            if (isFav) "Usuń z orbity" else "Dodaj do orbity",
            if (isPinned) "Odepnij aplikację" else "Przypnij aplikację",
            "Dodaj do folderu…",
            "Ukryj aplikację",
            "Informacje o aplikacji",
            "Odinstaluj"
        )
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(app.label)
            .setItems(opts) { _, which ->
                when (which) {
                    0 -> toggleFavorite(app)
                    1 -> togglePinnedApp(app)
                    2 -> addAppToFolderDialog(app)
                    3 -> {
                        prefs.hidden = prefs.hidden + app.key
                        drawer.rebuild()
                        say("Ukryłem ${app.label}. Przywrócisz ją komendą: ukryte")
                    }
                    4 -> safeStart(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + app.pkg)))
                    5 -> safeStart(Intent(Intent.ACTION_DELETE, Uri.parse("package:" + app.pkg)))
                }
            }
            .show()
    }

    private fun toggleFavorite(app: AppEntry) {
        val list = prefs.favorites.toMutableList()
        if (list.contains(app.key)) {
            list.remove(app.key)
            say("Usunąłem ${app.label} z orbity.")
        } else {
            if (list.size >= 8) {
                say("Orbita jest pełna (maks. 8). Najpierw usuń jakąś aplikację.")
                return
            }
            list.add(app.key)
            say("Dodałem ${app.label} do orbity.")
        }
        prefs.favorites = list
        refreshFavorites()
    }

    fun showHiddenDialog() {
        val keys = prefs.hidden.toList()
        if (keys.isEmpty()) {
            say("Nie masz ukrytych aplikacji, sir.")
            return
        }
        val labels = keys.map { k -> apps.firstOrNull { it.key == k }?.label ?: k }.toTypedArray()
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Ukryte – stuknij, aby przywrócić")
            .setItems(labels) { _, which ->
                prefs.hidden = prefs.hidden - keys[which]
                drawer.rebuild()
                say("Przywróciłem ${labels[which]}.")
            }
            .show()
    }

    private fun findApp(q: String): AppEntry? {
        val s = q.lowercase(Locale.ROOT).trim()
        if (s.isEmpty()) return null
        return apps.firstOrNull { it.label.lowercase(Locale.ROOT) == s }
            ?: apps.firstOrNull { it.label.lowercase(Locale.ROOT).startsWith(s) }
            ?: apps.firstOrNull { it.label.lowercase(Locale.ROOT).contains(s) }
            ?: apps.firstOrNull { s.contains(it.label.lowercase(Locale.ROOT)) && it.label.length >= 3 }
    }

    private fun openByName(q: String, voice: Boolean) {
        val name = q.removePrefix("aplikację ").removePrefix("aplikacje ").removePrefix("aplikacja ")
        val app = findApp(name)
        if (app != null) {
            say("Uruchamiam ${app.label}, sir.", voice)
            launch(app)
        } else {
            if (prefs.aiMode != "off" && q.trim().contains(' ')) {
                askAI(q, voice)
            } else {
                say("Nie znalazłem \"$name\", sir. Wpisz help albo zapytaj mnie pełnym zdaniem.", voice)
            }
        }
    }

    // ---------- commands ----------

    // Komendy połączenia z serwerem Stark Control. Uwaga: samo „backup” /
    // „kopia” nadal oznacza kopię ustawień telefonu (jak dotąd) — backup
    // serwera wymaga jawnego „backup serwera”.
    private fun handleServerCommand(low: String, voice: Boolean): Boolean {
        when (low) {
            "serwer", "centrum serwera", "panel serwera", "stark control" -> {
                openServerPanel()
                return true
            }
            "sprawdź serwer", "sprawdz serwer", "status serwera", "jak serwer" -> {
                sayServerStatus(voice, lastBuildOnly = false)
                return true
            }
            "ostatni build", "ostatni build na serwerze", "jaki ostatni build" -> {
                sayServerStatus(voice, lastBuildOnly = true)
                return true
            }
            "zbuduj aktualizację", "zbuduj aktualizacje", "zbuduj nowy build" -> {
                if (!ServerLink.isPaired(this)) {
                    say("Najpierw sparuj telefon z serwerem w Centrum serwera, sir.", voice)
                    openServerPanel()
                } else {
                    serverPanel.confirmBuild()
                }
                return true
            }
            "backup serwera", "zrób backup serwera", "zrob backup serwera" -> {
                if (!ServerLink.isPaired(this)) {
                    say("Najpierw sparuj telefon z serwerem w Centrum serwera, sir.", voice)
                    openServerPanel()
                } else {
                    serverPanel.confirmServerBackup()
                }
                return true
            }
        }
        return false
    }

    // Heartbeat w tle i krótka odpowiedź Jarvisa z danymi serwera.
    private fun sayServerStatus(voice: Boolean, lastBuildOnly: Boolean) {
        if (!ServerLink.isPaired(this)) {
            say(
                "Telefon nie jest sparowany z serwerem, sir. Otwieram Centrum serwera — " +
                    "kod parowania wygenerujesz w panelu Stark Control, w zakładce Urządzenia.",
                voice
            )
            openServerPanel()
            return
        }
        say("Sprawdzam serwer, sir…")
        Thread {
            val message = try {
                val hb = ServerLink.heartbeat(this)
                if (lastBuildOnly) ServerLinkLogic.spokenLastBuild(hb)
                else ServerLinkLogic.spokenSummary(hb, Updater.currentBuild(this), ServerLink.channel(this))
            } catch (e: Exception) {
                val cached = if (lastBuildOnly) ServerLink.lastBuildSummary(this)
                else ServerLink.lastSummary(this)
                val detail = e.message?.take(160) ?: "brak połączenia"
                if (cached.isNotBlank()) {
                    "Nie mogę teraz połączyć się z serwerem ($detail). Ostatnie znane dane: $cached"
                } else {
                    "Nie mogę połączyć się z serwerem Stark Control, sir: $detail"
                }
            }
            runOnUiThread { say(message, voice) }
        }.start()
    }

    /**
     * Commands from the full-HUD package and basic offline actions are handled
     * locally before math, automations or AI, so they never depend on Gemini
     * or a network connection.
     */
    private fun handlePackageCommand(cmd: String, low: String, rest: String, voice: Boolean): Boolean {
        val first = low.substringBefore(' ')
        when {
            low.contains("tylko stark") -> {
                when {
                    low.contains("wyłącz") || low.contains("wylacz") || low.endsWith(" off") -> setTylkoStark(false)
                    low.contains("włącz") || low.contains("wlacz") || low.endsWith(" on") -> setTylkoStark(true)
                    else -> openTylkoStarkPanel()
                }
                return true
            }
            low.contains("pełny hud") || low.contains("pelny hud") -> {
                val enabled = when {
                    low.contains("wyłącz") || low.contains("wylacz") || low.endsWith(" off") -> false
                    low.contains("włącz") || low.contains("wlacz") || low.endsWith(" on") -> true
                    else -> !prefs.fullHud
                }
                setFullHud(enabled, voice)
                return true
            }
            low.contains("gesty krawędziowe") || low.contains("gesty krawedziowe") -> {
                val enabled = when {
                    low.contains("wyłącz") || low.contains("wylacz") || low.endsWith(" off") -> false
                    low.contains("włącz") || low.contains("wlacz") || low.endsWith(" on") -> true
                    else -> !prefs.edgeGestures
                }
                setEdgeGestures(enabled)
                return true
            }
            low == "test tarczy" || low == "przetestuj tarczę" || low == "przetestuj tarcze" -> {
                testScamShield()
                openShieldPanel()
                return true
            }
            low == "tarcza" || low == "ekran tarczy" || low == "tarcza antyoszustwowa" -> {
                openShieldPanel()
                return true
            }
            low.startsWith("tarcza ") -> {
                prefs.scamShield = !(low.contains("wyłącz") || low.contains("wylacz") || low.endsWith(" off"))
                say(if (prefs.scamShield) "Tarcza antyoszustwowa aktywna, sir." else "Tarcza antyoszustwowa wyłączona, sir.", voice)
                return true
            }
            low == "uprawnienia" || low == "ekran uprawnień" || low == "ekran uprawnien" -> {
                permissionsPanel.show()
                return true
            }
            low == "protokoły" || low == "protokoly" || low == "moje protokoły" || low == "moje protokoly" -> {
                protocolsPanel.show()
                return true
            }
            low == "nowy protokół" || low == "nowy protokol" || low == "dodaj protokół" || low == "dodaj protokol" -> {
                createCustomProtocolDialog()
                return true
            }
            low.startsWith("usuń protokół ") || low.startsWith("usun protokol ") -> {
                val name = cmd.substringAfter(' ', "").substringAfter(' ', "").trim()
                confirmDeleteCustomProtocol(name)
                return true
            }
            first == "protokół" || first == "protokol" || first == "protocol" -> {
                runProtocol(rest, voice)
                return true
            }
            low == "kopia automatyczna" || low == "automatyczna kopia" -> {
                val file = SettingsBackup.maybeCreate(this, prefs, force = true)
                say(if (file != null) "Automatyczna kopia ustawień zapisana, sir." else "Nie udało się zapisać kopii, sir.", voice)
                return true
            }
            low == "przywróć kopię" || low == "przywroc kopie" || low == "przywróć automatyczną kopię" -> {
                restoreAutoBackup()
                return true
            }
        }

        return when (PackageLogic.offlineCommandKind(cmd)) {
            "torch" -> {
                toggleTorch(
                    when {
                        low.contains("wyłącz") || low.contains("wylacz") || low.contains("zgaś") || low.contains("zgas") -> false
                        low.contains("włącz") || low.contains("wlacz") || low.contains("zapal") -> true
                        else -> null
                    },
                    voice
                )
                true
            }
            "alarm" -> tryAlarm(low, voice)
            "timer" -> tryTimer(low, voice)
            "music" -> tryMusic(low, voice)
            "call" -> {
                val target = Regex("^(zadzwoń|zadzwon|dzwoń|dzwon|połącz|polacz)( się)? (do|z) (.+)$")
                    .find(low)?.groupValues?.get(4)
                if (target == null) false else {
                    callContact(cmd.substring(cmd.length - target.length), false, voice)
                    true
                }
            }
            else -> false
        }
    }

    private fun runCommand(raw: String, voice: Boolean) {
        val cmd = raw.trim()
        input.setText("")
        if (cmd.isEmpty()) return
        val low = cmd.lowercase(Locale.ROOT)
        val first = low.substringBefore(' ')
        val rest = cmd.substringAfter(' ', "").trim()
        recordHabit(cmd)
        if (handleServerCommand(low, voice)) return
        if (handleMegaCommand(cmd, low, rest, voice)) return
        if (handlePackageCommand(cmd, low, rest, voice)) return
        if (Calc.looksLikeMath(cmd)) {
            val r = Calc.eval(cmd)
            say(if (r == null) "Nie umiem tego policzyć, sir." else "$cmd = ${Calc.format(r)}", voice)
            return
        }
        val parsedRule = Auto.parse(cmd)
        if (parsedRule != null) {
            addRule(parsedRule, voice)
            return
        }
        if (looksLikeRule(low) && aiAvailable()) {
            aiRule(cmd, voice)
            return
        }
        when {
            low == "automatyzacje" || low == "automatyzacje jarvisa" ||
                low == "reguły" || low == "reguly" -> {
                showAutomations()
                return
            }
            low == "test automatyzacji" || low == "przetestuj automatyzacje" -> {
                testAutomationNotification()
                return
            }
            (first == "ogłoś" || first == "oglos") && rest.isNotEmpty() -> {
                say(rest, true)
                return
            }
            low == "nasłuch" || low == "nasluch" || low.startsWith("słowo wybudzające") || low.startsWith("slowo wybudzajace") -> {
                toggleWake()
                return
            }
            low == "raport" || low == "raport dnia" -> {
                eveningReport(true)
                return
            }
            low.startsWith("pasek") || low.startsWith("pasek stanu") -> {
                prefs.hideStatusBar = when {
                    low.endsWith("on") || low.endsWith("pokaż") || low.endsWith("pokaz") -> false
                    low.endsWith("off") || low.endsWith("ukryj") -> true
                    else -> !prefs.hideStatusBar
                }
                applyStatusBar(prefs.hideStatusBar)
                say(if (prefs.hideStatusBar) "Pasek stanu ukryty. Przesuń od góry, żeby go na chwilę zobaczyć." else "Pasek stanu widoczny.")
                return
            }
            low == "co nowego" || low == "changelog" || low == "warsztat" -> {
                Workshop.showChanges(this)
                return
            }
            low == "diagnostyka" || low == "diagnostyka profesjonalizacja" ||
                low == "profesjonalizacja" || low.startsWith("otwórz diagnostyk") ||
                low.startsWith("otworz diagnostyk") -> {
                openDiagnosticsPanel()
                say("Diagnostyka i profesjonalizacja, sir: sparowanie, szybki kanał poleceń, dziennik awarii i raport bez sekretów.", voice)
                return
            }
            low.startsWith("stan zbroi") || low.startsWith("raport zbroi") || low == "status" -> {
                showDiagnostics()
                return
            }
            low in setOf("wiadomości", "wiadomosci", "sms", "smsy", "esemesy", "łączność", "lacznosc", "transmisje", "terminal łączności", "komunikator", "skrzynka", "moje wiadomości") ||
                low.startsWith("pokaż wiadomości") || low.startsWith("pokaz wiadomosci") || low.startsWith("otwórz wiadomości") -> {
                openComms(null)
                return
            }
            low.startsWith("pasek starka") -> {
                if (AgentService.instance == null) {
                    say("Pasek Starka w całym telefonie działa przez usługę agenta, sir. Włącz ją w ułatwieniach dostępu.", voice)
                    agentSetup()
                } else {
                    prefs.globalBar = !(low.contains("wyłącz") || low.contains("wylacz") || low.endsWith(" off"))
                    AgentService.instance?.starkBar?.evaluate()
                    say(if (prefs.globalBar) "Pasek Starka aktywny w całym systemie, sir." else "Przywracam systemowy pasek, sir.", voice)
                }
                return
            }
            low == "powiadomienia" || low == "pokaż powiadomienia" || low == "pokaz powiadomienia" -> {
                shade.show()
                return
            }
            low == "streszczenie" || low.startsWith("streszczenie powiadomień") || low.startsWith("streszczenie powiadomien") || low == "podsumowanie powiadomień" -> {
                if (!NotifService.enabled(this)) notifSetup()
                else say(Helpers.notificationSummary(NotifService.items.map { it.app }), voice)
                return
            }
            low.startsWith("przeczytaj powiadomienia") || low.startsWith("co mam w powiadomieniach") || low == "jakie mam powiadomienia" -> {
                readNotifications(voice)
                return
            }
            low == "warsztat" || low.startsWith("hologram") || low.startsWith("warsztat holo") || low.startsWith("pokaż hologram") || low.startsWith("pokaz hologram") -> {
                openHoloLab()
                if (voice) say("Projektory aktywne, sir.", true)
                return
            }
            (first == "agent" || low.startsWith("zrób w telefonie") || low.startsWith("zrob w telefonie")) -> {
                val goal = when {
                    first == "agent" -> rest
                    else -> cmd.substringAfter("telefonie").trim()
                }
                startAgent(goal, voice)
                return
            }
            low.startsWith("co mówiłem") || low.startsWith("co mowilem") || low.startsWith("co mówiłam") || low.startsWith("co mowilam") ||
                low.startsWith("kiedy ostatnio") || low.startsWith("szukaj w pamięci") || low.startsWith("szukaj w pamieci") ||
                low.startsWith("przypomnij mi co") || low.startsWith("czy mówiłem") || low.startsWith("czy mowilem") -> {
                searchMemory(cmd, voice)
                return
            }
            low == "dziennik" || low == "pamięć długoterminowa" || low == "pamiec dlugoterminowa" -> {
                showJournal()
                return
            }
            low == "hełm" || low == "helm" || low == "ar" || low.startsWith("tryb hełmu") || low.startsWith("tryb helmu") || low.startsWith("załóż hełm") || low.startsWith("widok hełmu") -> {
                openHelmet()
                if (voice) say("Hełm aktywny, sir.", true)
                return
            }
            low == "tłumacz" || low == "tlumacz" || low.startsWith("tryb dyplomaty") || low.startsWith("tłumacz rozmow") -> {
                openTranslator()
                return
            }
        }
        if (tryReminder(low, cmd, voice) || tryEvent(low, cmd, voice)) return
        if (tryMusic(low, voice) || tryAlarm(low, voice) || tryTimer(low, voice)) return
        val fixed = fixTypo(low)
        if (fixed != null && fixed != low) {
            runCommand(fixed, voice)
            return
        }
        val callTarget = Regex("^(zadzwoń|zadzwon|dzwoń|dzwon|połącz|polacz)( się)? (do|z) (.+)$").find(low)?.groupValues?.get(4)
        val smsTarget = Regex("^(napisz|sms|wyślij sms|wiadomość)( do)? (.+)$").find(low)?.groupValues?.get(3)
        when {
            low == "opcje" || low == "konfiguracja" || low.startsWith("ustawienia jarvis") -> options.show()
            first == "motyw" -> if (rest.isEmpty()) nextTheme() else setThemeByName(rest)
            low == "zmień głos" || low == "zmien glos" || low == "głos następny" || low == "nowy głos" -> say(this.voice.nextVoice(), true)
            low == "tapeta" || low.contains("ekran blokady") -> setLockWallpaper()
            low == "kopia" || low == "eksport" || low == "backup" -> exportBackup()
            low == "import" || low == "wczytaj kopię" -> importBackup()
            low == "przewodnik" -> startOnboarding()
            callTarget != null -> callContact(cmd.substring(cmd.length - callTarget.length), false, voice = voice)
            smsTarget != null && (low.startsWith("napisz do") || low.startsWith("sms") || low.startsWith("wyślij sms") || low.startsWith("wiadomość")) ->
                callContact(cmd.substring(cmd.length - smsTarget.length), true, voice = voice)
            low.contains("kalendarz") || low.contains("co mam dziś") || low.contains("co mam dzis") || low.startsWith("plan") ->
                sayEvents(voice)
            low.contains("jutr") && (low.contains("pogod") || low.contains("będzie") || low.contains("bedzie")) -> sayTomorrow(voice)
            low == "aktualizuj" || low == "aktualizacja" || low == "update" -> checkUpdates(true)
            low.startsWith("tryb nocny") || low == "noc" -> setNight(low, voice)
            low == "help" || low == "pomoc" -> say(
                "open <aplikacja>, apps, panel, szukaj <fraza>, 25*4, budzik 7:30, minutnik 10 min, pauza, następna, " +
                    "zadaj pytanie pełnym zdaniem (AI), zapamiętaj <fakt>, co pamiętasz, nowa rozmowa, pobierz ai, " +
                    "przypomnij mi o 18 <co>, przypomnij za 20 min <co>, dodaj na jutro o 15 <co>, " +
                    "zanotuj <treść>, notatki, skaner, protokół dobranoc / dzień dobry / impreza / skupienie, " +
                    "automatyzacje (Automatyzacje Jarvisa), test automatyzacji, codziennie o 23:00 <komenda>, kiedy podłączę słuchawki <komenda>, nasłuch, raport, " +
                    "diagnostyka (stan zbroi), tłumacz (tryb dyplomaty), hełm (widok AR z kamery i „co to?”), warsztat (hologramy 3D sterowane dłonią), wiadomości (terminal łączności SMS), powiadomienia, przeczytaj powiadomienia, pasek starka włącz/wyłącz, agent <zadanie w innej aplikacji>, co mówiłem o <temat>, dziennik, co nowego, " +
                    "zadzwoń do <imię>, napisz do <imię>, kalendarz, pogoda jutro, opcje, motyw, zmień głos, tapeta, " +
                    "tylko stark, tylko stark włącz/wyłącz, pełny hud włącz/wyłącz, gesty krawędziowe, tarcza, test tarczy, uprawnienia, protokoły, nowy protokół, " +
                    "jarvis live, streść to / przetłumacz to / odpowiedz mu, centrum dnia, dodaj zadanie <treść>, zadania, pamięć jarvisa, nawyki, studio launchera, widżety, foldery, bezpieczeństwo, radar, napisy w hełmie, hologram peppers ghost, telewizor, gdzie jest telefon, " +
                    "latarka, pogoda, miasto <nazwa>, bateria, czas, kroki, tryb nocny on/off/auto, aktualizuj, " +
                    "wifi, bluetooth, ustawienia, zablokuj, blokada, powiadomienia, ukryte, głos, home, clear. " +
                    "Przytrzymaj ekran albo [MIC], żeby mówić.", voice
            )
            low == "clear" -> hideToast()
            low == "apps" || low == "aplikacje" || low == "menu" -> drawer.show()
            low == "panel" -> shade.show()
            low.contains("powiadomien") -> openSystemShade()
            low.contains("latark") || low == "torch" || low == "flash" -> toggleTorch(
                when {
                    low.contains("wyłącz") || low.contains("wylacz") || low.contains("zgaś") -> false
                    low.contains("włącz") || low.contains("wlacz") || low.contains("zapal") -> true
                    else -> null
                }, voice
            )
            first == "miasto" && rest.isNotEmpty() -> setCity(rest)
            low.contains("pogod") -> {
                refreshWeather(false)
                say(weatherLine(), voice)
            }
            low.contains("bateri") || low == "battery" ->
                say("Moc reaktora: ${hud.battery}%" + if (hud.charging) ", trwa ładowanie." else ".", voice)
            low.contains("godzin") || low == "czas" || low == "time" ->
                say("Jest " + SimpleDateFormat("HH:mm", pl).format(Date()) + ", sir.", voice)
            low.contains("krok") -> say("Dziś zrobiłeś ${hud.steps} kroków, sir.", voice)
            low.contains("wifi") || low.contains("wi-fi") || low.contains("wi fi") -> openWifi()
            low.contains("bluetooth") -> safeStart(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
            low.startsWith("zablokuj") -> onDoubleTap()
            low == "blokada" -> requestLockAdmin()
            low == "ukryte" -> showHiddenDialog()
            low == "głos" || low == "glos" -> {
                prefs.voiceReplies = !prefs.voiceReplies
                say(if (prefs.voiceReplies) "Odpowiedzi głosowe włączone." else "Odpowiedzi głosowe wyłączone.")
            }
            low == "home" -> safeStart(Intent(Settings.ACTION_HOME_SETTINGS))
            low.contains("ustawieni") || low == "settings" -> safeStart(Intent(Settings.ACTION_SETTINGS))
            low == "jarvis" || low.contains("jesteś tam") -> say("Do usług, sir.", voice)
            first in setOf("szukaj", "wyszukaj", "search", "google", "znajdź", "znajdz") && rest.isNotEmpty() -> webSearch(rest)
            low.startsWith("zadzwoń") || low.startsWith("zadzwon") -> safeStart(Intent(Intent.ACTION_DIAL))
            first == "zapamiętaj" || first == "zapamietaj" -> remember(rest, voice)
            low.startsWith("co pamiętasz") || low.startsWith("co pamietasz") || low == "pamięć" -> recallMemory(voice)
            low.startsWith("zapomnij") -> {
                prefs.memory = emptyList()
                history.clear()
                saveHistory()
                say("Pamięć wyczyszczona, sir.", voice)
            }
            first == "protokół" || first == "protokol" || first == "protocol" -> runProtocol(rest, voice)
            low == "dobranoc" -> runProtocol("dobranoc", voice)
            low == "skaner" || low == "skanuj" || low == "skan" || low.startsWith("co to jest") || low.startsWith("zeskanuj") -> openScanner()
            (first == "zanotuj" || first == "notatka" || first == "notuj") && rest.isNotEmpty() -> addNote(rest, voice)
            low == "notatki" || low.startsWith("co zanotowa") || low == "moje notatki" || low == "pokaż notatki" -> showNotes()
            low == "nowa rozmowa" || low == "reset rozmowy" -> {
                history.clear()
                saveHistory()
                say("Zaczynamy od nowa, sir.", voice)
            }
            first == "ai" || first == "zapytaj" || low.startsWith("jarvis,") -> askAI(if (first == "jarvis,") rest else rest.ifEmpty { cmd }, voice)
            low == "pobierz ai" || low == "jarvis ai" -> setupNano()
            isQuestion(low) && prefs.aiMode != "off" -> askAI(cmd, voice)
            first in OPEN_WORDS && rest.isNotEmpty() -> openByName(rest, voice)
            else -> openByName(cmd, voice)
        }
    }

    // ---------- v3: suggestions, music, alarms, night, updates ----------

    private fun chip(text: String, action: () -> Unit): TextView {
        return Holo.label(this, text, 13f).apply {
            background = Holo.frame(this@MainActivity)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            maxLines = 1
            setOnClickListener {
                performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
                action()
            }
        }
    }

    private fun updateSuggestions(raw: String) {
        val q = raw.trim()
        suggestRow.removeAllViews()
        if (q.isEmpty()) {
            if (input.hasFocus()) showQuickCommands() else suggestScroll.visibility = View.GONE
            return
        }
        val chips = ArrayList<TextView>()
        if (Calc.looksLikeMath(q)) {
            val r = Calc.eval(q)
            if (r != null) {
                val res = Calc.format(r)
                chips.add(chip("= $res") {
                    input.setText(res)
                    input.setSelection(res.length)
                })
            }
        } else {
            val name = stripOpenWord(q).lowercase(Locale.ROOT)
            if (name.isNotEmpty()) {
                val hidden = prefs.hidden
                val matches = apps.filter { it.key !in hidden && it.label.lowercase(Locale.ROOT).contains(name) }
                    .sortedWith(Comparator { x, y ->
                        val sx = if (x.label.lowercase(Locale.ROOT).startsWith(name)) 0 else 1
                        val sy = if (y.label.lowercase(Locale.ROOT).startsWith(name)) 0 else 1
                        if (sx != sy) sx - sy else prefs.count(y.key) - prefs.count(x.key)
                    })
                    .take(5)
                for (app in matches) chips.add(chip("> " + app.label) {
                    input.setText("")
                    launch(app)
                })
            }
            chips.add(chip("szukaj w sieci: $q") {
                input.setText("")
                webSearch(q)
            })
        }
        for (c in chips) {
            val lp = LinearLayout.LayoutParams(Holo.WRAP, Holo.WRAP)
            lp.marginEnd = dp(8)
            suggestRow.addView(c, lp)
        }
        suggestScroll.visibility = View.VISIBLE
        suggestScroll.scrollTo(0, 0)
    }

    private val knownCommands = listOf(
        "aktualizuj", "aplikacje", "ustawienia", "bateria", "pogoda", "latarka", "blokada",
        "bluetooth", "ukryte", "powiadomienia", "zablokuj", "jarvis", "panel", "kroki", "help", "pomoc",
        "tarcza", "uprawnienia", "protokoły"
    )

    private fun fixTypo(low: String): String? =
        Helpers.fixTypo(low, knownCommands, apps.map { it.label })

    private fun editDistance(a: String, b: String): Int = Helpers.editDistance(a, b)

    private fun showQuickCommands() {
        suggestRow.removeAllViews()
        for (h in prefs.history.asReversed().distinct().take(4)) {
            val c = chip("↺ $h") {
                input.setText("")
                hideKeyboard(input)
                recordHistory(h)
                runCommand(h, false)
            }
            val lp = LinearLayout.LayoutParams(Holo.WRAP, Holo.WRAP)
            lp.marginEnd = dp(8)
            suggestRow.addView(c, lp)
        }
        val quick = listOf(
            "pogoda jutro", "co mam dziś", "skaner", "tłumacz", "stan zbroi", "latarka", "minutnik 10 min",
            "centrum dnia", "jarvis live", "streść to", "pamięć jarvisa", "radar", "hologram",
            "pełny hud", "test tarczy", "uprawnienia", "protokoły", "opcje", "help"
        )
        for (cmd in quick) {
            val c = chip(cmd) {
                input.setText("")
                hideKeyboard(input)
                runCommand(cmd, false)
            }
            val lp = LinearLayout.LayoutParams(Holo.WRAP, Holo.WRAP)
            lp.marginEnd = dp(8)
            suggestRow.addView(c, lp)
        }
        suggestScroll.visibility = View.VISIBLE
        suggestScroll.scrollTo(0, 0)
    }

    private fun stripOpenWord(q: String): String = Helpers.stripOpenWord(q, OPEN_WORDS)

    private fun media(code: Int) {
        val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
        handler.postDelayed({ updateStats() }, 600)
    }

    private fun tryMusic(low: String, voice: Boolean): Boolean {
        val about = low.contains("muzyk") || low.contains("piosenk") || low.contains("utw")
        val code = when {
            low == "pauza" || low == "stop" || low.startsWith("zatrzymaj") || (about && (low.contains("wyłącz") || low.contains("pauz"))) ->
                KeyEvent.KEYCODE_MEDIA_PAUSE
            low == "graj" || low == "play" || low.startsWith("wznów") || low.startsWith("wznow") || (about && (low.contains("włącz") || low.contains("graj"))) ->
                KeyEvent.KEYCODE_MEDIA_PLAY
            low.startsWith("następn") || low.startsWith("nastepn") || low == "dalej" || low == "next" || low.contains("przewiń") ->
                KeyEvent.KEYCODE_MEDIA_NEXT
            low.startsWith("poprzedni") || low == "wstecz" || low == "prev" ->
                KeyEvent.KEYCODE_MEDIA_PREVIOUS
            else -> return false
        }
        media(code)
        say(
            when (code) {
                KeyEvent.KEYCODE_MEDIA_PAUSE -> "Wstrzymuję muzykę, sir."
                KeyEvent.KEYCODE_MEDIA_PLAY -> "Wznawiam muzykę, sir."
                KeyEvent.KEYCODE_MEDIA_NEXT -> "Następny utwór."
                else -> "Poprzedni utwór."
            }, voice
        )
        return true
    }

    private fun tryAlarm(low: String, voice: Boolean): Boolean {
        if (!(low.contains("budzik") || low.contains("obudź") || low.contains("obudz") || low.startsWith("alarm"))) return false
        val m = Regex("(\\d{1,2})(?:[:. ](\\d{2}))?").find(low)
        if (m == null) {
            safeStart(Intent(AlarmClock.ACTION_SHOW_ALARMS))
            return true
        }
        val h = m.groupValues[1].toInt()
        val min = m.groupValues[2].toIntOrNull() ?: 0
        if (h > 23 || min > 59) {
            say("Nieprawidłowa godzina, sir.", voice)
            return true
        }
        val i = Intent(AlarmClock.ACTION_SET_ALARM)
            .putExtra(AlarmClock.EXTRA_HOUR, h)
            .putExtra(AlarmClock.EXTRA_MINUTES, min)
            .putExtra(AlarmClock.EXTRA_MESSAGE, "J.A.R.V.I.S.")
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
        if (safeStart(i)) say(String.format(pl, "Budzik ustawiony na %d:%02d, sir.", h, min), voice)
        return true
    }

    private fun tryTimer(low: String, voice: Boolean): Boolean {
        if (!(low.contains("minutnik") || low.contains("timer") || low.startsWith("odlicz"))) return false
        var secs = 0
        Regex("(\\d+)\\s*(godz|h|min|m|sek|s)").findAll(low).forEach { mm ->
            val n = mm.groupValues[1].toInt()
            val u = mm.groupValues[2]
            secs += when {
                u.startsWith("godz") || u == "h" -> n * 3600
                u.startsWith("min") || u == "m" -> n * 60
                else -> n
            }
        }
        if (secs == 0) {
            Regex("(\\d+)").find(low)?.let { secs = it.groupValues[1].toInt() * 60 }
        }
        if (secs <= 0) {
            say("Na ile ustawić minutnik, sir? Np. minutnik 10 minut.", voice)
            return true
        }
        val i = Intent(AlarmClock.ACTION_SET_TIMER)
            .putExtra(AlarmClock.EXTRA_LENGTH, secs)
            .putExtra(AlarmClock.EXTRA_MESSAGE, "J.A.R.V.I.S.")
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
        if (safeStart(i)) say("Minutnik: ${durationText(secs)}. Odliczam, sir.", voice)
        return true
    }

    private fun durationText(secs: Int): String = Helpers.durationText(secs)

    private fun isNight(): Boolean {
        return when (prefs.nightMode) {
            "on" -> true
            "off" -> false
            else -> {
                val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
                h >= 23 || h < 5
            }
        }
    }

    private fun setNight(low: String, voice: Boolean) {
        prefs.nightMode = when {
            low.endsWith("on") || low.endsWith("włącz") || low.endsWith("wlacz") -> "on"
            low.endsWith("off") || low.endsWith("wyłącz") || low.endsWith("wylacz") -> "off"
            low.endsWith("auto") -> "auto"
            else -> if (isNight()) "off" else "on"
        }
        hud.night = isNight()
        val label = when (prefs.nightMode) {
            "on" -> "włączony"
            "off" -> "wyłączony"
            else -> "automatyczny (23:00–5:00)"
        }
        say("Tryb nocny: $label.", voice)
    }

    private fun maybeBriefing() {
        val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val today = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())
        if (!prefs.morningBriefing || h !in 5..11 || prefs.briefDay == today) return
        prefs.briefDay = today
        handler.postDelayed({
            val parts = ArrayList<String>()
            parts.add("Dzień dobry, sir.")
            if (hud.weatherTemp != "--") parts.add("${prefs.city}: ${hud.weatherTemp}, ${hud.weatherDesc}.")
            parts.add("Moc reaktora ${hud.battery}%.")
            if (hud.nextEvent.isNotEmpty()) parts.add("Najbliższe wydarzenie: ${hud.nextEvent}.")
            val openTasks = MegaLogic.decodeTasks(prefs.tasks).filter { !it.done }
            if (openTasks.isNotEmpty()) parts.add(MegaLogic.taskSummary(openTasks))
            val notifs = NotifService.items
            if (notifs.isNotEmpty()) parts.add(Helpers.notificationSummary(notifs.map { it.app }))
            if (hud.steps != "--") parts.add("Wszystkie systemy sprawne.")
            say(parts.joinToString(" "), true)
        }, 3500)
    }

    private fun checkUpdates(manual: Boolean) {
        val now = System.currentTimeMillis()
        if (!manual && now - prefs.lastUpdateCheck < 6 * 3600_000L) return
        prefs.lastUpdateCheck = now
        val channel = ServerLink.channel(this)
        if (manual) say("Sprawdzam aktualizacje na serwerze Stark Control (kanał $channel), sir...")
        Thread {
            val release = try {
                Updater.check(channel)
            } catch (_: Exception) {
                null
            }
            val current = Updater.currentBuild(this)
            runOnUiThread {
                if (release == null) {
                    prefs.updateSource = ""
                    prefs.updateResult = if (channel == ServerLinkLogic.CHANNEL_BETA) {
                        "brak manifestu beta na serwerze Stark Control"
                    } else {
                        "brak połączenia (Stark Control i GitHub)"
                    }
                    if (manual) say(
                        if (channel == ServerLinkLogic.CHANNEL_BETA) {
                            "Nie mogę pobrać manifestu beta z serwera Stark Control, sir. " +
                                "Kanał beta nie przechodzi zapasowo na stable ani GitHub."
                        } else {
                            "Nie mogę połączyć się z serwerem aktualizacji ani z GitHubem, sir."
                        }
                    )
                    return@runOnUiThread
                }
                prefs.updateSource = release.source.label
                val latest = release.build
                when (UpdateLogic.decide(current, latest)) {
                    UpdateLogic.Decision.NEWER -> {
                        prefs.updateResult = "dostępna wersja #$latest"
                        pendingRelease = release
                        offerUpdate(release, current)
                    }
                    UpdateLogic.Decision.EQUAL -> {
                        prefs.updateResult = "aktualna wersja #$current"
                        if (manual) say("Masz najnowszą wersję (#$current) ze źródła ${release.source.label}, sir.")
                    }
                    UpdateLogic.Decision.OLDER -> {
                        prefs.updateResult = "serwer ma starszą wersję #$latest, masz #$current"
                        if (manual) say("Na źródle ${release.source.label} jest wersja #$latest, a Ty masz nowszą #$current, sir.")
                    }
                    UpdateLogic.Decision.UNKNOWN -> {
                        prefs.updateResult = "nie udało się odczytać wersji"
                        if (manual) say("Nie udało się odczytać wersji aktualizacji ze źródła ${release.source.label}, sir.")
                    }
                }
            }
        }.start()
    }

    private fun offerUpdate(release: Updater.Release, current: Int) {
        if (updateDialogShown || isFinishing) return
        updateDialogShown = true
        val size = UpdateLogic.sizeLabel(release.size)
        val message = buildString {
            append("Dostępna jest nowa wersja #${release.build} (masz #$current).")
            append("\nŹródło: ${release.source.label}")
            if (release.source == UpdateLogic.Source.STARK_CONTROL) {
                append(" · kanał ${release.channel}")
            }
            if (size.isNotEmpty()) append("\nRozmiar: $size")
            if (release.notes.isNotBlank()) append("\n\n${release.notes}")
            append("\n\nZainstalować, sir?")
        }
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Aktualizacja Stark HUD")
            .setMessage(message)
            .setPositiveButton("Instaluj") { _, _ -> installUpdate() }
            .setNegativeButton("Później", null)
            .setOnDismissListener { updateDialogShown = false }
            .show()
    }

    private fun installUpdate() {
        val release = pendingRelease
        if (Build.VERSION.SDK_INT >= 26 && !packageManager.canRequestPackageInstalls()) {
            say("Najpierw zezwól Stark HUD na instalowanie aplikacji, sir. Otwieram ustawienie.")
            try {
                startActivity(
                    Intent(
                        android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:$packageName")
                    )
                )
            } catch (_: Exception) {
                say("Nie udało się otworzyć ustawienia instalacji. Włącz je ręcznie: " +
                    "Ustawienia telefonu → Aplikacje → Stark HUD → Zainstaluj nieznane aplikacje.")
            }
            return
        }
        say("Pobieram aktualizację ze źródła ${release?.source?.label ?: "Stark Control"}, sir...")
        Thread {
            try {
                Updater.downloadAndInstall(applicationContext, release)
                runOnUiThread { say("Pobrano ze źródła ${release?.source?.label ?: "Stark Control"}. Zatwierdź instalację, sir.") }
            } catch (e: Exception) {
                runOnUiThread {
                    val detail = e.message?.takeIf { it.isNotBlank() }
                        ?: e.javaClass.simpleName
                    val source = release?.source?.label ?: "Stark Control"
                    say("Aktualizacja ze źródła $source nie powiodła się: $detail")
                    if (!isFinishing) {
                        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                            .setTitle("Aktualizacja nie powiodła się")
                            .setMessage(
                                "Źródło: $source\n\n$detail\n\n" +
                                    "Nic nie zostało zainstalowane. Możesz spróbować ponownie — " +
                                    "aktualizacja pobiera się w aplikacji, bez przeglądarki."
                            )
                            .setPositiveButton("Spróbuj ponownie") { _, _ -> installUpdate() }
                            .setNegativeButton("Zamknij", null)
                            .show()
                    }
                }
            }
        }.start()
    }

    // ---------- v5 ----------

    fun hasPerm(p: String): Boolean = checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

    private fun installCrashHandler() {
        // Lokalny dziennik awarii (retencja, redakcja, podgląd w
        // Diagnostyce); zachowanie przy awarii bez zmian: po zapisie
        // działa poprzedni handler systemu, a pojedynczy ślad dla
        // dialogu po awarii zapisuje CrashJournal jak dotąd.
        CrashJournal.install(this)
    }

    private fun checkCrashReport() {
        val trace = prefs.crash
        if (trace.isEmpty() || isFinishing) return
        // Keep the trace in the diagnostics centre until the user clears it.
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("J.A.R.V.I.S. wykrył awarię")
            .setMessage("Ostatnio launcher się zamknął. Wysłać raport do twórcy na GitHubie? Otworzy się strona, stuknij tam „Submit new issue”.")
            .setPositiveButton("Wyślij") { _, _ ->
                val build = Updater.currentBuild(this)
                val body = "Wersja #$build, Android ${Build.VERSION.RELEASE}, ${Build.MODEL}\n\n```\n${MegaLogic.redactDiagnostic(trace)}\n```"
                val url = "https://github.com/Darknespl/stark-launcher/issues/new?title=" +
                    Uri.encode("Awaria w wersji #$build") + "&body=" + Uri.encode(body)
                safeStart(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            }
            .setNegativeButton("Nie", null)
            .show()
    }

    private fun applyThemeToViews() {
        findViewById<View>(R.id.root).setBackgroundColor(Holo.BG)
        window.navigationBarColor = Holo.BG
        findViewById<View>(R.id.dock).background = Holo.dock(this)
        findViewById<View>(R.id.dockDivider).setBackgroundColor(Holo.DIM)
        output.background = GradientDrawable().apply {
            setColor(Holo.withAlpha(Holo.BG, 0xF2))
            setStroke(dp(1), Holo.CYAN)
            cornerRadius = 10f * resources.displayMetrics.density
        }
        output.setTextColor(Holo.WHITE)
        input.setTextColor(Holo.WHITE)
        input.setHintTextColor(Holo.LINE)
        findViewById<TextView>(R.id.prompt).setTextColor(Holo.CYAN)
        findViewById<TextView>(R.id.jarvisCore).apply {
            setTextColor(Holo.CYAN)
            typeface = Fonts.display
        }
        musicState.setTextColor(Holo.SOFT)
        for (id in listOf(R.id.musicPrev, R.id.musicPlay, R.id.musicNext, R.id.mic)) {
            findViewById<ImageView>(id).setColorFilter(Holo.CYAN, PorterDuff.Mode.SRC_IN)
        }
        findViewById<View>(R.id.optionsHost).setBackgroundColor(Holo.PANEL)
        findViewById<View>(R.id.drawerHost).setBackgroundColor(Holo.PANEL)
        findViewById<View>(R.id.shieldHost).setBackgroundColor(Holo.PANEL)
        findViewById<View>(R.id.permissionsHost).setBackgroundColor(Holo.PANEL)
        findViewById<View>(R.id.protocolsHost).setBackgroundColor(Holo.PANEL)
        for (id in listOf(R.id.dayHost, R.id.memoryHost, R.id.launcherHost, R.id.securityHost, R.id.screenHost, R.id.effectsHost, R.id.tvHost, R.id.findPhoneHost, R.id.serverHost)) {
            findViewById<View>(id).setBackgroundColor(Holo.PANEL)
        }
    }

    fun openOptions() = options.show()

    fun nextTheme() {
        val list = Holo.THEMES
        val idx = list.indexOfFirst { it.id == Holo.theme.id }
        switchTheme(list[(idx + 1) % list.size].id)
    }

    private fun setThemeByName(name: String) {
        val n = name.lowercase(Locale.ROOT).replace(" ", "").replace(".", "")
        val t = Holo.THEMES.firstOrNull { it.id.contains(n) || it.name.lowercase(Locale.ROOT).replace(" ", "").replace(".", "").contains(n) }
        if (t == null) {
            say("Dostępne motywy: " + Holo.THEMES.joinToString(", ") { it.name })
        } else {
            switchTheme(t.id)
        }
    }

    private fun switchTheme(id: String) {
        prefs.theme = id
        val t = Holo.THEMES.first { it.id == id }
        say("Ładuję zbroję: ${t.name}.", true)
        handler.postDelayed({ recreate() }, 900)
    }

    fun cycleNight() {
        prefs.nightMode = when (prefs.nightMode) {
            "auto" -> "on"
            "on" -> "off"
            else -> "auto"
        }
        hud.night = isNight()
    }

    fun openDrawerForOrbit() {
        drawer.show()
        say("Przytrzymaj ikonę aplikacji i wybierz: Dodaj do orbity / Usuń z orbity.")
    }

    fun setLockWallpaper() {
        say("Generuję tapetę ekranu blokady, sir...")
        Thread {
            val ok = try {
                LockWallpaper.setLock(applicationContext)
                true
            } catch (_: Exception) {
                false
            }
            runOnUiThread {
                say(if (ok) "Tapeta ekranu blokady ustawiona. Zablokuj telefon, żeby zobaczyć." else "Nie udało się ustawić tapety, sir.", true)
            }
        }.start()
    }

    fun askCity() {
        val et = EditText(this).apply {
            setText(prefs.city)
            setTextColor(Holo.WHITE)
            setSingleLine(true)
        }
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Miasto pogody")
            .setView(et)
            .setPositiveButton("Zapisz") { _, _ ->
                val v = et.text.toString().trim()
                if (v.isNotEmpty()) setCity(v)
            }
            .setNegativeButton("Anuluj", null)
            .show()
    }

    fun requestAllPermissions(code: Int = REQ_PERMS) {
        val perms = ArrayList<String>()
        if (Build.VERSION.SDK_INT >= 29) perms.add(Manifest.permission.ACTIVITY_RECOGNITION)
        perms.add(Manifest.permission.READ_CONTACTS)
        perms.add(Manifest.permission.CALL_PHONE)
        perms.add(Manifest.permission.READ_CALENDAR)
        if (Build.VERSION.SDK_INT >= 33) perms.add(Manifest.permission.POST_NOTIFICATIONS)
        val missing = perms.filter { !hasPerm(it) }
        if (missing.isEmpty()) {
            say("Wszystkie uprawnienia są już nadane, sir.")
            if (code == REQ_ONBOARD) onboard(3)
            return
        }
        requestPermissions(missing.toTypedArray(), code)
    }

    fun requestLockAdminPublic() = requestLockAdmin()

    fun checkUpdatesPublic() = checkUpdates(true)
    fun checkServerPublic() = sayServerStatus(true, lastBuildOnly = false)
    fun buildServerUpdatePublic() {
        if (!ServerLink.isPaired(this)) {
            say("Najpierw sparuj telefon z serwerem w Centrum serwera, sir.", true)
            openServerPanel()
        } else {
            serverPanel.confirmBuild()
        }
    }

    fun exportBackup() {
        if (Build.VERSION.SDK_INT < 29) {
            say("Eksport wymaga Androida 10 lub nowszego.")
            return
        }
        try {
            val name = "stark_hud_kopia_" + SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date()) + ".json"
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, "application/json")
            }
            val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: throw IllegalStateException()
            contentResolver.openOutputStream(uri)?.use { it.write(prefs.exportJson().toByteArray()) }
            say("Kopia zapisana w Pobranych: $name", true)
        } catch (_: Exception) {
            say("Nie udało się zapisać kopii, sir.")
        }
    }

    fun importBackup() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(i, REQ_IMPORT)
        } catch (_: Exception) {
            say("Nie mogę otworzyć wyboru pliku.")
        }
    }

    fun startOnboarding() {
        onboard(0)
    }

    private fun onboard(step: Int) {
        if (isFinishing) return
        val b = AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert).setCancelable(false)
        when (step) {
            0 -> {
                say("Witaj, sir. Jestem J.A.R.V.I.S. Skonfigurujmy system.", true)
                b.setTitle("Witaj, sir")
                    .setMessage("Jestem J.A.R.V.I.S. W kilku krokach przygotuję system: ekran główny, uprawnienia, pogodę i blokadę.")
                    .setPositiveButton("Zaczynamy") { _, _ -> onboard(1) }
                    .setNegativeButton("Pomiń") { _, _ -> onboard(5) }
            }
            1 -> {
                if (Build.VERSION.SDK_INT < 29) {
                    onboard(2)
                    return
                }
                val rm = getSystemService(RoleManager::class.java)
                if (rm == null || rm.isRoleHeld(RoleManager.ROLE_HOME)) {
                    onboard(2)
                    return
                }
                b.setTitle("1/4  Ekran główny")
                    .setMessage("Ustaw Stark HUD jako aplikację ekranu głównego.")
                    .setPositiveButton("Ustaw") { _, _ -> askForHomeRole() }
                    .setNegativeButton("Pomiń") { _, _ -> onboard(2) }
            }
            2 -> {
                b.setTitle("2/4  Uprawnienia")
                    .setMessage("Otworzę listę uprawnień krok po kroku. Włączysz tylko te funkcje, z których korzystasz; nic nie jest wymuszane naraz.")
                    .setPositiveButton("Otwórz listę") { _, _ ->
                        prefs.onboarded = true
                        permissionsPanel.show()
                    }
                    .setNegativeButton("Pomiń") { _, _ -> onboard(3) }
            }
            3 -> {
                val et = EditText(this).apply {
                    setText(prefs.city)
                    setTextColor(Holo.WHITE)
                    setSingleLine(true)
                }
                b.setTitle("3/4  Miasto pogody")
                    .setView(et)
                    .setPositiveButton("Dalej") { _, _ ->
                        val v = et.text.toString().trim()
                        if (v.isNotEmpty() && v != prefs.city) setCity(v)
                        onboard(4)
                    }
            }
            4 -> {
                b.setTitle("4/4  Blokada ekranu")
                    .setMessage("Chcesz blokować telefon podwójnym stuknięciem w HUD?")
                    .setPositiveButton("Tak") { _, _ ->
                        requestLockAdmin()
                        onboard(5)
                    }
                    .setNegativeButton("Nie") { _, _ -> onboard(5) }
            }
            else -> {
                prefs.onboarded = true
                say("Systemy gotowe, sir. Przytrzymaj ekran, aby mówić. Przesuń w górę po aplikacje, w dół po panel. Wpisz opcje, aby otworzyć ustawienia.", true)
                return
            }
        }
        b.show()
    }

    private fun batteryReactions(nowCharging: Boolean) {
        val prev = lastCharging
        lastCharging = nowCharging
        val lvl = hud.battery
        if (prev != null && prev != nowCharging) {
            if (nowCharging) say("Zasilanie podłączone. Reaktor się ładuje, sir.", true)
            else say("Zasilanie odłączone. Moc reaktora $lvl%.", false)
        }
        if (nowCharging && lvl >= 100 && !fullWarned) {
            fullWarned = true
            if (prev != null) say("Reaktor w pełni naładowany, sir.", true)
        }
        if (!nowCharging) fullWarned = false
        if (!nowCharging && lvl in 1..15 && !prefs.lowWarned) {
            prefs.lowWarned = true
            say("Uwaga, sir. Moc reaktora spadła do $lvl%. Zalecam podłączenie zasilania.", true)
        }
        if (lvl > 20 || nowCharging) prefs.lowWarned = false
        hud.lowPower = !nowCharging && lvl in 1..15
    }

    private fun confirmCall(label: String, number: String, voice: Boolean) {
        val action = if (hasPerm(Manifest.permission.CALL_PHONE)) Intent.ACTION_CALL else Intent.ACTION_DIAL
        if (action == Intent.ACTION_DIAL) {
            say("Otwieram wybieranie numeru: $label, sir.", voice)
            safeStart(Intent(action, Uri.parse("tel:" + Uri.encode(number))))
            return
        }
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Zadzwonić?")
            .setMessage("$label\n$number")
            .setPositiveButton("Zadzwoń") { _, _ ->
                say("Łączę z: $label, sir.", voice)
                safeStart(Intent(Intent.ACTION_CALL, Uri.parse("tel:" + Uri.encode(number))))
            }
            .setNegativeButton("Anuluj") { _, _ -> say("Połączenie anulowane, sir.", voice) }
            .show()
    }

    private fun callContact(name: String, sms: Boolean, voice: Boolean) {
        val directNumber = name.trim()
        if (!sms && directNumber.count { it.isDigit() } >= 3 &&
            directNumber.all { it.isDigit() || it == '+' || it == ' ' || it == '-' }
        ) {
            confirmCall(directNumber, directNumber, voice)
            return
        }
        if (!hasPerm(Manifest.permission.READ_CONTACTS)) {
            pendingCommand = (if (sms) "napisz do " else "zadzwoń do ") + name
            requestPermissions(arrayOf(Manifest.permission.READ_CONTACTS, Manifest.permission.CALL_PHONE), REQ_CONTACTS)
            return
        }
        val hit = try {
            Contacts.find(this, name)
        } catch (_: Exception) {
            null
        }
        if (hit == null) {
            say("Nie znalazłem kontaktu \"$name\", sir.", voice)
            return
        }
        if (sms) {
            say("Wiadomość do: ${hit.name}.", voice)
            safeStart(Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + Uri.encode(hit.number))))
        } else {
            confirmCall(hit.name, hit.number, voice)
        }
    }

    private fun loadEvents() {
        if (!hasPerm(Manifest.permission.READ_CALENDAR)) {
            hud.nextEvent = ""
            return
        }
        Thread {
            val list = try {
                Cal.upcoming(applicationContext, 48, 8)
            } catch (_: Exception) {
                emptyList()
            }
            runOnUiThread {
                events = list
                hud.nextEvent = list.firstOrNull()?.let { Cal.short(it) } ?: ""
            }
        }.start()
    }

    private fun sayEvents(voice: Boolean) {
        if (!hasPerm(Manifest.permission.READ_CALENDAR)) {
            requestPermissions(arrayOf(Manifest.permission.READ_CALENDAR), REQ_CALENDAR)
            return
        }
        loadEvents()
        val today = events.filter { Cal.dayLabel(it.begin) == "DZIŚ" }
        val msg = when {
            today.isNotEmpty() -> "Dziś masz ${today.size}: " + today.joinToString("; ") { Cal.spoken(it) } + "."
            events.isNotEmpty() -> "Dziś nic więcej. Najbliżej: " + Cal.spoken(events.first()) + "."
            else -> "Kalendarz jest pusty na najbliższe dwa dni, sir."
        }
        say(msg, voice)
    }

    private fun weatherWarning(): String? {
        val t = tomorrow ?: return null
        return when {
            t.min <= -8 -> "jutro silny mróz"
            t.rain >= 70 && t.code in 71..86 -> "jutro śnieg"
            t.rain >= 70 -> "jutro deszcz"
            else -> null
        }
    }

    private fun sayTomorrow(voice: Boolean) {
        val t = tomorrow
        if (t == null) {
            refreshWeather(true)
            say("Pobieram prognozę, sir. Zapytaj za chwilę.", voice)
            return
        }
        var msg = "Jutro w mieście ${prefs.city}: od ${t.min.roundToInt()} do ${t.max.roundToInt()} stopni, ${Weather.describe(t.code)}"
        if (t.rain > 0) msg += ", szansa opadów ${t.rain}%"
        msg += "."
        if (t.min <= -8) msg += " Ubierz się ciepło, sir."
        say(msg, voice)
    }

    // ---------- JARVIS AI ----------

    private val questionWords = listOf(
        "jak", "co", "ile", "kiedy", "dlaczego", "czemu", "czy", "kto", "gdzie", "jaki", "jaka", "jakie",
        "który", "która", "które", "opowiedz", "wyjaśnij", "wyjasnij", "powiedz", "napisz", "przetłumacz",
        "przetlumacz", "pomóż", "pomoz", "doradź", "podaj", "wymyśl", "przelicz", "porównaj", "streść"
    )

    private fun isQuestion(low: String): Boolean {
        if (low.endsWith("?")) return true
        val words = low.split(' ').filter { it.isNotBlank() }
        if (words.size < 3) return false
        return words.first().trimEnd(',') in questionWords
    }

    private fun remember(fact: String, voice: Boolean) {
        val f = fact.trim().removePrefix("że ").removePrefix("ze ").trim()
        if (f.isEmpty()) {
            say("Co mam zapamiętać, sir? Np. zapamiętaj że trening mam we wtorki.", voice)
            return
        }
        val before = prefs.memory
        val list = MegaLogic.addMemoryFact(before, f.replaceFirstChar { it.uppercase() })
        if (list == before) {
            say("To już wiem, sir.", voice)
            return
        }
        prefs.memory = list
        say("Zapamiętałem: $f", voice)
    }

    private fun recallMemory(voice: Boolean) {
        val m = prefs.memory
        if (m.isEmpty()) {
            say("Nic jeszcze nie zapamiętałem, sir. Powiedz: zapamiętaj że…", voice)
        } else {
            say("Pamiętam: " + m.takeLast(6).joinToString("; ") + ".", voice)
        }
    }

    private fun systemPrompt(): String {
        val now = SimpleDateFormat("EEEE d MMMM yyyy, HH:mm", pl).format(Date())
        val sb = StringBuilder()
        sb.append("Jesteś J.A.R.V.I.S., osobisty asystent AI w telefonie użytkownika, w stylu z filmów o Iron Manie. ")
        sb.append("Zwracasz się do użytkownika „sir”. Odpowiadasz zawsze po polsku, zwięźle (najwyżej 3 krótkie zdania), ")
        sb.append("bez list, bez markdown i bez emoji, bo odpowiedź jest czytana na głos. ")
        sb.append("Dane z telefonu: teraz $now. Bateria ${hud.battery}%")
        if (hud.charging) sb.append(" (ładuje się)")
        sb.append(". ")
        if (hud.weatherTemp != "--") sb.append("Pogoda w mieście ${prefs.city}: ${hud.weatherTemp}, ${hud.weatherDesc}. ")
        tomorrow?.let { sb.append("Jutro od ${it.min.roundToInt()} do ${it.max.roundToInt()} stopni, ${Weather.describe(it.code)}. ") }
        if (events.isNotEmpty()) sb.append("Najbliższe wydarzenia: " + events.take(3).joinToString("; ") { Cal.spoken(it) } + ". ")
        if (hud.steps != "--") sb.append("Kroki dziś: ${hud.steps}. ")
        val notes = prefs.notes
        if (notes.isNotEmpty()) sb.append("Ostatnie notatki: " + notes.takeLast(5).joinToString("; ") { it.substringAfter('|') } + ". ")
        val mem = prefs.memory
        if (mem.isNotEmpty()) sb.append("Fakty o użytkowniku: " + mem.takeLast(15).joinToString("; ") + ". ")
        sb.append("\nJeśli prośba wymaga działania w telefonie, po odpowiedzi dodaj osobne linie zaczynające się od CMD: ")
        sb.append("z dokładnie jedną komendą w linii. Dozwolone komendy: budzik HH:MM, minutnik N min, latarka on, latarka off, ")
        sb.append("tryb nocny on, tryb nocny off, pauza, graj, następna, poprzednia, open <nazwa aplikacji>, zadzwoń do <imię>, ")
        sb.append("napisz do <imię>, szukaj <fraza>, wifi, bluetooth, motyw <nazwa>, zapamiętaj <fakt>, ")
        sb.append("przypomnij HH:MM <treść>, przypomnij za N min <treść>, wydarzenie dziś|jutro|RRRR-MM-DD HH:MM <tytuł>, ")
        sb.append("zanotuj <treść>, skaner, protokół dobranoc, protokół dzień dobry, protokół impreza, protokół skupienie, ")
        sb.append("ogłoś <tekst>, codziennie o HH:MM <komenda>, kiedy podłączę słuchawki <komenda>, kiedy podłączę ładowarkę <komenda>, ")
        sb.append("kiedy bateria spadnie do N% <komenda>, kiedy połączę się z wifi <komenda>, kiedy wyjdę z domu <komenda>, diagnostyka, tłumacz, hełm, warsztat, agent <zadanie>. ")
        sb.append("Komenda agent <zadanie> uruchamia agenta, który sam obsługuje inne aplikacje (np. agent odpisz Kacprowi na Messengerze że będę o 8, agent wyszukaj na YouTube przepis na naleśniki). Używaj jej tylko, gdy użytkownik prosi o działanie w innej aplikacji, którego nie da się zrobić inną komendą; opisz zadanie dokładnie, z pełną treścią wiadomości. ")
        sb.append("Możesz dodać kilka linii CMD, jeśli prośba ma kilka kroków. ")
        sb.append("Jeśli użytkownik poda o sobie trwały fakt (imię, upodobania, plan tygodnia, ważne osoby), dodaj CMD: zapamiętaj <fakt>. ")
        sb.append("Nie wymyślaj innych komend i nie dodawaj CMD, jeśli użytkownik o nic takiego nie prosi.")
        return sb.toString()
    }

    fun setupNano() {
        scope.launch {
            when (JarvisAI.nanoState()) {
                0 -> say("Gemini Nano jest gotowy, sir. Możesz zadawać pytania.", true)
                1 -> {
                    say("Pobieram model Gemini Nano. Zostań na Wi-Fi, najlepiej z ładowarką, sir.", true)
                    val ok = JarvisAI.downloadNano { msg -> say("Gemini Nano: $msg") }
                    if (ok) {
                        say("Model AI gotowy. Zadaj mi pytanie, sir.", true)
                    } else {
                        val err = JarvisAI.lastError
                        say(
                            "Pobieranie nie powiodło się" + (if (err.isNotEmpty()) ": $err" else "") +
                                ". Zaktualizuj Android AICore w Sklepie Play, podłącz Wi-Fi i ładowarkę, potem wpisz: pobierz ai.", true
                        )
                    }
                }
                2 -> say("Model AI jest właśnie pobierany przez system. Spróbuj za kilka minut, sir.", true)
                else -> say(
                    if (prefs.geminiKey.isNotEmpty()) "AI w telefonie jest niedostępne, ale użyję Gemini w chmurze, sir."
                    else "AI w telefonie jest niedostępne. Dodaj darmowy klucz Gemini w opcjach, sir.", true
                )
            }
        }
    }

    fun aiStatusLabel(cb: (String) -> Unit) {
        scope.launch {
            val nano = when (JarvisAI.nanoState()) {
                0 -> "NANO OK"
                1 -> "NANO DO POBRANIA"
                2 -> "NANO POBIERANIE"
                else -> "NANO BRAK"
            }
            val cloud = if (prefs.geminiKey.isNotEmpty()) " + CHMURA" else ""
            cb(nano + cloud)
        }
    }

    private fun askAI(question: String, voice: Boolean) {
        val q = question.trim()
        if (q.isEmpty()) return
        if (aiBusy) {
            say("Chwileczkę, sir, jeszcze myślę.")
            return
        }
        aiBusy = true
        hud.voiceState = 2
        say("J.A.R.V.I.S. analizuje…")
        val recall = try {
            Journal.search(this, q, prefs.notes, prefs.memory, 6)
        } catch (_: Exception) {
            emptyList()
        }
        val system = systemPrompt() + if (recall.isEmpty()) "" else
            "\nWspomnienia z pamięci długoterminowej, które mogą dotyczyć pytania (użyj ich, jeśli pasują, podając kiedy to było): " + recall.joinToString(" | ")
        val hist = history.toList()
        val mode = prefs.aiMode
        val key = prefs.geminiKey
        val model = prefs.geminiModel
        scope.launch {
            var answer: String? = null
            var error: String? = null
            if (mode == "auto" || mode == "nano") {
                answer = JarvisAI.askNano(system, hist, q)
            }
            if (answer.isNullOrBlank() && mode != "nano" && key.isNotEmpty()) {
                try {
                    answer = withContext(Dispatchers.IO) { JarvisAI.askCloud(key, model, system, hist, q) }
                } catch (e: Exception) {
                    error = e.message
                }
            }
            aiBusy = false
            if (answer.isNullOrBlank()) {
                val msg = when {
                    error != null -> "Błąd chmury AI: " + (error ?: "").take(120)
                    key.isEmpty() -> "AI w telefonie nie odpowiada. Wpisz: pobierz ai, albo dodaj darmowy klucz Gemini w opcjach."
                    else -> "Nie mam teraz odpowiedzi, sir."
                }
                say(msg, voice)
                return@launch
            }
            handleAnswer(q, answer, voice)
        }
    }

    private fun handleAnswer(q: String, answer: String, voice: Boolean) {
        val cmdRe = Regex("^\\s*[\\[(`*-]*\\s*CMD\\s*[:：]\\s*(.+?)[\\])`*]*\\s*$", RegexOption.IGNORE_CASE)
        val lines = answer.lines()
        val cmds = lines.mapNotNull { cmdRe.find(it)?.groupValues?.get(1)?.trim() }
            .map { it.trimEnd('.', ';') }
            .filter { it.isNotEmpty() }
        val text = lines.filter { cmdRe.find(it) == null }
            .joinToString(" ").replace("*", "").replace(Regex("\\s+"), " ").trim()
        history.add(Turn(q, text.ifEmpty { "Wykonano." }))
        if (text.isNotEmpty()) Journal.add(this, "J", text)
        while (history.size > 10) history.removeAt(0)
        saveHistory()

        val ql = q.lowercase(Locale.ROOT)
        val allowContact = ql.contains("zadzw") || ql.contains("napisz") || ql.contains("sms") || ql.contains("wiadomo")
        val done = ArrayList<String>()
        for (c in cmds.take(5)) {
            val cl = c.lowercase(Locale.ROOT)
            if ((cl.startsWith("zadzwoń") || cl.startsWith("zadzwon") || cl.startsWith("napisz")) && !allowContact) continue
            runCommand(c, false)
            done.add(c)
        }
        val shown = if (done.isEmpty()) text else text + "\n▸ " + done.joinToString("  ▸ ")
        output.postDelayed({
            say(shown.ifEmpty { "Zrobione, sir." }, false)
            if (text.isNotEmpty() && prefs.voiceReplies) {
                this.voice.speak(text)
            } else {
                handler.postDelayed({ onSpeechFinished() }, 800)
            }
        }, if (done.isEmpty()) 0L else 400L)
    }

    fun askGeminiKey() {
        val et = EditText(this).apply {
            hint = "AIza…"
            setText(prefs.geminiKey)
            setTextColor(Holo.WHITE)
            setSingleLine(true)
        }
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Klucz Gemini API")
            .setMessage("Darmowy klucz utworzysz na aistudio.google.com (Get API key). Klucz zostaje tylko w tym telefonie i nie trafia do kopii ustawień.")
            .setView(et)
            .setPositiveButton("Zapisz") { _, _ ->
                prefs.geminiKey = et.text.toString().trim()
                say(if (prefs.geminiKey.isEmpty()) "Klucz usunięty." else "Klucz zapisany. Chmura AI aktywna, sir.", true)
            }
            .setNeutralButton("Otwórz AI Studio") { _, _ ->
                safeStart(Intent(Intent.ACTION_VIEW, Uri.parse("https://aistudio.google.com/apikey")))
            }
            .setNegativeButton("Anuluj", null)
            .show()
    }

    fun showMemory() = openMemoryPanel()

    // ---------- v10: automations, history, wake word, proactive ----------

    fun activeRules(): Int =
        rules.count { it.enabled } + JarvisAutomations.activeLocalCount(this)

    private fun checkWhatsNew() {
        if (isFinishing || !prefs.onboarded) return
        val build = Updater.currentBuild(this)
        val seen = prefs.lastSeenBuild
        prefs.lastSeenBuild = build
        if (seen in 1 until build) {
            say("Witaj z powrotem, sir. Zbroja ${Workshop.mark(this).lowercase(Locale.ROOT).replace("mark", "Mark")} gotowa.", true)
            Workshop.showChanges(this)
        }
    }

    fun showDiagnostics() {
        val extra = ArrayList<Pair<String, String>>()
        extra.add(Pair("PAMIĘĆ RAM", String.format(Locale.US, "%.1f / %.0f GB", hud.ramUsed, hud.ramTotal)))
        extra.add(Pair("MAGAZYN", String.format(Locale.US, "%.0f / %.0f GB", hud.diskUsed, hud.diskTotal)))
        extra.add(Pair("SIEĆ", networkLabel()))
        extra.add(Pair("MOTYW ZBROI", Holo.theme.name))
        extra.add(Pair("AUTOMATYZACJE", "${activeRules()} aktywnych"))
        extra.add(Pair("NASŁUCH", if (wake.active) "AKTYWNY" else if (prefs.wakeWord) "CZEKA NA ŁADOWANIE" else "WYŁ."))
        extra.add(Pair("PROAKTYWNOŚĆ", if (prefs.proactive) "WŁ." else "WYŁ."))
        extra.add(Pair("PAMIĘĆ JARVIS", "${prefs.memory.size} faktów"))
        val d = Workshop.diagnose(this, extra)
        Workshop.showDiagnostics(this, d)
        say(d.spoken, true)
    }

    // ---------- Mark 28: workshop, agent, long-term memory, smart rules ----------

    fun runPublic(cmd: String) = runCommand(cmd, true)

    fun openComms(address: String?) {
        val i = Intent(this, CommsActivity::class.java)
        if (address != null) i.putExtra("address", address)
        safeStart(i)
    }

    fun openHoloLab() {
        val i = Intent(this, HoloLabActivity::class.java)
        if (hud.weatherTemp != "--") i.putExtra("weather", "${hud.weatherTemp}, ${hud.weatherDesc}")
        safeStart(i)
    }

    fun startAgent(goal: String, voice: Boolean) {
        if (goal.isBlank()) {
            askText("Co ma zrobić agent? (np. odpisz Kacprowi na Messengerze, że będę o 8)", "") { g ->
                if (g.isNotBlank()) startAgent(g.trim(), true)
            }
            return
        }
        if (prefs.geminiKey.isEmpty()) {
            say("Agent potrzebuje klucza Gemini, sir. Dodaj go w opcjach.", voice)
            return
        }
        val svc = AgentService.instance
        if (svc == null) {
            agentSetup()
            return
        }
        if (svc.busy) {
            say("Agent już pracuje nad zadaniem, sir.", voice)
            return
        }
        say("Przyjąłem, sir. Agent przejmuje stery.", voice)
        Journal.add(this, "J", "Agent: zadanie – $goal")
        handler.postDelayed({ svc.run(goal, prefs.geminiKey, prefs.geminiModel) }, if (voice) 1800L else 300L)
    }

    fun agentSetup() {
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Włącz agenta J.A.R.V.I.S.")
            .setMessage(
                "Agent obsługuje za ciebie inne aplikacje. Przed wysłaniem, zakupem, usunięciem czy połączeniem zawsze pyta o zgodę, a na górze ekranu ma przycisk STOP.\n\n" +
                    "1. Stuknij „Informacje o aplikacji”, potem menu ⋮ w prawym górnym rogu → „Zezwól na ustawienia z ograniczeniami” (jeśli ta opcja jest).\n\n" +
                    "2. Wróć tutaj i stuknij „Ułatwienia dostępu” → Zainstalowane aplikacje → J.A.R.V.I.S. Agent → włącz.\n\n" +
                    "Podczas zadania treść ekranu jest wysyłana do Gemini."
            )
            .setPositiveButton("Ułatwienia dostępu") { _, _ -> safeStart(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
            .setNeutralButton("Informacje o aplikacji") { _, _ ->
                safeStart(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
            }
            .setNegativeButton("Anuluj", null)
            .show()
    }

    private fun hasLocation(): Boolean =
        hasPerm(Manifest.permission.ACCESS_FINE_LOCATION) || hasPerm(Manifest.permission.ACCESS_COARSE_LOCATION)

    @android.annotation.SuppressLint("MissingPermission")
    private fun currentLocation(cb: (android.location.Location?) -> Unit) {
        val lm = getSystemService(Context.LOCATION_SERVICE) as android.location.LocationManager
        val providers = listOf(android.location.LocationManager.GPS_PROVIDER, android.location.LocationManager.NETWORK_PROVIDER, "fused")
            .filter {
                try {
                    lm.isProviderEnabled(it)
                } catch (_: Exception) {
                    false
                }
            }
        val last = providers.mapNotNull {
            try {
                lm.getLastKnownLocation(it)
            } catch (_: Exception) {
                null
            }
        }.maxByOrNull { it.time }
        if (last != null && System.currentTimeMillis() - last.time < 60_000 && last.accuracy < 40) {
            cb(last)
            return
        }
        if (Build.VERSION.SDK_INT >= 30 && providers.isNotEmpty()) {
            val prov = if (android.location.LocationManager.GPS_PROVIDER in providers) android.location.LocationManager.GPS_PROVIDER else providers[0]
            var answered = false
            val cs = android.os.CancellationSignal()
            try {
                lm.getCurrentLocation(prov, cs, mainExecutor) { loc ->
                    if (!answered) {
                        answered = true
                        cb(loc ?: last)
                    }
                }
            } catch (_: Exception) {
                answered = true
                cb(last)
                return
            }
            handler.postDelayed({
                if (!answered) {
                    answered = true
                    cs.cancel()
                    cb(last)
                }
            }, 15000)
        } else {
            cb(last)
        }
    }

    private fun searchMemory(cmd: String, voice: Boolean) {
        if (prefs.aiMode != "off" && (prefs.geminiKey.isNotEmpty() || prefs.aiMode != "cloud")) {
            askAI(cmd, voice)
            return
        }
        val hits = Journal.search(this, cmd, prefs.notes, prefs.memory, 3)
        say(if (hits.isEmpty()) "Nie znalazłem nic na ten temat w pamięci, sir." else "Znalazłem w pamięci: " + hits.joinToString("  |  "), voice)
    }

    fun showJournal() {
        val all = Journal.all(this).takeLast(60).reversed()
        if (all.isEmpty()) {
            say("Dziennik jest pusty, sir.")
            return
        }
        val items = all.map { "${Journal.stamp(it.time)}  ${if (it.who == "U") "▸" else "◂"}  ${it.text.take(120)}" }.toTypedArray()
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Pamięć długoterminowa (${Journal.size(this)} wpisów)")
            .setItems(items, null)
            .setNeutralButton("Wyczyść dziennik") { _, _ ->
                Journal.clear(this)
                say("Dziennik wyczyszczony, sir.")
            }
            .setNegativeButton("Zamknij", null)
            .show()
    }

    private fun aiAvailable(): Boolean = prefs.aiMode != "off" && (prefs.geminiKey.isNotEmpty() || prefs.aiMode != "cloud")

    private fun looksLikeRule(low: String): Boolean {
        if (low.endsWith("?")) return false
        if (low.startsWith("jak się") || low.startsWith("jak sie")) return false
        val start = Regex("^(kiedy|gdy|jeśli|jesli|jeżeli|jezeli|za każdym razem|za kazdym razem|jak)\\s").containsMatchIn(low)
        val daily = Regex("^(codziennie|każdego dnia|kazdego dnia|co dzień|co dzien|w każd|w kazd|co rano|co wieczór|co wieczor)").containsMatchIn(low)
        return daily || (start && (low.contains(",") || low.contains(" to ")))
    }

    private suspend fun aiOnce(system: String, q: String): String? {
        val mode = prefs.aiMode
        val key = prefs.geminiKey
        val model = prefs.geminiModel
        if (key.isNotEmpty() && mode != "nano") {
            try {
                return withContext(Dispatchers.IO) { JarvisAI.askCloud(key, model, system, emptyList(), q, 800, true) }
            } catch (_: Exception) {
            }
        }
        if (mode == "auto" || mode == "nano") return JarvisAI.askNano(system, emptyList(), q)
        return null
    }

    private fun aiRule(cmd: String, voice: Boolean) {
        say("Projektuję automatyzację…")
        val triggers = Auto.TRIGGERS.joinToString("; ") { "${it.first} = ${it.second}" }
        val system = "Zamieniasz polecenie użytkownika na regułę automatyzacji telefonu. " +
            "Dostępne wyzwalacze (pole t): $triggers. Pole v: dla TIME godzina HH:MM, dla BATTERY liczba procent, dla BT_ON/BT_OFF fragment nazwy urządzenia Bluetooth (pusty = dowolne, auto = zwykle pusty), dla pozostałych pusty. " +
            "Wyjście z domu to WIFI_OFF, powrót do domu to WIFI_ON, wsiadanie do auta to BT_ON. " +
            "Pole a: jedna lub kilka komend oddzielonych średnikiem, wyłącznie z listy: budzik HH:MM, minutnik N min, latarka on, latarka off, tryb nocny on, tryb nocny off, " +
            "pauza, graj, następna, open <nazwa aplikacji>, wifi, bluetooth, motyw <nazwa>, przypomnij za N min <treść>, zanotuj <treść>, protokół dobranoc, protokół dzień dobry, " +
            "protokół impreza, protokół skupienie, ogłoś <tekst>, raport, pogoda, diagnostyka. Jeśli użytkownik chce czegoś, czego Android nie pozwala aplikacji zrobić samodzielnie (np. wyłączyć Wi-Fi), " +
            "użyj komendy otwierającej odpowiedni panel (wifi, bluetooth) i ogłoś <krótka informacja>. " +
            "Odpowiedz wyłącznie JSON: {\"t\":\"...\",\"v\":\"...\",\"a\":\"...\"}. Jeśli to nie jest prośba o automatyzację, odpowiedz {\"error\":\"no\"}."
        scope.launch {
            val raw = aiOnce(system, cmd)
            val js = try {
                val a = raw?.indexOf('{') ?: -1
                val b = raw?.lastIndexOf('}') ?: -1
                if (raw != null && a >= 0 && b > a) org.json.JSONObject(raw.substring(a, b + 1)) else null
            } catch (_: Exception) {
                null
            }
            val t = js?.optString("t").orEmpty()
            var v = js?.optString("v").orEmpty()
            val act = js?.optString("a").orEmpty().trim()
            if (js == null || js.has("error") || !Auto.valid(t) || act.isEmpty()) {
                askAI(cmd, voice)
                return@launch
            }
            if (t == Auto.TIME) v = Auto.normTime(v) ?: run {
                say("Nie rozumiem godziny w tej regule, sir.", voice)
                return@launch
            }
            if (t == Auto.BATTERY) v = v.filter { it.isDigit() }.ifEmpty { "20" }
            addRule(Rule(System.currentTimeMillis(), t, v, act, true), voice)
        }
    }

    fun openHelmet() {
        val i = Intent(this, HelmetActivity::class.java)
        if (hud.weatherTemp != "--") i.putExtra("weather", hud.weatherTemp)
        safeStart(i)
    }

    fun openTranslator() {
        safeStart(Intent(this, TranslatorActivity::class.java))
    }

    private fun recordHistory(cmd: String) {
        try {
            Journal.add(this, "U", cmd)
        } catch (_: Exception) {
        }
        val c = cmd.trim()
        if (c.isEmpty() || c.length > 120) return
        prefs.history = (prefs.history.filter { it != c } + c).takeLast(30)
    }

    private fun saveRules() {
        prefs.rules = Auto.save(rules)
    }

    private fun fireTrigger(trigger: String, arg: String = "") {
        for (r in rules) {
            if (!r.enabled || r.trigger != trigger) continue
            if ((trigger == Auto.BT_ON || trigger == Auto.BT_OFF) && r.value.isNotBlank() && !arg.contains(r.value, true)) continue
            runRule(r)
        }
    }

    private fun runRule(r: Rule) {
        say("Automatyzacja: " + Auto.describe(r))
        val steps = r.action.split(';').map { it.trim() }.filter { it.isNotEmpty() }
        steps.forEachIndexed { k, a -> handler.postDelayed({ runCommand(a, false) }, 600L + k * 900L) }
    }

    private fun addRule(r: Rule, voice: Boolean) {
        rules.add(r)
        saveRules()
        if ((r.trigger == Auto.BT_ON || r.trigger == Auto.BT_OFF) && Build.VERSION.SDK_INT >= 31 &&
            !hasPerm(Manifest.permission.BLUETOOTH_CONNECT)
        ) {
            requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), REQ_BT)
        }
        say("Dodałem automatyzację: " + Auto.describe(r) + ".", voice)
    }

    // ---------- full-HUD package: shield, permissions, protocols, backups ----------

    private fun recordScamEntry(app: String, text: String, score: Int, test: Boolean) {
        val existing = PackageLogic.decodeScamHistory(prefs.scamHistory)
        val updated = PackageLogic.addScamEntry(
            existing,
            ScamEntry(System.currentTimeMillis(), score, app, text, test)
        )
        prefs.scamHistory = PackageLogic.encodeScamHistory(updated)
    }

    fun testScamShield() {
        val sample = "InPost: paczka czeka, dopłać 1,99 zł na inpost-doplata.xyz, pilne, podaj kod BLIK"
        val score = Helpers.scamScore(sample)
        recordScamEntry("TEST", sample, score, test = true)
        say(
            "Test tarczy: przykładowa wiadomość ma ryzyko $score na 100 i zostałaby oznaczona jako próba oszustwa. Nic nie wysłałem, sir.",
            true
        )
    }

    fun clearScamHistory() {
        prefs.scamHistory = ""
        say("Historia tarczy wyczyszczona, sir.")
    }

    fun permissionStatus(id: String): Pair<Boolean, String> {
        fun perm(name: String) = hasPerm(name)
        return when (id) {
            "home" -> {
                val held = if (Build.VERSION.SDK_INT >= 29) {
                    val rm = getSystemService(RoleManager::class.java)
                    rm?.isRoleHeld(RoleManager.ROLE_HOME) == true
                } else {
                    val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                    packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
                        ?.activityInfo?.packageName == packageName
                }
                held to if (held) "AKTYWNY" else "USTAW"
            }
            "notifications" -> NotifService.enabled(this).let { it to if (it) "AKTYWNY" else "WŁĄCZ" }
            "accessibility" -> (AgentService.instance != null).let { it to if (it) "AKTYWNY" else "WŁĄCZ" }
            "mic" -> perm(Manifest.permission.RECORD_AUDIO).let { it to if (it) "NADANE" else "NADAJ" }
            "camera" -> perm(Manifest.permission.CAMERA).let { it to if (it) "NADANE" else "NADAJ" }
            "location" -> hasLocation().let { it to if (it) "NADANE" else "NADAJ" }
            "contacts" -> perm(Manifest.permission.READ_CONTACTS).let { it to if (it) "NADANE" else "NADAJ" }
            "phone" -> perm(Manifest.permission.CALL_PHONE).let { it to if (it) "NADANE" else "NADAJ" }
            "sms" -> (perm(Manifest.permission.READ_SMS) && perm(Manifest.permission.SEND_SMS))
                .let { it to if (it) "NADANE" else "NADAJ" }
            "calendar" -> perm(Manifest.permission.READ_CALENDAR).let { it to if (it) "NADANE" else "NADAJ" }
            "post_notifications" -> {
                val granted = Build.VERSION.SDK_INT < 33 || perm(Manifest.permission.POST_NOTIFICATIONS)
                granted to if (granted) "NADANE" else "NADAJ"
            }
            "activity" -> {
                val granted = Build.VERSION.SDK_INT < 29 || perm(Manifest.permission.ACTIVITY_RECOGNITION)
                granted to if (granted) "NADANE" else "NADAJ"
            }
            "bluetooth" -> {
                val granted = Build.VERSION.SDK_INT < 31 || perm(Manifest.permission.BLUETOOTH_CONNECT)
                granted to if (granted) "NADANE" else "NADAJ"
            }
            "lock_admin" -> {
                val dpm = getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
                val active = dpm.isAdminActive(ComponentName(this, AdminReceiver::class.java))
                active to if (active) "AKTYWNY" else "WŁĄCZ"
            }
            "install" -> {
                val granted = Build.VERSION.SDK_INT < 26 || packageManager.canRequestPackageInstalls()
                granted to if (granted) "NADANE" else "WŁĄCZ"
            }
            else -> false to "OTWÓRZ"
        }
    }

    fun permissionAction(id: String) {
        when (id) {
            "home" -> if (Build.VERSION.SDK_INT >= 29) askForHomeRole()
                else safeStart(Intent(Settings.ACTION_HOME_SETTINGS))
            "notifications" -> notifSetup()
            "accessibility" -> agentSetup()
            "mic" -> requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC)
            "camera" -> requestPermissions(arrayOf(Manifest.permission.CAMERA), REQ_PERMS)
            "location" -> requestPermissions(
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
                REQ_LOCATION
            )
            "contacts" -> requestPermissions(arrayOf(Manifest.permission.READ_CONTACTS), REQ_CONTACTS)
            "phone" -> requestPermissions(arrayOf(Manifest.permission.CALL_PHONE), REQ_PERMS)
            "sms" -> requestPermissions(
                arrayOf(Manifest.permission.READ_SMS, Manifest.permission.SEND_SMS),
                REQ_PERMS
            )
            "calendar" -> requestPermissions(arrayOf(Manifest.permission.READ_CALENDAR), REQ_CALENDAR)
            "post_notifications" -> if (Build.VERSION.SDK_INT >= 33) {
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_PERMS)
            }
            "activity" -> if (Build.VERSION.SDK_INT >= 29) {
                requestPermissions(arrayOf(Manifest.permission.ACTIVITY_RECOGNITION), REQ_STEPS)
            }
            "bluetooth" -> if (Build.VERSION.SDK_INT >= 31) {
                requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), REQ_BT)
            }
            "lock_admin" -> requestLockAdmin()
            "install" -> if (Build.VERSION.SDK_INT >= 26) {
                safeStart(
                    Intent(
                        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:$packageName")
                    )
                )
            }
        }
    }

    fun customProtocols(): List<CustomProtocol> = PackageLogic.deserializeProtocols(prefs.customProtocols)

    private fun saveCustomProtocols(protocols: List<CustomProtocol>) {
        prefs.customProtocols = PackageLogic.serializeProtocols(
            protocols.sortedBy { PackageLogic.normalizeProtocolName(it.name) }
        )
        if (::protocolsPanel.isInitialized && protocolsPanel.isShown) protocolsPanel.refresh()
    }

    fun createCustomProtocolDialog() {
        askText("Nazwa protokołu (np. Wyjście do pracy)", "") { name ->
            if (name.isBlank()) return@askText
            askText(
                "Komendy oddzielone średnikiem, np.: latarka off; tryb nocny off; pogoda; panel",
                ""
            ) { input ->
                val commands = PackageLogic.parseProtocolCommands(input)
                val error = PackageLogic.validateProtocol(name, commands, customProtocols())
                if (error != null) {
                    say(error, true)
                } else {
                    saveCustomProtocols(customProtocols() + CustomProtocol(name.trim(), commands))
                    say("Protokół ${name.trim()} zapisany. Uruchomisz go komendą: protokół ${name.trim()}.", true)
                }
            }
        }
    }

    private fun editCustomProtocolDialog(protocol: CustomProtocol) {
        askText("Nazwa protokołu", protocol.name) { name ->
            if (name.isBlank()) return@askText
            askText("Komendy oddzielone średnikiem", protocol.commands.joinToString("; ")) { input ->
                val commands = PackageLogic.parseProtocolCommands(input)
                val others = customProtocols().filter {
                    PackageLogic.normalizeProtocolName(it.name) != PackageLogic.normalizeProtocolName(protocol.name)
                }
                val error = PackageLogic.validateProtocol(name, commands, others)
                if (error != null) {
                    say(error, true)
                } else {
                    saveCustomProtocols(others + CustomProtocol(name.trim(), commands))
                    say("Protokół ${name.trim()} zaktualizowany, sir.", true)
                }
            }
        }
    }

    fun showCustomProtocolMenu(name: String) {
        val protocol = customProtocols().firstOrNull {
            PackageLogic.normalizeProtocolName(it.name) == PackageLogic.normalizeProtocolName(name)
        } ?: return
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(protocol.name)
            .setMessage(protocol.commands.joinToString("\n") { "• $it" })
            .setPositiveButton("Uruchom") { _, _ ->
                protocolsPanel.hide()
                runCustomProtocol(protocol, true)
            }
            .setNeutralButton("Edytuj") { _, _ -> editCustomProtocolDialog(protocol) }
            .setNegativeButton("Usuń") { _, _ -> confirmDeleteCustomProtocol(protocol.name) }
            .show()
    }

    fun confirmDeleteCustomProtocol(name: String) {
        val protocol = customProtocols().firstOrNull {
            PackageLogic.normalizeProtocolName(it.name) == PackageLogic.normalizeProtocolName(name)
        }
        if (protocol == null) {
            say("Nie znalazłem protokołu $name, sir.", true)
            return
        }
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Usunąć protokół?")
            .setMessage(protocol.name)
            .setPositiveButton("Usuń") { _, _ ->
                saveCustomProtocols(customProtocols().filter { it != protocol })
                say("Protokół ${protocol.name} usunięty, sir.", true)
            }
            .setNegativeButton("Anuluj", null)
            .show()
    }

    private fun runCustomProtocol(protocol: CustomProtocol, voice: Boolean) {
        val unsafe = protocol.commands.firstOrNull { !PackageLogic.isSafeProtocolCommand(it) }
        if (unsafe != null) {
            say("Protokół ${protocol.name} zawiera niedozwoloną komendę i nie został uruchomiony, sir.", voice)
            return
        }
        say("Uruchamiam protokół ${protocol.name}, sir.", voice)
        protocol.commands.forEachIndexed { index, command ->
            handler.postDelayed({ runCommand(command, voice) }, 700L * (index + 1))
        }
    }

    fun setAutoBackup(enabled: Boolean) {
        prefs.autoBackup = enabled
        if (enabled) maybeAutoBackup(force = true)
        say(if (enabled) "Automatyczne kopie ustawień włączone, sir." else "Automatyczne kopie ustawień wyłączone, sir.", true)
    }

    fun autoBackupLabel(): String = SettingsBackup.describeLatest(this)

    private fun maybeAutoBackup(force: Boolean = false) {
        Thread {
            try {
                SettingsBackup.maybeCreate(applicationContext, prefs, force)
            } catch (_: Exception) {
            }
        }.start()
    }

    fun restoreAutoBackup() {
        val latest = SettingsBackup.latest(this)
        if (latest == null) {
            say("Nie ma jeszcze automatycznej kopii ustawień, sir.", true)
            return
        }
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Przywrócić kopię ustawień?")
            .setMessage("Zostanie wczytana kopia ${latest.name}. Bieżące ustawienia najpierw zapiszę jako nową kopię bezpieczeństwa. Klucz Gemini nie jest częścią kopii i pozostanie bez zmian.")
            .setPositiveButton("Przywróć") { _, _ ->
                val restored = SettingsBackup.restoreLatest(this, prefs)
                if (restored != null) {
                    say("Kopia przywrócona. Restartuję systemy, sir.", true)
                    handler.postDelayed({ recreate() }, 1000L)
                } else {
                    say("Nie udało się przywrócić kopii, sir.", true)
                }
            }
            .setNegativeButton("Anuluj", null)
            .show()
    }

    // Ekran Automatyzacje Jarvisa (reguły telefonu, serwera i głosowe).
    fun showAutomations() = openAutomationsPanel()

    fun automationRules(): List<Rule> = rules.toList()

    fun automationRuleMenu(index: Int, after: () -> Unit) = ruleMenu(index, after)

    fun addAutomationRuleWizard(after: () -> Unit) = addRuleWizard(after)

    fun askTextPublic(title: String, preset: String, done: (String) -> Unit) =
        askText(title, preset, done)

    // Akcje testowe Automatyzacji Jarvisa: prawdziwe powiadomienie HUD
    // z treścią oznaczoną jako TEST; nic nie jest wysyłane na serwer.
    fun testMorningBriefing() {
        val body = AutomationLogic.briefingText(
            batteryPercent = hud.battery,
            charging = hud.charging,
            weather = if (hud.weatherTemp != "--")
                "${prefs.city}: ${hud.weatherTemp}, ${hud.weatherDesc}." else "",
            nextEvent = hud.nextEvent,
            openTasks = MegaLogic.decodeTasks(prefs.tasks).count { !it.done },
            serverSummary = if (ServerLink.isPaired(this)) ServerLink.lastSummary(this) else "",
            test = true
        )
        JarvisAutomations.notify(
            this, "TEST · Poranny briefing Jarvisa", body,
            JarvisAutomations.NOTIF_TEST, panel = "automations"
        )
        say(body, true)
    }

    fun testEveningBackupReminder() {
        val body = JarvisAutomations.backupReminderBody(this, test = true)
        JarvisAutomations.notify(
            this, "TEST · Kopia ustawień", body,
            JarvisAutomations.NOTIF_TEST, panel = "server"
        )
        say(body, true)
    }

    fun testLowBatteryProposal() {
        val body = AutomationLogic.lowBatteryText(
            hud.battery, prefs.autoLowBatteryThreshold, test = true
        )
        JarvisAutomations.notify(
            this, "TEST · Propozycja oszczędzania baterii", body,
            JarvisAutomations.NOTIF_TEST, panel = "automations", batteryAction = true
        )
        say(body, true)
    }

    fun testAutomationNotification() {
        say(JarvisAutomations.fireTestNotification(this), true)
    }

    // Systemowe ustawienia baterii — tryb oszczędny włącza tam użytkownik;
    // aplikacja sama niczego nie zmienia.
    fun openBatterySettings() {
        val intents = listOf(
            JarvisAutomations.batterySettingsIntent(),
            Intent("android.intent.action.POWER_USAGE_SUMMARY"),
            Intent(Settings.ACTION_SETTINGS)
        )
        for (intent in intents) {
            try {
                startActivity(intent)
                say("Otwieram ustawienia baterii, sir. Tryb oszczędny włączysz tam samodzielnie.", true)
                return
            } catch (_: Exception) {
            }
        }
        say("Nie udało się otworzyć ustawień baterii, sir. Znajdziesz je w Ustawieniach telefonu, w sekcji Bateria.", true)
    }

    // Odświeżenie listy reguł z serwera (heartbeat w tle) dla ekranu
    // Automatyzacje Jarvisa; wynik wraca na wątek UI.
    fun refreshServerAutomations(done: (String) -> Unit) {
        if (!ServerLink.isPaired(this)) {
            done("Telefon nie jest sparowany z serwerem, sir.")
            return
        }
        Thread {
            val message = try {
                val hb = ServerLink.heartbeat(this)
                if (hb.automations.isEmpty())
                    "Serwer nie przysłał listy reguł automatyzacji, sir. Działają reguły telefonu."
                else
                    "Na serwerze jest ${hb.automations.size} reguł automatyzacji, sir."
            } catch (e: Exception) {
                "Nie udało się połączyć z serwerem, sir: ${e.message?.take(160) ?: "brak połączenia"}"
            }
            runOnUiThread { done(message) }
        }.start()
    }

    private fun ruleMenu(index: Int, after: () -> Unit = {}) {
        val r = rules.getOrNull(index) ?: return
        val opts = arrayOf(if (r.enabled) "Wyłącz" else "Włącz", "Uruchom teraz (test)", "Usuń")
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(Auto.describe(r))
            .setItems(opts) { _, w ->
                when (w) {
                    0 -> {
                        r.enabled = !r.enabled
                        saveRules()
                        say(if (r.enabled) "Reguła włączona." else "Reguła wyłączona.")
                    }
                    1 -> runRule(r)
                    2 -> {
                        rules.remove(r)
                        saveRules()
                        say("Reguła usunięta.")
                    }
                }
                handler.postDelayed({ after() }, 300)
            }
            .show()
    }

    private fun addRuleWizard(after: () -> Unit = {}) {
        val names = Auto.TRIGGERS.map { it.second }.toTypedArray()
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Kiedy?")
            .setItems(names) { _, w ->
                val trig = Auto.TRIGGERS[w].first
                when (trig) {
                    Auto.TIME -> askText("O której? (np. 23:00)", "23:00") { v ->
                        val t = Auto.normTime(v)
                        if (t == null) say("Nieprawidłowa godzina, sir.") else askAction(trig, t, after)
                    }
                    Auto.BATTERY -> askText("Przy ilu procentach?", "20") { v ->
                        val n = v.filter { it.isDigit() }.toIntOrNull()
                        if (n == null || n !in 1..99) say("Podaj liczbę od 1 do 99, sir.") else askAction(trig, n.toString(), after)
                    }
                    else -> askAction(trig, "", after)
                }
            }
            .setNegativeButton("Anuluj", null)
            .show()
    }

    private fun askAction(trigger: String, value: String, after: () -> Unit = {}) {
        askText(
            "Co mam zrobić? Wpisz komendę, np.: graj · protokół dobranoc · tryb nocny on · latarka off · ogłoś Witaj w domu, sir",
            ""
        ) { a ->
            if (a.isNotBlank()) {
                addRule(Rule(System.currentTimeMillis(), trigger, value, a.trim(), true), false)
                after()
            }
        }
    }

    private fun askText(title: String, preset: String, done: (String) -> Unit) {
        val et = EditText(this).apply {
            setText(preset)
            setTextColor(Holo.WHITE)
            setSingleLine(true)
        }
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(title)
            .setView(et)
            .setPositiveButton("OK") { _, _ -> done(et.text.toString()) }
            .setNegativeButton("Anuluj", null)
            .show()
    }

    private fun onMinuteTick() {
        val now = SimpleDateFormat("HH:mm", Locale.US).format(Date())
        val day = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())
        for (r in rules) {
            if (r.enabled && r.trigger == Auto.TIME && r.value == now && once("rule:${r.id}:$day")) runRule(r)
        }
        if (now.endsWith("0")) loadEvents()
        maybeAutoBackup()
        proactiveTick()
    }

    private fun once(key: String): Boolean {
        val day = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())
        val set = prefs.proDone.filter { it.startsWith(day) }.toMutableSet()
        val k = "$day|$key"
        if (k in set) return false
        set.add(k)
        prefs.proDone = set
        return true
    }

    private fun proactiveTick() {
        if (!prefs.proactive) return
        val nowMs = System.currentTimeMillis()
        for (e in events) {
            if (e.allDay) continue
            val mins = (e.begin - nowMs) / 60000L
            for (lead in listOf(30L, 10L)) {
                if (mins in (lead - 1)..lead && once("ev:${e.begin}:${e.title.hashCode()}:$lead")) {
                    notifyOrSay("Za $lead minut: ${e.title}", "Za $lead minut: ${e.title}, sir.")
                }
            }
        }
        val cal = Calendar.getInstance()
        val h = cal.get(Calendar.HOUR_OF_DAY)
        val m = cal.get(Calendar.MINUTE)
        if (h == 21 && m >= 30 && once("evening")) eveningReport(false)
        val t = tomorrow
        if (h == 19 && t != null && once("weatherwarn")) {
            val w = weatherWarning()
            if (w != null) notifyOrSay("Prognoza: $w", "Uwaga, sir: $w. Od ${t.min.roundToInt()} do ${t.max.roundToInt()} stopni.")
        }
    }

    private fun eveningReport(manual: Boolean) {
        val parts = ArrayList<String>()
        parts.add("Raport dnia, sir.")
        if (hud.steps != "--") parts.add("Kroki: ${hud.steps}.")
        tomorrow?.let { parts.add("Jutro od ${it.min.roundToInt()} do ${it.max.roundToInt()} stopni, ${Weather.describe(it.code)}.") }
        val first = events.firstOrNull { Cal.dayLabel(it.begin) == "JUTRO" }
        if (first != null) parts.add("Pierwsze jutro: " + Cal.spoken(first) + ".")
        if (hud.battery in 1..40 && !hud.charging) parts.add("Bateria ${hud.battery}%, podłącz telefon na noc.")
        val msg = parts.joinToString(" ")
        if (manual) say(msg, true) else notifyOrSay("Raport dnia", msg)
    }

    private fun notifyOrSay(title: String, speech: String) {
        if (resumed) {
            say(speech, true)
        } else {
            notifyUser(title, speech)
        }
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
        nm.createNotificationChannel(
            android.app.NotificationChannel("jarvis", "J.A.R.V.I.S.", android.app.NotificationManager.IMPORTANCE_DEFAULT)
        )
    }

    private fun notifyUser(title: String, text: String) {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        val pi = android.app.PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT
        )
        val n = android.app.Notification.Builder(this, "jarvis")
            .setSmallIcon(R.drawable.ic_launcher)
            .setContentTitle("J.A.R.V.I.S.  ·  $title")
            .setContentText(text)
            .setStyle(android.app.Notification.BigTextStyle().bigText(text))
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
        nm.notify((title.hashCode() and 0x7fffffff), n)
    }

    private fun updateWake() {
        val ok = prefs.wakeWord && resumed && hud.charging && hasPerm(Manifest.permission.RECORD_AUDIO) &&
            !(::conversation.isInitialized && conversation.active)
        if (ok && !wake.active) {
            wake.start()
            hud.listening = true
        } else if (!ok && wake.active) {
            wake.stop()
            hud.listening = false
        } else if (!ok) {
            hud.listening = false
        }
    }

    fun toggleWake() {
        if (!prefs.wakeWord && !hasPerm(Manifest.permission.RECORD_AUDIO)) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_PERMS)
        }
        prefs.wakeWord = !prefs.wakeWord
        say(
            if (prefs.wakeWord) "Nasłuch włączony. Gdy telefon się ładuje i HUD jest na ekranie, powiedz: Jarvis…" else "Nasłuch wyłączony.",
            true
        )
        updateWake()
    }

    fun onWakeOnly() {
        startConversation()
    }

    fun onWakeCommand(text: String) {
        val t = text.trim()
        if (t.isEmpty()) return
        wake.stop()
        voice.ping()
        recordHistory(t)
        if (prefs.conversation) conversation.arm()
        runCommand(t, true)
    }

    // ---------- v8: categories, notes, protocols, tilt ----------

    private fun categorize(pkg: String, appCat: Int): String = Helpers.categorize(pkg, appCat)

    private fun registerTilt() {
        val sm = sensorManager ?: return
        if (hud.lowPower) return
        val s = sm.getDefaultSensor(Sensor.TYPE_GRAVITY) ?: sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: return
        sm.registerListener(tiltListener, s, SensorManager.SENSOR_DELAY_UI)
    }

    private fun updateNoteLine() {
        hud.noteLine = prefs.notes.lastOrNull()?.substringAfter('|') ?: ""
    }

    private fun addNote(text: String, voice: Boolean) {
        val t = text.trim().removePrefix("że ").trim()
        if (t.isEmpty()) return
        val stamp = SimpleDateFormat("d.MM HH:mm", pl).format(Date())
        prefs.notes = (prefs.notes + "$stamp|$t").takeLast(50)
        updateNoteLine()
        say("Zanotowałem: $t", voice)
    }

    fun showNotes() {
        val notes = prefs.notes.reversed()
        if (notes.isEmpty()) {
            say("Brak notatek. Powiedz np.: zanotuj kupić mleko.", true)
            return
        }
        val items = notes.map { it.substringBefore('|') + "  ·  " + it.substringAfter('|') }.toTypedArray()
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Notatki – stuknij, aby usunąć")
            .setItems(items) { _, which ->
                val target = notes[which]
                prefs.notes = prefs.notes.filter { it != target }
                updateNoteLine()
                say("Usunąłem notatkę.")
            }
            .setNeutralButton("Usuń wszystkie") { _, _ ->
                prefs.notes = emptyList()
                updateNoteLine()
                say("Notatki usunięte, sir.")
            }
            .setNegativeButton("Zamknij", null)
            .show()
    }

    fun openScanner() {
        safeStart(Intent(this, ScanActivity::class.java))
    }

    fun showProtocols() {
        protocolsPanel.show()
    }

    private fun setRinger(mode: Int) {
        try {
            (getSystemService(Context.AUDIO_SERVICE) as AudioManager).ringerMode = mode
        } catch (_: Exception) {
        }
    }

    private fun strobe() {
        val cm = getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val id = try {
            cm.cameraIdList.firstOrNull { cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }
        } catch (_: Exception) {
            null
        } ?: return
        var on = false
        var n = 0
        val r = object : Runnable {
            override fun run() {
                on = !on
                try {
                    cm.setTorchMode(id, on)
                } catch (_: Exception) {
                }
                n++
                if (n < 40) {
                    handler.postDelayed(this, 150)
                } else {
                    try {
                        cm.setTorchMode(id, false)
                    } catch (_: Exception) {
                    }
                    torchOn = false
                }
            }
        }
        handler.post(r)
    }

    private fun runProtocol(name: String, voice: Boolean) {
        val custom = customProtocols().firstOrNull {
            PackageLogic.normalizeProtocolName(it.name) == PackageLogic.normalizeProtocolName(name)
        }
        if (custom != null) {
            runCustomProtocol(custom, voice)
            return
        }
        val n = name.lowercase(Locale.ROOT).trim()
        when {
            n.startsWith("dobranoc") || n.startsWith("noc") || n.startsWith("sen") -> {
                prefs.nightMode = "on"
                hud.night = true
                setRinger(AudioManager.RINGER_MODE_VIBRATE)
                media(KeyEvent.KEYCODE_MEDIA_PAUSE)
                if (torchOn) toggleTorch(false, false)
                var msg = "Protokół Dobranoc aktywny. Telefon wyciszony, HUD przygaszony."
                val t = parseTime(n.substringAfter(' ', ""))
                if (t != null) {
                    safeStart(
                        Intent(AlarmClock.ACTION_SET_ALARM)
                            .putExtra(AlarmClock.EXTRA_HOUR, t.first)
                            .putExtra(AlarmClock.EXTRA_MINUTES, t.second)
                            .putExtra(AlarmClock.EXTRA_MESSAGE, "J.A.R.V.I.S.")
                            .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                    )
                    msg += String.format(pl, " Budzik na %d:%02d.", t.first, t.second)
                }
                tomorrow?.let { msg += " Jutro od ${it.min.roundToInt()} do ${it.max.roundToInt()} stopni." }
                val first = events.firstOrNull { Cal.dayLabel(it.begin) == "JUTRO" }
                if (first != null) msg += " Pierwsze jutro: " + Cal.spoken(first) + "."
                say("$msg Dobranoc, sir.", true)
            }
            n.startsWith("dzień dobry") || n.startsWith("dzien dobry") || n.startsWith("pobudka") || n.startsWith("rano") -> {
                prefs.nightMode = "auto"
                hud.night = isNight()
                setRinger(AudioManager.RINGER_MODE_NORMAL)
                var msg = "Dzień dobry, sir. Systemy w pełnej gotowości."
                if (hud.weatherTemp != "--") msg += " ${prefs.city}: ${hud.weatherTemp}, ${hud.weatherDesc}."
                msg += " Moc reaktora ${hud.battery}%."
                val today = events.filter { Cal.dayLabel(it.begin) == "DZIŚ" }
                if (today.isNotEmpty()) msg += " Dziś: " + today.take(3).joinToString("; ") { Cal.spoken(it) } + "."
                say(msg, true)
            }
            n.startsWith("impreza") || n.startsWith("party") -> {
                setRinger(AudioManager.RINGER_MODE_NORMAL)
                media(KeyEvent.KEYCODE_MEDIA_PLAY)
                strobe()
                say("Protokół Impreza. Muzyka i światła, sir!", true)
            }
            n.startsWith("skupienie") || n.startsWith("focus") || n.startsWith("praca") -> {
                setRinger(AudioManager.RINGER_MODE_VIBRATE)
                media(KeyEvent.KEYCODE_MEDIA_PAUSE)
                safeStart(
                    Intent(AlarmClock.ACTION_SET_TIMER)
                        .putExtra(AlarmClock.EXTRA_LENGTH, 25 * 60)
                        .putExtra(AlarmClock.EXTRA_MESSAGE, "Koniec skupienia")
                        .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                )
                say("Protokół Skupienie. Telefon wyciszony na 25 minut. Do dzieła, sir.", true)
            }
            else -> {
                val customNames = customProtocols().joinToString(", ") { it.name }
                say(
                    "Dostępne protokoły: dobranoc, dzień dobry, impreza, skupienie" +
                        if (customNames.isEmpty()) "." else ", $customNames.",
                    voice
                )
            }
        }
    }

    private fun loadHistory() {
        try {
            val arr = org.json.JSONArray(prefs.chat.ifEmpty { "[]" })
            history.clear()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                history.add(Turn(o.getString("u"), o.getString("r")))
            }
        } catch (_: Exception) {
        }
    }

    private fun saveHistory() {
        val arr = org.json.JSONArray()
        for (t in history.takeLast(10)) arr.put(org.json.JSONObject().put("u", t.user).put("r", t.reply))
        prefs.chat = arr.toString()
    }

    private fun parseTime(s: String): Pair<Int, Int>? = Helpers.parseTime(s)

    private fun tryReminder(low: String, cmd: String, voice: Boolean): Boolean {
        if (!low.startsWith("przypomnij")) return false
        val inMatch = Regex("za (\\d+)\\s*(godz\\w*|h|min\\w*|m)\\b\\s*(.*)").find(low)
        if (inMatch != null) {
            val n = inMatch.groupValues[1].toInt()
            val secs = if (inMatch.groupValues[2].startsWith("g") || inMatch.groupValues[2] == "h") n * 3600 else n * 60
            val what = cmd.substring(cmd.length - inMatch.groupValues[3].length).trim().removePrefix("o ").removePrefix("że ").ifEmpty { "Przypomnienie" }
            val i = Intent(AlarmClock.ACTION_SET_TIMER)
                .putExtra(AlarmClock.EXTRA_LENGTH, secs)
                .putExtra(AlarmClock.EXTRA_MESSAGE, what)
                .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            if (safeStart(i)) say("Przypomnę za ${durationText(secs)}: $what", voice)
            return true
        }
        val atMatch = Regex("o (\\d{1,2}(?:[:. ]\\d{2})?)\\s*(.*)").find(low)
        val t = atMatch?.let { parseTime(it.groupValues[1]) }
        if (atMatch == null || t == null) {
            say("Kiedy przypomnieć, sir? Np. przypomnij mi o 18:00 kupić mleko albo przypomnij za 20 min wyjąć pizzę.", voice)
            return true
        }
        val what = cmd.substring(cmd.length - atMatch.groupValues[2].length).trim().removePrefix("że ").removePrefix("o ").ifEmpty { "Przypomnienie" }
        val i = Intent(AlarmClock.ACTION_SET_ALARM)
            .putExtra(AlarmClock.EXTRA_HOUR, t.first)
            .putExtra(AlarmClock.EXTRA_MINUTES, t.second)
            .putExtra(AlarmClock.EXTRA_MESSAGE, what)
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
        if (safeStart(i)) say(String.format(pl, "Przypomnę o %d:%02d: %s", t.first, t.second, what), voice)
        return true
    }

    private fun tryEvent(low: String, cmd: String, voice: Boolean): Boolean {
        val isEvent = low.startsWith("wydarzenie") || low.startsWith("dodaj do kalendarza") || low.startsWith("dodaj na ") || low.startsWith("zaplanuj")
        if (!isEvent) return false
        val cal = java.util.Calendar.getInstance()
        var rest = cmd.substringAfter(' ', "").trim()
        if (low.startsWith("dodaj do kalendarza")) rest = cmd.substringAfter("kalendarza", "").trim()
        if (low.startsWith("dodaj na ")) rest = cmd.substringAfter("na ", "").trim()
        val rl = rest.lowercase(Locale.ROOT)
        when {
            rl.startsWith("dziś") || rl.startsWith("dzis") -> rest = rest.substringAfter(' ', "")
            rl.startsWith("jutro") -> {
                cal.add(java.util.Calendar.DAY_OF_YEAR, 1)
                rest = rest.substringAfter(' ', "")
            }
            rl.startsWith("pojutrze") -> {
                cal.add(java.util.Calendar.DAY_OF_YEAR, 2)
                rest = rest.substringAfter(' ', "")
            }
            Regex("^\\d{4}-\\d{2}-\\d{2}").containsMatchIn(rl) -> {
                val p = rl.substring(0, 10).split("-")
                cal.set(p[0].toInt(), p[1].toInt() - 1, p[2].toInt())
                rest = rest.substring(10).trim()
            }
        }
        val tm = Regex("^(o\\s*)?(\\d{1,2}(?:[:.]\\d{2})?)\\s*").find(rest.trim())
        val time = tm?.let { parseTime(it.groupValues[2]) }
        var title = if (tm != null) rest.trim().substring(tm.value.length) else rest.trim()
        title = title.removePrefix("- ").trim().ifEmpty { "Wydarzenie" }
        val allDay = time == null
        if (time != null) {
            cal.set(java.util.Calendar.HOUR_OF_DAY, time.first)
            cal.set(java.util.Calendar.MINUTE, time.second)
        }
        val begin = cal.timeInMillis
        val i = Intent(Intent.ACTION_INSERT).setData(android.provider.CalendarContract.Events.CONTENT_URI)
            .putExtra(android.provider.CalendarContract.Events.TITLE, title)
            .putExtra(android.provider.CalendarContract.EXTRA_EVENT_BEGIN_TIME, begin)
            .putExtra(android.provider.CalendarContract.EXTRA_EVENT_END_TIME, begin + 3600_000L)
            .putExtra(android.provider.CalendarContract.EXTRA_EVENT_ALL_DAY, allDay)
        if (safeStart(i)) say("Dodaję do kalendarza: $title. Zatwierdź zapis, sir.", voice)
        return true
    }

    fun cycleAiMode() {
        prefs.aiMode = when (prefs.aiMode) {
            "auto" -> "nano"
            "nano" -> "cloud"
            "cloud" -> "off"
            else -> "auto"
        }
    }

    private val hideToastRunnable = Runnable { hideToast() }

    private fun hideToast() {
        handler.removeCallbacks(hideToastRunnable)
        output.animate().alpha(0f).translationY(dp(8).toFloat()).setDuration(250).withEndAction {
            output.visibility = View.INVISIBLE
        }.start()
    }

    fun say(msg: String, speak: Boolean = false) {
        output.text = msg
        output.animate().cancel()
        if (output.visibility != View.VISIBLE) {
            output.alpha = 0f
            output.translationY = dp(8).toFloat()
            output.visibility = View.VISIBLE
        }
        output.animate().alpha(1f).translationY(0f).setDuration(200).start()
        handler.removeCallbacks(hideToastRunnable)
        handler.postDelayed(hideToastRunnable, (4000L + msg.length * 45L).coerceAtMost(12000L))
        if (speak && prefs.voiceReplies) {
            hud.voiceState = 2
            voice.speak(msg)
        }
    }

    private fun startVoice() {
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "pl-PL")
            .putExtra(RecognizerIntent.EXTRA_PROMPT, "Słucham, sir.")
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(i, REQ_VOICE)
        } catch (_: Exception) {
            say("Rozpoznawanie mowy jest niedostępne. Zainstaluj aplikację Google.")
        }
    }

    private fun webSearch(q: String) {
        try {
            startActivity(Intent(Intent.ACTION_WEB_SEARCH).putExtra(SearchManager.QUERY, q))
            hideKeyboard(input)
        } catch (_: Exception) {
            safeStart(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=" + Uri.encode(q))))
        }
    }

    // ---------- system ----------

    fun safeStart(i: Intent): Boolean {
        return try {
            startActivity(i)
            true
        } catch (_: Exception) {
            say("Nie mogę tego uruchomić, sir.")
            false
        }
    }

    fun openWifi() {
        safeStart(if (Build.VERSION.SDK_INT >= 29) Intent(Settings.Panel.ACTION_WIFI) else Intent(Settings.ACTION_WIFI_SETTINGS))
    }

    fun toggleTorch(state: Boolean?, voice: Boolean) {
        try {
            val cm = getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val id = cm.cameraIdList.firstOrNull {
                cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }
            if (id == null) {
                say("Brak latarki, sir.", voice)
                return
            }
            torchOn = state ?: !torchOn
            cm.setTorchMode(id, torchOn)
            say(if (torchOn) "Latarka włączona." else "Latarka wyłączona.", voice)
        } catch (_: Exception) {
            say("Latarka jest teraz niedostępna, sir.", voice)
        }
    }

    fun cycleSound() {
        val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        try {
            am.ringerMode = if (am.ringerMode == AudioManager.RINGER_MODE_NORMAL) {
                AudioManager.RINGER_MODE_VIBRATE
            } else {
                AudioManager.RINGER_MODE_NORMAL
            }
        } catch (_: Exception) {
            say("Nie mogę zmienić trybu dźwięku, sir.")
        }
    }

    fun soundModeLabel(): String {
        val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        return when (am.ringerMode) {
            AudioManager.RINGER_MODE_NORMAL -> "DZWONEK"
            AudioManager.RINGER_MODE_VIBRATE -> "WIBRACJE"
            else -> "CISZA"
        }
    }

    fun openSystemShade() {
        try {
            val sb = getSystemService("statusbar")
            Class.forName("android.app.StatusBarManager").getMethod("expandNotificationsPanel").invoke(sb)
        } catch (_: Exception) {
            say("Przesuń palcem od samej góry ekranu, aby otworzyć panel systemowy.")
        }
    }

    fun networkLabel(): String {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return "OFFLINE"
        return when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "WI-FI"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "MOBILNE"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "KABEL"
            else -> "INNA"
        }
    }

    private fun updateNetwork() {
        val n = networkLabel()
        hud.notifCount = n
        hud.notifSub = if (n == "OFFLINE") "brak połączenia" else "połączono"
        hud.networkLabel = n
        hud.soundLabel = soundModeLabel()
        hud.fullHud = prefs.fullHud
    }

    private fun requestLockAdmin() {
        val comp = ComponentName(this, AdminReceiver::class.java)
        val i = Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN)
            .putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, comp)
            .putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION, "Stark HUD będzie mógł tylko blokować ekran podwójnym stuknięciem.")
        say("Zatwierdź uprawnienie. Odinstalowanie wymaga potem jego wyłączenia.")
        safeStart(i)
    }

    private fun registerSteps() {
        if (Build.VERSION.SDK_INT >= 29 &&
            checkSelfPermission(Manifest.permission.ACTIVITY_RECOGNITION) != PackageManager.PERMISSION_GRANTED
        ) {
            hud.steps = "--"
            hud.stepsSub = "stuknij: zgoda"
            return
        }
        val sm = sensorManager ?: return
        val sensor = sm.getDefaultSensor(Sensor.TYPE_STEP_COUNTER)
        if (sensor == null) {
            hud.stepsSub = "brak czujnika"
            return
        }
        sm.registerListener(stepListener, sensor, SensorManager.SENSOR_DELAY_NORMAL)
    }

    private fun weatherLine(): String {
        return if (hud.weatherTemp == "--") "Pobieram dane pogodowe, sir."
        else "${prefs.city}: ${hud.weatherTemp}, ${hud.weatherDesc}, sir."
    }

    private fun refreshWeather(force: Boolean) {
        if (!force && System.currentTimeMillis() - lastWeather < 30 * 60_000L) return
        lastWeather = System.currentTimeMillis()
        val lat = prefs.lat.toDouble()
        val lon = prefs.lon.toDouble()
        Thread {
            try {
                val (temp, code) = Weather.current(lat, lon)
                val days = try {
                    Weather.forecast(lat, lon)
                } catch (_: Exception) {
                    emptyList()
                }
                runOnUiThread {
                    hud.weatherTemp = "${temp.roundToInt()}°C"
                    tomorrow = days.getOrNull(1)
                    val warn = weatherWarning()
                    hud.weatherDesc = if (warn != null) warn else Weather.describe(code)
                }
            } catch (_: Exception) {
                runOnUiThread {
                    hud.weatherDesc = "brak sieci"
                    lastWeather = 0L
                }
            }
        }.start()
    }

    private fun setCity(name: String) {
        say("Szukam miasta $name...")
        Thread {
            val g = try {
                Weather.geocode(name)
            } catch (_: Exception) {
                null
            }
            runOnUiThread {
                if (g == null) {
                    say("Nie znalazłem miasta $name, sir.")
                } else {
                    prefs.city = g.first
                    prefs.lat = g.second.toFloat()
                    prefs.lon = g.third.toFloat()
                    refreshWeather(true)
                    say("Ustawiłem miasto: ${g.first}.")
                }
            }
        }.start()
    }

    private fun updateStats() {
        val am = getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo()
        am.getMemoryInfo(mi)
        hud.ramTotal = mi.totalMem / 1e9f
        hud.ramUsed = (mi.totalMem - mi.availMem) / 1e9f
        try {
            val fs = StatFs(Environment.getDataDirectory().path)
            hud.diskTotal = fs.totalBytes / 1e9f
            hud.diskUsed = (fs.totalBytes - fs.availableBytes) / 1e9f
        } catch (_: Exception) {
        }
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        hud.lowPower = pm.isPowerSaveMode || (hud.battery in 1..15 && !hud.charging)
        updateNetwork()
        onPanelVisibilityChanged()
        hud.night = isNight()
        val audio = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        musicState.text = if (audio.isMusicActive) "MUZYKA  ·  GRA" else "MUZYKA  ·  PAUZA"
        musicState.setTextColor(if (audio.isMusicActive) Holo.CYAN else Holo.SOFT)
        if (shade.isShown) shade.refresh()
    }

    private fun askForHomeRole() {
        if (Build.VERSION.SDK_INT < 29) return
        val rm = getSystemService(RoleManager::class.java) ?: return
        if (rm.isRoleAvailable(RoleManager.ROLE_HOME) && !rm.isRoleHeld(RoleManager.ROLE_HOME)) {
            try {
                @Suppress("DEPRECATION")
                startActivityForResult(rm.createRequestRoleIntent(RoleManager.ROLE_HOME), REQ_HOME)
            } catch (_: Exception) {
            }
        }
    }

    fun hideKeyboard(v: View) {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(v.windowToken, 0)
        v.clearFocus()
    }
}
