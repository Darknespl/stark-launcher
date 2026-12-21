package pl.darknespl.starkhud

import android.content.Context
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject

// Lokalny dziennik awarii: uncaught exception handler zapisuje timestamp
// i stacktrace prywatnie (osobny plik preferencji "stark_crash", poza
// eksportem kopii ustawień), z retencją z ProfessionalLogic (maks. 10
// wpisów, 30 dni) i redakcją sekretów już przy zapisie. Zachowanie przy
// awarii się nie zmienia: po zapisie wołamy poprzedni handler systemu,
// tak jak dotychczasowy handler w MainActivity. Dotychczasowy pojedynczy
// ślad ("crash" w preferencjach "stark") nadal zapisujemy, żeby dialog
// po awarii i panel bezpieczeństwa działały jak dotąd.
object CrashJournal {

    private const val PREFS = "stark_crash"
    private const val KEY_ENTRIES = "entries"
    private const val MAX_TRACE_CHARS = 4_000

    @Volatile
    private var installed = false

    fun install(ctx: Context) {
        if (installed) return
        installed = true
        val app = ctx.applicationContext
        migrateLegacy(app)
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, ex ->
            try {
                record(app, Log.getStackTraceString(ex))
            } catch (_: Exception) {
            }
            // Jak dotąd: system kończy proces po swojemu.
            prev?.uncaughtException(thread, ex)
        }
    }

    fun record(ctx: Context, trace: String, nowMs: Long = System.currentTimeMillis()) {
        val clean = ProfessionalLogic.redactReport(trace).take(MAX_TRACE_CHARS)
        if (clean.isBlank()) return
        val entries = ProfessionalLogic.pruneCrashEntries(
            listOf(ProfessionalLogic.CrashEntry(nowMs, clean)) + read(ctx),
            nowMs
        )
        write(ctx, entries)
        // Zgodność z dotychczasowym dialogiem po awarii i panelem
        // bezpieczeństwa, które czytają pojedynczy ślad z Prefs.
        try {
            ctx.applicationContext.getSharedPreferences("stark", Context.MODE_PRIVATE).edit()
                .putString("crash", clean.take(2_500))
                .putLong("lastCrashAt", nowMs)
                .commit()
        } catch (_: Exception) {
        }
    }

    fun entries(ctx: Context): List<ProfessionalLogic.CrashEntry> {
        migrateLegacy(ctx)
        return ProfessionalLogic.pruneCrashEntries(
            read(ctx), System.currentTimeMillis()
        )
    }

    fun count(ctx: Context): Int = entries(ctx).size

    fun clear(ctx: Context) {
        prefs(ctx).edit().remove(KEY_ENTRIES).commit()
    }

    // Ślad zapisany przez starszą wersję (jeden wpis w Prefs) wchodzi do
    // dziennika raz, żeby Diagnostyka pokazała też awarie sprzed pakietu.
    private fun migrateLegacy(ctx: Context) {
        try {
            if (read(ctx).isNotEmpty()) return
            val legacy = ctx.applicationContext
                .getSharedPreferences("stark", Context.MODE_PRIVATE)
            val trace = legacy.getString("crash", "").orEmpty()
            if (trace.isBlank()) return
            val at = legacy.getLong("lastCrashAt", 0L)
                .takeIf { it > 0 } ?: System.currentTimeMillis()
            val clean = ProfessionalLogic.redactReport(trace).take(MAX_TRACE_CHARS)
            write(ctx, listOf(ProfessionalLogic.CrashEntry(at, clean)))
        } catch (_: Exception) {
        }
    }

    private fun prefs(ctx: Context) = ctx.applicationContext
        .getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun read(ctx: Context): List<ProfessionalLogic.CrashEntry> {
        val raw = prefs(ctx).getString(KEY_ENTRIES, "").orEmpty()
        if (raw.isBlank()) return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val trace = o.optString("trace")
                if (trace.isBlank()) null
                else ProfessionalLogic.CrashEntry(o.optLong("ts"), trace)
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun write(ctx: Context, entries: List<ProfessionalLogic.CrashEntry>) {
        val arr = JSONArray()
        for (entry in entries) {
            arr.put(
                JSONObject()
                    .put("ts", entry.timestampMs)
                    .put("trace", entry.trace)
            )
        }
        prefs(ctx).edit().putString(KEY_ENTRIES, arr.toString()).commit()
    }
}
