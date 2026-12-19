package pl.darknespl.starkhud

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ScrollView
import java.util.Locale
import kotlin.math.abs

/** Stark-style extras: workshop log after updates and suit diagnostics. */
object Workshop {

    /** What changed in this release (shown once after updating). */
    val CHANGES = listOf(
        "TYLKO STARK: nowy panel checklisty w panelu kontrolnym, Ustawieniach i komendzie „tylko stark” (domyślnie wyłączony)",
        "Gesty lewej, prawej i dolnej krawędzi z wyborem akcji oraz wyjątkami aplikacji",
        "Panel Starka: DND, tryb samolotowy, głośność, jasność systemowa oraz grupowane powiadomienia z akcjami i wyciszaniem na godzinę",
        "Opcjonalny ekran Starka po odblokowaniu Androida, kafelek szybkich ustawień i przeglądarka Starka z rolą domyślnej przeglądarki",
        "Immersive na wszystkich ekranach Stark HUD; Android bez roota nadal kontroluje PIN, ustawienia, instalator, uprawnienia, połączenia i ostatnie aplikacje"
    )

    fun mark(ctx: Context): String = "MARK " + Updater.currentBuild(ctx)

    private fun card(ctx: Context, title: String, sub: String, lines: List<Pair<String, String>>, footer: String?): ScrollView {
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(ctx.dp(22), ctx.dp(20), ctx.dp(22), ctx.dp(8))
            setBackgroundColor(Holo.BG)
        }
        root.addView(Holo.label(ctx, title, 22f, Holo.WHITE, Fonts.display))
        root.addView(Holo.label(ctx, sub, 11f, Holo.SOFT).apply {
            letterSpacing = 0.15f
            setPadding(0, ctx.dp(4), 0, ctx.dp(14))
        })
        for ((k, v) in lines) {
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.TOP
                background = Holo.frame(ctx, 0x0C)
                setPadding(ctx.dp(12), ctx.dp(10), ctx.dp(12), ctx.dp(10))
            }
            if (k.isNotEmpty()) {
                row.addView(Holo.label(ctx, k, 12f, Holo.SOFT).apply { letterSpacing = 0.08f }, LinearLayout.LayoutParams(0, Holo.WRAP, 0.9f))
            }
            row.addView(Holo.label(ctx, v, 14f, Holo.WHITE, if (k.isEmpty()) Fonts.label else Fonts.mono), LinearLayout.LayoutParams(0, Holo.WRAP, if (k.isEmpty()) 1f else 1.1f))
            val lp = LinearLayout.LayoutParams(Holo.MATCH, Holo.WRAP)
            lp.bottomMargin = ctx.dp(6)
            root.addView(row, lp)
        }
        if (footer != null) {
            root.addView(Holo.label(ctx, footer, 12f, Holo.CYAN).apply { setPadding(0, ctx.dp(10), 0, ctx.dp(6)) })
        }
        return ScrollView(ctx).apply { addView(root) }
    }

    fun showChanges(a: MainActivity) {
        val lines = CHANGES.map { "" to "▸  $it" }
        AlertDialog.Builder(a, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setView(card(a, mark(a), "RAPORT Z WARSZTATU  //  STARK INDUSTRIES", lines, "Pozwoliłem sobie dopracować kilka systemów, sir."))
            .setPositiveButton("Do roboty", null)
            .show()
    }

    class Diag(val lines: List<Pair<String, String>>, val spoken: String)

    fun diagnose(a: MainActivity, extra: List<Pair<String, String>>): Diag {
        val filter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
        val bi = if (Build.VERSION.SDK_INT >= 33) a.registerReceiver(null, filter, Context.RECEIVER_NOT_EXPORTED) else a.registerReceiver(null, filter)
        val level = bi?.let { it.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) * 100 / maxOf(1, it.getIntExtra(BatteryManager.EXTRA_SCALE, 100)) } ?: -1
        val temp = (bi?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10f
        val volt = (bi?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0) ?: 0) / 1000f
        val status = bi?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        val health = when (bi?.getIntExtra(BatteryManager.EXTRA_HEALTH, 0)) {
            BatteryManager.BATTERY_HEALTH_GOOD -> "DOBRA"
            BatteryManager.BATTERY_HEALTH_OVERHEAT -> "PRZEGRZANA"
            BatteryManager.BATTERY_HEALTH_DEAD -> "ZUŻYTA"
            BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> "PRZEPIĘCIE"
            BatteryManager.BATTERY_HEALTH_COLD -> "ZA ZIMNA"
            else -> "BRAK DANYCH"
        }
        val bm = a.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        val rawCurrent = try {
            bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
        } catch (_: Exception) {
            0
        }
        val mA = if (abs(rawCurrent) > 20000) abs(rawCurrent) / 1000 else abs(rawCurrent)
        val chargeUah = try {
            bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)
        } catch (_: Exception) {
            0
        }
        val runtime = when {
            charging && Build.VERSION.SDK_INT >= 28 -> {
                val ms = bm.computeChargeTimeRemaining()
                if (ms > 0) "pełna za " + fmt(ms / 60000) else "ładowanie"
            }
            !charging && mA > 0 && chargeUah > 0 -> "ok. " + fmt((chargeUah / 1000L) * 60L / mA) + " przy obecnym zużyciu"
            else -> "brak danych"
        }

        val lines = ArrayList<Pair<String, String>>()
        val levelText = (if (level >= 0) "$level%" else "?") + (if (charging) "  ⚡" else "")
        lines.add(Pair("MOC REAKTORA", levelText))
        lines.add("TEMPERATURA RDZENIA" to String.format(Locale.US, "%.1f °C", temp))
        lines.add("INTEGRALNOŚĆ OGNIW" to health)
        lines.add("NAPIĘCIE" to String.format(Locale.US, "%.2f V", volt))
        lines.add(Pair("POBÓR MOCY", if (mA > 0) "$mA mA" else "brak danych"))
        lines.add("CZAS PRACY" to runtime)
        lines.addAll(extra)

        val sb = StringBuilder("Raport stanu zbroi, sir. Moc reaktora $level procent")
        sb.append(if (charging) ", trwa ładowanie. " else ". ")
        sb.append(String.format(Locale("pl", "PL"), "Temperatura rdzenia %.0f stopni", temp))
        sb.append(
            when {
                temp >= 42 -> ", zdecydowanie za gorąco, odłóż zbroję na chwilę. "
                temp >= 38 -> ", trochę ciepło. "
                else -> ", w normie. "
            }
        )
        if (health != "DOBRA" && health != "BRAK DANYCH") sb.append("Uwaga: kondycja baterii $health. ") else sb.append("Ogniwa sprawne. ")
        if (!charging && runtime.startsWith("ok.")) sb.append("Wystarczy na ${runtime.removePrefix("ok. ").substringBefore(" przy")}.")
        return Diag(lines, sb.toString())
    }

    private fun fmt(minutes: Long): String {
        val h = minutes / 60
        val m = minutes % 60
        return if (h > 0) "${h} h ${m} min" else "$m min"
    }

    fun showDiagnostics(a: MainActivity, d: Diag) {
        AlertDialog.Builder(a, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setView(card(a, "STAN ZBROI", mark(a) + "  //  DIAGNOSTYKA SYSTEMÓW", d.lines, null))
            .setPositiveButton("Zamknij", null)
            .show()
    }
}
