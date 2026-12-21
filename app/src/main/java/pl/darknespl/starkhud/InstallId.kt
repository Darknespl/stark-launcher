package pl.darknespl.starkhud

import android.content.Context
import java.util.UUID

// Stabilny ID instalacji Stark HUD: losowy UUID generowany raz, trzymany
// w OSOBNYM pliku preferencji "stark_install", poza eksportem/kopią
// ustawień (Prefs.exportJson czyta tylko plik "stark"). Wysyłany jako
// install_id przy parowaniu i heartbeat; serwer trzyma tylko jego hash,
// więc ponowne parowanie tego samego telefonu nie tworzy duplikatu
// urządzenia. Odłączenie urządzenia ID nie kasuje. Nowy ID powstaje
// dopiero po wyczyszczeniu danych aplikacji albo reinstalacji.
// Bez IMEI, numerów seryjnych i Android ID.
object InstallId {

    private const val PREFS = "stark_install"
    private const val KEY = "install_id"
    private val lock = Any()

    fun get(ctx: Context): String {
        synchronized(lock) {
            val prefs = ctx.applicationContext
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val existing = ProfessionalLogic.normalizeInstallId(prefs.getString(KEY, null))
            if (existing != null) return existing
            val fresh = UUID.randomUUID().toString()
            // commit, nie apply: ID ma przetrwać nawet awarię tuż po starcie.
            prefs.edit().putString(KEY, fresh).commit()
            return fresh
        }
    }

    // Skrót do Diagnostyki; pełny ID nie trafia do raportu ani na ekran.
    fun shortLabel(ctx: Context): String =
        ProfessionalLogic.installIdShort(get(ctx))
}
