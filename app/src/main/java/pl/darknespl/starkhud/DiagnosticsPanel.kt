package pl.darknespl.starkhud

import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.widget.FrameLayout
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// DIAGNOSTYKA / PROFESJONALIZACJA: wersja HUD, sparowanie, ostatni
// heartbeat, stan szybkiego kanału poleceń, kolejka/błędy poleceń,
// bateria, lokalny dziennik awarii i eksport raportu bez tokenów, haseł
// i kodów. Wejścia: Centrum serwera, Ustawienia i komenda „diagnostyka”.
// Styl i chrome jak pozostałe panele (HudPanel); ikony HUD bez zmian.
class DiagnosticsPanel(a: MainActivity, host: FrameLayout) :
    HudPanel(a, host, "DIAGNOSTYKA", "J.A.R.V.I.S.  //  PROFESJONALIZACJA STARK HUD") {

    override fun onShow() {
        // Otwarcie Diagnostyki budzi szybki kanał po sparowaniu, jak
        // otwarcie Centrum serwera; bez parowania nic nie startuje.
        ServerFastChannel.start(a)
    }

    private fun fmt(atMs: Long): String =
        if (atMs <= 0) "—"
        else SimpleDateFormat("d.MM HH:mm:ss", Locale("pl", "PL")).format(Date(atMs))

    override fun refresh() {
        list.removeAllViews()
        val paired = ServerLink.isPaired(a)
        val battery = ServerLink.batteryPercent(a)

        section("STAN")
        row("Wersja Stark HUD", ServerLink.hudVersion(a)) {}
        row("Sparowanie z serwerem", if (paired) "SPAROWANY" else "NIE SPAROWANY") {
            hide()
            a.openServerPanel()
        }
        row("ID instalacji (skrót)", InstallId.shortLabel(a)) {}
        info(
            "ID instalacji to losowy UUID generowany raz przez aplikację, " +
                "trzymany poza kopią ustawień. Serwer trzyma tylko jego hash, " +
                "więc ponowne parowanie tego samego telefonu nie tworzy " +
                "duplikatu. Bez IMEI i numerów seryjnych."
        )
        row("Ostatni heartbeat", fmt(ServerLink.lastHeartbeatOkAt(a))) {}
        row(
            "Serwer",
            when (ServerLink.serverOnline(a)) {
                true -> "ONLINE"
                false -> "OFFLINE"
                null -> "—"
            }
        ) {}
        if (ServerLink.lastError(a).isNotBlank()) {
            info("Ostatni błąd serwera: ${ServerLink.lastError(a)}", Holo.WARN)
        }
        row("Bateria", if (battery >= 0) "$battery%" else "—") {}

        section("SZYBKI KANAŁ POLECEŃ")
        row("Stan kanału", ServerFastChannel.statusLabel(a)) {
            ServerFastChannel.start(a)
            refresh()
        }
        info(
            "Szybki kanał (long-polling), nie push FCM: telefon trzyma " +
                "połączenie z serwerem do 25 s i dostaje polecenie od razu, " +
                "gdy aplikacja działa. Pauza przy braku sieci, niskiej " +
                "baterii i trybie oszczędnym. Fallback bez zmian: " +
                "sprawdzanie co ok. 15 min i przy otwarciu aplikacji " +
                "oraz Centrum serwera."
        )
        row("Ostatnie połączenie kanału", fmt(ServerFastChannel.lastSuccessAt)) {}
        if (ServerFastChannel.lastError.isNotBlank()) {
            info("Ostatni błąd kanału: ${ServerFastChannel.lastError}", Holo.WARN)
        }
        row("Centrum serwera", ServerLink.statusLabel(a)) {
            hide()
            a.openServerPanel()
        }

        section("KOLEJKA I BŁĘDY POLECEŃ")
        row("Obsłużone polecenia", "${ServerLink.handledCommandCount(a)}") {}
        row("Ostatnie polecenie", fmt(ServerLink.lastCommandAt(a))) {}
        if (ServerLink.lastCommandError(a).isNotBlank()) {
            info("Ostatni błąd polecenia: ${ServerLink.lastCommandError(a)}", Holo.WARN)
        } else {
            info("Brak zapisanych błędów poleceń. Polecenia z szybkiego kanału i heartbeat idą tą samą ścieżką, z potwierdzeniem (ack) i deduplikacją po id.")
        }

        section("DZIENNIK AWARII (LOKALNY)")
        val crashes = CrashJournal.entries(a)
        if (crashes.isEmpty()) {
            info("Brak zapisanych awarii. Dziennik trzyma maks. 10 wpisów z 30 dni, tylko na telefonie.")
        } else {
            for (entry in crashes.take(5)) {
                val firstLine = entry.trace.lineSequence()
                    .firstOrNull { it.isNotBlank() }?.take(60).orEmpty()
                row(fmt(entry.timestampMs), "POKAŻ ›") { showCrash(entry) }
                if (firstLine.isNotBlank()) info(firstLine)
            }
            row("Wyczyść dziennik awarii", "USUŃ ›") { confirmClearCrashes() }
        }

        section("RAPORT DIAGNOSTYKI")
        info("Raport nie zawiera tokenów, haseł, kodów parowania ani pełnego ID instalacji.")
        row("Udostępnij raport", "SHARE ›") { shareReport() }
        row("Zapisz raport do Pobranych", "PLIK ›") { saveReport() }
        row("Stan zbroi (dotychczasowa diagnostyka)", "›") {
            hide()
            a.showDiagnostics()
        }
    }

    private fun showCrash(entry: ProfessionalLogic.CrashEntry) {
        AlertDialog.Builder(a, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Awaria · ${fmt(entry.timestampMs)}")
            .setMessage(ProfessionalLogic.redactReport(entry.trace).take(3_500))
            .setPositiveButton("Eksportuj raport") { _, _ -> shareReport() }
            .setNegativeButton("Zamknij", null)
            .show()
    }

    private fun confirmClearCrashes() {
        AlertDialog.Builder(a, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Wyczyścić dziennik awarii?")
            .setMessage("Usunę lokalne zapisy awarii z tego telefonu. Nic nie jest wysyłane na serwer.")
            .setPositiveButton("Wyczyść") { _, _ ->
                CrashJournal.clear(a)
                a.clearCrashReport()
                a.say("Dziennik awarii wyczyszczony, sir.")
                refresh()
            }
            .setNegativeButton("Anuluj", null)
            .show()
    }

    fun report(): String {
        val paired = ServerLink.isPaired(a)
        val battery = ServerLink.batteryPercent(a)
        val text = buildString {
            append("Stark HUD — raport diagnostyki (profesjonalizacja)\n")
            append("Wygenerowano: ").append(fmt(System.currentTimeMillis())).append('\n')
            append("Wersja HUD: ").append(ServerLink.hudVersion(a)).append('\n')
            append("Android: ").append(Build.VERSION.RELEASE)
                .append(" (API ").append(Build.VERSION.SDK_INT).append(")\n")
            append("Urządzenie: ").append(ServerLink.deviceName()).append('\n')
            append("Sparowanie: ").append(if (paired) "tak" else "nie").append('\n')
            append("ID instalacji (skrót): ").append(InstallId.shortLabel(a)).append('\n')
            append("Ostatni heartbeat: ").append(fmt(ServerLink.lastHeartbeatOkAt(a))).append('\n')
            append("Serwer online: ").append(
                when (ServerLink.serverOnline(a)) {
                    true -> "tak"
                    false -> "nie"
                    null -> "brak danych"
                }
            ).append('\n')
            append("Szybki kanał (long-polling, nie push FCM): ")
                .append(ServerFastChannel.statusLabel(a)).append('\n')
            append("Ostatnie połączenie kanału: ")
                .append(fmt(ServerFastChannel.lastSuccessAt)).append('\n')
            if (ServerFastChannel.lastError.isNotBlank()) {
                append("Ostatni błąd kanału: ").append(ServerFastChannel.lastError).append('\n')
            }
            append("Obsłużone polecenia: ").append(ServerLink.handledCommandCount(a)).append('\n')
            append("Ostatnie polecenie: ").append(fmt(ServerLink.lastCommandAt(a))).append('\n')
            if (ServerLink.lastCommandError(a).isNotBlank()) {
                append("Ostatni błąd polecenia: ")
                    .append(ServerLink.lastCommandError(a)).append('\n')
            }
            if (ServerLink.lastError(a).isNotBlank()) {
                append("Ostatni błąd serwera: ").append(ServerLink.lastError(a)).append('\n')
            }
            append("Bateria: ").append(if (battery >= 0) "$battery%" else "—").append('\n')
            val crashes = CrashJournal.entries(a)
            append("\nDziennik awarii: ").append(crashes.size).append(" wpisów\n")
            for (entry in crashes.take(5)) {
                append("\n--- Awaria ").append(fmt(entry.timestampMs)).append(" ---\n")
                append(entry.trace.take(2_500)).append('\n')
            }
            append("\nRaport nie zawiera tokenów, haseł, kodów parowania ani pełnego ID instalacji.")
        }
        return ProfessionalLogic.redactReport(text)
    }

    private fun shareReport() {
        val intent = Intent(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_SUBJECT, "Stark HUD — raport diagnostyki")
            .putExtra(Intent.EXTRA_TEXT, report())
        try {
            a.startActivity(Intent.createChooser(intent, "Udostępnij raport diagnostyki"))
        } catch (_: Exception) {
            val clipboard = a.getSystemService(Context.CLIPBOARD_SERVICE)
                as? ClipboardManager
            clipboard?.setPrimaryClip(
                ClipData.newPlainText("Stark HUD diagnostyka", report())
            )
            a.say("Raport skopiowany do schowka, sir.")
        }
    }

    private fun saveReport() {
        val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())
        val name = "stark-hud-diagnostyka-$stamp.txt"
        val text = report()
        Thread {
            val result = try {
                "Zapisano raport do: ${saveToDownloads(name, text)}, sir."
            } catch (e: Exception) {
                "Nie udało się zapisać raportu: ${e.message?.take(200) ?: "błąd zapisu"}"
            }
            a.runOnUiThread { a.say(result) }
        }.start()
    }

    private fun saveToDownloads(name: String, text: String): String {
        if (Build.VERSION.SDK_INT >= 29) {
            val resolver = a.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, "text/plain")
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("nie udało się utworzyć pliku w Pobranych")
            try {
                resolver.openOutputStream(uri)?.use { out ->
                    out.write(text.toByteArray(Charsets.UTF_8))
                } ?: throw IllegalStateException("nie udało się zapisać pliku w Pobranych")
                values.clear()
                values.put(MediaStore.Downloads.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            } catch (e: Exception) {
                try {
                    resolver.delete(uri, null, null)
                } catch (_: Exception) {
                }
                throw e
            }
            return "Pobrane/$name"
        }
        val dir = a.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: a.filesDir
        if (!dir.exists()) dir.mkdirs()
        val target = File(dir, name)
        target.writeText(text, Charsets.UTF_8)
        return target.absolutePath
    }
}
