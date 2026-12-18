package pl.darknespl.starkhud

import android.Manifest
import android.app.AlertDialog
import android.content.Intent
import android.provider.Settings
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.LinearLayout
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Day centre: weather, calendar, tasks, notifications and battery in one HUD panel. */
class DayCenterPanel(a: MainActivity, host: FrameLayout) :
    HudPanel(a, host, "CENTRUM DNIA", "J.A.R.V.I.S.  //  PLAN, ZADANIA I STATUS") {

    override fun refresh() {
        list.removeAllViews()
        val now = Date()
        section("TERAZ")
        row(
            SimpleDateFormat("EEEE d MMMM", Locale("pl", "PL")).format(now).replaceFirstChar { it.uppercase() },
            SimpleDateFormat("HH:mm", Locale.getDefault()).format(now)
        ) { a.sayDayBriefing(false) }
        row("Pogoda · ${a.prefs.city}", a.dayWeatherLabel()) { a.askCity() }
        row("Bateria", a.batteryLabel()) { a.showDiagnostics() }
        row(
            "Powiadomienia",
            if (NotifService.enabled(a)) "${NotifService.items.size} ›" else "WŁĄCZ ›"
        ) {
            if (NotifService.enabled(a)) a.sayNotificationSummary() else a.notifSetup()
        }

        section("KALENDARZ")
        if (!a.hasPerm(Manifest.permission.READ_CALENDAR)) {
            row("Kalendarz", "BRAK ZGODY ›") { a.permissionAction("calendar") }
            info("Bez zgody na kalendarz centrum dnia pokazuje zadania lokalne, pogodę i powiadomienia.")
        } else {
            val events = a.dayEvents()
            if (events.isEmpty()) {
                info("Brak wydarzeń w najbliższych 48 godzinach albo kalendarz jeszcze się ładuje.")
                row("Odśwież kalendarz", "ODŚWIEŻ ›") {
                    a.refreshDayData()
                    refresh()
                }
            } else {
                for (event in events.take(6)) {
                    row(event.title, Cal.short(event).substringBefore("  ·")) { a.sayEventsPublic() }
                }
            }
        }

        section("ZADANIA I PRZYPOMNIENIA")
        val tasks = MegaLogic.sortTasks(MegaLogic.decodeTasks(a.prefs.tasks))
        if (tasks.isEmpty()) {
            info("Brak zadań. Dodaj pierwsze poniżej albo powiedz: „dodaj zadanie kupić mleko” / „przypomnij mi za 30 minut zadzwonić”.")
        } else {
            val fmt = SimpleDateFormat("d.MM HH:mm", Locale("pl", "PL"))
            for (task in tasks.take(30)) {
                val due = when {
                    task.done -> "GOTOWE"
                    task.dueMs > 0 && task.dueMs < System.currentTimeMillis() -> "PO TERMINIE"
                    task.dueMs > 0 -> fmt.format(Date(task.dueMs))
                    else -> "BEZ TERMINU"
                }
                row((if (task.done) "✓ " else "○ ") + task.title, due) {
                    a.taskMenu(task.id) { refresh() }
                }
            }
        }
        row("Dodaj zadanie", "DODAJ ›") { a.addTaskDialog { refresh() } }
        row("Wyczyść ukończone", "USUŃ ›") {
            a.clearDoneTasks()
            refresh()
        }

        section("BRIEFINGI")
        row("Poranny briefing", if (a.prefs.morningBriefing) "WŁ." else "WYŁ.") {
            a.prefs.morningBriefing = !a.prefs.morningBriefing
            refresh()
        }
        row("Wieczorny briefing", if (a.prefs.eveningBriefing) "WŁ." else "WYŁ.") {
            a.prefs.eveningBriefing = !a.prefs.eveningBriefing
            refresh()
        }
        row("Powiedz plan dnia", "TERAZ ›") { a.sayDayBriefing(true) }
        row("Raport wieczorny", "TERAZ ›") { a.sayEveningBriefing(true) }
    }
}

