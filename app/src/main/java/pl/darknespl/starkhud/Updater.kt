package pl.darknespl.starkhud

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.widget.Toast
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

object Updater {
    // Własny serwer Seweryna (Stark Control). Jedno źródło adresu dla
    // aktualizacji i połączenia z serwerem (ServerLink). Domyślny kanał
    // aktualizacji to stable jak dotąd; beta tylko po jawnym wyborze
    // użytkownika w Centrum serwera (ServerLink.channel).
    const val SERVER = "https://54-37-223-37.sslip.io"
    const val CHANNEL = "stable"
    const val MANIFEST_URL = "$SERVER/updates/stark-hud/stable/manifest.json"

    fun manifestUrl(channel: String?): String =
        SERVER + ServerLinkLogic.manifestPath(channel)

    /** Zapasowe źródło: GitHub Releases (gdy serwer Stark Control nie działa). */
    const val API = "https://api.github.com/repos/Darknespl/stark-launcher/releases/latest"

    class Release(
        val build: Int?,
        val apkUrl: String,
        val source: UpdateLogic.Source,
        val notes: String = "",
        val size: Long = 0L,
        val sha256: String = "",
        val channel: String = CHANNEL
    )

    /** Manifest z serwera Stark Control; rzuca wyjątek, gdy serwer/manifest jest zły. */
    fun starkControlRelease(channel: String = CHANNEL): Release {
        val selected = ServerLinkLogic.normalizeChannel(channel)
        val c = URL(manifestUrl(selected)).openConnection() as HttpURLConnection
        c.connectTimeout = 8000
        c.readTimeout = 8000
        c.setRequestProperty("Accept", "application/json")
        try {
            val code = c.responseCode
            if (code !in 200..299) throw IllegalStateException("Stark Control: HTTP $code")
            val json = c.inputStream.bufferedReader().use { it.readText() }
            val manifest = UpdateLogic.parseManifest(json, selected)
                ?: throw IllegalStateException(
                    "Stark Control: nieprawidłowy manifest aktualizacji (kanał $selected)"
                )
            return Release(
                build = manifest.build,
                apkUrl = manifest.packageUrl,
                source = UpdateLogic.Source.STARK_CONTROL,
                notes = manifest.notes,
                size = manifest.size,
                sha256 = manifest.sha256,
                channel = selected
            )
        } finally {
            c.disconnect()
        }
    }

    /** Zapasowe sprawdzenie na GitHubie (dotychczasowy mechanizm). */
    fun githubRelease(): Release {
        val c = URL(API).openConnection() as HttpURLConnection
        c.connectTimeout = 8000
        c.readTimeout = 8000
        c.setRequestProperty("Accept", "application/vnd.github+json")
        try {
            val code = c.responseCode
            if (code !in 200..299) throw IllegalStateException("GitHub API: HTTP $code")
            val json = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
            val build = Helpers.parseBuildNumber(json.optString("name"))
                ?: UpdateLogic.parseVersionBuild(json.optString("tag_name"))
            var apkUrl = ""
            var size = 0L
            var sha256 = ""
            val assets = json.optJSONArray("assets")
            if (assets != null) {
                for (i in 0 until assets.length()) {
                    val asset = assets.optJSONObject(i) ?: continue
                    if (asset.optString("name") == "StarkHUD.apk") {
                        val url = asset.optString("browser_download_url")
                        if (url.startsWith("https://")) apkUrl = url
                        size = asset.optLong("size", 0L)
                        sha256 = asset.optString("digest").removePrefix("sha256:").lowercase()
                        break
                    }
                }
            }
            if (apkUrl.isEmpty()) {
                throw IllegalStateException("GitHub: wydanie nie zawiera pliku StarkHUD.apk")
            }
            return Release(
                build = build,
                apkUrl = apkUrl,
                source = UpdateLogic.Source.GITHUB,
                notes = json.optString("body").take(500),
                size = size,
                sha256 = sha256
            )
        } finally {
            c.disconnect()
        }
    }

