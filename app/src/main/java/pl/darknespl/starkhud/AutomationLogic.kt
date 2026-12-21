package pl.darknespl.starkhud

import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

// Czysta logika Automatyzacji Jarvisa (bez Androida i sieci), żeby dało się
// ją testować jednostkowo: godziny reguł dziennych, następny termin,
// decyzja o propozycji oszczędzania baterii i składanie tekstów briefingu
// oraz przypomnienia o kopii ustawień.
//
// Zasady bezpieczeństwa pakietu:
// - nowe reguły telefonu są domyślnie WYŁĄCZONE (włącza je użytkownik),
// - niska bateria kończy się tylko powiadomieniem/propozycją — aplikacja
//   sama nie zmienia żadnych ustawień telefonu,
// - przypomnienie o kopii nigdy nie przechowuje hasła kopii.
object AutomationLogic {

    const val RULE_MORNING_BRIEFING = "morning_briefing"
    const val RULE_EVENING_BACKUP = "evening_backup"
    const val RULE_LOW_BATTERY = "low_battery"

    const val DEFAULT_MORNING_TIME = "07:30"
    const val DEFAULT_EVENING_TIME = "21:30"
    const val DEFAULT_BATTERY_THRESHOLD = 20

    // Ustawienia reguł telefonu. Domyślnie wszystko wyłączone — także po
    // aktualizacji aplikacji i dla użytkownika bez zapisanych ustawień.
    class Settings(
        val morningEnabled: Boolean = false,
        val morningTime: String = DEFAULT_MORNING_TIME,
        val eveningBackupEnabled: Boolean = false,
        val eveningBackupTime: String = DEFAULT_EVENING_TIME,
        val lowBatteryEnabled: Boolean = false,
        val lowBatteryThreshold: Int = DEFAULT_BATTERY_THRESHOLD
    ) {
        val activeCount: Int
            get() = listOf(morningEnabled, eveningBackupEnabled, lowBatteryEnabled)
                .count { it }
    }

    // "7", "7:30", "07.30", " 21:05 " -> "07:00"/"07:30"/"21:05"; null, gdy
    // tekst nie jest poprawną godziną doby.
    fun normalizeTime(raw: String?): String? {
        val text = raw?.trim().orEmpty()
        val match = Regex("^(\\d{1,2})(?:[:.](\\d{2}))?$").find(text) ?: return null
        val hour = match.groupValues[1].toIntOrNull() ?: return null
        val minute = match.groupValues[2].toIntOrNull() ?: 0
        if (hour !in 0..23 || minute !in 0..59) return null
        return String.format(Locale.US, "%02d:%02d", hour, minute)
    }

    fun timeOrDefault(raw: String?, fallback: String): String =
        normalizeTime(raw) ?: fallback

    // Próg baterii zawsze w bezpiecznym zakresie; śmieciowa wartość z
    // ustawień wraca do domyślnych 20%.
    fun normalizeThreshold(raw: Int): Int =
        if (raw in 5..90) raw else DEFAULT_BATTERY_THRESHOLD

    // Najbliższy termin reguły dziennej o godzinie HH:MM: dziś, jeśli jeszcze
    // nie minęła, inaczej jutro. Dokładnie o tej godzinie liczymy już jutro,
    // żeby alarm ustawiony po wykonaniu reguły nie odpalił się od razu.
    fun nextDailyMillis(
        nowMillis: Long,
        time: String,
        zone: TimeZone = TimeZone.getDefault()
    ): Long {
        val normalized = normalizeTime(time) ?: DEFAULT_MORNING_TIME
        val hour = normalized.substring(0, 2).toInt()
        val minute = normalized.substring(3, 5).toInt()
        val cal = Calendar.getInstance(zone)
        cal.timeInMillis = nowMillis
        cal.set(Calendar.HOUR_OF_DAY, hour)
        cal.set(Calendar.MINUTE, minute)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        if (cal.timeInMillis <= nowMillis) cal.add(Calendar.DAY_OF_YEAR, 1)
        return cal.timeInMillis
    }

    // Klucz dnia do ochrony przed podwójnym wykonaniem tej samej reguły
    // (alarm + otwarcie aplikacji tego samego dnia).
    fun dayKey(nowMillis: Long, zone: TimeZone = TimeZone.getDefault()): String {
        val cal = Calendar.getInstance(zone)
        cal.timeInMillis = nowMillis
        return String.format(
            Locale.US, "%04d%02d%02d",
            cal.get(Calendar.YEAR),
            cal.get(Calendar.MONTH) + 1,
            cal.get(Calendar.DAY_OF_MONTH)
        )
    }

    fun shouldFireDaily(enabled: Boolean, lastFiredDay: String, today: String): Boolean =
        enabled && lastFiredDay != today

    enum class BatteryDecision { NOTIFY, RESET, NONE }

