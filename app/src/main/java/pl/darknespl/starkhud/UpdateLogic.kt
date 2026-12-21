package pl.darknespl.starkhud

/**
 * Czysta logika aktualizacji Stark HUD (bez Androida i sieci), żeby dało się
 * ją testować jednostkowo. Manifest pochodzi z serwera Stark Control:
 * {"project":"stark-hud","channel":"stable","version":"build-75",
 *  "package_url":"https://…/package","sha256":"…","size":123,
 *  "file_name":"StarkHUD-build-75.apk","notes":"…","published_at":"…"}
 */
object UpdateLogic {

    enum class Source(val label: String) {
        STARK_CONTROL("Stark Control"),
        GITHUB("GitHub (zapasowo)")
    }

    enum class Decision { NEWER, EQUAL, OLDER, UNKNOWN }

    class Manifest(
        val build: Int,
        val version: String,
        val packageUrl: String,
        val sha256: String,
        val size: Long,
        val notes: String
    )

    /** "build-75", "75", "Stark HUD #75", "v75" -> 75; inaczej null. */
    fun parseVersionBuild(version: String): Int? {
        val v = version.trim().lowercase()
        Regex("""^build[-_ ]?(\d+)$""").find(v)?.let { return it.groupValues[1].toIntOrNull() }
        Regex("""^v?(\d+)$""").find(v)?.let { return it.groupValues[1].toIntOrNull() }
        return Helpers.parseBuildNumber(version)
    }

    fun isHttpsUrl(url: String): Boolean {
        val u = url.trim().lowercase()
        return u.startsWith("https://") && u.length > "https://".length &&
            !u.contains(' ') && u.removePrefix("https://").contains('.')
    }

    fun isValidSha256(sha: String): Boolean =
        Regex("^[0-9a-fA-F]{64}$").matches(sha.trim())

