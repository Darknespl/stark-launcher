package pl.darknespl.starkhud

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Build
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class Shade(private val a: MainActivity, private val host: FrameLayout) {

    private val clock: TextView
    private val status: TextView
    private val torchBtn: TextView
    private val soundBtn: TextView
    private val wifiBtn: TextView
    private val bluetoothBtn: TextView
    private val fullHudBtn: TextView
    private val shieldBtn: TextView
    private val brightness: SeekBar
    private val volume: SeekBar
    private val dndBtn: TextView
    private val tylkoBtn: TextView
    private val notifBox: LinearLayout
    private val scrollView: ScrollView
    private val onNotif: () -> Unit = { if (isShown) renderNotifs() }

    val isShown: Boolean
        get() = host.visibility == View.VISIBLE

    init {
        host.isClickable = true
        host.setOnClickListener { hide() }
        val scroll = ScrollView(a).apply {
            setBackgroundColor(Holo.PANEL)
            isFillViewport = true
        }
        val root = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(a.dp(16), a.dp(28), a.dp(16), a.dp(24))
        }
        scroll.addView(root, ViewGroup.LayoutParams(Holo.MATCH, Holo.WRAP))
        scrollView = scroll

        val head = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        clock = Holo.label(a, "", 28f)
        head.addView(clock)
        head.addView(Holo.label(a, "  // PANEL KONTROLNY", 12f, Holo.SOFT), LinearLayout.LayoutParams(0, Holo.WRAP, 1f))
        head.addView(Holo.label(a, "[ ^ ]", 16f).apply {
            setPadding(a.dp(8), a.dp(8), a.dp(8), a.dp(8))
            setOnClickListener { hide() }
        })
        root.addView(head)

        status = Holo.label(a, "", 12f, Holo.SOFT).apply { setPadding(a.dp(2), a.dp(6), 0, a.dp(4)) }
        root.addView(status)

        notifBox = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, a.dp(6), 0, a.dp(6))
        }
        root.addView(notifBox, LinearLayout.LayoutParams(Holo.MATCH, Holo.WRAP))
        NotifService.listen(onNotif)

        val row1 = row()
        val row2 = row()
        val row3 = row()
        wifiBtn = tile(row1, "WI-FI") { a.openWifi() }
        bluetoothBtn = tile(row1, "BLUETOOTH") { a.safeStart(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }
        torchBtn = tile(row1, "LATARKA") {
            a.toggleTorch(null, false)
            refresh()
        }
        soundBtn = tile(row2, "DŹWIĘK") {
            a.cycleSound()
            refresh()
        }
        tile(row2, "INTERNET") {
            a.safeStart(
                if (Build.VERSION.SDK_INT >= 29) Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY)
                else Intent(Settings.ACTION_WIRELESS_SETTINGS)
            )
        }
        tile(row2, "JASNOŚĆ") { a.safeStart(Intent(Settings.ACTION_DISPLAY_SETTINGS)) }
        tile(row3, "POWIADO-\nMIENIA") {
            hide()
            a.openSystemShade()
        }
        tile(row3, "USTAWIENIA") { a.safeStart(Intent(Settings.ACTION_SETTINGS)) }
        tile(row3, "BLOKADA") {
            hide()
            a.onDoubleTap()
        }
        val row4 = row()
        tile(row4, "OPCJE\nJARVIS") {
            hide()
            a.openOptions()
        }
        tile(row4, "MOTYW\nZBROI") {
            hide()
            a.nextTheme()
        }
        tile(row4, "TAPETA\nBLOKADY") {
            hide()
            a.setLockWallpaper()
        }
        root.addView(row1)
        root.addView(row2)
        root.addView(row3)
        root.addView(row4)
        val row5 = row()
        tile(row5, "PROTOKOŁY") {
            hide()
            a.showProtocols()
        }
        tile(row5, "NOTATKI") {
            hide()
            a.showNotes()
        }
        tile(row5, "SKANER") {
            hide()
            a.openScanner()
        }
        root.addView(row5)
        val row6 = row()
        tile(row6, "TRYB\nDYPLOMATY") {
            hide()
            a.openTranslator()
        }
        tile(row6, "STAN\nZBROI") {
            hide()
            a.showDiagnostics()
        }
        tile(row6, "PAMIĘĆ\nJARVIS") {
            hide()
            a.showMemory()
        }
        root.addView(row6)
        val row7 = row()
        tile(row7, "TRYB\nHEŁMU") {
            hide()
            a.openHelmet()
        }
        tile(row7, "ROZMOWA\nZ JARVIS") {
            hide()
            a.startConversation()
        }
        tile(row7, "WARSZTAT\nHOLO") {
            hide()
            a.openHoloLab()
        }
        root.addView(row7)
        val row8 = row()
        tile(row8, "AGENT\nJARVIS") {
            hide()
            a.startAgent("", false)
        }
        shieldBtn = tile(row8, "TARCZA") {
            hide()
            a.openShieldPanel()
        }
        tile(row8, "DZIENNIK") {
            hide()
            a.showJournal()
        }
        root.addView(row8)
        val row9 = row()
        tile(row9, "TERMINAL\nŁĄCZNOŚCI") {
            hide()
            a.openComms(null)
        }
        tile(row9, "CO\nNOWEGO") {
            hide()
            Workshop.showChanges(a)
        }
        root.addView(row9)
        val row10 = row()
        fullHudBtn = tile(row10, "PEŁNY\nHUD") {
            hide()
            a.setFullHud(!a.prefs.fullHud, true)
        }
        tile(row10, "UPRAW-\nNIENIA") {
            hide()
            a.openPermissionsPanel()
        }
        tile(row10, "PROTOKOŁY\nWŁASNE") {
            hide()
            a.openProtocolsPanel()
        }
        root.addView(row10)
        val row11 = row()
        tile(row11, "CENTRUM\nDNIA") {
            hide()
            a.openDayCenterPanel()
        }
        tile(row11, "JARVIS\nLIVE") {
            hide()
            a.openLive()
        }
        tile(row11, "WIDZI\nEKRAN") {
            hide()
            a.openScreenPanel()
        }
        root.addView(row11)
        val row12 = row()
        tile(row12, "PAMIĘĆ\nI NAWYKI") {
            hide()
            a.openMemoryPanel()
        }
        tile(row12, "STUDIO\nLAUNCHERA") {
            hide()
            a.openLauncherPanel()
        }
        tile(row12, "BEZPIE-\nCZEŃSTWO") {
            hide()
            a.openSecurityPanel()
        }
        root.addView(row12)
        val row13 = row()
        tile(row13, "RADAR\nOKOLICY") {
            hide()
            a.openRadar()
        }
        tile(row13, "HOLOGRAM\nPIRAMIDA") {
            hide()
            a.openHologram()
        }
        tile(row13, "EFEKTY\nSPECJALNE") {
            hide()
            a.openEffectsPanel()
        }
        root.addView(row13)
        val row14 = row()
        tile(row14, "TELEWIZOR\nVIDAA") {
            hide()
            a.openTvPanel()
        }
        tile(row14, "GDZIE JEST\nTELEFON") {
            hide()
            a.openFindPhonePanel()
        }
        tile(row14, "ZADANIA") {
            hide()
            a.openDayCenterPanel()
        }
        root.addView(row14)

        val row15 = row()
        tylkoBtn = tile(row15, "TYLKO\nSTARK") {
            hide()
            a.openTylkoStarkPanel()
        }
        dndBtn = tile(row15, "NIE\nPRZESZKADZAĆ") {
            toggleDnd()
            refresh()
        }
        tile(row15, "TRYB\nSAMOLOTOWY") {
            a.safeStart(Intent(Settings.ACTION_AIRPLANE_MODE_SETTINGS))
        }
        root.addView(row15)

        val row16 = row()
        tile(row16, "CENTRUM\nSERWERA") {
            hide()
            a.openServerPanel()
        }
        tile(row16, "SPRAWDŹ\nSERWER") {
            hide()
            a.checkServerPublic()
        }
        tile(row16, "ZBUDUJ\nAKTUALIZACJĘ") {
            hide()
            a.buildServerUpdatePublic()
        }
        root.addView(row16)

        root.addView(Holo.label(a, "JASNOŚĆ", 11f, Holo.SOFT).apply {
            letterSpacing = 0.15f
            setPadding(a.dp(4), a.dp(16), 0, 0)
        })
        brightness = SeekBar(a).apply {
            max = 99
            contentDescription = "Jasność Stark HUD"
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser) setBrightness((progress + 1) / 100f)
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
        }
        root.addView(brightness, LinearLayout.LayoutParams(Holo.MATCH, Holo.WRAP))

        root.addView(Holo.label(a, "GŁOŚNOŚĆ MULTIMEDIÓW", 11f, Holo.SOFT).apply {
            letterSpacing = 0.15f
            setPadding(a.dp(4), a.dp(12), 0, 0)
        })
        volume = SeekBar(a).apply {
            contentDescription = "Głośność multimediów"
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser) setVolume(progress)
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
        }
        root.addView(volume, LinearLayout.LayoutParams(Holo.MATCH, Holo.WRAP))

        root.addView(Holo.label(a, "^  zamknij", 13f, Holo.SOFT).apply {
            gravity = Gravity.CENTER
            setPadding(0, a.dp(24), 0, a.dp(8))
            setOnClickListener { hide() }
        }, LinearLayout.LayoutParams(Holo.MATCH, Holo.WRAP))

        host.addView(scroll, FrameLayout.LayoutParams(Holo.MATCH, Holo.WRAP))
    }

    private fun row(): LinearLayout {
        return LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(Holo.MATCH, Holo.WRAP).apply { topMargin = a.dp(8) }
        }
    }

    private fun tile(parent: LinearLayout, text: String, action: () -> Unit): TextView {
        val tv = Holo.label(a, text, 12f).apply {
            gravity = Gravity.CENTER
            background = Holo.frame(a)
            setOnClickListener { action() }
        }
        val lp = LinearLayout.LayoutParams(0, a.dp(64), 1f).apply {
            marginStart = a.dp(4)
            marginEnd = a.dp(4)
        }
        parent.addView(tv, lp)
        return tv
    }

    private fun ago(t: Long): String {
        val m = (System.currentTimeMillis() - t) / 60000
        return when {
            m < 1 -> "teraz"
            m < 60 -> "$m min"
            m < 24 * 60 -> "${m / 60} h"
            else -> SimpleDateFormat("d MMM", Locale("pl", "PL")).format(Date(t))
        }
    }

    fun renderNotifs() {
        notifBox.removeAllViews()
        val head = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        if (!NotifService.enabled(a)) {
            notifBox.addView(Holo.label(a, "POWIADOMIENIA W PASKU STARKA: WYŁĄCZONE  ›", 12f).apply {
                setPadding(a.dp(12), a.dp(14), a.dp(12), a.dp(14))
                background = CommsFx.glass(a, Holo.AMBER)
                setTextColor(Holo.AMBER)
                setOnClickListener { a.notifSetup() }
            }, LinearLayout.LayoutParams(Holo.MATCH, Holo.WRAP))
            return
        }
        val items = NotifService.items
        head.addView(Holo.label(a, "POWIADOMIENIA  //  ${items.size}", 11f, Holo.SOFT).apply { letterSpacing = 0.15f }, LinearLayout.LayoutParams(0, Holo.WRAP, 1f))
        if (items.any { it.clearable }) head.addView(Holo.label(a, "WYCZYŚĆ", 11f).apply {
            setPadding(a.dp(10), a.dp(6), a.dp(4), a.dp(6))
            setOnClickListener {
                NotifService.dismissAll()
                a.say("Powiadomienia wyczyszczone, sir.")
            }
        })
        notifBox.addView(head)
        if (items.isEmpty()) {
            notifBox.addView(Holo.label(a, "Brak nowych powiadomień, sir.", 13f, Holo.SOFT).apply { setPadding(a.dp(4), a.dp(8), 0, a.dp(4)) })
            return
        }
        val groups = TylkoStarkLogic.groupNotifications(items.take(24), { it.pkg }, { it.app }, { it.groupKey })
        var shown = 0
        for (group in groups) {
            if (shown >= 12) break
            notifBox.addView(Holo.label(a, group.label.uppercase(Locale("pl", "PL")) + "  ·  " + group.items.size, 10f, Holo.CYAN).apply {
                letterSpacing = 0.12f
                setPadding(a.dp(4), a.dp(10), 0, a.dp(2))
            })
            for (it in group.items) {
                if (shown >= 12) break
                shown++
            val card = LinearLayout(a).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(a.dp(12), a.dp(10), a.dp(8), a.dp(10))
                background = CommsFx.glass(a)
                setOnClickListener { _ ->
                    hide()
                    NotifService.open(a, it)
                }
            }
            card.addView(android.widget.ImageView(a).apply {
                if (it.icon != null) setImageBitmap(it.icon)
                setColorFilter(Holo.CYAN, android.graphics.PorterDuff.Mode.SRC_IN)
            }, LinearLayout.LayoutParams(a.dp(20), a.dp(20)).apply { topMargin = a.dp(2); marginEnd = a.dp(12) })
            val col = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
            col.addView(Holo.label(a, it.app.uppercase(Locale("pl", "PL")) + "  ·  " + ago(it.time), 10f, Holo.SOFT).apply { letterSpacing = 0.1f })
            if (it.title.isNotEmpty()) col.addView(Holo.label(a, it.title, 14f, Holo.WHITE, Fonts.display).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
            if (it.text.isNotEmpty()) col.addView(Holo.label(a, it.text, 13f, Holo.SOFT).apply { maxLines = 3; ellipsize = android.text.TextUtils.TruncateAt.END })
            if (it.actions.isNotEmpty() || it.clearable) {
                val actions = LinearLayout(a).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(0, a.dp(7), 0, 0)
                }
                for (action in it.actions.take(3)) {
                    actions.addView(Holo.label(a, action.title.uppercase(Locale("pl", "PL")), 11f, Holo.CYAN, Fonts.display).apply {
                        background = Holo.frame(a, 0x18)
                        setPadding(a.dp(9), a.dp(6), a.dp(9), a.dp(6))
                        contentDescription = "Akcja powiadomienia: ${action.title}"
                        setOnClickListener { _ ->
                            NotifService.runAction(a, it, action)
                            refresh()
                        }
                    }, LinearLayout.LayoutParams(Holo.WRAP, Holo.WRAP).apply { marginEnd = a.dp(6) })
                }
                if (it.clearable) {
                    actions.addView(Holo.label(a, "WYCISZ 1 H", 11f, Holo.SOFT, Fonts.display).apply {
                        background = Holo.frame(a, 0x10)
                        setPadding(a.dp(9), a.dp(6), a.dp(9), a.dp(6))
                        contentDescription = "Wycisz powiadomienie na godzinę"
                        setOnClickListener { _ ->
                            NotifService.snooze(it, 1)
                            a.say("Powiadomienie wyciszone na godzinę, sir.")
                        }
                    })
                }
                col.addView(actions)
            }
            card.addView(col, LinearLayout.LayoutParams(0, Holo.WRAP, 1f))
            if (it.clearable) card.addView(Holo.label(a, "×", 20f, Holo.SOFT).apply {
                setPadding(a.dp(10), 0, a.dp(4), 0)
                contentDescription = "Odrzuć powiadomienie"
                setOnClickListener { _ -> NotifService.dismiss(it) }
            })
            notifBox.addView(card, LinearLayout.LayoutParams(Holo.MATCH, Holo.WRAP).apply { topMargin = a.dp(6) })
            }
        }
        if (items.size > shown) notifBox.addView(Holo.label(a, "+ ${items.size - shown} więcej", 11f, Holo.SOFT).apply { setPadding(a.dp(4), a.dp(6), 0, 0) })
    }

    private fun currentBrightness(): Float {
        if (Settings.System.canWrite(a)) {
            return try {
                (Settings.System.getInt(a.contentResolver, Settings.System.SCREEN_BRIGHTNESS) / 255f)
                    .coerceIn(0.01f, 1f)
            } catch (_: Exception) {
                a.hudBrightness()
            }
        }
        return a.hudBrightness()
    }

    private fun setBrightness(value: Float) {
        val v = value.coerceIn(0.01f, 1f)
        if (Settings.System.canWrite(a)) {
            try {
                Settings.System.putInt(
                    a.contentResolver,
                    Settings.System.SCREEN_BRIGHTNESS_MODE,
                    Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
                )
                Settings.System.putInt(
                    a.contentResolver,
                    Settings.System.SCREEN_BRIGHTNESS,
                    (v * 255f).toInt().coerceIn(1, 255)
                )
                return
            } catch (_: Exception) {
            }
        }
        a.setHudBrightness(v)
    }

    private fun setVolume(value: Int) {
        try {
            val audio = a.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            audio.setStreamVolume(AudioManager.STREAM_MUSIC, value, 0)
        } catch (_: Exception) {
        }
    }

    private fun isDndOn(): Boolean = try {
        val nm = a.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL
    } catch (_: Exception) {
        false
    }

    private fun dndLabel(): String = try {
        val nm = a.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        when {
            !nm.isNotificationPolicyAccessGranted -> "USTAW"
            isDndOn() -> "WŁ."
            else -> "WYŁ."
        }
    } catch (_: Exception) {
        "USTAW"
    }

    private fun toggleDnd() {
        try {
            val nm = a.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (!nm.isNotificationPolicyAccessGranted) {
                a.safeStart(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
                return
            }
            nm.setInterruptionFilter(
                if (isDndOn()) NotificationManager.INTERRUPTION_FILTER_ALL
                else NotificationManager.INTERRUPTION_FILTER_PRIORITY
            )
        } catch (_: Exception) {
            a.safeStart(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
        }
    }

    fun refresh() {
        clock.text = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
        status.text = "SIEĆ: " + a.networkLabel() + "   |   DŹWIĘK: " + a.soundModeLabel() +
            "   |   BATERIA: " + a.batteryLabel() +
            if (a.prefs.tylkoStark) "   |   TYLKO STARK" else if (a.prefs.fullHud) "   |   PEŁNY HUD" else ""
        torchBtn.text = if (a.torchOn) "LATARKA\nWŁ." else "LATARKA\nWYŁ."
        torchBtn.background = Holo.frame(a, if (a.torchOn) 0x44 else 0x14)
        soundBtn.text = "DŹWIĘK\n" + a.soundModeLabel()
        wifiBtn.text = "WI-FI\n" + if (a.networkLabel() == "WI-FI") "POŁĄCZONO" else "USTAWIENIA"
        bluetoothBtn.text = "BLUETOOTH\n" + a.bluetoothLabel()
        fullHudBtn.text = "PEŁNY HUD\n" + if (a.prefs.fullHud) "WŁ." else "WYŁ."
        fullHudBtn.background = Holo.frame(a, if (a.prefs.fullHud) 0x44 else 0x14)
        shieldBtn.text = "TARCZA\n" + if (a.prefs.scamShield) "AKTYWNA" else "WYŁ."
        shieldBtn.background = Holo.frame(a, if (a.prefs.scamShield) 0x44 else 0x14)
        brightness.progress = ((currentBrightness() * 100f).toInt() - 1).coerceIn(0, 99)
        val audio = a.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        volume.max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        volume.progress = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        tylkoBtn.text = "TYLKO STARK\n" + if (a.prefs.tylkoStark) "AKTYWNY" else "USTAW"
        tylkoBtn.background = Holo.frame(a, if (a.prefs.tylkoStark) 0x44 else 0x14)
        dndBtn.text = "NIE PRZESZKADZAĆ\n" + dndLabel()
        dndBtn.background = Holo.frame(a, if (isDndOn()) 0x44 else 0x14)
        renderNotifs()
    }

    fun show() {
        refresh()
        host.visibility = View.VISIBLE
        scrollView.scrollTo(0, 0)
        host.alpha = 0f
        host.translationY = 0f
        host.pivotY = 0f
        host.scaleY = 0.03f
        host.animate().alpha(1f).scaleY(1f)
            .setInterpolator(android.view.animation.DecelerateInterpolator(2f))
            .setDuration(260).start()
        a.onPanelVisibilityChanged()
    }

    fun dispose() = NotifService.unlisten(onNotif)

    fun hide() {
        host.visibility = View.GONE
        a.onPanelVisibilityChanged()
    }
}