    // Główne sprawdzenie aktualizacji w wybranym kanale (domyślnie stable).
    // Kanał stable: najpierw własny serwer Stark Control, a gdy jest
    // niedostępny albo manifest jest nieprawidłowy — zapasowy GitHub, jak
    // dotąd. Kanał beta: tylko manifest beta z serwera; brak manifestu beta
    // to jawny błąd, a nie cicha instalacja wersji stable/GitHub.
    // Źródło i kanał są zawsze jawne w wyniku (Release.source/channel).
    fun check(channel: String = CHANNEL): Release {
        val selected = ServerLinkLogic.normalizeChannel(channel)
        if (selected == ServerLinkLogic.CHANNEL_BETA) {
            return starkControlRelease(selected)
        }
        val stark = try {
            starkControlRelease(selected)
        } catch (_: Exception) {
            null
        }
        if (stark != null) return stark
        val github = githubRelease()
        // Stark Control niedostępny: dopiero wtedy zapasowy GitHub.
        check(UpdateLogic.chooseSource(null, github.build, 0) == UpdateLogic.Source.GITHUB)
        return github
    }

    fun latestRelease(channel: String = CHANNEL): Release = check(channel)

    fun latestBuild(channel: String = CHANNEL): Int? = check(channel).build

    @Suppress("DEPRECATION")
    fun currentBuild(ctx: Context): Int {
        val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        return if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode.toInt() else pi.versionCode
    }

    private fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /**
     * Pobiera APK do pliku tymczasowego, do [UpdateLogic.MAX_DOWNLOAD_ATTEMPTS]
     * prób. Urwane pobieranie jest wznawiane przez Range + If-Range (ETag),
     * gdy serwer to obsługuje; odpowiedź 200 zamiast 206 oznacza start od
     * zera. Dla źródła Stark Control rozmiar i SHA256 muszą zgadzać się
     * z manifestem — przy niezgodności plik jest usuwany i zgłaszany jest
     * błąd po polsku z prawdziwym rozmiarem sprzed skasowania, a nic nie
     * trafia do instalatora. Błąd nigdy nie otwiera przeglądarki.
     */
    private fun downloadApk(ctx: Context, release: Release): File {
        if (!release.apkUrl.startsWith("https://")) {
            throw IllegalStateException("Adres pobrania aktualizacji nie jest bezpieczny (brak HTTPS).")
        }
        if (release.source == UpdateLogic.Source.STARK_CONTROL &&
            !UpdateLogic.isValidSha256(release.sha256)
        ) {
            throw IllegalStateException(
                "Manifest Stark Control nie zawiera prawidłowej sumy SHA256. Instalacja przerwana."
            )
        }
        val target = File(ctx.cacheDir, "StarkHUD-update.apk")
        target.delete()
        var etag: String? = null
        var lastError: Exception? = null
        var attemptsUsed = 0
        for (attempt in 1..UpdateLogic.MAX_DOWNLOAD_ATTEMPTS) {
            attemptsUsed = attempt
            try {
                etag = downloadAttempt(release, target, etag)
                val actualSize = target.length()
                if (release.size > 0 && actualSize != release.size) {
                    // Za mało bajtów: zostaw plik częściowy i wznów w kolejnej
                    // próbie. Za dużo: plik jest podejrzany, zacznij od zera.
                    if (actualSize > release.size) {
                        target.delete()
                        etag = null
                    }
                    throw IllegalStateException(
                        UpdateLogic.sizeMismatchMessage(actualSize, release.size)
                    )
                }
                if (UpdateLogic.isValidSha256(release.sha256) &&
                    sha256Hex(target) != release.sha256.lowercase()
                ) {
                    target.delete()
                    etag = null
                    throw IllegalStateException(
                        "Pobrany plik aktualizacji nie zgadza się z sumą SHA256 źródła " +
                            "${release.source.label}. Instalacja przerwana dla bezpieczeństwa."
                    )
                }
                return target
            } catch (e: Exception) {
                lastError = e
                if (!isRetryable(e) || attempt == UpdateLogic.MAX_DOWNLOAD_ATTEMPTS) break
                try {
                    Thread.sleep(UpdateLogic.retryDelayMs(attempt))
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    break
                }
            }
        }
        // Zapamiętaj prawdziwy rozmiar PRZED skasowaniem, żeby komunikat
        // nie pokazywał mylącego 0 bajtów.
        val actualSize = target.length()
        target.delete()
        val detail = lastError?.message?.takeIf { it.isNotBlank() }
            ?: "nie udało się pobrać pliku aktualizacji"
        val sizeInfo = if (release.size > 0 && actualSize != release.size &&
            !detail.contains("zły rozmiar")
        ) {
            " Pobrano $actualSize z ${release.size} bajtów."
        } else {
            ""
        }
        throw IllegalStateException(
            "$detail$sizeInfo Prób pobrania: $attemptsUsed."
        )
    }

