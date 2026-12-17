package pl.darknespl.starkhud

import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import java.util.Base64
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure, unit-testable logic for the post-#56 maximum package.
 *
 * Android-specific work (camera, microphone, sockets, widgets, biometrics)
 * lives in dedicated classes. Keeping parsing, privacy limits and geometry
 * here makes the safety-critical decisions testable in CI without a phone.
 */
object MegaLogic {
    const val MAX_TASKS = 100
    const val MAX_MEMORY_FACTS = 100
    const val MAX_HABIT_EVENTS = 300
    const val MAX_SCREEN_CHARS = 6_000
    const val MAX_SCREEN_HISTORY = 10
    const val MAX_FOLDERS = 30
    const val MAX_POIS = 40

    // ---------- tasks / day centre ----------

    data class HudTask(
        val id: Long,
        val title: String,
        val dueMs: Long = 0L,
        val done: Boolean = false,
        val createdMs: Long = System.currentTimeMillis()
    )

    fun cleanTaskTitle(raw: String): String = raw
        .replace(Regex("[\\r\\n\\t|]+"), " ")
        .replace(Regex("\\s+"), " ")
        .trim()
        .take(140)

    fun encodeTasks(tasks: List<HudTask>): String = tasks.take(MAX_TASKS).joinToString("\n") { t ->
        listOf(
            t.id.toString(),
            t.dueMs.toString(),
            if (t.done) "1" else "0",
            t.createdMs.toString(),
            cleanTaskTitle(t.title)
        ).joinToString("|")
    }

    fun decodeTasks(raw: String): List<HudTask> = raw.lineSequence()
        .mapNotNull { line ->
            val p = line.split("|", limit = 5)
            if (p.size < 5) return@mapNotNull null
            val title = cleanTaskTitle(p[4])
            if (title.isEmpty()) return@mapNotNull null
            HudTask(
                id = p[0].toLongOrNull() ?: return@mapNotNull null,
                dueMs = p[1].toLongOrNull() ?: 0L,
                done = p[2] == "1",
                createdMs = p[3].toLongOrNull() ?: 0L,
                title = title
            )
        }
        .take(MAX_TASKS)
        .toList()

    fun sortTasks(tasks: List<HudTask>, nowMs: Long = System.currentTimeMillis()): List<HudTask> =
        tasks.sortedWith(
            compareBy<HudTask> { it.done }
                .thenBy { if (it.dueMs in 1 until nowMs) 0 else if (it.dueMs >= nowMs) 1 else 2 }
                .thenBy { if (it.dueMs > 0) it.dueMs else Long.MAX_VALUE }
                .thenByDescending { it.createdMs }
        )

    /** Parses Polish relative task phrases without guessing a calendar date. */
    fun parseTaskCommand(raw: String, nowMs: Long = System.currentTimeMillis()): HudTask? {
        var text = raw.trim()
        val low = text.lowercase(Locale.ROOT)
        val prefixes = listOf(
            "dodaj zadanie", "nowe zadanie", "zadanie", "dodaj do listy",
            "przypomnij mi o", "przypomnij o", "przypomnij mi", "przypomnij"
        )
        var matched = false
        for (prefix in prefixes) {
            if (low == prefix || low.startsWith("$prefix ")) {
                text = text.drop(prefix.length).trim().trimStart(':', '-', '–').trim()
                matched = true
                break
            }
        }
        if (!matched || text.isEmpty()) return null

        var due = 0L
        val rel = Regex(
            "(?i)\\bza\\s+(\\d{1,4})\\s*(minut|min|godzin|godziny|godz|h|dni|dzień|dzien)\\b"
        ).find(text)
        if (rel != null) {
            val n = rel.groupValues[1].toLongOrNull() ?: 0L
            val unit = rel.groupValues[2].lowercase(Locale.ROOT)
            val mult = when {
                unit.startsWith("min") -> 60_000L
                unit.startsWith("godz") || unit == "h" -> 3_600_000L
                else -> 86_400_000L
            }
            if (n in 1..10_080) due = nowMs + n * mult
            text = text.removeRange(rel.range).trim()
        } else {
            // "o 18:30" means today, or tomorrow if that time has passed.
            val clock = Regex("(?i)\\bo\\s+(\\d{1,2})[:.](\\d{2})\\b").find(text)
            if (clock != null) {
                val h = clock.groupValues[1].toIntOrNull() ?: -1
                val m = clock.groupValues[2].toIntOrNull() ?: -1
                if (h in 0..23 && m in 0..59) {
                    val cal = java.util.Calendar.getInstance().apply {
                        timeInMillis = nowMs
                        set(java.util.Calendar.HOUR_OF_DAY, h)
                        set(java.util.Calendar.MINUTE, m)
                        set(java.util.Calendar.SECOND, 0)
                        set(java.util.Calendar.MILLISECOND, 0)
                    }
                    if (cal.timeInMillis <= nowMs) cal.add(java.util.Calendar.DAY_OF_YEAR, 1)
                    due = cal.timeInMillis
                    text = text.removeRange(clock.range).trim()
                }
            }
        }
        text = text.replace(Regex("(?i)\\b(żeby|zeby|o)\\s*$"), "").trim()
        val title = cleanTaskTitle(text)
        if (title.isEmpty()) return null
        return HudTask(id = nowMs, title = title, dueMs = due, createdMs = nowMs)
    }

