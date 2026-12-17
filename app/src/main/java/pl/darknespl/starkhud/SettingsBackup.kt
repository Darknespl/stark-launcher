package pl.darknespl.starkhud

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Automatic, app-private settings backups.
 *
 * New files are encrypted with an Android Keystore key and use a
 * STARKHUD-LOCAL-1 prefix. They can only be restored on this installation.
 * Plain JSON files from older versions remain readable. Prefs.exportJson()
 * excludes secrets and privacy-sensitive history before encryption.
 */
object SettingsBackup {
    private const val DIR_NAME = "settings-backups"
    private const val DAY_MS = 24L * 60L * 60L * 1000L
    private const val LOCAL_PREFIX = "STARKHUD-LOCAL-1:"

    fun directory(ctx: Context): File = File(ctx.filesDir, DIR_NAME)

    fun list(ctx: Context): List<File> =
        directory(ctx).listFiles()
            ?.filter { it.isFile && it.name.startsWith("stark-settings-") && it.name.endsWith(".json") }
            ?.sortedByDescending { it.name }
            ?: emptyList()

    fun latest(ctx: Context): File? = list(ctx).firstOrNull()

    /** Creates a backup when enabled and at least a day passed, unless [force] is true. */
    fun maybeCreate(ctx: Context, prefs: Prefs, force: Boolean = false): File? {
        if (!force && !prefs.autoBackup) return null
        val now = System.currentTimeMillis()
        if (!force && now - prefs.lastAutoBackup < DAY_MS && latest(ctx) != null) return null
        return create(ctx, prefs, now)
    }

    fun create(ctx: Context, prefs: Prefs, now: Long = System.currentTimeMillis()): File? {
        return try {
            val dir = directory(ctx)
            if (!dir.exists()) dir.mkdirs()
            val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(now))
            var target = File(dir, "stark-settings-$stamp.json")
            var suffix = 1
            while (target.exists()) {
                target = File(dir, "stark-settings-$stamp-$suffix.json")
                suffix++
            }
            val tmp = File(dir, target.name + ".tmp")
            tmp.writeText(LOCAL_PREFIX + SecureKey.encrypt(prefs.exportJson()), Charsets.UTF_8)
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = false)
                tmp.delete()
            }
            prefs.lastAutoBackup = now
            prune(ctx)
            target
        } catch (_: Exception) {
            null
        }
    }

    private fun prune(ctx: Context) {
        val files = list(ctx)
        val namesToDelete = PackageLogic.backupFilesToPrune(files.map { it.name }).toSet()
        files.filter { it.name in namesToDelete }.forEach { file ->
            try {
                file.delete()
            } catch (_: Exception) {
            }
        }
    }

    /** Restores the newest automatic backup. Returns its file name, or null on failure. */
    fun restoreLatest(ctx: Context, prefs: Prefs): String? {
        val file = latest(ctx) ?: return null
        return try {
            val raw = file.readText(Charsets.UTF_8)
            val json = if (raw.startsWith(LOCAL_PREFIX)) {
                SecureKey.decrypt(raw.removePrefix(LOCAL_PREFIX)).ifEmpty {
                    throw IllegalStateException("local backup cannot be decrypted")
                }
            } else {
                raw // compatibility with plain backups from #56 and older
            }
            // Keep a fresh safety copy of the current state before replacing it.
            create(ctx, prefs)
            prefs.importJson(json)
            file.name
        } catch (_: Exception) {
            null
        }
    }

    fun describeLatest(ctx: Context): String {
        val file = latest(ctx) ?: return "BRAK KOPII"
        val date = SimpleDateFormat("d.MM HH:mm", Locale("pl", "PL")).format(Date(file.lastModified()))
        return "${list(ctx).size} KOPII · $date"
    }
}
