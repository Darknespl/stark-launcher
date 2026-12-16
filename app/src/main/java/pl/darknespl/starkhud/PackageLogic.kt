package pl.darknespl.starkhud

import java.util.Locale
import kotlin.math.abs

/** A user-defined voice protocol: a name plus a short sequence of safe commands. */
data class CustomProtocol(val name: String, val commands: List<String>)

/** One privacy-limited anti-scam history entry. The snippet is redacted before storage. */
data class ScamEntry(
    val timeMs: Long,
    val score: Int,
    val app: String,
    val snippet: String,
    val test: Boolean = false
)

/**
 * Pure logic for the full-HUD package. Keeping parsing, validation and rotation
 * decisions here makes them unit-testable without Android UI or services.
 */
object PackageLogic {
    const val MAX_PROTOCOLS = 30
    const val MAX_PROTOCOL_COMMANDS = 12
    const val MAX_SCAM_HISTORY = 30
    const val MAX_BACKUPS = 7

    private val builtInProtocolNames = setOf("dobranoc", "dzień dobry", "dzien dobry", "impreza", "skupienie")
    private val unsafeProtocolFragments = listOf(
        "protokół", "protokol", "protocol", "agent", "zadzwoń", "zadzwon", "dzwoń", "dzwon",
        "napisz", "sms", "wyślij", "wyslij", "usuń", "usun", "odinstaluj", "kup", "zapłać", "zaplac",
        "ogłoś", "oglos", "zapamiętaj", "zapamietaj", "zapomnij", "import", "eksport", "backup",
        "aktualizuj", "ustawienia", "settings", "home", "blokada", "zablokuj", "wifi", "wi-fi", "bluetooth"
    )
    private val safeProtocolPrefixes = listOf(
        "latarka", "torch", "flash", "budzik", "alarm", "minutnik", "timer", "odlicz",
        "pauza", "stop", "graj", "play", "wznów", "wznow", "następna", "nastepna", "następny", "nastepny",
        "poprzednia", "poprzedni", "tryb nocny", "motyw", "panel", "aplikacje", "apps", "menu", "opcje",
        "tarcza", "test tarczy", "uprawnienia", "protokoły", "protokoly", "pogoda", "bateria", "czas",
        "kroki", "skaner", "skanuj", "tłumacz", "tlumacz", "hełm", "helm", "notatki", "streszczenie",
        "pełny hud", "pelny hud", "open ", "otwórz ", "otworz ", "uruchom ", "odpal ", "włącz ", "wlacz "
    )

    fun normalizeProtocolName(name: String): String =
        name.trim().replace(Regex("\\s+"), " ").lowercase(Locale.ROOT)

    fun parseProtocolCommands(input: String): List<String> =
        input.split(';', '\n').map { it.trim() }.filter { it.isNotEmpty() }

    fun isSafeProtocolCommand(command: String): Boolean {
        val low = command.trim().lowercase(Locale.ROOT)
        if (low.isEmpty() || low.length > 100 || low.contains('|')) return false
        if (unsafeProtocolFragments.any { low.contains(it) }) return false
        return safeProtocolPrefixes.any { low == it.trim() || low.startsWith(it) }
    }

    /** Returns a Polish validation error, or null when the protocol can be saved. */
    fun validateProtocol(name: String, commands: List<String>, existing: List<CustomProtocol>): String? {
        val cleanName = name.trim().replace(Regex("\\s+"), " ")
        val normalized = normalizeProtocolName(cleanName)
        if (cleanName.length !in 2..40) return "Nazwa protokołu musi mieć od 2 do 40 znaków."
        if (cleanName.any { it == '|' || it == ';' || it == '\n' || it == '\r' }) {
            return "Nazwa nie może zawierać znaków | ani ;."
        }
        if (normalized in builtInProtocolNames) return "Ta nazwa jest zajęta przez protokół wbudowany."
        if (existing.any { normalizeProtocolName(it.name) == normalized }) return "Protokół o tej nazwie już istnieje."
        if (existing.size >= MAX_PROTOCOLS) return "Masz już maksymalną liczbę protokołów ($MAX_PROTOCOLS)."
        if (commands.isEmpty()) return "Dodaj co najmniej jedną komendę."
        if (commands.size > MAX_PROTOCOL_COMMANDS) return "Protokół może mieć maksymalnie $MAX_PROTOCOL_COMMANDS komend."
        val unsafe = commands.firstOrNull { !isSafeProtocolCommand(it) }
        if (unsafe != null) {
            return "Komenda „$unsafe” nie jest dozwolona w protokole. Użyj np. latarki, budzika, minutnika, muzyki, motywu albo otwarcia aplikacji."
        }
        return null
    }

    fun serializeProtocols(protocols: List<CustomProtocol>): String =
        protocols.take(MAX_PROTOCOLS).joinToString("\n") { protocol ->
            val name = protocol.name.replace('|', ' ').replace('\n', ' ').trim()
            val commands = protocol.commands.take(MAX_PROTOCOL_COMMANDS)
                .map { it.replace('|', ' ').replace('\n', ' ').trim() }
                .filter { it.isNotEmpty() }
            "$name|${commands.joinToString(";")}"
        }

