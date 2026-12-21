package pl.darknespl.starkhud

import android.widget.FrameLayout

// AUTOMATYZACJE JARVISA: jeden ekran reguł telefonu i serwera.
// Wejścia: Ustawienia → Automatyzacje Jarvisa, Centrum serwera →
// Automatyzacje Jarvisa oraz komenda głosowa/tekstowa „automatyzacje”.
//
// Nowe reguły telefonu są domyślnie wyłączone. Niska bateria kończy się
// tylko propozycją (powiadomienie + przycisk do ustawień baterii Androida),
// a przypomnienie o kopii nigdy nie przechowuje hasła kopii. Reguły z
// serwera pokazujemy, jeśli Stark Control przysyła ich listę w heartbeat;
// bez niej działają reguły telefonu, a polecenia automatyzacji z serwera
// (poranny briefing, przypomnienie o kopii, alerty) i tak są obsługiwane.
class AutomationPanel(a: MainActivity, host: FrameLayout) :
    HudPanel(a, host, "AUTOMATYZACJE JARVISA", "J.A.R.V.I.S.  //  REGUŁY TELEFONU I SERWERA") {

    private var busy = false
    private var statusLine = ""

    private fun onOff(b: Boolean) = if (b) "WŁ." else "WYŁ."

    override fun refresh() {
        list.removeAllViews()
        val p = a.prefs
        val paired = ServerLink.isPaired(a)
        val localActive = JarvisAutomations.activeLocalCount(a)

        section("STATUS")
        row("Reguły telefonu aktywne", "$localActive / 3") {}
        row(
            "Serwer Stark Control",
            when {
                !paired -> "NIE SPAROWANY"
                ServerLink.serverOnline(a) == true -> "ONLINE"
                ServerLink.serverOnline(a) == false -> "OFFLINE"
                else -> "SPAROWANY"
            }
        ) {
            hide()
            a.openServerPanel()
        }
        if (statusLine.isNotBlank()) info(statusLine, Holo.CYAN)
        info(
            "Nowe reguły telefonu są domyślnie wyłączone — włączasz je tutaj. " +
                "Godziny są niedokładne (Android może przesunąć alarm o kilka minut), " +
                "a po restarcie telefonu reguły wracają po pierwszym otwarciu Stark HUD. " +
                "Bez parowania z serwerem reguły telefonu działają tak samo."
        )
        val (notifGranted, _) = a.permissionStatus("post_notifications")
        if (!notifGranted) {
            row("Zgoda na powiadomienia aplikacji", "NADAJ ›") {
                a.permissionAction("post_notifications")
            }
            info("Bez zgody Androida powiadomienia automatyzacji nie pokażą się na telefonie.")
        }

        section("REGUŁY TELEFONU")
        row("Poranny briefing o godzinie", onOff(p.autoMorningEnabled)) {
            p.autoMorningEnabled = !p.autoMorningEnabled
            JarvisAutomations.schedule(a)
            a.say(
                if (p.autoMorningEnabled)
                    "Poranny briefing włączony na ${p.autoMorningTime}, sir."
                else "Poranny briefing o godzinie wyłączony, sir.",
                true
            )
            refresh()
        }
        row("Godzina briefingu", p.autoMorningTime + " ›") {
            a.askTextPublic("Godzina porannego briefingu (np. 07:30)", p.autoMorningTime) { v ->
                val t = AutomationLogic.normalizeTime(v)
                if (t == null) {
                    a.say("Nieprawidłowa godzina, sir. Podaj np. 07:30.", true)
                } else {
                    p.autoMorningTime = t
                    JarvisAutomations.schedule(a)
                    a.say("Poranny briefing ustawiony na $t, sir.", true)
                }
                refresh()
            }
        }
        row("Test briefingu", "URUCHOM ›") {
            a.testMorningBriefing()
            refresh()
        }
        info(
            "Briefing o wybranej godzinie przychodzi jako powiadomienie HUD " +
                "(bateria, zadania, a po sparowaniu też podsumowanie serwera). " +
                "To osobna reguła od briefingu po porannym odblokowaniu telefonu " +
                "z Ustawień — tamten działa jak dotąd."
        )

        row("Wieczorne przypomnienie o kopii", onOff(p.autoEveningBackupEnabled)) {
            p.autoEveningBackupEnabled = !p.autoEveningBackupEnabled
            JarvisAutomations.schedule(a)
            a.say(
                if (p.autoEveningBackupEnabled)
                    "Przypomnienie o kopii włączone na ${p.autoEveningBackupTime}, sir."
                else "Przypomnienie o kopii wyłączone, sir.",
                true
            )
            refresh()
        }
        row("Godzina przypomnienia", p.autoEveningBackupTime + " ›") {
            a.askTextPublic(
                "Godzina przypomnienia o kopii (np. 21:30)", p.autoEveningBackupTime
            ) { v ->
                val t = AutomationLogic.normalizeTime(v)
                if (t == null) {
                    a.say("Nieprawidłowa godzina, sir. Podaj np. 21:30.", true)
                } else {
                    p.autoEveningBackupTime = t
                    JarvisAutomations.schedule(a)
                    a.say("Przypomnienie o kopii ustawione na $t, sir.", true)
                }
                refresh()
            }
        }
        row("Test przypomnienia o kopii", "URUCHOM ›") {
            a.testEveningBackupReminder()
            refresh()
        }
        info(
            "Przypomnienie tylko powiadamia. Zaszyfrowaną kopię wysyłasz sam " +
                "w Centrum serwera, podając hasło kopii — hasło nie jest " +
                "przechowywane na telefonie, więc automatyzacja sama kopii nie wyśle."
        )

        row("Niska bateria: propozycja oszczędzania", onOff(p.autoLowBatteryEnabled)) {
            p.autoLowBatteryEnabled = !p.autoLowBatteryEnabled
            if (!p.autoLowBatteryEnabled) p.autoBatteryNotified = false
            JarvisAutomations.schedule(a)
            if (p.autoLowBatteryEnabled) JarvisAutomations.checkBattery(a)
            a.say(
                if (p.autoLowBatteryEnabled)
                    "Propozycja oszczędzania przy ${p.autoLowBatteryThreshold}% włączona, sir."
                else "Propozycja oszczędzania baterii wyłączona, sir.",
                true
            )
            refresh()
        }
        row("Próg baterii", "${p.autoLowBatteryThreshold}% ›") {
            a.askTextPublic(
                "Próg baterii w procentach (5–90)", p.autoLowBatteryThreshold.toString()
            ) { v ->
                val n = v.filter { it.isDigit() }.toIntOrNull()
                if (n == null || n !in 5..90) {
                    a.say("Podaj liczbę od 5 do 90, sir.", true)
                } else {
                    p.autoLowBatteryThreshold = n
                    p.autoBatteryNotified = false
                    JarvisAutomations.schedule(a)
                    a.say("Próg baterii ustawiony na $n%, sir.", true)
                }
                refresh()
            }
        }
        row("Test propozycji baterii", "URUCHOM ›") {
            a.testLowBatteryProposal()
            refresh()
        }
        row("Ustawienia baterii Androida", "OTWÓRZ ›") { a.openBatterySettings() }
        info(
            "Przy niskiej baterii dostaniesz tylko powiadomienie z propozycją " +
                "trybu oszczędnego i przyciskiem do ustawień baterii. Aplikacja " +
                "sama niczego nie zmienia — decyzję podejmujesz Ty, a propozycja " +
                "nie powtarza się w tym samym cyklu rozładowania."
        )

        section("POWIADOMIENIA I POLECENIA Z SERWERA")
        if (paired) {
            row(
                "Powiadomienia z serwera",
                onOff(ServerLink.notificationsEnabled(a))
            ) {
                ServerLink.setNotificationsEnabled(a, !ServerLink.notificationsEnabled(a))
                refresh()
            }
            info(
                "Domyślnie włączone po sparowaniu: nowy i padnięty build, " +
                    "niedostępność i powrót serwera, mało dysku oraz alerty " +
                    "serwera/buildów jako powiadomienia HUD. Polecenia " +
                    "automatyzacji z panelu (poranny briefing, wieczorne " +
                    "przypomnienie o kopii, alert) docierają przy okresowym " +
                    "sprawdzeniu co ok. 15 minut — to nie jest push."
            )
        } else {
            info(
                "Telefon nie jest sparowany z serwerem, więc polecenia i alerty " +
                    "z Stark Control nie docierają. Reguły telefonu powyżej " +
                    "działają bez parowania; parowanie znajdziesz w Centrum serwera."
            )
        }
        row("Centrum serwera", ServerLink.statusLabel(a)) {
            hide()
            a.openServerPanel()
        }
        row("Test powiadomienia HUD", "URUCHOM ›") {
            a.testAutomationNotification()
            refresh()
        }
        info("Test używa wymyślonej treści oznaczonej jako TEST. Nic nie jest wysyłane na serwer.")

        section("REGUŁY Z SERWERA")
        if (!paired) {
            info("Brak parowania — lista reguł serwera jest niedostępna, działają reguły telefonu.")
        } else {
            val serverRules = ServerLink.lastServerAutomations(a)
            if (serverRules.isEmpty()) {
                info(
                    "Serwer nie przysłał listy reguł w heartbeat, więc ich stanu " +
                        "tu nie widać. Reguły serwerowe ustawiasz w Stark Control " +
                        "(panel WWW albo aplikacja → Automatyzacje): powiadomienia " +
                        "o buildach i alertach są tam domyślnie włączone, a poranny " +
                        "briefing i wieczorne przypomnienie o kopii domyślnie " +
                        "wyłączone. Włącz briefing i przypomnienie tylko w jednym " +
                        "miejscu — na telefonie albo na serwerze — żeby nie " +
                        "przychodziły podwójnie."
                )
            } else {
                for (rule in serverRules) {
                    row(rule.name, onOff(rule.enabled)) {}
                    val detail = listOf(
                        if (rule.schedule.isNotBlank()) "harmonogram: ${rule.schedule}" else "",
                        rule.description,
                        if (rule.nextRun.isNotBlank()) "następne: ${rule.nextRun}" else "",
                        if (rule.lastRun.isNotBlank()) "ostatnie: ${rule.lastRun}" else ""
                    ).filter { it.isNotBlank() }.joinToString(" · ")
                    if (detail.isNotBlank()) info(detail)
                }
                info(
                    "Reguły serwerowe włączasz i wyłączasz w panelu Stark " +
                        "Control; telefon pokazuje ich stan i wykonuje polecenia " +
                        "przy okresowym sprawdzeniu."
                )
            }
            row("Odśwież reguły z serwera", if (busy) "ŁĄCZĘ…" else "HEARTBEAT ›") {
                if (busy) return@row
                busy = true
                statusLine = "Łączę z serwerem…"
                refresh()
                a.refreshServerAutomations { message ->
                    busy = false
                    statusLine = ""
                    a.say(message, true)
                    if (isShown) refresh()
                }
            }
        }

        section("MOJE REGUŁY GŁOSOWE")
        val rules = a.automationRules()
        if (rules.isEmpty()) {
            info(
                "Brak własnych reguł. Dodaj pierwszą poniżej albo powiedz np. " +
                    "„codziennie o 23:00 protokół dobranoc”."
            )
        } else {
            rules.forEachIndexed { index, rule ->
                row(
                    (if (rule.enabled) "●  " else "○  ") + Auto.describe(rule),
                    if (rule.enabled) "WŁ. ›" else "WYŁ. ›"
                ) {
                    a.automationRuleMenu(index) { if (isShown) refresh() }
                }
            }
            info("Stuknij regułę, aby ją włączyć/wyłączyć, uruchomić testowo albo usunąć.")
        }
        row("Dodaj regułę głosową", "DODAJ ›") {
            a.addAutomationRuleWizard { if (isShown) refresh() }
        }
        info(
            "Komendy: „automatyzacje” otwiera ten ekran, „test automatyzacji” " +
                "wysyła próbne powiadomienie HUD."
        )
    }
}
