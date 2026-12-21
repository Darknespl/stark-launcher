package pl.darknespl.starkhud

// Czysta logika pakietu profesjonalizacji (bez Androida i sieci), żeby dało
// się ją testować jednostkowo: format stabilnego ID instalacji, backoff
// szybkiego kanału poleceń, decyzja start/pauza kanału, deduplikacja
// poleceń, redakcja raportu diagnostyki i retencja dziennika awarii.
object ProfessionalLogic {

    // ---------- stabilny ID instalacji ----------

    // Losowy UUID (wersja 4 z UUID.randomUUID). To NIE jest IMEI, numer
    // seryjny ani Android ID: generuje go aplikacja raz i trzyma lokalnie.
    private val INSTALL_ID_REGEX = Regex(
        "^[0-9a-f]{8}-[0-9a-f]{4}-[1-5][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$"
    )

    fun normalizeInstallId(raw: String?): String? {
        val clean = raw?.trim()?.lowercase().orEmpty()
        return if (INSTALL_ID_REGEX.matches(clean)) clean else null
    }

    fun isValidInstallId(raw: String?): Boolean = normalizeInstallId(raw) != null

    // Krótki skrót do pokazania w Diagnostyce; pełny ID nie trafia do raportu.
    fun installIdShort(raw: String?): String =
        normalizeInstallId(raw)?.take(8)?.plus("…") ?: "—"

    // ---------- backoff szybkiego kanału ----------

    const val BACKOFF_BASE_MS = 5_000L
    const val BACKOFF_MAX_MS = 60_000L

    // 5 s, 10 s, 20 s, 40 s, potem sufit 60 s. Jitter to ułamek 0..1:
    // 0.5 = bez zmiany, 0 = -20%, 1 = +20% (wynik zawsze w 1..60 s).
    fun backoffMs(attempt: Int, jitterFraction: Double): Long {
        val safeAttempt = attempt.coerceIn(0, 10)
        var base = BACKOFF_BASE_MS
        repeat(safeAttempt) {
            base = (base * 2).coerceAtMost(BACKOFF_MAX_MS)
        }
        val jitter = jitterFraction.coerceIn(0.0, 1.0)
        val factor = 0.8 + 0.4 * jitter
        return (base * factor).toLong().coerceIn(1_000L, BACKOFF_MAX_MS)
    }

    // ---------- decyzja start/pauza szybkiego kanału ----------

    const val LOW_BATTERY_PERCENT = 15

    enum class ChannelDecision {
        RUN,
        PAUSED_NOT_PAIRED,
        PAUSED_NO_NETWORK,
        PAUSED_LOW_BATTERY,
        PAUSED_POWER_SAVE,
        PAUSED_UNSUPPORTED,
        PAUSED_AUTH
    }

    // Kolejność ma znaczenie: bez parowania kanał w ogóle nie startuje,
    // tryb oszczędny i niska bateria (bez ładowania) pauzują nawet przy
    // sieci, a brak sieci pauzuje zamiast mielić błędami połączenia.
    // batteryPercent < 0 oznacza brak danych i nie pauzuje kanału.
    fun channelDecision(
        paired: Boolean,
        networkAvailable: Boolean,
        batteryPercent: Int,
        charging: Boolean,
        powerSaveMode: Boolean,
        serverUnsupported: Boolean = false,
        authRejected: Boolean = false
    ): ChannelDecision = when {
        !paired -> ChannelDecision.PAUSED_NOT_PAIRED
        authRejected -> ChannelDecision.PAUSED_AUTH
        serverUnsupported -> ChannelDecision.PAUSED_UNSUPPORTED
        powerSaveMode -> ChannelDecision.PAUSED_POWER_SAVE
        batteryPercent in 0 until LOW_BATTERY_PERCENT && !charging ->
            ChannelDecision.PAUSED_LOW_BATTERY
        !networkAvailable -> ChannelDecision.PAUSED_NO_NETWORK
        else -> ChannelDecision.RUN
    }