/** Local Jarvis memory, habit learning and automation proposals. */
class MemoryPanel(a: MainActivity, host: FrameLayout) :
    HudPanel(a, host, "PAMIĘĆ JARVISA", "J.A.R.V.I.S.  //  FAKTY, PREFERENCJE I NAWYKI") {

    override fun refresh() {
        list.removeAllViews()
        val facts = a.prefs.memory
        section("FAKTY I PREFERENCJE")
        if (facts.isEmpty()) {
            info("Pamięć jest pusta. Powiedz „zapamiętaj, że…” albo dodaj fakt poniżej. Dane zostają na telefonie.")
        } else {
            for ((index, fact) in facts.withIndex()) {
                row(fact, "EDYTUJ ›") { a.memoryFactMenu(index) { refresh() } }
            }
        }
        row("Dodaj fakt", "DODAJ ›") { a.addMemoryDialog { refresh() } }
        row("Podsumowanie pamięci", "POKAŻ ›") { a.showMemorySummary() }
        row("Dziennik długoterminowy", "${Journal.size(a)} wpisów ›") {
            hide()
            a.showJournal()
        }

        section("NAWYKI")
        row("Uczenie nawyków", if (a.prefs.habitLearning) "WŁ." else "WYŁ.") {
            a.prefs.habitLearning = !a.prefs.habitLearning
            if (!a.prefs.habitLearning) a.prefs.habitEvents = ""
            refresh()
        }
        info("Jarvis zapisuje lokalnie tylko bezpieczne komendy z listy (np. protokół, latarka, motyw) i godzinę. Nie uczy się z połączeń, SMS-ów, agenta ani zakupów.")
        val events = MegaLogic.decodeHabitEvents(a.prefs.habitEvents)
        val suggestions = MegaLogic.habitSuggestions(events)
        if (suggestions.isEmpty()) {
            info("Brak propozycji. Propozycja pojawi się po co najmniej 3 użyciach tej samej bezpiecznej komendy o tej samej godzinie.")
        } else {
            for (suggestion in suggestions) {
                row("Automatyzacja: ${suggestion.command}", "${suggestion.hour}:00 · ${suggestion.count}× ›") {
                    a.acceptHabitSuggestion(suggestion) { refresh() }
                }
                info(suggestion.text)
            }
        }
        row("Usuń historię nawyków", "${events.size} zdarzeń ›") {
            a.confirmDialog("Usunąć historię nawyków?", "Fakty z pamięci Jarvisa zostaną. Znikną tylko lokalne zdarzenia używane do propozycji automatyzacji.") {
                a.prefs.habitEvents = ""
                refresh()
            }
        }

        section("EKSPORT I CZYSZCZENIE")
        row("Eksport ustawień i pamięci", "EKSPORT ›") { a.exportBackupChoice() }
        row("Import ustawień i pamięci", "IMPORT ›") { a.importBackup() }
        row("Wyczyść całą pamięć faktów", "USUŃ ›") {
            a.confirmDialog("Wyczyścić pamięć Jarvisa?", "Usunę ${facts.size} faktów z tego telefonu. Dziennik i zadania zostaną.") {
                a.prefs.memory = emptyList()
                refresh()
            }
        }
        info("Kopie ustawień nie zawierają klucza Gemini, historii tarczy, historii ekranu ani historii nawyków.")
    }
}