    fun taskSummary(tasks: List<HudTask>, nowMs: Long = System.currentTimeMillis()): String {
        val open = sortTasks(tasks.filter { !it.done }, nowMs)
        if (open.isEmpty()) return "Lista zadań jest czysta, sir."
        val overdue = open.count { it.dueMs in 1 until nowMs }
        val next = open.firstOrNull { it.dueMs >= nowMs }
        return buildString {
            append("Masz ").append(open.size).append(if (open.size == 1) " otwarte zadanie" else " otwartych zadań")
            if (overdue > 0) append(", w tym ").append(overdue).append(" po terminie")
            append(". Najważniejsze: ").append(open.first().title)
            if (next != null && next != open.first()) append(". Następne terminowe: ").append(next.title)
            append('.')
        }
    }

    // ---------- memory and habits ----------

    fun cleanMemoryFact(raw: String): String = raw
        .replace(Regex("[\\r\\n\\t]+"), " ")
        .replace(Regex("\\s+"), " ")
        .trim()
        .trim('.', ';')
        .take(240)

    fun addMemoryFact(existing: List<String>, raw: String): List<String> {
        val fact = cleanMemoryFact(raw)
        if (fact.isEmpty()) return existing.takeLast(MAX_MEMORY_FACTS)
        val key = fact.lowercase(Locale.ROOT)
        if (existing.any { it.lowercase(Locale.ROOT) == key }) return existing.takeLast(MAX_MEMORY_FACTS)
        return (existing + fact).takeLast(MAX_MEMORY_FACTS)
    }

    fun removeMemoryFact(existing: List<String>, query: String): Pair<List<String>, String?> {
        val q = cleanMemoryFact(query).lowercase(Locale.ROOT)
        if (q.isEmpty()) return existing to null
        val hit = existing.firstOrNull { it.lowercase(Locale.ROOT) == q }
            ?: existing.firstOrNull { it.lowercase(Locale.ROOT).contains(q) }
            ?: return existing to null
        return existing.filterNot { it == hit } to hit
    }

    data class HabitEvent(val command: String, val hour: Int, val timeMs: Long)
    data class HabitSuggestion(val command: String, val hour: Int, val count: Int, val text: String)

