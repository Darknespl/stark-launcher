package pl.darknespl.starkhud

import android.app.AlertDialog
import android.net.Uri
import android.provider.OpenableColumns
import android.text.InputType
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout

// CENTRUM SERWERA: parowanie z Stark Control, monitoring VPS, buildy,
// pliki, zaszyfrowana kopia ustawień, kanał aktualizacji i dziennik.
// Styl i chrome jak pozostałe panele (HudPanel). Polecenia docierają
// szybkim kanałem (long-polling, nie push FCM) po sparowaniu, a fallback
// okresowy (co ok. 15 min i przy otwarciu aplikacji) działa jak dotąd —
// panel mówi to wprost.
class ServerPanel(a: MainActivity, host: FrameLayout) :
    HudPanel(a, host, "CENTRUM SERWERA", "J.A.R.V.I.S.  //  STARK CONTROL · TWÓJ VPS") {

    private var hb: ServerLinkLogic.Heartbeat? = null
    private var files: List<ServerLinkLogic.ServerFile> = emptyList()
    private var busy = false
    private var statusLine = ""
    private var pairingCode = ""

    override fun onShow() {
        // Otwarcie Centrum serwera budzi szybki kanał i robi heartbeat.
        ServerFastChannel.start(a)
        if (ServerLink.isPaired(a)) refreshFromServer()
    }

    // ---------- pomocnicze ----------

    private fun fmtTs(raw: String): String =
        raw.replace('T', ' ').substringBefore('+').substringBefore('Z').trim()
            .ifBlank { "—" }

    private fun confirm(title: String, message: String, positive: String, action: () -> Unit) {
        AlertDialog.Builder(a, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(title)
            .setMessage(message)
            .setPositiveButton(positive) { _, _ -> action() }
            .setNegativeButton("Anuluj", null)
            .show()
    }

    private fun askPassword(title: String, hint: String, done: (CharArray) -> Unit) {
        val input = EditText(a).apply {
            setHint(hint)
            setTextColor(Holo.WHITE)
            setHintTextColor(Holo.LINE)
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        AlertDialog.Builder(a, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(title)
            .setView(input)
            .setPositiveButton("OK") { _, _ ->
                val password = input.text.toString().toCharArray()
                input.setText("")
                done(password)
            }
            .setNegativeButton("Anuluj", null)
            .show()
    }

    // Operacja sieciowa w tle; wynik mówi Jarvis i odświeża panel.
    private fun runAsync(label: String, after: (() -> Unit)? = null, block: () -> String) {
        if (busy) {
            a.say("Poprzednia operacja na serwerze jeszcze trwa, sir.")
            return
        }
        busy = true
        statusLine = label
        refresh()
        Thread {
            val result = try {
                block()
            } catch (e: ServerLink.SyncConflict) {
                "CONFLICT:${e.currentRevision ?: -1}"
            } catch (e: Exception) {
                "Błąd: ${e.message?.take(300) ?: e.javaClass.simpleName}"
            }
            a.runOnUiThread {
                busy = false
                statusLine = ""
                if (result.startsWith("CONFLICT:")) {
                    val revision = result.removePrefix("CONFLICT:")
                    confirm(
                        "Konflikt kopii ustawień",
                        "Na serwerze jest nowsza kopia (rewizja $revision), niż ta, którą widział ten telefon. " +
                            "Nic nie zostało nadpisane. Pobierz najpierw kopię z serwera, a dopiero potem wyślij swoją.",
                        "Pobierz kopię z serwera"
                    ) { downloadSync() }
                } else if (result.isNotBlank()) {
                    a.say(result)
                }
                refresh()
                after?.invoke()
            }
        }.start()
    }

    fun refreshFromServer() {
        if (!ServerLink.isPaired(a)) {
            refresh()
            return
        }
        runAsync("Łączę z serwerem…") {
            val fresh = ServerLink.heartbeat(a)
            hb = fresh
            files = fresh.files
            ""
        }
    }

    // ---------- widok ----------

    override fun refresh() {
        list.removeAllViews()
        val paired = ServerLink.isPaired(a)
        val online = ServerLink.serverOnline(a)

        section("STATUS")
        row(
            "Połączenie z serwerem",
            when {
                !paired -> "NIE SPAROWANY"
                online == true -> "ONLINE"
                online == false -> "OFFLINE"
                else -> "SPAROWANY"
            }
        ) { if (paired) refreshFromServer() }
        if (statusLine.isNotBlank()) info(statusLine, Holo.CYAN)
        if (ServerLink.lastError(a).isNotBlank() && online == false) {
            info(ServerLink.lastError(a), Holo.WARN)
        }
        val lastCheck = ServerLink.lastCheckAt(a)
        if (paired && lastCheck > 0) {
            val fmt = java.text.SimpleDateFormat("d.MM HH:mm", java.util.Locale("pl", "PL"))
            info("Ostatnie sprawdzenie: ${fmt.format(java.util.Date(lastCheck))}")
        }
        hb?.notificationsNote?.takeIf { it.isNotBlank() }?.let { info(it) }
        info(
            "Szybki kanał (long-polling), nie push FCM: po sparowaniu polecenia " +
                "z panelu docierają od razu, gdy aplikacja działa (pauza przy braku " +
                "sieci, niskiej baterii i trybie oszczędnym). Fallback bez zmian: " +
                "sprawdzanie co ok. 15 min i przy otwarciu aplikacji oraz Centrum " +
                "serwera; po restarcie telefonu wszystko wraca po pierwszym " +
                "otwarciu Stark HUD."
        )
        row("Diagnostyka / profesjonalizacja", "OTWÓRZ ›") {
            hide()
            a.openDiagnosticsPanel()
        }
        if (paired) {
            row("Szybki kanał poleceń", ServerFastChannel.statusLabel(a)) {
                hide()
                a.openDiagnosticsPanel()
            }
        }
        if (paired) {
            row("Odśwież teraz", "HEARTBEAT ›") { refreshFromServer() }
            row(
                "Powiadomienia z serwera",
                if (ServerLink.notificationsEnabled(a)) "WŁ." else "WYŁ."
            ) {
                ServerLink.setNotificationsEnabled(a, !ServerLink.notificationsEnabled(a))
                refresh()
            }
            info("Kanał powiadomień Androida: „Serwer Stark” (nowy build, padnięty build, niedostępność serwera, mało dysku, polecenia z panelu).")
            val (notifGranted, _) = a.permissionStatus("post_notifications")
            if (!notifGranted) {
                row("Zgoda na powiadomienia aplikacji", "NADAJ ›") {
                    a.permissionAction("post_notifications")
                }
                info("Bez zgody Androida powiadomienia z serwera nie pokażą się na telefonie.")
            }
        }

        automationsSection()

        if (!paired) {
            section("PAROWANIE")
            info(
                "Parowanie jest dobrowolne. Bez niego aktualizacje działają jak dotąd, " +
                    "a telefon niczego okresowo nie wysyła. Kod wygenerujesz w panelu " +
                    "Stark Control → Urządzenia."
            )
            val codeInput = EditText(a).apply {
                setText(pairingCode)
                hint = "Kod parowania z panelu"
                setTextColor(Holo.WHITE)
                setHintTextColor(Holo.LINE)
                typeface = Fonts.mono
                isSingleLine = true
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
                background = Holo.frame(a, 0x0C)
                setPadding(a.dp(14), a.dp(12), a.dp(14), a.dp(12))
            }
            list.addView(
                codeInput,
                LinearLayout.LayoutParams(Holo.MATCH, Holo.WRAP).apply { bottomMargin = a.dp(6) }
            )
            row("PARUJ", "POŁĄCZ ›") {
                val code = codeInput.text.toString()
                pairingCode = code
                runAsync("Paruję z serwerem…") {
                    val fresh = ServerLink.pair(a, code)
                    if (fresh != null) {
                        hb = fresh
                        files = fresh.files
                    }
                    "Sparowano z serwerem Stark Control, sir. Powiadomienia okresowe są włączone."
                }
            }
            info("Telefon wyśle tylko nazwę i model urządzenia, wersję Stark HUD, poziom baterii, status aktualizacji i losowy ID instalacji (UUID generowany przez aplikację, serwer trzyma tylko jego hash — ponowne parowanie nie tworzy duplikatu). Bez IMEI, numerów seryjnych i lokalizacji.")
            channelSection()
            return
        }

        monitoringSection()
        buildSection()
        filesSection()
        syncSection()
        channelSection()
        releasesSection()
        eventsSection()

        section("URZĄDZENIE")
        info("Id urządzenia: ${ServerLink.deviceId(a).take(24)} · ${ServerLink.deviceName()} · ${ServerLink.hudVersion(a)}")
        info("ID instalacji (skrót): ${InstallId.shortLabel(a)} · ostatni heartbeat: " +
            if (ServerLink.lastHeartbeatOkAt(a) > 0) {
                java.text.SimpleDateFormat("d.MM HH:mm", java.util.Locale("pl", "PL"))
                    .format(java.util.Date(ServerLink.lastHeartbeatOkAt(a)))
            } else "—")
        row("Odłącz urządzenie", "USUŃ TOKEN ›") {
            confirm(
                "Odłączyć urządzenie?",
                "Token zostanie usunięty z telefonu i okresowe sprawdzanie przestanie działać. " +
                    "Urządzenie możesz też usunąć w panelu Stark Control. Ponowne połączenie wymaga nowego kodu parowania.",
                "Odłącz"
            ) {
                ServerLink.unpair(a)
                hb = null
                files = emptyList()
                a.say("Odłączono od serwera, sir. Token usunięty z telefonu.")
                refresh()
            }
        }
    }

    // Wejście do ekranu Automatyzacje Jarvisa z Centrum serwera oraz
    // podgląd reguł przysłanych przez serwer (jeśli je udostępnia).
    private fun automationsSection() {
        section("AUTOMATYZACJE JARVISA")
        row("Automatyzacje Jarvisa", "${a.activeRules()} aktywnych ›") {
            hide()
            a.openAutomationsPanel()
        }
        val serverRules = if (ServerLink.isPaired(a)) {
            hb?.automations ?: ServerLink.lastServerAutomations(a)
        } else {
            emptyList()
        }
        if (!ServerLink.isPaired(a)) {
            info(
                "Reguły telefonu (poranny briefing, przypomnienie o kopii, " +
                    "niska bateria) działają bez parowania. Po sparowaniu dojdą " +
                    "polecenia i alerty z serwera."
            )
        } else if (serverRules.isEmpty()) {
            info(
                "Serwer nie przysłał listy reguł automatyzacji — działają reguły " +
                    "telefonu z ekranu Automatyzacje Jarvisa. Polecenia automatyzacji " +
                    "z panelu (poranny briefing, wieczorne przypomnienie o kopii, " +
                    "alerty serwera/buildów) telefon obsługuje przy okresowym sprawdzeniu."
            )
        } else {
            for (rule in serverRules.take(10)) {
                row(rule.name, if (rule.enabled) "WŁ." else "WYŁ.") {
                    hide()
                    a.openAutomationsPanel()
                }
            }
            info("Reguły serwerowe włączasz i wyłączasz w panelu Stark Control.")
        }
    }

    private fun monitoringSection() {
        section("SERWER (VPS)")
        val mon = hb?.monitoring
        if (mon == null) {
            info(
                if (hb == null) "Brak danych — użyj „Odśwież teraz”."
                else "Serwer nie przysłał danych monitoringu."
            )
            return
        }
        row("CPU", ServerLinkLogic.percentLabel(mon.cpuPercent)) {}
        row(
            "RAM",
            "${ServerLinkLogic.bytesLabel(mon.ramUsed)} / ${ServerLinkLogic.bytesLabel(mon.ramTotal)} · ${ServerLinkLogic.percentLabel(mon.ramPercent)}"
        ) {}
        row(
            "Dysk",
            "${ServerLinkLogic.bytesLabel(mon.diskUsed)} / ${ServerLinkLogic.bytesLabel(mon.diskTotal)} · ${ServerLinkLogic.percentLabel(mon.diskPercent)}"
        ) {}
        row("Uptime", ServerLinkLogic.uptimeLabel(mon.uptimeSeconds)) {}
        if (mon.load.isNotBlank()) row("Load", mon.load) {}
        if (mon.cert.isNotBlank()) row("Certyfikat", mon.cert) {}
        if (mon.vpsExpiresAt.isNotBlank() || mon.vpsDaysLeft != null) {
            row(
                "VPS ważny do",
                fmtTs(mon.vpsExpiresAt) + (mon.vpsDaysLeft?.let { " · $it dni" } ?: "")
            ) {}
        }
        if (mon.services.isNotEmpty()) {
            info("Usługi: " + mon.services.joinToString(" · ") { "${it.name}: ${it.state}" })
        }
        val alerts = hb?.allAlerts().orEmpty()
        if (alerts.isNotEmpty()) {
            for (alert in alerts) {
                info(
                    "⚠ ${alert.messagePl.ifBlank { alert.code }}",
                    if (alert.level.lowercase() in setOf("error", "critical")) Holo.WARN else Holo.AMBER
                )
            }
        }
    }

    private fun buildSection() {
        section("BUILD I BACKUP SERWERA")
        val build = hb?.build
        row("Bieżący build", ServerLinkLogic.buildLabel(build?.current)) {}
        row("Ostatni build", ServerLinkLogic.buildLabel(build?.last)) {}
        val queue = build?.queuePending
        if (queue != null || !build?.queueItems.isNullOrEmpty()) {
            info(
                "Kolejka buildów: ${queue ?: build?.queueItems?.size ?: 0}" +
                    (build?.queueItems?.takeIf { it.isNotEmpty() }
                        ?.joinToString("\n", prefix = "\n") { "· $it" } ?: "")
            )
        }
        row("Zbuduj aktualizację", "START ›") { confirmBuild() }
        row("Backup serwera", "START ›") { confirmServerBackup() }
        row("Zweryfikuj backup", "SPRAWDŹ ›") {
            confirm(
                "Zweryfikować backup serwera?",
                "Serwer sprawdzi integralność ostatniego backupu. Nic nie zostanie nadpisane.",
                "Zweryfikuj"
            ) {
                runAsync("Zlecam weryfikację backupu…") {
                    ServerLink.action(a, "backup_verify")
                }
            }
        }
    }

    fun confirmBuild() {
        if (!ServerLink.isPaired(a)) {
            a.say("Najpierw sparuj telefon z serwerem w Centrum serwera, sir.")
            return
        }
        confirm(
            "Zbudować aktualizację?",
            "Stark Build zbuduje nowy Stark HUD z gałęzi main i opublikuje go w kanale stable, " +
                "jeśli testy przejdą. Telefon zaproponuje instalację po kolejnym sprawdzeniu.",
            "Zbuduj"
        ) {
            runAsync("Zlecam build na serwerze…") { ServerLink.action(a, "build") }
        }
    }

    fun confirmServerBackup() {
        if (!ServerLink.isPaired(a)) {
            a.say("Najpierw sparuj telefon z serwerem w Centrum serwera, sir.")
            return
        }
        confirm(
            "Zrobić backup serwera?",
            "Serwer wykona kopię zapasową konfiguracji Stark Control. To backup serwera, " +
                "nie kopia ustawień telefonu (ta jest pod komendą „kopia”).",
            "Zrób backup"
        ) {
            runAsync("Zlecam backup serwera…") { ServerLink.action(a, "backup") }
        }
    }

    private fun filesSection() {
        section("PLIKI SERWERA")
        row("Odśwież listę plików", "POBIERZ LISTĘ ›") {
            runAsync("Pobieram listę plików…") {
                files = ServerLink.listFiles(a)
                "Na serwerze jest ${files.size} plików, sir."
            }
        }
        if (files.isEmpty()) {
            info("Brak plików na liście. Odśwież listę albo wyślij pierwszy plik z telefonu.")
        }
        for (file in files.take(30)) {
            row(file.name, ServerLinkLogic.bytesLabel(file.size)) {
                confirm(
                    "Pobrać plik z serwera?",
                    "${file.name}\nRozmiar: ${ServerLinkLogic.bytesLabel(file.size)}" +
                        (if (file.createdAt.isNotBlank()) "\nUtworzony: ${fmtTs(file.createdAt)}" else "") +
                        "\nZapiszę do Pobranych i zweryfikuję sumę SHA256, jeśli serwer ją podał.",
                    "Pobierz"
                ) {
                    runAsync("Pobieram ${file.name}…") {
                        val where = ServerLink.downloadFile(a, file)
                        "Pobrano ${file.name} do: $where, sir."
                    }
                }
            }
        }
        row("Wyślij plik na serwer", "WYBIERZ ›") { pickUpload() }
        info("Limit wysyłki: 100 MB. Plik wybierasz systemowym pickerem; nic nie wysyła się bez potwierdzenia rozmiaru.")
    }

    private fun pickUpload() {
        a.pickServerFile { uri ->
            if (uri == null) return@pickServerFile
            val (name, size) = queryFile(uri)
            if (size > ServerLink.MAX_UPLOAD_BYTES) {
                a.say(
                    "Ten plik ma ${ServerLinkLogic.bytesLabel(size)}, a limit wysyłki to 100 MB, sir."
                )
                return@pickServerFile
            }
            confirm(
                "Wysłać plik na serwer?",
                "$name\nRozmiar: ${ServerLinkLogic.bytesLabel(size)}\nPlik trafi do Stark Control na Twoim VPS.",
                "Wyślij"
            ) {
                runAsync("Wysyłam $name…") { ServerLink.uploadFile(a, uri, name, size) }
            }
        }
    }

    private fun queryFile(uri: Uri): Pair<String, Long> {
        var name = "plik-z-telefonu"
        var size = -1L
        try {
            a.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIdx >= 0) cursor.getString(nameIdx)?.let { name = it }
                    if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) size = cursor.getLong(sizeIdx)
                }
            }
        } catch (_: Exception) {
        }
        return name to size
    }

    private fun syncSection() {
        section("SYNCHRONIZACJA KOPII USTAWIEŃ")
        val meta = hb?.sync
        val knownRevision = ServerLink.syncRevision(a)
        row(
            "Kopia na serwerze",
            if (hb == null) "—" else if (meta == null) "BRAK" else "rewizja ${meta.revision}"
        ) {}
        if (meta != null) {
            info(
                "Zaktualizowana: ${fmtTs(meta.updatedAt)} · urządzenie: ${meta.deviceId.take(16)} · " +
                    "rozmiar: ${ServerLinkLogic.bytesLabel(meta.size)}" +
                    if (knownRevision > 0 && knownRevision != meta.revision)
                        "\nTen telefon ostatnio widział rewizję $knownRevision."
                    else ""
            )
        }
        info(
            "Kopia jest szyfrowana Twoim hasłem (PBKDF2 + AES-GCM) jeszcze na telefonie; " +
                "serwer widzi tylko szyfrogram. Hasło nie jest zapisywane — podajesz je przy " +
                "każdej wysyłce i pobraniu. Kopia zawiera ustawienia i pamięć Jarvisa, " +
                "ale nigdy klucza Gemini ani tokenu serwera."
        )
        row("Wyślij kopię na serwer", "HASŁO ›") { uploadSync() }
        row("Pobierz kopię z serwera", "HASŁO ›") { downloadSync() }
    }

    private fun uploadSync() {
        askPassword("Hasło kopii (min. 8 znaków)", "Hasło kopii ustawień") { password ->
            if (password.size < 8) {
                password.fill('\u0000')
                a.say("Hasło kopii musi mieć co najmniej 8 znaków, sir.")
                return@askPassword
            }
            askPassword("Powtórz hasło kopii", "To samo hasło jeszcze raz") { again ->
                val same = password.contentEquals(again)
                again.fill('\u0000')
                if (!same) {
                    password.fill('\u0000')
                    a.say("Hasła się różnią. Wysyłka anulowana, sir.")
                    return@askPassword
                }
                runAsync("Szyfruję i wysyłam kopię…") {
                    try {
                        val ciphertext = ServerSync.encryptSettings(a.prefs.exportJson(), password)
                        val meta = ServerLink.pushSync(a, ServerLink.syncRevision(a), ciphertext)
                        "Zaszyfrowana kopia ustawień jest na serwerze (rewizja ${meta?.revision ?: "?"}), sir."
                    } finally {
                        password.fill('\u0000')
                    }
                }
            }
        }
    }

    private fun downloadSync() {
        askPassword("Hasło kopii z serwera", "Hasło, którym kopia była szyfrowana") { password ->
            if (password.isEmpty()) {
                a.say("Podaj hasło kopii, sir.")
                return@askPassword
            }
            // Najpierw pobierz i odszyfruj w tle (walidacja hasła), dopiero
            // potem pytaj o import — nic nie nadpisujemy bez potwierdzenia.
            if (busy) {
                password.fill('\u0000')
                a.say("Poprzednia operacja na serwerze jeszcze trwa, sir.")
                return@askPassword
            }
            busy = true
            statusLine = "Pobieram kopię z serwera…"
            refresh()
            Thread {
                var plain: String? = null
                var meta: ServerLinkLogic.SyncMeta? = null
                var error = ""
                try {
                    val payload = ServerLink.fetchSync(a)
                    meta = payload.meta
                    if (meta == null || payload.ciphertextBase64.isBlank()) {
                        error = "Na serwerze nie ma jeszcze kopii ustawień, sir."
                    } else {
                        plain = ServerSync.decryptSettings(payload.ciphertextBase64, password)
                    }
                } catch (e: Exception) {
                    error = "Nie udało się pobrać kopii: " +
                        (e.message?.take(240) ?: "złe hasło albo uszkodzona kopia")
                } finally {
                    password.fill('\u0000')
                }
                a.runOnUiThread {
                    busy = false
                    statusLine = ""
                    val json = plain
                    val m = meta
                    if (error.isNotBlank() || json == null || m == null) {
                        a.say(error.ifBlank { "Nie udało się pobrać kopii, sir." })
                        refresh()
                        return@runOnUiThread
                    }
                    confirm(
                        "Wczytać kopię z serwera?",
                        "Rewizja ${m.revision} z ${fmtTs(m.updatedAt)} (urządzenie ${m.deviceId.take(16)}). " +
                            "Bieżące ustawienia najpierw zapiszę jako lokalną kopię bezpieczeństwa. " +
                            "Klucz Gemini i token serwera nie są częścią kopii i pozostaną bez zmian.",
                        "Wczytaj kopię"
                    ) {
                        SettingsBackup.create(a, a.prefs)
                        a.prefs.importJson(json)
                        ServerLink.setSyncRevision(a, m.revision)
                        Journal.add(a, "JARVIS", "Wczytano kopię ustawień z serwera (rewizja ${m.revision}).")
                        a.say("Kopia ustawień z serwera wczytana, sir. Część ustawień zadziała po ponownym otwarciu paneli.")
                        refresh()
                    }
                    refresh()
                }
            }.start()
        }
    }

    private fun channelSection() {
        section("KANAŁ AKTUALIZACJI")
        val channel = ServerLink.channel(a)
        row("Kanał Stark HUD", channel.uppercase() + " ›") {
            val next = if (channel == ServerLinkLogic.CHANNEL_BETA) {
                ServerLinkLogic.CHANNEL_STABLE
            } else {
                ServerLinkLogic.CHANNEL_BETA
            }
            ServerLink.setChannel(a, next)
            a.say(
                if (next == ServerLinkLogic.CHANNEL_BETA)
                    "Kanał beta włączony, sir. Sprawdzam aktualizacje z kanału beta."
                else
                    "Wracam do kanału stable, sir. Sprawdzam aktualizacje."
            )
            refresh()
            a.checkUpdatesPublic()
        }
        info(
            "Stable to dotychczasowy kanał i domyślny wybór. Beta pobiera manifest " +
                "beta z Twojego serwera; gdy go nie ma, aplikacja zgłosi błąd zamiast " +
                "po cichu instalować wersję stable albo z GitHuba."
        )
    }

    private fun releasesSection() {
        section("HISTORIA WERSJI")
        val releases = hb?.releases.orEmpty()
            .sortedWith(compareByDescending<ServerLinkLogic.ReleaseInfo> { it.buildNumber ?: 0 })
        if (releases.isEmpty()) {
            info("Brak danych o wydaniach — odśwież połączenie z serwerem.")
            return
        }
        val latestByChannel = releases.filter { it.published }
            .groupBy { it.channel }
            .mapValues { (_, list) -> list.mapNotNull { it.buildNumber }.maxOrNull() }
        for (release in releases.take(15)) {
            val label = buildString {
                append(release.version.ifBlank { "build-${release.buildNumber ?: "?"}" })
                append(" · ").append(release.channel)
                if (!release.published) append(" · nieopublikowana")
            }
            row(label, ServerLinkLogic.bytesLabel(release.size)) {}
            val detail = listOf(
                fmtTs(release.publishedAt),
                if (release.downloads > 0) "pobrań: ${release.downloads}" else "",
                release.notes
            ).filter { it.isNotBlank() && it != "—" }.joinToString(" · ")
            if (detail.isNotBlank()) info(detail)
            val isLatest = release.published &&
                latestByChannel[release.channel] == release.buildNumber
            if (release.published && !isLatest && release.id.isNotBlank()) {
                row("Cofnij kanał ${release.channel} do ${release.version}", "ROLLBACK ›") {
                    confirm(
                        "Cofnąć wydanie kanału ${release.channel}?",
                        "Serwer opublikuje ${release.version} jako bieżącą wersję kanału ${release.channel}. " +
                            "Uwaga: Android zwykle odmawia instalacji starszego versionCode na nowszy, " +
                            "więc telefon z nowszym buildem może nie przyjąć cofniętej wersji jako aktualizacji — " +
                            "rollback pomaga głównie urządzeniom, które jeszcze nie zaktualizowały się " +
                            "albo po ręcznej reinstalacji.",
                        "Cofnij wydanie"
                    ) {
                        runAsync("Zlecam rollback na serwerze…") {
                            ServerLink.action(a, "rollback", release.id)
                        }
                    }
                }
            }
        }
    }

    private fun eventsSection() {
        section("DZIENNIK ZDARZEŃ SERWERA")
        val events = hb?.events.orEmpty()
        if (events.isEmpty()) {
            info("Brak zdarzeń z serwera.")
            return
        }
        for (event in events.takeLast(15).reversed()) {
            info("${fmtTs(event.ts)} · ${event.kind}${if (event.detail.isNotBlank()) " — ${event.detail}" else ""}")
        }
    }
}