/** Launcher studio: HUD widgets, Android widgets, folders, pins and icon styles. */
class LauncherPanel(a: MainActivity, host: FrameLayout) :
    HudPanel(a, host, "STUDIO LAUNCHERA", "J.A.R.V.I.S.  //  WIDŻETY, FOLDERY I WYGLĄD") {

    override fun refresh() {
        list.removeAllViews()
        section("WIDŻETY HUD")
        row("Centrum dnia", "OTWÓRZ ›") {
            hide()
            a.openDayCenterPanel()
        }
        row("Zegar / pogoda / kalendarz / zadania", a.dayWidgetSummary()) {
            hide()
            a.openDayCenterPanel()
        }
        row("Powiadomienia", if (NotifService.enabled(a)) "${NotifService.items.size} aktywnych" else "BRAK DOSTĘPU ›") {
            hide()
            a.openShadePanel()
        }

        section("WIDŻETY ANDROIDA")
        info("Widżety innych aplikacji działają w launcherze Stark HUD. Android zapyta o zgodę na powiązanie każdego widżetu; możesz go później usunąć.")
        val widgetBox = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        list.addView(widgetBox, LinearLayout.LayoutParams(Holo.MATCH, Holo.WRAP))
        a.renderAndroidWidgets(widgetBox) { refresh() }
        row("Dodaj widżet Androida", "WYBIERZ ›") { a.pickAndroidWidget() }

        section("FOLDERY APLIKACJI")
        val folders = MegaLogic.decodeFolders(a.prefs.folders)
        if (folders.isEmpty()) {
            info("Brak folderów. Przytrzymaj aplikację w szufladzie i wybierz „Dodaj do folderu…”.")
        } else {
            for (folder in folders) {
                row(folder.name, "${folder.appKeys.size} aplikacji ›") { a.folderMenu(folder.name) { refresh() } }
            }
        }
        row("Otwórz szufladę i wyszukiwanie", "APLIKACJE ›") {
            hide()
            a.openDrawerPanel()
        }

        section("ORBITA I PRZYPIĘTE")
        row("Przypięte aplikacje", "${a.prefs.pinnedApps.size} ›") { a.showPinnedApps() }
        row("Uporządkuj orbitę według użycia", "SORTUJ ›") {
            a.sortOrbitByUsage()
            refresh()
        }
        row("Edytuj orbitę", "SZUFLADA ›") {
            hide()
            a.openDrawerForOrbit()
        }
        info("Przytrzymanie aplikacji w szufladzie pozwala dodać ją do orbity, przypiąć, dodać do folderu, ukryć albo odinstalować.")

        section("WYGLĄD")
        row("Styl ikon", a.prefs.iconStyle.uppercase(Locale.ROOT)) {
            a.cycleIconStyle()
            refresh()
        }
        row("Motyw zbroi", Holo.theme.name) {
            hide()
            a.nextTheme()
        }
        row("Ograniczone animacje", if (a.prefs.reducedMotion) "WŁ." else "WYŁ.") {
            a.setReducedMotion(!a.prefs.reducedMotion)
            refresh()
        }
        row("Animacja startowa", if (a.prefs.bootAnimation) "WŁ." else "WYŁ.") {
            a.prefs.bootAnimation = !a.prefs.bootAnimation
            refresh()
        }
        row("Tapeta Starka: ekran główny", "USTAW ›") { a.setStarkWallpaper(home = true, lock = false) }
        row("Tapeta Starka: blokada", "USTAW ›") { a.setStarkWallpaper(home = false, lock = true) }
        row("Tapeta Starka: oba ekrany", "USTAW ›") { a.setStarkWallpaper(home = true, lock = true) }
        row("Pełny HUD", if (a.prefs.fullHud) "WŁ." else "WYŁ.") {
            hide()
            a.setFullHud(!a.prefs.fullHud, true)
        }
    }

    override fun onShow() {
        a.startWidgetHost()
    }

    override fun onHide() {
        a.stopWidgetHost()
    }
}

