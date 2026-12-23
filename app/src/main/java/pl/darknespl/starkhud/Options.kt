package pl.darknespl.starkhud

import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView

class Options(private val a: MainActivity, private val host: FrameLayout) {

    private val list: LinearLayout

    val isShown: Boolean
        get() = host.visibility == View.VISIBLE

    init {
        host.isClickable = true
        host.setBackgroundColor(Holo.PANEL)
        val scroll = ScrollView(a).apply { isFillViewport = true }
        val root = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(a.dp(18), a.dp(20), a.dp(18), a.dp(24))
        }
        scroll.addView(root, ViewGroup.LayoutParams(Holo.MATCH, Holo.WRAP))

        val head = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        head.addView(Holo.label(a, "USTAWIENIA", 22f, Holo.WHITE, Fonts.display), LinearLayout.LayoutParams(0, Holo.WRAP, 1f))
        head.addView(Holo.label(a, "[ X ]", 16f).apply {
            setPadding(a.dp(10), a.dp(8), a.dp(4), a.dp(8))
            setOnClickListener { hide() }
        })
        root.addView(head)
        root.addView(Holo.label(a, "J.A.R.V.I.S.  //  KONFIGURACJA SYSTEMU", 11f, Holo.SOFT).apply {
            letterSpacing = 0.12f
            setPadding(0, a.dp(2), 0, a.dp(10))
        })

