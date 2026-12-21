package pl.darknespl.starkhud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class AutomationLogicTest {

    // ---------- domyślne ustawienia: nowe reguły wyłączone ----------

    @Test
    fun newRulesAreOffByDefault() {
        val s = AutomationLogic.Settings()
        assertFalse(s.morningEnabled)
        assertFalse(s.eveningBackupEnabled)
        assertFalse(s.lowBatteryEnabled)
        assertEquals(0, s.activeCount)
        assertEquals("07:30", s.morningTime)
        assertEquals("21:30", s.eveningBackupTime)
        assertEquals(20, s.lowBatteryThreshold)
    }

    // ---------- godziny reguł dziennych ----------

    @Test
    fun normalizeTimeAcceptsCommonForms() {
        assertEquals("07:30", AutomationLogic.normalizeTime("7:30"))
        assertEquals("07:30", AutomationLogic.normalizeTime("07.30"))
        assertEquals("07:00", AutomationLogic.normalizeTime("7"))
        assertEquals("21:05", AutomationLogic.normalizeTime(" 21:05 "))
        assertEquals("00:00", AutomationLogic.normalizeTime("0:00"))
    }

    @Test
    fun normalizeTimeRejectsGarbage() {
        assertNull(AutomationLogic.normalizeTime(null))
        assertNull(AutomationLogic.normalizeTime(""))
        assertNull(AutomationLogic.normalizeTime("24:00"))
        assertNull(AutomationLogic.normalizeTime("7:60"))
        assertNull(AutomationLogic.normalizeTime("rano"))
        assertEquals("07:30", AutomationLogic.timeOrDefault("śmieci", "07:30"))
        assertEquals("21:30", AutomationLogic.timeOrDefault(null, "21:30"))
    }

    @Test
    fun thresholdIsClampedToSafeRange() {
        assertEquals(20, AutomationLogic.normalizeThreshold(20))
        assertEquals(5, AutomationLogic.normalizeThreshold(5))
        assertEquals(90, AutomationLogic.normalizeThreshold(90))
        assertEquals(20, AutomationLogic.normalizeThreshold(0))
        assertEquals(20, AutomationLogic.normalizeThreshold(100))
        assertEquals(20, AutomationLogic.normalizeThreshold(-3))
    }

    private fun millisAt(zone: TimeZone, y: Int, mo: Int, d: Int, h: Int, mi: Int): Long {
        val cal = Calendar.getInstance(zone)
        cal.set(y, mo - 1, d, h, mi, 0)
        cal.set(Calendar.MILLISECOND, 0)
        return cal.timeInMillis
    }

    @Test
    fun nextDailyIsTodayBeforeTimeAndTomorrowAfter() {
        val zone = TimeZone.getTimeZone("Europe/Warsaw")
        val morning = millisAt(zone, 2026, 12, 22, 6, 0)
        assertEquals(
            millisAt(zone, 2026, 12, 22, 7, 30),
            AutomationLogic.nextDailyMillis(morning, "07:30", zone)
        )
        val evening = millisAt(zone, 2026, 12, 22, 22, 0)
        assertEquals(
            millisAt(zone, 2026, 12, 23, 7, 30),
            AutomationLogic.nextDailyMillis(evening, "07:30", zone)
        )
        // Dokładnie o godzinie reguły następny termin to jutro (bez pętli alarmu).
        val exact = millisAt(zone, 2026, 12, 22, 21, 30)
        assertEquals(
            millisAt(zone, 2026, 12, 23, 21, 30),
            AutomationLogic.nextDailyMillis(exact, "21:30", zone)
        )
        // Zła godzina wraca do domyślnej zamiast wywracać planowanie.
        assertEquals(
            millisAt(zone, 2026, 12, 22, 7, 30),
            AutomationLogic.nextDailyMillis(morning, "śmieci", zone)
        )
    }

    @Test
    fun dailyRuleFiresOncePerDay() {
        assertTrue(AutomationLogic.shouldFireDaily(true, "20261221", "20261222"))
        assertFalse(AutomationLogic.shouldFireDaily(true, "20261222", "20261222"))
        assertFalse(AutomationLogic.shouldFireDaily(false, "", "20261222"))
        val zone = TimeZone.getTimeZone("Europe/Warsaw")
        assertEquals(
            "20261222",
            AutomationLogic.dayKey(millisAt(zone, 2026, 12, 22, 23, 59), zone)
        )
    }

    // ---------- niska bateria: tylko propozycja, raz na cykl ----------

    @Test
    fun lowBatteryNotifiesOncePerDischargeCycle() {
        val d = AutomationLogic.BatteryDecision.NOTIFY
        val none = AutomationLogic.BatteryDecision.NONE
        val reset = AutomationLogic.BatteryDecision.RESET
        // Wyłączona reguła nigdy nie powiadamia.
        assertEquals(none, AutomationLogic.batteryDecision(false, 10, false, 20, false))
        // Poziom powyżej progu: cisza.
        assertEquals(none, AutomationLogic.batteryDecision(true, 50, false, 20, false))
        // Spadek do progu: propozycja.
        assertEquals(d, AutomationLogic.batteryDecision(true, 20, false, 20, false))
        assertEquals(d, AutomationLogic.batteryDecision(true, 15, false, 20, false))
        // Już powiadomiono w tym cyklu: bez spamu przy dalszym spadku.
        assertEquals(none, AutomationLogic.batteryDecision(true, 10, false, 20, true))
        // Ładowanie albo wyraźny wzrost poziomu resetuje cykl.
        assertEquals(reset, AutomationLogic.batteryDecision(true, 15, true, 20, true))
        assertEquals(reset, AutomationLogic.batteryDecision(true, 30, false, 20, true))
        // Po resecie kolejny spadek znów powiadamia.
        assertEquals(d, AutomationLogic.batteryDecision(true, 18, false, 20, false))
        // Brak odczytu baterii nie powiadamia.
        assertEquals(none, AutomationLogic.batteryDecision(true, -1, false, 20, false))
    }

    @Test
    fun lowBatteryTextSaysNothingWasChanged() {
        val text = AutomationLogic.lowBatteryText(15, 20)
        assertTrue(text.contains("15%"))
        assertTrue(text.contains("sam niczego nie zmieniam"))
        val test = AutomationLogic.lowBatteryText(80, 20, test = true)
        assertTrue(test.startsWith("TEST"))
    }

    // ---------- teksty briefingu i przypomnienia o kopii ----------

    @Test
    fun briefingTextUsesAvailableParts() {
        val full = AutomationLogic.briefingText(
            batteryPercent = 82,
            weather = "Warszawa: 2°C, pochmurno.",
            nextEvent = "praca 9:00",
            openTasks = 3,
            serverSummary = "Serwer działa, sir."
        )
        assertTrue(full.startsWith("Dzień dobry, sir."))
        assertTrue(full.contains("Moc reaktora 82%."))
        assertTrue(full.contains("Najbliższe wydarzenie: praca 9:00."))
        assertTrue(full.contains("Masz 3 otwarte zadania."))
        assertTrue(full.contains("Serwer działa, sir."))

        val minimal = AutomationLogic.briefingText(batteryPercent = -1)
        assertEquals("Dzień dobry, sir.", minimal)

        val test = AutomationLogic.briefingText(batteryPercent = 50, test = true)
        assertTrue(test.startsWith("TEST"))
        assertTrue(test.contains("nic nie zostało wysłane"))
    }

    @Test
    fun backupReminderNeverAsksForStoredPassword() {
        val text = AutomationLogic.backupReminderText(
            lastLocalBackupLabel = "dziś 21:00",
            serverRevision = 7
        )
        assertTrue(text.contains("rewizji 7"))
        assertTrue(text.contains("hasło nie jest zapisywane"))
        assertTrue(text.contains("Centrum serwera"))
        val test = AutomationLogic.backupReminderText(test = true)
        assertTrue(test.startsWith("TEST"))
    }

    // ---------- polecenia automatyzacji z serwera ----------

    @Test
    fun automationCommandsAreClassifiedWithAliases() {
        val k = ServerLinkLogic.CommandKind.MORNING_BRIEFING
        assertEquals(k, ServerLinkLogic.classifyCommand("morning_briefing"))
        assertEquals(k, ServerLinkLogic.classifyCommand("automation_morning_briefing"))
        assertEquals(k, ServerLinkLogic.classifyCommand("morning-briefing"))
        assertEquals(k, ServerLinkLogic.classifyCommand("briefing"))

        val b = ServerLinkLogic.CommandKind.BACKUP_REMINDER
        assertEquals(b, ServerLinkLogic.classifyCommand("evening_backup_reminder"))
        assertEquals(b, ServerLinkLogic.classifyCommand("backup_reminder"))
        assertEquals(b, ServerLinkLogic.classifyCommand("automation_evening_backup_reminder"))

        val a = ServerLinkLogic.CommandKind.SERVER_ALERT
        assertEquals(a, ServerLinkLogic.classifyCommand("server_alert"))
        assertEquals(a, ServerLinkLogic.classifyCommand("build_alert"))
        assertEquals(a, ServerLinkLogic.classifyCommand("automation_alert"))

        // Dotychczasowe polecenia bez zmian, nieznane nadal odrzucane.
        assertEquals(
            ServerLinkLogic.CommandKind.BACKUP_SETTINGS,
            ServerLinkLogic.classifyCommand("backup_settings")
        )
        assertEquals(
            ServerLinkLogic.CommandKind.UNKNOWN,
            ServerLinkLogic.classifyCommand("format_disk")
        )
        assertEquals("Poranny briefing", ServerLinkLogic.automationTypeLabel("morning_briefing"))
    }

    @Test
    fun heartbeatParsesServerAutomationsWhenPresent() {
        val hb = ServerLinkLogic.parseHeartbeat(
            """
            {"automations": [
              {"id": "a1", "name": "Rano", "type": "morning_briefing",
               "enabled": true, "schedule": "07:30", "next_run": "2026-12-22T07:30:00"},
              {"id": "a2", "type": "evening_backup_reminder", "on": false, "time": "21:30"},
              {"śmieci": true},
              "nie-obiekt"
            ], "commands": [
              {"id": "c1", "type": "morning_briefing", "message": "Dzień dobry", "status": "pending"}
            ]}
            """.trimIndent()
        )
        assertTrue(hb != null)
        assertEquals(2, hb!!.automations.size)
        assertEquals("Rano", hb.automations[0].name)
        assertTrue(hb.automations[0].enabled)
        assertEquals("07:30", hb.automations[0].schedule)
        // Brak nazwy: polska etykieta z typu; "on" działa jak "enabled".
        assertEquals(
            "Wieczorne przypomnienie o kopii ustawień", hb.automations[1].name
        )
        assertFalse(hb.automations[1].enabled)
        assertEquals(
            ServerLinkLogic.CommandKind.MORNING_BRIEFING,
            ServerLinkLogic.classifyCommand(hb.commands[0].type)
        )

        // Starszy serwer bez listy reguł: pusta lista, bez wyjątku.
        val old = ServerLinkLogic.parseHeartbeat("{}")
        assertTrue(old != null && old.automations.isEmpty())
    }

    @Test
    fun automationNotifyMessagesGetProperTitleAndPanel() {
        // Treści dokładnie w formacie silnika reguł Stark Control.
        assertTrue(ServerLinkLogic.isAutomationNotify("Jarvis, poranny briefing: serwer OK."))
        assertTrue(ServerLinkLogic.isAutomationNotify("Jarvis: alert serwera — dysk"))
        assertTrue(ServerLinkLogic.isAutomationNotify("[Test] Jarvis, poranny briefing: x"))
        assertFalse(ServerLinkLogic.isAutomationNotify("Cześć, to ja z panelu"))

        assertEquals(
            "Poranny briefing Jarvisa" to "automations",
            ServerLinkLogic.notifyPresentation("Jarvis, poranny briefing: serwer OK, bateria 80%.")
        )
        assertEquals(
            "Kopia ustawień — przypomnienie Jarvisa" to "server",
            ServerLinkLogic.notifyPresentation(
                "Jarvis: wieczorne przypomnienie o kopii, sir (brak kopii sync na serwerze)."
            )
        )
        assertEquals(
            "Alert serwera Stark" to "server",
            ServerLinkLogic.notifyPresentation("Jarvis: alert serwera — Certyfikat wygasa")
        )
        assertEquals(
            "Wiadomość z panelu Stark Control" to "server",
            ServerLinkLogic.notifyPresentation("Dowolna wiadomość")
        )
    }

    // ---------- alerty serwera jako powiadomienia, bez duplikatów ----------

    @Test
    fun serverAlertsNotifyOnceUntilTheyDisappear() {
        val alert = ServerLinkLogic.ServerAlert("warning", "cert_expiring", "Certyfikat wygasa za 3 dni")
        fun snap(alerts: List<ServerLinkLogic.ServerAlert>) = ServerLinkLogic.NoticeSnapshot(
            online = true,
            latestPublishedBuild = null,
            currentBuild = 108,
            lastBuild = null,
            alerts = alerts
        )
        val (first, state1) = ServerLinkLogic.decideNotices(
            ServerLinkLogic.NoticeState(serverOnline = true), snap(listOf(alert))
        )
        assertEquals(1, first.size)
        assertEquals(ServerLinkLogic.NoticeKind.SERVER_ALERT, first[0].kind)
        assertTrue(first[0].body.contains("Certyfikat wygasa"))

        // Ten sam alert w kolejnym heartbeat: bez duplikatu.
        val (second, state2) = ServerLinkLogic.decideNotices(state1, snap(listOf(alert)))
        assertTrue(second.isEmpty())

        // Alert znika i wraca: powiadomienie ponownie.
        val (_, state3) = ServerLinkLogic.decideNotices(state2, snap(emptyList()))
        val (fourth, _) = ServerLinkLogic.decideNotices(state3, snap(listOf(alert)))
        assertEquals(1, fourth.size)

        // Alert dysku nadal obsługuje osobny mechanizm, nie podwójny.
        val disk = ServerLinkLogic.ServerAlert("warning", "disk_high", "Dysk prawie pełny")
        val (diskNotices, _) = ServerLinkLogic.decideNotices(
            ServerLinkLogic.NoticeState(serverOnline = true), snap(listOf(disk))
        )
        assertEquals(1, diskNotices.size)
        assertEquals(ServerLinkLogic.NoticeKind.DISK_ALERT, diskNotices[0].kind)

        // Alerty informacyjne nie budzą użytkownika.
        val info = ServerLinkLogic.ServerAlert("info", "note", "Informacja")
        val (infoNotices, _) = ServerLinkLogic.decideNotices(
            ServerLinkLogic.NoticeState(serverOnline = true), snap(listOf(info))
        )
        assertTrue(infoNotices.isEmpty())
    }
}