    fun deserializeProtocols(raw: String): List<CustomProtocol> =
        raw.lineSequence().mapNotNull { line ->
            val name = line.substringBefore('|', "").trim()
            val commands = parseProtocolCommands(line.substringAfter('|', ""))
            if (name.isEmpty() || commands.isEmpty()) null else CustomProtocol(name, commands)
        }.take(MAX_PROTOCOLS).toList()

    /** Removes links and long digit sequences before a notification snippet is stored. */
    fun redactScamSnippet(text: String, maxLength: Int = 120): String {
        val withoutLinks = text.replace(Regex("(?i)https?://\\S+|www\\.\\S+|\\b[a-z0-9-]+\\.(pl|com|net|org|info|xyz|top|click|link)\\b"), "[link]")
        val withoutCodes = withoutLinks.replace(Regex("\\b\\d[\\d\\s-]{3,}\\d\\b"), "[kod]")
        return withoutCodes.replace(Regex("\\s+"), " ").trim().take(maxLength)
    }

    private fun cleanField(value: String, maxLength: Int): String =
        value.replace('|', ' ').replace('\n', ' ').replace('\r', ' ')
            .replace(Regex("\\s+"), " ").trim().take(maxLength)

    fun encodeScamHistory(entries: List<ScamEntry>): String =
        entries.take(MAX_SCAM_HISTORY).joinToString("\n") { entry ->
            listOf(
                entry.timeMs.toString(),
                entry.score.coerceIn(0, 100).toString(),
                cleanField(entry.app, 40),
                cleanField(redactScamSnippet(entry.snippet), 120),
                if (entry.test) "1" else "0"
            ).joinToString("|")
        }

    fun decodeScamHistory(raw: String): List<ScamEntry> =
        raw.lineSequence().mapNotNull { line ->
            val parts = line.split('|', limit = 5)
            if (parts.size < 4) return@mapNotNull null
            val time = parts[0].toLongOrNull() ?: return@mapNotNull null
            val score = parts[1].toIntOrNull() ?: return@mapNotNull null
            ScamEntry(
                timeMs = time,
                score = score.coerceIn(0, 100),
                app = parts[2].take(40),
                snippet = redactScamSnippet(parts[3]),
                test = parts.getOrNull(4) == "1"
            )
        }.take(MAX_SCAM_HISTORY).toList()

    fun addScamEntry(existing: List<ScamEntry>, entry: ScamEntry): List<ScamEntry> {
        val safe = entry.copy(
            score = entry.score.coerceIn(0, 100),
            app = cleanField(entry.app, 40),
            snippet = redactScamSnippet(entry.snippet)
        )
        return (listOf(safe) + existing).take(MAX_SCAM_HISTORY)
    }

    /** Names of automatic backups that should be deleted to keep only the newest [keep]. */
    fun backupFilesToPrune(names: List<String>, keep: Int = MAX_BACKUPS): List<String> =
        names.filter { it.startsWith("stark-settings-") && it.endsWith(".json") }
            .sortedDescending()
            .drop(keep.coerceAtLeast(1))

    /** Returns "drawer"/"shade" for an inward edge swipe, or null for other touches. */
    fun edgeGesture(side: String, dx: Float, dy: Float, threshold: Float): String? {
        if (abs(dx) < threshold || abs(dx) < abs(dy) * 1.2f) return null
        return when {
            side == "left" && dx > 0f -> "drawer"
            side == "right" && dx < 0f -> "shade"
            else -> null
        }
    }

    /**
     * Classifies commands that must be handled locally, before any AI/network path.
     * Returns torch/alarm/timer/music/call, or null when this is not an offline command.
     */
    fun offlineCommandKind(raw: String): String? {
        val low = raw.trim().lowercase(Locale.ROOT)
        return when {
            low.contains("latark") || low == "torch" || low == "flash" -> "torch"
            Regex("^(zadzwoń|zadzwon|dzwoń|dzwon|połącz|polacz)( się)? (do|z) .+").containsMatchIn(low) -> "call"
            low.contains("budzik") || low.contains("obudź") || low.contains("obudz") || low.startsWith("alarm") -> "alarm"
            low.contains("minutnik") || low.contains("timer") || low.startsWith("odlicz") -> "timer"
            low == "pauza" || low == "stop" || low.startsWith("zatrzymaj") ||
                low == "graj" || low == "play" || low.startsWith("wznów") || low.startsWith("wznow") ||
                low.startsWith("następn") || low.startsWith("nastepn") || low == "dalej" || low == "next" ||
                low.startsWith("poprzedni") || low == "wstecz" || low == "prev" ||
                ((low.contains("muzyk") || low.contains("piosenk") || low.contains("utw")) &&
                    (low.contains("wyłącz") || low.contains("wylacz") || low.contains("pauz") ||
                        low.contains("włącz") || low.contains("wlacz") || low.contains("graj"))) -> "music"
            else -> null
        }
    }
}