    private fun jsonString(json: String, key: String): String? {
        val m = Regex(""""${Regex.escape(key)}"\s*:\s*"((?:\\.|[^"\\])*)"""").find(json) ?: return null
        return unescapeJson(m.groupValues[1])
    }

    private fun jsonLong(json: String, key: String): Long? =
        Regex(""""${Regex.escape(key)}"\s*:\s*(-?\d+)""").find(json)
            ?.groupValues?.get(1)?.toLongOrNull()

    private fun unescapeJson(s: String): String {
        val out = StringBuilder()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) {
                when (val n = s[i + 1]) {
                    'n' -> out.append('\n')
                    't' -> out.append('\t')
                    'r' -> out.append('\r')
                    'u' -> {
                        val hex = s.substring(i + 2, minOf(i + 6, s.length))
                        val code = hex.toIntOrNull(16)
                        if (code != null && hex.length == 4) {
                            out.append(code.toChar()); i += 4
                        } else out.append('u')
                    }
                    else -> out.append(n)
                }
                i += 2
            } else {
                out.append(c); i++
            }
        }
        return out.toString()
    }

    // Parsuje i waliduje manifest Stark Control dla oczekiwanego kanału
    // (domyślnie stable, jak dotąd; beta tylko po jawnym wyborze w Centrum
    // serwera). Zwraca null, gdy manifest jest nieprawidłowy (zły
    // projekt/kanał, brak wersji, URL nie-HTTPS, zły SHA256 albo rozmiar).
    fun parseManifest(json: String, expectedChannel: String = "stable"): Manifest? {
        if (json.isBlank() || json.length > 64 * 1024) return null
        val project = jsonString(json, "project") ?: return null
        if (project != "stark-hud") return null
        val channel = jsonString(json, "channel") ?: return null
        if (channel != ServerLinkLogic.normalizeChannel(expectedChannel)) return null
        val version = jsonString(json, "version")?.trim().orEmpty()
        val build = parseVersionBuild(version) ?: return null
        if (build <= 0) return null
        val packageUrl = jsonString(json, "package_url")?.trim().orEmpty()
        if (!isHttpsUrl(packageUrl)) return null
        val sha = jsonString(json, "sha256")?.trim()?.lowercase().orEmpty()
        if (!isValidSha256(sha)) return null
        val size = jsonLong(json, "size") ?: return null
        if (size <= 0 || size > 512L * 1024 * 1024) return null
        val notes = jsonString(json, "notes")?.trim().orEmpty().take(500)
        return Manifest(build, version, packageUrl, sha, size, notes)
    }

    /**
     * Wybór źródła aktualizacji. Stark Control jest źródłem głównym zawsze,
     * gdy jego manifest jest osiągalny i prawidłowy (starkBuild != null) —
     * nawet jeśli zapasowy GitHub ma wyższy numer builda (numeracja GitHuba
     * rośnie szybciej, bo liczy każde uruchomienie CI). GitHub wchodzi tylko,
     * gdy Stark Control jest niedostępny albo manifest jest nieprawidłowy.
     * Gdy Stark Control działa i ma wersję równą albo starszą niż telefon,
     * nie proponujemy GitHuba.
     */
    fun chooseSource(starkBuild: Int?, githubBuild: Int?, currentBuild: Int): Source? = when {
        starkBuild != null -> Source.STARK_CONTROL
        githubBuild != null -> Source.GITHUB
        else -> null
    }

    fun decide(currentBuild: Int, latestBuild: Int?): Decision = when {
        latestBuild == null -> Decision.UNKNOWN
        latestBuild > currentBuild -> Decision.NEWER
        latestBuild == currentBuild -> Decision.EQUAL
        else -> Decision.OLDER
    }

    /** Czy pobrany plik zgadza się z manifestem (rozmiar i SHA256). */
    fun verifyDownload(actualSize: Long, actualSha256: String, manifest: Manifest): Boolean =
        actualSize == manifest.size &&
            isValidSha256(actualSha256) &&
            actualSha256.trim().lowercase() == manifest.sha256

    /** Maksymalna liczba prób pobrania APK w jednej instalacji aktualizacji. */
    const val MAX_DOWNLOAD_ATTEMPTS = 3

    /** Odstęp przed kolejną próbą pobrania; rośnie, żeby nie dobijać serwera. */
    fun retryDelayMs(failedAttempt: Int): Long = when (failedAttempt) {
        1 -> 1500L
        2 -> 4000L
        else -> 0L
    }

    /** Czy błąd HTTP warto ponowić automatycznie (chwilowe błędy serwera/sieci). */
    fun isRetryableHttp(code: Int): Boolean =
        code == 408 || code == 425 || code == 429 || code in 500..599

    /**
     * Czy można bezpiecznie wznowić pobieranie przez Range: mamy część pliku,
     * znamy docelowy rozmiar i ETag poprzedniej odpowiedzi, więc serwer może
     * potwierdzić przez If-Range, że to nadal ta sama paczka. Bez ETag albo
     * bez znanego rozmiaru zaczynamy od zera — finalna weryfikacja rozmiaru
     * i SHA256 i tak chroni instalator, ale nie mieszamy wersji pliku.
     */
    fun canResume(existingBytes: Long, expectedSize: Long, etag: String?): Boolean =
        existingBytes > 0 && expectedSize > 0 && existingBytes < expectedSize &&
            !etag.isNullOrBlank()

    class ContentRange(val start: Long, val end: Long, val total: Long?)

    /** Parsuje nagłówek Content-Range z łącznym rozmiarem albo gwiazdką. */
    fun parseContentRange(header: String?): ContentRange? {
        val h = header?.trim().orEmpty()
        val m = Regex("""^bytes\s+(\d+)-(\d+)/(\d+|\*)$""", RegexOption.IGNORE_CASE)
            .find(h) ?: return null
        val start = m.groupValues[1].toLongOrNull() ?: return null
        val end = m.groupValues[2].toLongOrNull() ?: return null
        if (end < start) return null
        val total = if (m.groupValues[3] == "*") null
            else m.groupValues[3].toLongOrNull() ?: return null
        if (total != null && (total <= end)) return null
        return ContentRange(start, end, total)
    }

    /**
     * Czy odpowiedź 206 pasuje do wznowienia od [expectedStart]: zakres musi
     * zaczynać się dokładnie tam, gdzie skończył się plik częściowy, a łączny
     * rozmiar (gdy serwer go podaje) musi zgadzać się z manifestem.
     */
    fun isValidResumeResponse(
        header: String?,
        expectedStart: Long,
        expectedSize: Long
    ): Boolean {
        val range = parseContentRange(header) ?: return false
        if (range.start != expectedStart) return false
        if (expectedSize > 0 && range.total != null && range.total != expectedSize) return false
        return true
    }

    /** Komunikat błędu rozmiaru z prawdziwą liczbą bajtów sprzed skasowania pliku. */
    fun sizeMismatchMessage(actualSize: Long, expectedSize: Long): String =
        "Pobrany plik aktualizacji ma zły rozmiar " +
            "($actualSize zamiast $expectedSize bajtów). Instalacja przerwana."

    fun sizeLabel(bytes: Long): String = when {
        bytes <= 0 -> ""
        bytes < 1024 * 1024 -> "${bytes / 1024} KB"
        else -> String.format(java.util.Locale.US, "%.1f MB", bytes / 1048576.0)
    }
}