/** Security centre: encrypted backups, biometric gate, diagnostics and signing. */
class SecurityPanel(a: MainActivity, host: FrameLayout) :
    HudPanel(a, host, "BEZPIECZEŃSTWO", "J.A.R.V.I.S.  //  KOPIE, BLOKADA I DIAGNOSTYKA") {

    override fun refresh() {
        list.removeAllViews()
        section("BLOKADA WRAŻLIWYCH PANELI")
        row("Biometria / PIN urządzenia", if (a.prefs.biometricLock) "WŁ." else "WYŁ.") {
            a.setBiometricLock(!a.prefs.biometricLock) { refresh() }
        }
        info("Gdy blokada jest włączona, pamięć Jarvisa, tarcza i bezpieczeństwo wymagają biometrii albo PIN-u/wzoru/hasła urządzenia. Domyślnie jest wyłączona, żeby nie zablokować dostępu po aktualizacji.")

        section("KOPIE USTAWIEŃ")
        row("Automatyczne kopie lokalne", if (a.prefs.autoBackup) "WŁ. · SZYFROWANE" else "WYŁ.") {
            a.setAutoBackup(!a.prefs.autoBackup)
            refresh()
        }
        row("Ostatnia automatyczna kopia", a.autoBackupLabel()) { a.restoreAutoBackup() }
        row("Eksport kopii", "ZWYKŁA / HASŁO ›") { a.exportBackupChoice() }
        row("Import kopii", "ZWYKŁA / HASŁO ›") { a.importBackup() }
        info("Automatyczne kopie są szyfrowane kluczem Android Keystore tego telefonu i nie zadziałają po reinstalacji. Do przeniesienia ustawień użyj eksportu z hasłem (AES-GCM + PBKDF2). Stare kopie JSON nadal działają.")

        section("DIAGNOSTYKA")
        row("Stan zbroi", "OTWÓRZ ›") { a.showDiagnostics() }
        row("Ostatnia awaria", a.lastCrashLabel()) { a.showLastCrash() }
        row("Eksport raportu diagnostycznego", "UDOSTĘPNIJ ›") { a.exportDiagnostics() }
        row("Wyczyść raport awarii", "USUŃ ›") {
            a.clearCrashReport()
            refresh()
        }
        info("Raport diagnostyczny usuwa klucze API, tokeny, linki, e-maile, telefony i długie kody przed udostępnieniem.")

        section("PODPIS APLIKACJI")
        row("Status podpisu", a.signingLabel()) { a.showSigningInfo() }
        row("Eksport przed migracją klucza", "HASŁO ›") { a.exportEncryptedBackup() }
        row("Instrukcja własnego klucza release", "POKAŻ ›") { a.showSigningInfo() }
        info("Obecne aktualizacje używają dotychczasowego podpisu, więc instalują się na #56. Własny klucz release wymaga sekretów GitHub Actions i jednorazowej reinstalacji; Stark HUD nie generuje ani nie zapisuje prywatnego klucza w repozytorium.")

        section("UPRAWNIENIA")
        row("Uprawnienia krok po kroku", "OTWÓRZ ›") {
            hide()
            a.openPermissionsPanel()
        }
        row("Tarcza antyoszustwowa", if (a.prefs.scamShield) "AKTYWNA" else "WYŁ.") {
            hide()
            a.openShieldPanel()
        }
    }
}