        list = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        root.addView(list, LinearLayout.LayoutParams(Holo.MATCH, Holo.WRAP))
        host.addView(scroll, FrameLayout.LayoutParams(Holo.MATCH, Holo.MATCH))
    }

    private fun section(title: String) {
        list.addView(Holo.label(a, "// $title", 11f, Holo.SOFT).apply {
            letterSpacing = 0.15f
            setPadding(a.dp(2), a.dp(18), 0, a.dp(6))
        })
    }

    private fun row(title: String, value: String, action: () -> Unit) {
        // Długie wartości (np. status aktualizacji) schodzą pod etykietę,
        // żeby tytuł nie łamał się w środku słowa na wąskim ekranie.
        val stacked = value.length > 18
        val r = LinearLayout(a).apply {
            orientation = if (stacked) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            gravity = if (stacked) Gravity.START else Gravity.CENTER_VERTICAL
            background = Holo.frame(a, 0x0C)
            setPadding(a.dp(14), a.dp(12), a.dp(14), a.dp(12))
            setOnClickListener {
                performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY)
                action()
                refresh()
            }
        }
        r.addView(
            Holo.label(a, title, 15f, Holo.WHITE),
            if (stacked) LinearLayout.LayoutParams(Holo.MATCH, Holo.WRAP)
            else LinearLayout.LayoutParams(0, Holo.WRAP, 1f)
        )
        r.addView(
            Holo.label(a, value, 13f, Holo.CYAN, Fonts.mono),
            if (stacked) LinearLayout.LayoutParams(Holo.MATCH, Holo.WRAP).apply { topMargin = a.dp(4) }
            else LinearLayout.LayoutParams(Holo.WRAP, Holo.WRAP)
        )
        val lp = LinearLayout.LayoutParams(Holo.MATCH, Holo.WRAP).apply { bottomMargin = a.dp(6) }
        list.addView(r, lp)
    }

    private fun onOff(b: Boolean) = if (b) "WŁ." else "WYŁ."

    fun refresh() {
        list.removeAllViews()
        val p = a.prefs

        section("WYGLĄD")
        row("TYLKO STARK", if (p.tylkoStark) "AKTYWNY ›" else "USTAW ›") {
            hide()
            a.openTylkoStarkPanel()
        }
        row("Tryb pełnego HUD-a", onOff(p.fullHud)) { a.setFullHud(!p.fullHud, true) }
        row("Gesty krawędziowe w aplikacjach", if (AgentService.instance == null) "WYMAGA AGENTA ›" else onOff(p.edgeGestures)) {
            if (AgentService.instance == null) a.agentSetup() else a.setEdgeGestures(!p.edgeGestures)
        }
        row("Motyw zbroi", Holo.theme.name) { a.nextTheme() }
        row("Ukryj pasek stanu", onOff(p.hideStatusBar)) {
            p.hideStatusBar = !p.hideStatusBar
            a.applySystemBars(p.fullHud || p.tylkoStark, p.hideStatusBar)
        }
        row("Tryb nocny", when (p.nightMode) { "on" -> "WŁ."; "off" -> "WYŁ."; else -> "AUTO" }) { a.cycleNight() }
        row("Edytuj orbitę", "›") {
            hide()
            a.openDrawerForOrbit()
        }
        row("Tapeta ekranu blokady", "USTAW ›") { a.setLockWallpaper() }
        row("Studio launchera i widżety", "OTWÓRZ ›") {
            hide()
            a.openLauncherPanel()
        }
        row("Styl ikon", p.iconStyle.uppercase()) { a.cycleIconStyle() }
        row("Ograniczone animacje", onOff(p.reducedMotion)) { a.setReducedMotion(!p.reducedMotion) }
        row("Animacja startowa", onOff(p.bootAnimation)) { p.bootAnimation = !p.bootAnimation }

        section("GŁOS")
        row("Głos J.A.R.V.I.S.", a.voice.currentVoiceName()) { a.say(a.voice.nextVoice(), true) }
        row("Efekt AI (pogłos)", onOff(p.voiceFx)) {
            p.voiceFx = !p.voiceFx
            a.say("Test efektu, sir.", true)
        }
        row("Sygnał przed odpowiedzią", onOff(p.ping)) { p.ping = !p.ping }
        row("Odpowiedzi głosowe", onOff(p.voiceReplies)) { p.voiceReplies = !p.voiceReplies }
        row("Dźwięk startu", onOff(p.sounds)) { p.sounds = !p.sounds }
        row("Rozmowa ciągła (bez dotykania)", onOff(p.conversation)) { p.conversation = !p.conversation }
        row("Głos z chmury (Gemini)", if (p.geminiKey.isEmpty()) "WYMAGA KLUCZA" else onOff(p.cloudVoice)) {
            if (p.geminiKey.isEmpty()) a.askGeminiKey() else {
                p.cloudVoice = !p.cloudVoice
                a.say(if (p.cloudVoice) "Przełączam na głos z chmury, sir." else "Wracam do głosu lokalnego, sir.", true)
            }
        }
        row("Barwa głosu z chmury", p.ttsVoice.uppercase()) {
            val v = GeminiTts.VOICES
            p.ttsVoice = v[(v.indexOf(p.ttsVoice) + 1).mod(v.size)]
            a.say("Tak brzmię teraz, sir.", true)
        }

        section("JARVIS NA ŻYWO I EKRAN")
        row("Jarvis Live (głos + kamera)", if (p.geminiKey.isEmpty()) "WYMAGA KLUCZA" else "START ›") {
            hide()
            a.openLive()
        }
        row("Model Live", p.liveModel) { a.askLiveModel { refresh() } }
        row("Jarvis widzi ekran", "OTWÓRZ ›") {
            hide()
            a.openScreenPanel()
        }
        row("Efekty specjalne", "OTWÓRZ ›") {
            hide()
            a.openEffectsPanel()
        }

        section("SZTUCZNA INTELIGENCJA")
        row("Silnik AI", when (p.aiMode) { "nano" -> "NANO"; "cloud" -> "CHMURA"; "off" -> "WYŁ."; else -> "AUTO" }) { a.cycleAiMode() }
        row("Gemini Nano (w telefonie)", "SPRAWDŹ ›") { a.setupNano() }
        row("Klucz Gemini (chmura, darmowy)", if (p.geminiKey.isEmpty()) "BRAK ›" else "USTAWIONY ›") { a.askGeminiKey() }
        row("Pamięć i nawyki J.A.R.V.I.S.", "${p.memory.size} faktów ›") {
            hide()
            a.openMemoryPanel()
        }
        row("Pamięć długoterminowa (dziennik)", "${Journal.size(a)} wpisów ›") { a.showJournal() }
        row("Pasek Starka w całym telefonie (eksperyment)", if (AgentService.instance == null) "WYMAGA AGENTA ›" else onOff(p.globalBar)) {
            if (AgentService.instance == null) a.agentSetup() else {
                p.globalBar = !p.globalBar
                AgentService.instance?.starkBar?.evaluate()
            }
        }
        row("Agent w innych aplikacjach", if (AgentService.instance != null) "AKTYWNY" else "WŁĄCZ ›") {
            if (AgentService.instance != null) a.startAgent("", false) else a.agentSetup()
        }

        section("AUTOMATYZACJE I ASYSTENT")
        row("Tarcza antyoszustwowa (SMS i linki)", onOff(p.scamShield)) { p.scamShield = !p.scamShield }
        row("Ekran tarczy i historia prób", "OTWÓRZ ›") {
            hide()
            a.openShieldPanel()
        }
        row("Moje protokoły głosowe", "${a.customProtocols().size} ›") {
            hide()
            a.openProtocolsPanel()
        }
        row("Centrum dnia i zadania", "OTWÓRZ ›") {
            hide()
            a.openDayCenterPanel()
        }
        row("Poranny briefing", onOff(p.morningBriefing)) { p.morningBriefing = !p.morningBriefing }
        row("Wieczorny briefing", onOff(p.eveningBriefing)) { p.eveningBriefing = !p.eveningBriefing }
        row("Automatyzacje Jarvisa", "${a.activeRules()} aktywnych ›") {
            hide()
            a.openAutomationsPanel()
        }
        row("Proaktywny J.A.R.V.I.S.", onOff(p.proactive)) { p.proactive = !p.proactive }
        row("Nasłuch „Jarvis” (przy ładowaniu)", onOff(p.wakeWord)) { a.toggleWake() }

        section("DANE")
        row("Miasto pogody", p.city) { a.askCity() }
        row("Uprawnienia krok po kroku", "OTWÓRZ ›") {
            hide()
            a.openPermissionsPanel()
        }
        row("Blokada podwójnym stuknięciem", "›") { a.requestLockAdminPublic() }

        section("SERWER STARK CONTROL")
        row("Centrum serwera", ServerLink.statusLabel(a)) {
            hide()
            a.openServerPanel()
        }
        row("Kanał aktualizacji", ServerLink.channel(a).uppercase() + " ›") {
            hide()
            a.openServerPanel()
        }
        row("Automatyzacje Jarvisa", "${a.activeRules()} aktywnych ›") {
            hide()
            a.openAutomationsPanel()
        }
        row("Diagnostyka / profesjonalizacja", "OTWÓRZ ›") {
            hide()
            a.openDiagnosticsPanel()
        }

        section("SYSTEM")
        row("Bezpieczeństwo i diagnostyka", "OTWÓRZ ›") {
            hide()
            a.openSecurityPanel()
        }
        row("Automatyczne kopie ustawień", if (p.autoBackup) "WŁ. · SZYFROWANE" else "WYŁ.") { a.setAutoBackup(!p.autoBackup) }
        row("Ostatnia automatyczna kopia", a.autoBackupLabel()) { a.restoreAutoBackup() }
        row("Zapisz kopię ustawień", "ZWYKŁA / HASŁO ›") { a.exportBackupChoice() }
        row("Wczytaj kopię ustawień", "IMPORT ›") { a.importBackup() }
        row("Przewodnik konfiguracji", "START ›") {
            hide()
            a.startOnboarding()
        }
        row("Aktualizacje", "SPRAWDŹ ›") { a.checkUpdatesPublic() }
        row(
            "Źródło aktualizacji",
            (p.updateSource.ifBlank { "Stark Control" }) + " · ${ServerLink.channel(a)} ›"
        ) { a.checkUpdatesPublic() }
        row("Serwer aktualizacji", "193-31-28-67.sslip.io") { a.checkUpdatesPublic() }
        row(
            "Ostatnie sprawdzenie",
            if (p.lastUpdateCheck > 0) {
                java.text.SimpleDateFormat("dd.MM HH:mm", java.util.Locale("pl", "PL"))
                    .format(java.util.Date(p.lastUpdateCheck)) +
                    if (p.updateResult.isNotBlank()) " · ${p.updateResult}" else ""
            } else "jeszcze nie sprawdzano"
        ) { a.checkUpdatesPublic() }
        row("Raport z warsztatu (co nowego)", "›") {
            hide()
            Workshop.showChanges(a)
        }
        row("Diagnostyka / profesjonalizacja", "OTWÓRZ ›") {
            hide()
            a.openDiagnosticsPanel()
        }
        row("Stan zbroi (diagnostyka)", "›") {
            hide()
            a.showDiagnostics()
        }
        row("Wersja", Workshop.mark(a)) {}
    }

    fun show() {
        refresh()
        host.visibility = View.VISIBLE
        host.alpha = 0f
        host.translationY = 0f
        host.pivotX = host.width / 2f
        host.pivotY = host.height / 2f
        host.scaleX = 0.92f
        host.scaleY = 0.05f
        host.animate().alpha(1f).scaleX(1f).scaleY(1f)
            .setInterpolator(android.view.animation.DecelerateInterpolator(2f))
            .setDuration(300).start()
        a.onPanelVisibilityChanged()
    }

    fun hide() {
        host.visibility = View.GONE
        a.onPanelVisibilityChanged()
    }
}