    // Decyzja reguły niskiej baterii. NOTIFY tylko raz na cykl rozładowania:
    // po powiadomieniu czekamy, aż telefon zacznie się ładować albo poziom
    // urośnie wyraźnie powyżej progu (RESET), zanim zaproponujemy ponownie.
    // Sama decyzja niczego nie zmienia w telefonie — to tylko propozycja.
    fun batteryDecision(
        enabled: Boolean,
        levelPercent: Int,
        charging: Boolean,
        threshold: Int,
        alreadyNotified: Boolean
    ): BatteryDecision {
        if (!enabled || levelPercent !in 0..100) return BatteryDecision.NONE
        val limit = normalizeThreshold(threshold)
        if (charging || levelPercent > limit + 5) {
            return if (alreadyNotified) BatteryDecision.RESET else BatteryDecision.NONE
        }
        if (levelPercent in 1..limit && !alreadyNotified) return BatteryDecision.NOTIFY
        return BatteryDecision.NONE
    }

    // Tekst porannego briefingu z części, które akurat są dostępne (pogoda,
    // wydarzenie, zadania i podsumowanie serwera są opcjonalne). [test]
    // dokleja jawne oznaczenie testu, żeby próbna akcja nie udawała prawdziwej.
    fun briefingText(
        batteryPercent: Int,
        charging: Boolean = false,
        weather: String = "",
        nextEvent: String = "",
        openTasks: Int = -1,
        serverSummary: String = "",
        extra: String = "",
        test: Boolean = false
    ): String {
        val parts = ArrayList<String>()
        parts.add(if (test) "TEST — poranny briefing, sir." else "Dzień dobry, sir.")
        if (extra.isNotBlank()) parts.add(extra.trim())
        if (weather.isNotBlank()) parts.add(weather.trim())
        if (batteryPercent in 0..100) {
            parts.add(
                "Moc reaktora $batteryPercent%" +
                    if (charging) ", trwa ładowanie." else "."
            )
        }
        if (nextEvent.isNotBlank()) parts.add("Najbliższe wydarzenie: ${nextEvent.trim()}.")
        if (openTasks > 0) {
            parts.add(
                when (openTasks) {
                    1 -> "Masz 1 otwarte zadanie."
                    in 2..4 -> "Masz $openTasks otwarte zadania."
                    else -> "Masz $openTasks otwartych zadań."
                }
            )
        } else if (openTasks == 0) {
            parts.add("Brak otwartych zadań.")
        }
        if (serverSummary.isNotBlank()) parts.add(serverSummary.trim())
        if (test) parts.add("To była tylko próba — nic nie zostało wysłane.")
        return parts.joinToString(" ")
    }

    // Tekst wieczornego przypomnienia o kopii ustawień. Hasła kopii nigdy
    // nie przechowujemy, więc przypomnienie tylko kieruje do Centrum serwera,
    // gdzie użytkownik sam podaje hasło przy wysyłce zaszyfrowanej kopii.
    fun backupReminderText(
        lastLocalBackupLabel: String = "",
        serverRevision: Long = 0L,
        extra: String = "",
        test: Boolean = false
    ): String {
        val parts = ArrayList<String>()
        parts.add(
            if (test) "TEST — przypomnienie o kopii ustawień, sir."
            else "Wieczorne przypomnienie, sir: warto wysłać zaszyfrowaną kopię ustawień na serwer."
        )
        if (extra.isNotBlank()) parts.add(extra.trim())
        if (serverRevision > 0) {
            parts.add("Na serwerze jest kopia w rewizji $serverRevision.")
        }
        if (lastLocalBackupLabel.isNotBlank()) {
            parts.add("Ostatnia lokalna kopia: $lastLocalBackupLabel.")
        }
        parts.add(
            "Otwórz Centrum serwera i wyślij kopię, podając hasło kopii — " +
                "hasło nie jest zapisywane na telefonie."
        )
        if (test) parts.add("To była tylko próba — nic nie zostało wysłane.")
        return parts.joinToString(" ")
    }

    // Tekst propozycji trybu oszczędnego przy niskiej baterii. Jawnie mówi,
    // że aplikacja sama niczego nie zmieniła — decyzję podejmuje użytkownik
    // w ustawieniach baterii Androida.
    fun lowBatteryText(levelPercent: Int, threshold: Int, test: Boolean = false): String {
        val limit = normalizeThreshold(threshold)
        val level = if (levelPercent in 0..100) levelPercent else limit
        val head = if (test) {
            "TEST — propozycja oszczędzania baterii, sir."
        } else {
            "Bateria ma $level% (próg $limit%), sir."
        }
        return "$head Mogę zaproponować tryb oszczędny, ale sam niczego nie " +
            "zmieniam — stuknij powiadomienie, aby otworzyć ustawienia baterii " +
            "i zdecydować samodzielnie." +
            if (test) " To była tylko próba." else ""
    }
}