    fun cleanHabitCommand(raw: String): String? {
        val c = raw.lowercase(Locale.ROOT)
            .replace(Regex("[^\\p{L}\\p{N} ]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(60)
        if (c.length < 3) return null
        // Never learn from sensitive or free-form actions.
        val blocked = listOf(
            "zadzwoń", "zadzwon", "napisz", "sms", "agent", "usuń", "usun", "kup",
            "zapłać", "zaplac", "hasło", "haslo", "kod", "import", "eksport",
            "aktualizacja", "odinstaluj", "wyślij", "wyslij"
        )
        if (blocked.any { c.contains(it) }) return null
        val safePrefixes = listOf(
            "protokół", "protokol", "latarka", "tryb nocny", "motyw", "pogoda",
            "panel", "centrum dnia", "zadania", "streszczenie", "muzyka", "graj",
            "pauza", "następna", "nastepna", "poprzednia", "pełny hud", "pelny hud",
            "tarcza", "diagnostyka", "hełm", "helm", "skaner", "hologram", "radar"
        )
        return c.takeIf { cmd -> safePrefixes.any { cmd == it || cmd.startsWith("$it ") } }
    }

    fun encodeHabitEvents(events: List<HabitEvent>): String = events.takeLast(MAX_HABIT_EVENTS)
        .joinToString("\n") { "${it.timeMs}|${it.hour.coerceIn(0, 23)}|${it.command.replace("|", " ")}" }

    fun decodeHabitEvents(raw: String): List<HabitEvent> = raw.lineSequence().mapNotNull { line ->
        val p = line.split("|", limit = 3)
        if (p.size < 3) return@mapNotNull null
        val cmd = cleanHabitCommand(p[2]) ?: return@mapNotNull null
        HabitEvent(cmd, (p[1].toIntOrNull() ?: return@mapNotNull null).coerceIn(0, 23), p[0].toLongOrNull() ?: 0L)
    }.take(MAX_HABIT_EVENTS).toList()

    fun habitSuggestions(events: List<HabitEvent>, minCount: Int = 3): List<HabitSuggestion> =
        events.groupBy { it.command to it.hour }
            .entries
            .filter { it.value.size >= minCount }
            .sortedByDescending { it.value.size }
            .take(5)
            .map { (key, hits) ->
                HabitSuggestion(
                    command = key.first,
                    hour = key.second,
                    count = hits.size,
                    text = "Około ${key.second}:00 często używasz „${key.first}” (${hits.size}×). Mogę utworzyć automatyzację o tej godzinie — tylko po twoim zatwierdzeniu."
                )
            }

    // ---------- screen understanding / privacy ----------

    enum class ScreenAction { SUMMARY, TRANSLATE, REPLY }

    fun screenActionFor(command: String): ScreenAction? {
        val c = command.lowercase(Locale.ROOT).trim().trimEnd('.', '!', '?')
        return when (c) {
            "streść to", "stresc to", "streść ekran", "stresc ekran", "podsumuj to", "podsumuj ekran" -> ScreenAction.SUMMARY
            "przetłumacz to", "przetlumacz to", "przetłumacz ekran", "przetlumacz ekran" -> ScreenAction.TRANSLATE
            "odpowiedz mu", "odpowiedz jej", "odpowiedz na to", "przygotuj odpowiedź", "przygotuj odpowiedz" -> ScreenAction.REPLY
            else -> null
        }
    }

    /**
     * Redacts obvious secrets before any screen text is shown in a preview or
     * sent to Gemini. This is defence in depth, not a guarantee: the UI still
     * requires explicit confirmation for every send.
     */
    fun redactScreenText(raw: String, maxChars: Int = MAX_SCREEN_CHARS): String {
        var s = raw.replace('\u0000', ' ')
        s = s.replace(Regex("(?i)\\b(?:https?://|www\\.)\\S+"), "[link ukryty]")
        s = s.replace(Regex("(?i)\\b[A-Z0-9._%+-]+@[A-Z0-9.-]+\\.[A-Z]{2,}\\b"), "[e-mail ukryty]")
        s = s.replace(Regex("\\b\\d{11}\\b"), "[PESEL ukryty]")
        s = s.replace(Regex("\\b(?:\\d[ -]?){13,19}\\b")) { m ->
            if (m.value.count { it.isDigit() } >= 13) "[numer karty ukryty]" else m.value
        }
        s = s.replace(Regex("(?i)\\b(?:kod|hasło|haslo|pin|otp|blik)\\s*[:#-]?\\s*\\d{4,8}\\b"), "[kod ukryty]")
        s = s.replace(Regex("(?<!\\d)(?:\\+48[ -]?)?(?:\\d{3}[ -]?){2}\\d{3}(?!\\d)"), "[telefon ukryty]")
        s = s.lines()
            .map { it.replace(Regex("\\s+"), " ").trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .joinToString("\n")
        return if (s.length <= maxChars) s else s.take(maxChars).trimEnd() + "\n[treść skrócona]"
    }

    fun screenPrompt(action: ScreenAction, redactedText: String): String {
        val instruction = when (action) {
            ScreenAction.SUMMARY -> "Streść widoczny ekran po polsku w maksymalnie 5 krótkich punktach. Wskaż tylko informacje obecne w tekście."
            ScreenAction.TRANSLATE -> "Przetłumacz widoczny tekst na polski. Zachowaj sens i układ, nie dodawaj komentarza."
            ScreenAction.REPLY -> "Przygotuj jedną naturalną, uprzejmą odpowiedź po polsku na ostatnią wiadomość. Zwróć wyłącznie propozycję odpowiedzi; nie twierdź, że została wysłana."
        }
        return "$instruction\n\nTEKST Z EKRANU (po redakcji):\n$redactedText"
    }

    data class ScreenHistoryEntry(val timeMs: Long, val action: String, val result: String)

    fun encodeScreenHistory(entries: List<ScreenHistoryEntry>): String =
        entries.take(MAX_SCREEN_HISTORY).joinToString("\n") {
            listOf(it.timeMs.toString(), it.action.replace("|", " "), redactScreenText(it.result, 500).replace("\n", " "))
                .joinToString("|")
        }

    fun decodeScreenHistory(raw: String): List<ScreenHistoryEntry> = raw.lineSequence().mapNotNull { line ->
        val p = line.split("|", limit = 3)
        if (p.size < 3) null else ScreenHistoryEntry(p[0].toLongOrNull() ?: 0L, p[1], p[2])
    }.take(MAX_SCREEN_HISTORY).toList()

    // ---------- encrypted settings backup (password based) ----------

    private const val BACKUP_MAGIC = "STARKHUD-ENC-1"
    private const val PBKDF2_ITERATIONS = 210_000

    fun isEncryptedBackup(raw: String): Boolean = raw.trimStart().startsWith(BACKUP_MAGIC)

    fun encryptBackup(plain: String, password: CharArray): String {
        require(password.size >= 8) { "Hasło kopii musi mieć co najmniej 8 znaków." }
        val random = SecureRandom()
        val salt = ByteArray(16).also(random::nextBytes)
        val iv = ByteArray(12).also(random::nextBytes)
        val key = deriveBackupKey(password, salt)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
        cipher.updateAAD(BACKUP_MAGIC.toByteArray(StandardCharsets.UTF_8))
        val body = cipher.doFinal(plain.toByteArray(StandardCharsets.UTF_8))
        val enc = Base64.getEncoder()
        return listOf(
            BACKUP_MAGIC,
            PBKDF2_ITERATIONS.toString(),
            enc.encodeToString(salt),
            enc.encodeToString(iv),
            enc.encodeToString(body)
        ).joinToString("\n")
    }

    fun decryptBackup(raw: String, password: CharArray): String {
        val p = raw.trim().lines().map { it.trim() }.filter { it.isNotEmpty() }
        require(p.size == 5 && p[0] == BACKUP_MAGIC) { "To nie jest szyfrowana kopia Stark HUD." }
        val iterations = p[1].toIntOrNull() ?: throw IllegalArgumentException("Uszkodzona kopia.")
        require(iterations in 50_000..1_000_000) { "Nieobsługiwane parametry kopii." }
        val dec = Base64.getDecoder()
        val salt = dec.decode(p[2])
        val iv = dec.decode(p[3])
        val body = dec.decode(p[4])
        val key = deriveBackupKey(password, salt, iterations)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
        cipher.updateAAD(BACKUP_MAGIC.toByteArray(StandardCharsets.UTF_8))
        return String(cipher.doFinal(body), StandardCharsets.UTF_8)
    }

    private fun deriveBackupKey(password: CharArray, salt: ByteArray, iterations: Int = PBKDF2_ITERATIONS): SecretKeySpec {
        val spec = PBEKeySpec(password, salt, iterations, 256)
        try {
            val bytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
            return SecretKeySpec(bytes, "AES")
        } finally {
            spec.clearPassword()
        }
    }

    // ---------- launcher folders / pins / icon styles ----------

    data class AppFolder(val name: String, val appKeys: List<String>)

    fun cleanFolderName(raw: String): String = raw.replace(Regex("[\\r\\n|=]+"), " ")
        .replace(Regex("\\s+"), " ").trim().take(32)

    fun encodeFolders(folders: List<AppFolder>): String = folders.take(MAX_FOLDERS)
        .filter { cleanFolderName(it.name).isNotEmpty() }
        .joinToString("\n") { f -> cleanFolderName(f.name) + "=" + f.appKeys.distinct().take(60).joinToString(",") }

    fun decodeFolders(raw: String): List<AppFolder> = raw.lineSequence().mapNotNull { line ->
        val p = line.split("=", limit = 2)
        if (p.size < 2) return@mapNotNull null
        val name = cleanFolderName(p[0])
        if (name.isEmpty()) null else AppFolder(name, p[1].split(",").map { it.trim() }.filter { it.isNotEmpty() }.distinct())
    }.take(MAX_FOLDERS).toList()

    fun upsertFolder(folders: List<AppFolder>, name: String, appKey: String): List<AppFolder> {
        val clean = cleanFolderName(name)
        if (clean.isEmpty() || appKey.isBlank()) return folders
        val existing = folders.firstOrNull { it.name.equals(clean, ignoreCase = true) }
        return if (existing == null) {
            (folders + AppFolder(clean, listOf(appKey))).take(MAX_FOLDERS)
        } else {
            folders.map { if (it == existing) it.copy(appKeys = (it.appKeys + appKey).distinct()) else it }
        }
    }

    val ICON_STYLES = listOf("oryginalne", "hud", "mono", "kontur")

    /** Pre-#66 Stark HUD always drew themed HUD glyphs, so that stays the default. */
    const val DEFAULT_ICON_STYLE = "hud"
    const val ICON_STYLE_MIGRATION_VERSION = 1

    fun normalizeIconStyle(raw: String?): String {
        val normalized = raw?.trim()?.lowercase(Locale.ROOT)
        return if (normalized in ICON_STYLES) normalized!! else DEFAULT_ICON_STYLE
    }

    /**
     * #66 introduced icon styles with "oryginalne" as the implicit default, which
     * silently replaced the themed icons for users who had never chosen a style.
     * A stored value from before the explicit-choice marker existed is therefore
     * not trusted as a conscious choice: migration restores HUD once. After the
     * user picks a style in Launcher Studio, [explicit] is set and that choice
     * (including "oryginalne") is preserved across restarts and updates.
     */
    fun resolveIconStyle(stored: String?, explicit: Boolean, migrationVersion: Int): String = when {
        explicit -> normalizeIconStyle(stored)
        migrationVersion >= ICON_STYLE_MIGRATION_VERSION -> normalizeIconStyle(stored)
        else -> DEFAULT_ICON_STYLE
    }

    fun nextIconStyle(current: String): String {
        val i = ICON_STYLES.indexOf(normalizeIconStyle(current))
        return ICON_STYLES[(i + 1) % ICON_STYLES.size]
    }

    // ---------- radar / POI geometry ----------

    data class Poi(val name: String, val kind: String, val lat: Double, val lon: Double)

    fun haversineMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6_371_000.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2).pow(2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).pow(2)
        return 2 * r * atan2(sqrt(a), sqrt(1 - a))
    }

    fun bearingDegrees(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val dLon = Math.toRadians(lon2 - lon1)
        val y = sin(dLon) * cos(Math.toRadians(lat2))
        val x = cos(Math.toRadians(lat1)) * sin(Math.toRadians(lat2)) -
            sin(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * cos(dLon)
        return (Math.toDegrees(atan2(y, x)) + 360.0) % 360.0
    }

    /** Signed smallest angle from heading to bearing, in -180..180. */
    fun relativeBearing(headingDeg: Double, bearingDeg: Double): Double {
        var d = (bearingDeg - headingDeg) % 360.0
        if (d > 180.0) d -= 360.0
        if (d < -180.0) d += 360.0
        return d
    }

    /** Horizontal screen fraction for a POI, or null outside the camera FOV. */
    fun radarScreenX(headingDeg: Double, bearingDeg: Double, fovDeg: Double = 70.0): Float? {
        val rel = relativeBearing(headingDeg, bearingDeg)
        if (abs(rel) > fovDeg / 2.0) return null
        return (0.5 + rel / fovDeg).toFloat().coerceIn(0.03f, 0.97f)
    }

    fun distanceLabel(meters: Double): String = when {
        meters < 950 -> "${meters.toInt()} m"
        meters < 10_000 -> String.format(Locale("pl", "PL"), "%.1f km", meters / 1000.0)
        else -> "${(meters / 1000.0).toInt()} km"
    }

    fun compassLabel(headingDeg: Double): String {
        val dirs = listOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")
        val idx = (((headingDeg % 360.0) + 360.0) / 45.0 + 0.5).toInt() % 8
        return dirs[idx]
    }

    // ---------- sound trigger pure logic ----------

    data class AudioFeatures(
        val rms: Double,
        val peakRatio: Double,
        val dominantHz: Double,
        val highBandRatio: Double
    )

    fun isWhistleFrame(f: AudioFeatures, noiseFloor: Double): Boolean =
        f.rms > max(0.012, noiseFloor * 2.2) &&
            f.dominantHz in 700.0..4500.0 &&
            f.peakRatio >= 5.0

    fun isClapFrame(f: AudioFeatures, previousRms: Double, noiseFloor: Double): Boolean =
        f.rms > max(0.035, noiseFloor * 4.0) &&
            f.rms > previousRms * 1.8 &&
            f.highBandRatio >= 0.28 &&
            f.peakRatio < 8.0

    /** Double-event gate: two hits close together, but not one long sound. */
    class DoubleEventGate(
        private val minGapMs: Long = 180,
        private val maxGapMs: Long = 1_600
    ) {
        private var firstAt = 0L
        fun onHit(nowMs: Long): Boolean {
            if (firstAt == 0L || nowMs - firstAt > maxGapMs) {
                firstAt = nowMs
                return false
            }
            if (nowMs - firstAt < minGapMs) return false
            firstAt = 0L
            return true
        }
        fun reset() { firstAt = 0L }
    }

    // ---------- TV: Wake-on-LAN + DIAL validation ----------

    fun parseMac(raw: String): ByteArray? {
        val hex = raw.trim().replace("-", ":").split(":")
        if (hex.size != 6) return null
        val out = ByteArray(6)
        for ((i, part) in hex.withIndex()) {
            if (part.length != 2) return null
            out[i] = part.toIntOrNull(16)?.toByte() ?: return null
        }
        return out
    }

    fun wakeOnLanPacket(mac: ByteArray): ByteArray {
        require(mac.size == 6)
        val packet = ByteArray(102) { 0xFF.toByte() }
        for (i in 0 until 16) mac.copyInto(packet, 6 + i * 6)
        return packet
    }

    fun isPrivateIpv4(host: String): Boolean {
        val p = host.split(".")
        if (p.size != 4) return false
        val n = p.map { it.toIntOrNull() ?: return false }
        if (n.any { it !in 0..255 }) return false
        return n[0] == 10 ||
            (n[0] == 172 && n[1] in 16..31) ||
            (n[0] == 192 && n[1] == 168) ||
            (n[0] == 169 && n[1] == 254)
    }

    data class DialDevice(val name: String, val location: String, val host: String)

    fun parseSsdpResponse(raw: String): DialDevice? {
        var location = ""
        var server = ""
        for (line in raw.lineSequence()) {
            val idx = line.indexOf(':')
            if (idx <= 0) continue
            val key = line.substring(0, idx).trim().lowercase(Locale.ROOT)
            val value = line.substring(idx + 1).trim()
            if (key == "location") location = value
            if (key == "server") server = value
        }
        if (!location.startsWith("http://", ignoreCase = true)) return null
        val host = location.substringAfter("://").substringBefore('/').substringBefore(':')
        if (!isPrivateIpv4(host)) return null
        return DialDevice(server.ifBlank { "Telewizor DIAL" }.take(60), location.take(300), host)
    }

    fun dialAppUrl(applicationUrl: String, app: String): String? {
        val cleanApp = app.trim()
        if (cleanApp !in setOf("YouTube", "Netflix")) return null
        val base = applicationUrl.trim()
        if (!base.startsWith("http://", ignoreCase = true)) return null
        val host = base.substringAfter("://").substringBefore('/').substringBefore(':')
        if (!isPrivateIpv4(host)) return null
        return base.trimEnd('/') + "/" + cleanApp
    }

    // ---------- diagnostics ----------

    fun redactDiagnostic(raw: String): String = redactScreenText(raw, 4_000)
        .replace(Regex("(?i)(api[_-]?key|token|password|hasło|haslo)\\s*[:=]\\s*\\S+"), "$1=[ukryte]")
        .replace(Regex("\\bAIza[0-9A-Za-z_-]{20,}\\b"), "[klucz Gemini ukryty]")

    fun clamp01(v: Float): Float = min(1f, max(0f, v))
}