/** Screen understanding entry point and local result history. */
class ScreenPanel(a: MainActivity, host: FrameLayout) :
    HudPanel(a, host, "JARVIS WIDZI EKRAN", "J.A.R.V.I.S.  //  STREŚĆ · PRZETŁUMACZ · ODPOWIEDZ") {

    override fun refresh() {
        list.removeAllViews()
        section("STATUS")
        row("Agent ułatwień dostępu", if (AgentService.instance != null) "AKTYWNY" else "WŁĄCZ ›") {
            if (AgentService.instance == null) a.agentSetup()
        }
        row("Klucz Gemini", if (a.prefs.geminiKey.isEmpty()) "BRAK ›" else "USTAWIONY") {
            if (a.prefs.geminiKey.isEmpty()) a.askGeminiKey()
        }
        info("Po wybraniu akcji masz 6 sekund na przejście do właściwej aplikacji. Jarvis odczyta widoczny tekst i przygotuje opcjonalny zrzut, potem pokaże podgląd po redakcji. Nic nie trafia do Gemini bez twojego potwierdzenia.")

        section("AKCJE")
        row("Streść to", "START ›") { a.startScreenAction(MegaLogic.ScreenAction.SUMMARY) }
        row("Przetłumacz to", "START ›") { a.startScreenAction(MegaLogic.ScreenAction.TRANSLATE) }
        row("Odpowiedz mu / jej", "PROPOZYCJA ›") { a.startScreenAction(MegaLogic.ScreenAction.REPLY) }
        info("Odpowiedź jest tylko propozycją do edycji/skopiowania/udostępnienia. Stark HUD nigdy nie wysyła jej automatycznie.")

        section("HISTORIA WYNIKÓW")
        val history = MegaLogic.decodeScreenHistory(a.prefs.screenHistory)
        if (history.isEmpty()) {
            info("Brak zapisanych wyników. Historia trzyma maksymalnie ${MegaLogic.MAX_SCREEN_HISTORY} krótkich, zredagowanych wyników i nie zawiera zrzutów ekranu.")
        } else {
            val fmt = SimpleDateFormat("d.MM HH:mm", Locale("pl", "PL"))
            for (entry in history) {
                row(entry.action, fmt.format(Date(entry.timeMs))) {
                    AlertDialog.Builder(a, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                        .setTitle(entry.action)
                        .setMessage(entry.result)
                        .setPositiveButton("Zamknij", null)
                        .show()
                }
                info(entry.result.take(180))
            }
            row("Wyczyść historię ekranu", "USUŃ ›") {
                a.prefs.screenHistory = ""
                refresh()
            }
        }
    }
}

/** Special effects hub. */
class EffectsPanel(a: MainActivity, host: FrameLayout) :
    HudPanel(a, host, "EFEKTY SPECJALNE", "J.A.R.V.I.S.  //  LIVE · RADAR · HOLOGRAM · TV") {

    override fun refresh() {
        list.removeAllViews()
        section("JARVIS NA ŻYWO")
        row("Rozmowa Live z kamerą", if (a.prefs.geminiKey.isEmpty()) "WYMAGA KLUCZA" else "START ›") {
            hide()
            a.openLive()
        }
        row("Model Live", a.prefs.liveModel) { a.askLiveModel { refresh() } }
        row("Głos Live", a.prefs.liveVoice) { a.cycleLiveVoice(); refresh() }
        row("Przerywanie Live", a.prefs.liveBargeSensitivity) {
            a.prefs.liveBargeSensitivity = LiveEchoGate.nextSensitivity(a.prefs.liveBargeSensitivity)
            refresh()
        }
        row("Jarvis widzi ekran", "OTWÓRZ ›") {
            hide()
            a.openScreenPanel()
        }

        section("KAMERA I HEŁM")
        row("Radar okolicy", "START ›") {
            hide()
            a.openRadar()
        }
        row("Tryb hełmu", "START ›") {
            hide()
            a.openHelmet()
        }
        row("Napisy na żywo w hełmie", if (a.prefs.helmetCaptions) "WŁ." else "WYŁ.") {
            a.prefs.helmetCaptions = !a.prefs.helmetCaptions
            refresh()
        }
        row("Język napisów → polski", a.captionLanguageLabel()) {
            a.cycleCaptionLanguage()
            refresh()
        }
        row("Skaner dokumentów", "START ›") {
            hide()
            a.openScanner()
        }

        section("HOLOGRAM")
        row("Pepper’s ghost", "START ›") {
            hide()
            a.openHologram()
        }
        info("Tryb czterech odbić rdzenia na plastikową piramidę. Jasność ustawisz na ekranie hologramu; stuknięcie ukrywa sterowanie.")

        section("DOM I TELEFON")
        row("Telewizor Hisense / VIDAA", a.tvStatusLabel()) {
            hide()
            a.openTvPanel()
        }
        row("Gdzie jest telefon", if (SoundTriggerService.running) "NASŁUCH WŁ." else "WYŁ.") {
            hide()
            a.openFindPhonePanel()
        }
        row("Warsztat hologramów", "OTWÓRZ ›") {
            hide()
            a.openHoloLab()
        }
    }
}

/** Hisense/VIDAA standard controls: SSDP/DIAL + Wake-on-LAN. */
class TvPanel(a: MainActivity, host: FrameLayout) :
    HudPanel(a, host, "TELEWIZOR", "J.A.R.V.I.S.  //  HISENSE / VIDAA · DIAL · WAKE-ON-LAN") {

    override fun refresh() {
        list.removeAllViews()
        section("STATUS")
        row("Model TV", a.prefs.tvModel.ifBlank { "NIE PODANO ›" }) { a.askTvModel { refresh() } }
        row("Wykryty adres", a.prefs.tvHost.ifBlank { "BRAK" }) { a.askTvHost { refresh() } }
        row("DIAL", if (a.prefs.tvAppUrl.isNotBlank()) "GOTOWY" else "NIEWYKRYTY") { a.discoverTv { refresh() } }
        info("Stark HUD używa tylko standardów SSDP/DIAL i Wake-on-LAN. Nie zgaduje prywatnego protokołu VIDAA ani PIN-u. Pełny pilot zależy od modelu i oprogramowania TV.")

        section("WYKRYWANIE I TEST")
        row("Wykryj telewizor w sieci", "SSDP ›") { a.discoverTv { refresh() } }
        row("Test połączenia", "TEST ›") { a.testTv() }
        row("Adres IP ręcznie", a.prefs.tvHost.ifBlank { "USTAW ›" }) { a.askTvHost { refresh() } }

        section("URUCHAMIANIE APLIKACJI DIAL")
        row("YouTube na TV", "URUCHOM ›") { a.launchTvApp("YouTube") }
        row("Netflix na TV", "URUCHOM ›") { a.launchTvApp("Netflix") }
        info("Jeśli telewizor nie ogłasza DIAL albo aplikacja zwraca 404, uruchom ją pilotem lub aplikacją Hisense/VIDAA. To ograniczenie TV, nie Stark HUD.")

        section("WAKE-ON-LAN")
        row("MAC telewizora", a.prefs.tvMac.ifBlank { "USTAW ›" }) { a.askTvMac { refresh() } }
        row("Obudź telewizor", "WOL ›") { a.wakeTv() }
        info("W ustawieniach TV włącz Wake on LAN / Wake on Wireless Network oraz szybki start, jeśli są dostępne. MAC Wi-Fi i kabla Ethernet mogą się różnić.")

        section("DANE DO PEŁNEGO PILOTA")
        row("Zapisz model i wersję oprogramowania", "EDYTUJ ›") { a.askTvModel { refresh() } }
        info("Do dalszego sterowania podaj dokładny model Hisense i wersję oprogramowania VIDAA z ustawień TV. Bez tych danych nie wdrażam zgadywanych protokołów.")
    }
}

/** Find-phone controls, calibration and privacy status. */
class FindPhonePanel(a: MainActivity, host: FrameLayout) :
    HudPanel(a, host, "GDZIE JEST TELEFON", "J.A.R.V.I.S.  //  GWIZD / KLASKANIE · LOKALNIE") {

    override fun refresh() {
        list.removeAllViews()
        section("STATUS")
        row("Nasłuch", if (SoundTriggerService.running) "WŁ. ●" else "WYŁ.") {
            a.toggleFindPhone { refresh() }
        }
        row("Stan detektora", SoundTriggerService.status) { refresh() }
        row("Mikrofon", if (a.hasPerm(Manifest.permission.RECORD_AUDIO)) "ZGODA ✓" else "BRAK ZGODY ›") {
            a.requestFindPhoneMic()
        }
        info("Funkcja jest domyślnie wyłączona. Po włączeniu Android pokazuje stałe powiadomienie i wskaźnik mikrofonu. Dźwięk jest analizowany tylko na telefonie i nie jest zapisywany ani wysyłany.")

        section("SYGNAŁ")
        row("Tryb wykrywania", when (a.prefs.findPhoneMode) {
            "klaskanie" -> "PODWÓJNE KLASKANIE"
            "oba" -> "GWIZD LUB KLASKANIE"
            else -> "PODWÓJNY GWIZD"
        }) {
            a.cycleFindPhoneMode()
            refresh()
        }
        row("Czułość", String.format(Locale.US, "%.1f×", a.prefs.findPhoneSensitivity)) {
            a.cycleFindPhoneSensitivity()
            refresh()
        }
        row("Kalibracja tła (5 s ciszy)", "START ›") {
            a.calibrateFindPhone { refresh() }
        }
        row("Test alarmu", "GRAJ ›") { a.testFindPhoneAlarm() }

        section("BATERIA I FAŁSZYWE ALARMY")
        info("Wymagany jest podwójny sygnał, a po alarmie obowiązuje 12 sekund przerwy. Nasłuch zużywa baterię, bo mikrofon działa stale; wyłącz go, gdy nie jest potrzebny. TV, muzyka i trzaski mogą czasem wywołać fałszywy alarm.")
        row("Ustawienia baterii aplikacji", "OTWÓRZ ›") {
            a.safeStart(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:${a.packageName}")))
        }
        row("Odśwież status", "ODŚWIEŻ ›") { refresh() }
    }
}
