package pl.darknespl.starkhud

import android.content.pm.ApplicationInfo
import java.util.Locale

/** One launchable app shown in the HUD drawer and orbit. */
data class AppEntry(val label: String, val pkg: String, val cls: String, val cat: String = "INNE") {
    val key: String
        get() = "$pkg/$cls"
}

/**
 * Pure helpers extracted from MainActivity (stabilization stage 2).
 * No Android UI or Activity state, so they are covered by unit tests.
 */
object Helpers {

    /** Levenshtein distance, used to fix typos in voice/text commands. */
    fun editDistance(a: String, b: String): Int {
        val dp = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            var prev = dp[0]
            dp[0] = i
            for (j in 1..b.length) {
                val tmp = dp[j]
                dp[j] = minOf(dp[j] + 1, dp[j - 1] + 1, prev + if (a[i - 1] == b[j - 1]) 0 else 1)
                prev = tmp
            }
        }
        return dp[b.length]
    }

    /** Human-readable duration, e.g. "1 godz. 5 min 3 s". Empty for 0. */
    fun durationText(secs: Int): String {
        val h = secs / 3600
        val m = (secs % 3600) / 60
        val sec = secs % 60
        val parts = ArrayList<String>()
        if (h > 0) parts.add("$h godz.")
        if (m > 0) parts.add("$m min")
        if (sec > 0) parts.add("$sec s")
        return parts.joinToString(" ")
    }

    /** Parses "7", "7:30", "7.30" or "7 30" into (hour, minute); null when invalid. */
    fun parseTime(s: String): Pair<Int, Int>? {
        val m = Regex("(\\d{1,2})(?:[:. ](\\d{2}))?").find(s) ?: return null
        val h = m.groupValues[1].toInt()
        val min = m.groupValues[2].toIntOrNull() ?: 0
        if (h > 23 || min > 59) return null
        return Pair(h, min)
    }

    /** Removes a leading "open/uruchom/..." word from a command, if present. */
    fun stripOpenWord(q: String, openWords: Set<String>): String {
        val first = q.substringBefore(' ').lowercase(Locale.ROOT)
        return if (first in openWords && q.contains(' ')) q.substringAfter(' ').trim() else q
    }

    /** Closest known command within typo distance, or null. */
    fun fixTypo(low: String, knownCommands: List<String>, appLabels: List<String>): String? {
        if (low.contains(' ') || low.length < 4) return null
        if (low in knownCommands) return null
        if (appLabels.any { it.lowercase(Locale.ROOT).startsWith(low) }) return null
        val best = knownCommands.minByOrNull { editDistance(it, low) } ?: return null
        val dist = editDistance(best, low)
        return if (dist in 1..(if (low.length >= 7) 2 else 1)) best else null
    }

    /** Build number from a release name like "Stark HUD #42". */
    fun parseBuildNumber(releaseName: String): Int? =
        Regex("#(\\d+)").find(releaseName)?.groupValues?.get(1)?.toIntOrNull()

    /**
     * Anti-scam shield: scores a message/notification text 0..100.
     * High score = likely phishing (link + payment/urgency/bank wording).
     */
    fun scamScore(text: String): Int {
        val t = text.lowercase(Locale.ROOT)
        var score = 0
        val hasLink = Regex("https?://|www\\.|\\b[a-z0-9-]+\\.(pl|com|net|org|info|xyz|top|click|link)\\b").containsMatchIn(t)
        if (hasLink) score += 30
        val payment = listOf("dopłat", "doplat", "zapłać", "zaplac", "płatność", "platnosc", "przelew", "karta", "blik", "kod blik", "potwierdź płatność", "potwierdz platnosc", "należność", "naleznosc", "faktura", "rachunek")
        if (payment.any { t.contains(it) }) score += 30
        val urgency = listOf("pilne", "natychmiast", "ostatnia szansa", "konto zostanie", "zablokowan", "wygasa", "24 godziny", "24h", "niezwłocznie", "niezwlocznie")
        if (urgency.any { t.contains(it) }) score += 20
        val impersonation = listOf("bank", "poczta", "inpost", "kurier", "paczka", "zus", "urząd", "urzad", "policja", "netflix", "allegro", "olx")
        if (impersonation.any { t.contains(it) }) score += 15
        val credential = listOf("hasło", "haslo", "login", "kod sms", "kod weryfikacyjny", "pesel", "dane karty")
        if (credential.any { t.contains(it) }) score += 25
        if (!hasLink) score = minOf(score, 40)
        return minOf(score, 100)
    }

    fun isLikelyScam(text: String): Boolean = scamScore(text) >= 60

    /** One-line grouped summary, e.g. "5 powiadomień: WhatsApp ×3, Gmail ×2". */
    fun notificationSummary(apps: List<String>): String {
        if (apps.isEmpty()) return "Brak nowych powiadomień, sir."
        val grouped = apps.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }
        val parts = grouped.take(4).joinToString(", ") { if (it.value > 1) "${it.key} ×${it.value}" else it.key }
        val noun = when {
            apps.size == 1 -> "powiadomienie"
            apps.size in 2..4 -> "powiadomienia"
            else -> "powiadomień"
        }
        return "Masz ${apps.size} $noun: $parts."
    }

    /** Drawer category for an app, from its Android category and package name. */
    fun categorize(pkg: String, appCat: Int): String {
        val p = pkg.lowercase(Locale.ROOT)
        fun any(vararg k: String) = k.any { p.contains(it) }
        return when {
            appCat == ApplicationInfo.CATEGORY_GAME || any("game", "games", "supercell", "king.", "roblox", "mojang") -> "GRY"
            appCat == ApplicationInfo.CATEGORY_SOCIAL ||
                any("whatsapp", "facebook", "instagram", "orca", "musically", "tiktok", "snapchat", "telegram", "discord",
                    "twitter", "reddit", "linkedin", "securesms", "messaging", "messenger", "viber", "threads") -> "SPOŁECZNOŚCI"
            appCat == ApplicationInfo.CATEGORY_AUDIO || appCat == ApplicationInfo.CATEGORY_VIDEO ||
                appCat == ApplicationInfo.CATEGORY_IMAGE ||
                any("spotify", "youtube", "netflix", "camera", "gallery", "photos", "music", "tidal", "deezer", "twitch",
                    "video", "player", "disney", "hbo", "primevideo", "soundcloud", "podcast") -> "MULTIMEDIA"
            appCat == ApplicationInfo.CATEGORY_MAPS ||
                any("maps", "uber", "bolt", "booking", "jakdojade", "waze", "airbnb", "ryanair", "pkp", "flightradar") -> "PODRÓŻE"
            appCat == ApplicationInfo.CATEGORY_PRODUCTIVITY ||
                any("office", "docs", "drive", "gmail", "outlook", "calendar", "notes", "keep", "teams", "slack", "zoom",
                    "notion", "dropbox", "email", "bank", "pko", "mbank", "revolut", "ing.", "santander", "pekao", "millennium") -> "PRACA"
            appCat == ApplicationInfo.CATEGORY_NEWS ||
                any("chrome", "browser", "firefox", "opera", "sbrowser", "duckduckgo", "brave", "edge", "news", "onet", "wp.pl", "interia") -> "INTERNET"
            else -> "INNE"
        }
    }
}