    fun channelDecisionLabel(decision: ChannelDecision): String = when (decision) {
        ChannelDecision.RUN -> "AKTYWNY"
        ChannelDecision.PAUSED_NOT_PAIRED -> "NIE SPAROWANY"
        ChannelDecision.PAUSED_NO_NETWORK -> "PAUZA: BRAK SIECI"
        ChannelDecision.PAUSED_LOW_BATTERY -> "PAUZA: NISKA BATERIA"
        ChannelDecision.PAUSED_POWER_SAVE -> "PAUZA: TRYB OSZCZĘDNY"
        ChannelDecision.PAUSED_UNSUPPORTED -> "SERWER BEZ WSPARCIA"
        ChannelDecision.PAUSED_AUTH -> "PAUZA: TOKEN ODRZUCONY"
    }

    // ---------- deduplikacja poleceń ----------

    class CommandFilter(
        val toExecute: List<ServerLinkLogic.ServerCommand>,
        val alreadyHandled: List<ServerLinkLogic.ServerCommand>
    )

    // Polecenia zakończone na serwerze (done/failed/completed) pomijamy bez
    // ack, jak dotąd. Już obsłużone na telefonie dostają ack "done" bez
    // ponownego wykonania. Duplikat w tej samej paczce wykonuje się raz.
    fun filterCommands(
        commands: List<ServerLinkLogic.ServerCommand>,
        handledIds: Collection<String>
    ): CommandFilter {
        val handled = handledIds.filter { it.isNotBlank() }.toSet()
        val seen = HashSet<String>()
        val toExecute = ArrayList<ServerLinkLogic.ServerCommand>()
        val alreadyHandled = ArrayList<ServerLinkLogic.ServerCommand>()
        for (command in commands) {
            if (command.id.isBlank()) continue
            if (command.status.lowercase() in setOf("done", "failed", "completed")) continue
            if (!seen.add(command.id)) continue
            if (command.id in handled) alreadyHandled.add(command)
            else toExecute.add(command)
        }
        return CommandFilter(toExecute, alreadyHandled)
    }

    // ---------- redakcja raportu diagnostyki ----------

    // Raport wolno udostępnić: wycinamy tokeny, hasła, kody parowania,
    // pełne ID instalacji/urządzenia i długie ciągi wyglądające na sekrety.
    // Stacktrace i nazwy klas zostają, bo to one są potrzebne do diagnozy.
    fun redactReport(raw: String): String {
        var text = raw
        text = text.replace(
            Regex("(?i)authorization\\s*:\\s*bearer\\s+\\S+"),
            "Authorization: Bearer [ukryto]"
        )
        text = text.replace(Regex("(?i)\\bbearer\\s+[A-Za-z0-9._~+/=-]{8,}"), "Bearer [ukryto]")
        text = text.replace(
            Regex(
                "(?i)\\b(token|hasło|haslo|password|passwd|kod parowania|pairing[_ ]?code|" +
                    "install_id|device_id|gemini[_ ]?key|api[_ ]?key|secret)\\b(\\s*[:=]\\s*)\\S+"
            ),
            "$1$2[ukryto]"
        )
        // Samotny UUID w raporcie to najpewniej ID instalacji/urządzenia.
        text = text.replace(
            Regex(
                "(?i)\\b[0-9a-f]{8}-[0-9a-f]{4}-[1-5][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}\\b"
            ),
            "[id ukryto]"
        )
        // Długie ciągi hex/base64 (klucze, sumy, szyfrogramy) skracamy.
        text = text.replace(Regex("\\b[A-Za-z0-9+/=_-]{40,}\\b"), "[ukryto]")
        return text
    }

    // ---------- retencja dziennika awarii ----------

    class CrashEntry(val timestampMs: Long, val trace: String)

    const val CRASH_MAX_ENTRIES = 10
    const val CRASH_MAX_AGE_MS = 30L * 24 * 60 * 60 * 1000

    // Najnowsze najpierw, maksymalnie CRASH_MAX_ENTRIES i nie starsze niż
    // 30 dni. Wpisy z przyszłości (zły zegar) zostają, żeby nie kasować
    // świeżej awarii przez przestawioną datę.
    fun pruneCrashEntries(
        entries: List<CrashEntry>,
        nowMs: Long,
        maxEntries: Int = CRASH_MAX_ENTRIES,
        maxAgeMs: Long = CRASH_MAX_AGE_MS
    ): List<CrashEntry> =
        entries
            .filter { it.trace.isNotBlank() }
            .filter { it.timestampMs >= nowMs - maxAgeMs || it.timestampMs > nowMs }
            .sortedByDescending { it.timestampMs }
            .take(maxEntries.coerceAtLeast(0))
}
