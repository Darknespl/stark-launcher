package pl.darknespl.starkhud

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.widget.Toast
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

object Updater {
    const val API = "https://api.github.com/repos/Darknespl/stark-launcher/releases/latest"

    // Fallback for old releases published under the mutable "latest" tag.
    // New releases use immutable build-N tags, so the real APK address is
    // taken from the release assets returned by the GitHub API.
    const val APK = "https://github.com/Darknespl/stark-launcher/releases/download/latest/StarkHUD.apk"
    const val RELEASES_PAGE = "https://github.com/Darknespl/stark-launcher/releases/latest"

    class Release(val build: Int?, val apkUrl: String)

    fun latestRelease(): Release {
        val c = URL(API).openConnection() as HttpURLConnection
        c.connectTimeout = 8000
        c.readTimeout = 8000
        c.setRequestProperty("Accept", "application/vnd.github+json")
        try {
            val code = c.responseCode
            if (code !in 200..299) throw IllegalStateException("GitHub API: HTTP $code")
            val json = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
            val build = Regex("#(\\d+)").find(json.optString("name"))?.groupValues?.get(1)?.toIntOrNull()
            var apkUrl = APK
            val assets = json.optJSONArray("assets")
            if (assets != null) {
                for (i in 0 until assets.length()) {
                    val asset = assets.optJSONObject(i) ?: continue
                    if (asset.optString("name") == "StarkHUD.apk") {
                        val url = asset.optString("browser_download_url")
                        if (url.startsWith("https://")) apkUrl = url
                        break
                    }
                }
            }
            return Release(build, apkUrl)
        } finally {
            c.disconnect()
        }
    }

    fun latestBuild(): Int? = latestRelease().build

    @Suppress("DEPRECATION")
    fun currentBuild(ctx: Context): Int {
        val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        return if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode.toInt() else pi.versionCode
    }

    fun openInBrowser(ctx: Context) {
        try {
            val i = Intent(Intent.ACTION_VIEW, android.net.Uri.parse(RELEASES_PAGE)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(i)
        } catch (_: Exception) {
        }
    }

    fun downloadAndInstall(ctx: Context) {
        val installer = ctx.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(ctx.packageName)
        if (Build.VERSION.SDK_INT >= 31) params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        val id = installer.createSession(params)
        val session = installer.openSession(id)
        try {
            val apkUrl = try {
                latestRelease().apkUrl
            } catch (_: Exception) {
                APK
            }
            val c = URL(apkUrl).openConnection() as HttpURLConnection
            c.connectTimeout = 15000
            c.readTimeout = 30000
            c.instanceFollowRedirects = true
            try {
                val code = c.responseCode
                if (code !in 200..299) throw IllegalStateException("Pobieranie aktualizacji: HTTP $code")
                session.openWrite("StarkHUD.apk", 0, -1).use { out ->
                    c.inputStream.use { it.copyTo(out) }
                    session.fsync(out)
                }
            } finally {
                c.disconnect()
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
            PackageInstaller.STATUS_SUCCESS -> {}
            else -> {
                Toast.makeText(context, "Otwieram pobieranie aktualizacji…", Toast.LENGTH_LONG).show()
                Updater.openInBrowser(context)
            }
        }
    }
}