    /** Czy błąd pobrania warto ponowić automatycznie. */
    private fun isRetryable(e: Exception): Boolean {
        val message = e.message.orEmpty()
        val http = Regex("""HTTP (\d{3})""").find(message)
            ?.groupValues?.get(1)?.toIntOrNull()
        if (http != null) return UpdateLogic.isRetryableHttp(http)
        // Błędy sieci, urwane pobieranie, zły rozmiar i zła suma SHA256
        // (możliwe uszkodzenie w trakcie transferu) ponawiamy; błędy
        // konfiguracji (brak HTTPS, zły manifest) nie mają sensu ponawiać.
        return e is java.io.IOException ||
            message.contains("zły rozmiar") ||
            message.contains("sumą SHA256") ||
            message.contains("wznowienia")
    }

    /**
     * Jedna próba pobrania. Zwraca ETag odpowiedzi (do wznowienia przez
     * If-Range). Plik częściowy zostaje na dysku po błędzie sieci, żeby
     * kolejna próba mogła wznowić od miejsca urwania.
     */
    private fun downloadAttempt(release: Release, target: File, etag: String?): String? {
        val existing = if (target.exists()) target.length() else 0L
        val resume = UpdateLogic.canResume(existing, release.size, etag)
        if (existing > 0 && !resume) target.delete()
        val offset = if (resume) existing else 0L
        val c = URL(release.apkUrl).openConnection() as HttpURLConnection
        c.connectTimeout = 15000
        c.readTimeout = 60000
        c.instanceFollowRedirects = true
        c.setRequestProperty("Accept-Encoding", "identity")
        if (resume) {
            c.setRequestProperty("Range", "bytes=$offset-")
            c.setRequestProperty("If-Range", etag.orEmpty())
        }
        try {
            val code = c.responseCode
            val responseEtag = c.getHeaderField("ETag") ?: etag
            when {
                code == 206 && resume -> {
                    val range = c.getHeaderField("Content-Range")
                    if (!UpdateLogic.isValidResumeResponse(range, offset, release.size)) {
                        target.delete()
                        throw IllegalStateException(
                            "Serwer zwrócił nieprawidłowy zakres wznowienia pobrania."
                        )
                    }
                    c.inputStream.use { input ->
                        java.io.FileOutputStream(target, true).use { out ->
                            input.copyTo(out)
                        }
                    }
                }
                code in 200..299 -> {
                    // Serwer zignorował Range albo to pierwsza próba: od zera.
                    c.inputStream.use { input ->
                        target.outputStream().use { out -> input.copyTo(out) }
                    }
                }
                code == 416 && release.size > 0 && target.length() == release.size -> {
                    // Plik częściowy jest już kompletny; weryfikacja wyżej
                    // rozstrzygnie o rozmiarze i SHA256.
                }
                else -> throw IllegalStateException("Pobieranie aktualizacji: HTTP $code")
            }
            return responseEtag
        } finally {
            c.disconnect()
        }
    }

    fun downloadAndInstall(ctx: Context, release: Release? = null) {
        val rel = release ?: check(ServerLink.channel(ctx))
        val apkFile = downloadApk(ctx, rel)
        val installer = ctx.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(ctx.packageName)
        if (Build.VERSION.SDK_INT >= 31) params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        val id = installer.createSession(params)
        val session = installer.openSession(id)
        try {
            session.openWrite("StarkHUD.apk", 0, apkFile.length()).use { out ->
                apkFile.inputStream().use { it.copyTo(out) }
                session.fsync(out)
            }
            val intent = Intent(ctx, UpdateReceiver::class.java)
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            val pending = PendingIntent.getBroadcast(ctx, 1, intent, flags)
            session.commit(pending.intentSender)
            session.close()
        } catch (e: Exception) {
            try {
                session.abandon()
            } catch (_: Exception) {
            }
            throw e
        } finally {
            apkFile.delete()
        }
    }
}

class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -999)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                if (confirm != null) {
                    confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    try {
                        context.startActivity(confirm)
                    } catch (_: Exception) {
                    }
                }
            }
            PackageInstaller.STATUS_SUCCESS -> {
                Toast.makeText(context, "Stark HUD zaktualizowany.", Toast.LENGTH_LONG).show()
            }
            else -> {
                val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -999)
                val detail = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
                    ?.takeIf { it.isNotBlank() }
                val message = if (detail != null) {
                    "Instalacja aktualizacji nie powiodła się: $detail"
                } else {
                    "Instalacja aktualizacji nie powiodła się (status $status). " +
                        "Spróbuj ponownie z Ustawienia → System → Aktualizacje."
                }
                Toast.makeText(context, message, Toast.LENGTH_LONG).show()
            }
        }
    }
}
