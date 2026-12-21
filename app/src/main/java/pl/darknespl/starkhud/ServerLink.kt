package pl.darknespl.starkhud

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest

// Klient połączenia Stark HUD z własnym serwerem Stark Control.
//
// Parowanie jest dobrowolne: bez kodu z panelu aplikacja zachowuje się jak
// dotąd (aktualizacje z manifestu stable, brak okresowego sprawdzania).
// Token urządzenia trzymamy zaszyfrowany kluczem Android Keystore
// (SecureKey) w OSOBNYM pliku preferencji "stark_server", dzięki czemu
// nigdy nie trafia do eksportu/kopii ustawień (Prefs.exportJson czyta tylko
// plik "stark"). Adres serwera bierzemy z Updater.SERVER — jedno źródło.
//
// Wszystkie metody sieciowe są blokujące: wołaj je z wątku tła.
object ServerLink {

    private const val PREFS = "stark_server"
    const val MAX_UPLOAD_BYTES = 100L * 1024 * 1024

    class ServerException(val httpCode: Int, message: String) : Exception(message)

    class SyncConflict(val currentRevision: Long?) :
        Exception("Kopia na serwerze zmieniła się w międzyczasie (rewizja ${currentRevision ?: "?"}).")

    private val heartbeatLock = Any()

    private fun prefs(ctx: Context) =
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    // ---------- stan lokalny ----------

    fun isPaired(ctx: Context): Boolean =
        prefs(ctx).getString("device_id", "").orEmpty().isNotBlank() && token(ctx).isNotBlank()

    fun deviceId(ctx: Context): String = prefs(ctx).getString("device_id", "").orEmpty()

    private fun token(ctx: Context): String =
        SecureKey.decrypt(prefs(ctx).getString("token_enc", "").orEmpty())

    // Kanał aktualizacji wybrany przez użytkownika; domyślnie stable jak dotąd.
    fun channel(ctx: Context): String =
        ServerLinkLogic.normalizeChannel(prefs(ctx).getString("channel", null))

    fun setChannel(ctx: Context, channel: String) {
        prefs(ctx).edit()
            .putString("channel", ServerLinkLogic.normalizeChannel(channel))
            .apply()
    }

    // Powiadomienia okresowe: domyślnie włączone, ale działają dopiero po sparowaniu.
    fun notificationsEnabled(ctx: Context): Boolean =
        prefs(ctx).getBoolean("notif_enabled", true)

    fun setNotificationsEnabled(ctx: Context, enabled: Boolean) {
        prefs(ctx).edit().putBoolean("notif_enabled", enabled).apply()
    }

    fun lastEventId(ctx: Context): String = prefs(ctx).getString("last_event_id", "").orEmpty()

    fun syncRevision(ctx: Context): Long = prefs(ctx).getLong("sync_revision", 0L)

    fun setSyncRevision(ctx: Context, revision: Long) {
        prefs(ctx).edit().putLong("sync_revision", revision).apply()
    }

    fun lastCheckAt(ctx: Context): Long = prefs(ctx).getLong("last_check_at", 0L)

    fun lastSummary(ctx: Context): String = prefs(ctx).getString("last_summary", "").orEmpty()

    fun lastBuildSummary(ctx: Context): String =
        prefs(ctx).getString("last_build_summary", "").orEmpty()

    fun lastError(ctx: Context): String = prefs(ctx).getString("last_error", "").orEmpty()

    // Ostatni udany heartbeat (lastCheckAt zmienia się też przy błędach).
    fun lastHeartbeatOkAt(ctx: Context): Long =
        prefs(ctx).getLong("last_heartbeat_ok_at", 0L)

    fun handledCommandCount(ctx: Context): Int = handledCommandIds(ctx).size

    fun lastCommandAt(ctx: Context): Long = prefs(ctx).getLong("last_command_at", 0L)

    fun lastCommandError(ctx: Context): String =
        prefs(ctx).getString("last_command_error", "").orEmpty()

    // null = jeszcze nie sprawdzano po sparowaniu.
    fun serverOnline(ctx: Context): Boolean? {
        val p = prefs(ctx)
        return if (p.contains("online")) p.getBoolean("online", false) else null
    }

    fun pollIntervalSeconds(ctx: Context): Long =
        prefs(ctx).getLong("poll_interval_sec", 900L).coerceIn(900L, 3600L)

    // Krótki status do wiersza w Ustawieniach i kafelka panelu.
    fun statusLabel(ctx: Context): String = when {
        !isPaired(ctx) -> "NIE SPAROWANY ›"
        serverOnline(ctx) == true -> "SPAROWANY · ONLINE ›"
        serverOnline(ctx) == false -> "SPAROWANY · OFFLINE ›"
        else -> "SPAROWANY ›"
    }

    // ---------- dane urządzenia (bez IMEI/seriali/lokalizacji) ----------

    fun deviceName(): String =
        listOf(Build.MANUFACTURER, Build.MODEL)
            .filter { !it.isNullOrBlank() }
            .joinToString(" ")
            .ifBlank { "Stark HUD" }

    fun hudVersion(ctx: Context): String {
        val name = try {
            ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName.orEmpty()
        } catch (_: Exception) {
            ""
        }
        val build = Updater.currentBuild(ctx)
        return if (name.isBlank()) "build-$build" else "$name (build-$build)"
    }

    fun batteryPercent(ctx: Context): Int {
        return try {
            val intent = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
            if (level >= 0 && scale > 0) (level * 100 / scale).coerceIn(0, 100) else -1
        } catch (_: Exception) {
            -1
        }
    }

    fun updateStatus(ctx: Context): String {
        val p = Prefs(ctx)
        val current = Updater.currentBuild(ctx)
        val result = p.updateResult
        return when {
            result.contains("dostępna wersja #") ->
                "dostępna build-" + result.substringAfter("dostępna wersja #").takeWhile { it.isDigit() }
            result.contains("aktualna wersja") -> "aktualna build-$current"
            p.lastUpdateCheck > 0 && result.isNotBlank() -> result.take(80)
            else -> "build-$current (nie sprawdzano)"
        }
    }

    private fun deviceJson(ctx: Context): JSONObject = JSONObject()
        // Stabilny ID instalacji (losowy UUID spoza kopii ustawień);
        // serwer trzyma tylko hash i po nim rozpoznaje ten sam telefon
        // przy ponownym parowaniu. Bez IMEI/seriali.
        .put("install_id", InstallId.get(ctx))
        .put("name", deviceName())
        .put("model", Build.MODEL.orEmpty())
        .put("hud_version", hudVersion(ctx))
        .put("battery_percent", batteryPercent(ctx))
        .put("update_status", updateStatus(ctx))

    // ---------- HTTP ----------

    private fun request(
        ctx: Context,
        method: String,
        path: String,
        body: JSONObject? = null,
        auth: Boolean = true,
        timeoutMs: Int = 15000
    ): Pair<Int, String> {
        val conn = URL(Updater.SERVER + path).openConnection() as HttpURLConnection
        conn.connectTimeout = timeoutMs
        conn.readTimeout = timeoutMs
        conn.requestMethod = method
        conn.setRequestProperty("Accept", "application/json")
        if (auth) {
            val t = token(ctx)
            if (t.isBlank()) throw ServerException(401, "Urządzenie nie jest sparowane z serwerem.")
            conn.setRequestProperty("Authorization", "Bearer $t")
        }
        try {
            if (body != null) {
                val bytes = body.toString().toByteArray(Charsets.UTF_8)
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                conn.setFixedLengthStreamingMode(bytes.size)
                conn.outputStream.use { it.write(bytes) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            return code to text
        } finally {
            conn.disconnect()
        }
    }

    private fun requireOk(code: Int, text: String, what: String): String {
        if (code in 200..299) return text
        val serverError = ServerLinkLogic.parseError(text)
        val message = when {
            serverError.isNotBlank() -> serverError
            code == 401 -> "Serwer odrzucił token urządzenia. Sparuj telefon ponownie w Centrum serwera."
            code == 403 -> "Serwer odmówił dostępu ($what)."
            code == 404 -> "Serwer nie zna tej funkcji ($what) — może wymaga aktualizacji Stark Control."
            code == 413 -> "Plik jest za duży dla serwera (limit 100 MB)."
            code == 429 -> "Za dużo prób. Odczekaj chwilę i spróbuj ponownie."
            code in 500..599 -> "Błąd serwera Stark Control (HTTP $code) przy: $what."
            else -> "Serwer zwrócił HTTP $code przy: $what."
        }
        throw ServerException(code, message)
    }

    // ---------- parowanie ----------

    // Paruje telefon kodem z panelu Stark Control (Urządzenia). Po sukcesie
    // zapisuje token (Keystore), włącza okresowe sprawdzanie i od razu robi
    // pierwszy heartbeat. Błędy 401/410/429 mają polskie komunikaty.
    fun pair(ctx: Context, code: String): ServerLinkLogic.Heartbeat? {
        val cleanCode = code.trim().replace(" ", "")
        if (cleanCode.isBlank()) throw ServerException(0, "Wpisz kod parowania z panelu Stark Control.")
        val body = deviceJson(ctx).put("code", cleanCode)
        val (http, text) = request(ctx, "POST", "/api/device/pair", body, auth = false)
        if (http !in 200..299) {
            val serverError = ServerLinkLogic.parseError(text)
            throw ServerException(
                http,
                when {
                    serverError.isNotBlank() -> serverError
                    http == 401 -> "Nieprawidłowy kod parowania. Sprawdź kod w panelu Stark Control → Urządzenia."
                    http == 410 -> "Kod parowania wygasł. Wygeneruj nowy w panelu Stark Control → Urządzenia."
                    http == 429 -> "Za dużo prób parowania. Odczekaj chwilę i spróbuj ponownie."
                    else -> "Parowanie nie powiodło się (HTTP $http)."
                }
            )
        }
        val result = ServerLinkLogic.parsePair(text)
            ?: throw ServerException(http, "Serwer nie zwrócił tokenu urządzenia. Spróbuj ponownie.")
        prefs(ctx).edit()
            .putString("device_id", result.deviceId)
            .putString("token_enc", SecureKey.encrypt(result.token))
            .putLong("paired_at", System.currentTimeMillis())
            .putBoolean("notif_enabled", true)
            .remove("online")
            .remove("last_error")
            .apply()
        Journal.add(ctx, "JARVIS", "Sparowano telefon z serwerem Stark Control.")
        ServerPoll.schedule(ctx)
        ServerFastChannel.start(ctx)
        return try {
            heartbeat(ctx)
        } catch (_: Exception) {
            null // parowanie się udało; pierwszy heartbeat może poczekać na sieć
        }
    }

    // Odłącza urządzenie lokalnie: kasuje token i stan, zatrzymuje polling.
    fun unpair(ctx: Context) {
        ServerPoll.cancel(ctx)
        ServerFastChannel.stop()
        // ID instalacji celowo zostaje: ponowne parowanie tego samego
        // telefonu ma trafić w ten sam rekord urządzenia na serwerze.
        prefs(ctx).edit()
            .remove("device_id")
            .remove("token_enc")
            .remove("paired_at")
            .remove("last_event_id")
            .remove("online")
            .remove("last_error")
            .remove("notice_online")
            .remove("notice_build")
            .remove("notice_failed_key")
            .remove("notice_disk")
            .remove("notice_alert_keys")
            .remove("server_automations")
            .remove("handled_commands")
            .apply()
        Journal.add(ctx, "JARVIS", "Odłączono telefon od serwera Stark Control (token usunięty lokalnie).")
    }

    // ---------- heartbeat, powiadomienia, polecenia ----------

    // Wysyła heartbeat, przetwarza powiadomienia i polecenia z panelu
    // (każde z ack), aktualizuje lokalny status. Rzuca ServerException /
    // IOException przy braku połączenia — wtedy też aktualizuje stan
    // offline i ewentualnie wysyła jedno powiadomienie o niedostępności.
    fun heartbeat(ctx: Context): ServerLinkLogic.Heartbeat {
        synchronized(heartbeatLock) {
            val app = ctx.applicationContext
            if (!isPaired(app)) throw ServerException(401, "Urządzenie nie jest sparowane z serwerem.")
            prefs(app).edit().putLong("last_poll_at", System.currentTimeMillis()).apply()
            val body = deviceJson(app).put("last_event_id", lastEventId(app))
            val hb = try {
                val (code, text) = request(app, "POST", "/api/device/heartbeat", body)
                val okText = requireOk(code, text, "heartbeat")
                ServerLinkLogic.parseHeartbeat(okText)
                    ?: throw ServerException(code, "Serwer zwrócił nieprawidłową odpowiedź heartbeat.")
            } catch (e: Exception) {
                onHeartbeatFailure(app, e)
                throw e
            }
            onHeartbeatSuccess(app, hb)
            executeCommands(app, hb)
            return hb
        }
    }

    private fun noticeState(ctx: Context): ServerLinkLogic.NoticeState {
        val p = prefs(ctx)
        return ServerLinkLogic.NoticeState(
            serverOnline = if (p.contains("notice_online")) p.getBoolean("notice_online", false) else null,
            notifiedBuild = p.getInt("notice_build", 0),
            failedBuildKey = p.getString("notice_failed_key", "").orEmpty(),
            diskAlertActive = p.getBoolean("notice_disk", false),
            alertKeys = p.getString("notice_alert_keys", "").orEmpty()
        )
    }

    private fun saveNoticeState(ctx: Context, state: ServerLinkLogic.NoticeState) {
        val e = prefs(ctx).edit()
        if (state.serverOnline == null) e.remove("notice_online")
        else e.putBoolean("notice_online", state.serverOnline)
        e.putInt("notice_build", state.notifiedBuild)
            .putString("notice_failed_key", state.failedBuildKey)
            .putBoolean("notice_disk", state.diskAlertActive)
            .putString("notice_alert_keys", state.alertKeys)
            .apply()
    }

    private fun sendNotices(ctx: Context, notices: List<ServerLinkLogic.Notice>) {
        if (!notificationsEnabled(ctx)) return
        for (notice in notices) {
            ServerPoll.notify(ctx, notice.title, notice.body, notice.kind.ordinal + 100)
        }
    }

    private fun onHeartbeatSuccess(ctx: Context, hb: ServerLinkLogic.Heartbeat) {
        val current = Updater.currentBuild(ctx)
        val snapshot = ServerLinkLogic.NoticeSnapshot(
            online = true,
            latestPublishedBuild = hb.latestPublishedBuild(channel(ctx)),
            currentBuild = current,
            lastBuild = hb.build?.last,
            alerts = hb.allAlerts()
        )
        val (notices, newState) = ServerLinkLogic.decideNotices(noticeState(ctx), snapshot)
        saveNoticeState(ctx, newState)
        sendNotices(ctx, notices)

        val e = prefs(ctx).edit()
            .putBoolean("online", true)
            .putLong("last_heartbeat_ok_at", System.currentTimeMillis())
            .putLong("last_check_at", System.currentTimeMillis())
            .putString("last_summary", ServerLinkLogic.spokenSummary(hb, current, channel(ctx)))
            .putString("last_build_summary", ServerLinkLogic.spokenLastBuild(hb))
            .remove("last_error")
        if (hb.latestEventId.isNotBlank()) e.putString("last_event_id", hb.latestEventId)
        if (hb.pollIntervalSeconds > 0) {
            e.putLong("poll_interval_sec", hb.pollIntervalSeconds.coerceIn(900L, 3600L))
        }
        hb.sync?.let { e.putLong("sync_server_revision", it.revision) }
        // Lista reguł automatyzacji z serwera (jeśli serwer ją udostępnia)
        // do pokazania w ekranie Automatyzacje Jarvisa także offline.
        val automationsJson = org.json.JSONArray()
        for (rule in hb.automations) {
            automationsJson.put(
                JSONObject()
                    .put("id", rule.id)
                    .put("name", rule.name)
                    .put("type", rule.type)
                    .put("enabled", rule.enabled)
                    .put("schedule", rule.schedule)
                    .put("description", rule.description)
                    .put("last_run", rule.lastRun)
                    .put("next_run", rule.nextRun)
            )
        }
        e.putString("server_automations", automationsJson.toString())
        e.apply()
        ServerPoll.schedule(ctx)
    }

    // Ostatnia znana lista reguł automatyzacji z serwera (pusta, gdy serwer
    // jej nie udostępnia albo telefon nie jest sparowany).
    fun lastServerAutomations(ctx: Context): List<ServerLinkLogic.ServerAutomation> {
        val raw = prefs(ctx).getString("server_automations", "").orEmpty()
        if (raw.isBlank()) return emptyList()
        val parsed = JsonMini.parse(raw) as? List<*> ?: return emptyList()
        return ServerLinkLogic.parseAutomations(parsed)
    }

    private fun onHeartbeatFailure(ctx: Context, error: Exception) {
        val authError = error is ServerException && error.httpCode in listOf(401, 403)
        val message = when {
            authError -> "Token odrzucony przez serwer — sparuj telefon ponownie."
            error is ServerException -> error.message.orEmpty()
            else -> "Brak połączenia z serwerem Stark Control."
        }
        prefs(ctx).edit()
            .putBoolean("online", false)
            .putLong("last_check_at", System.currentTimeMillis())
            .putString("last_error", message)
            .apply()
        if (authError) {
            // Jedno powiadomienie o odrzuconym tokenie, bez udawania awarii serwera.
            val state = noticeState(ctx)
            if (state.serverOnline != false && notificationsEnabled(ctx)) {
                ServerPoll.notify(
                    ctx,
                    "Serwer Stark: sparuj ponownie",
                    "Serwer odrzucił token tego telefonu, sir. Otwórz Centrum serwera i sparuj urządzenie nowym kodem z panelu.",
                    190
                )
            }
            saveNoticeState(ctx, ServerLinkLogic.NoticeState(false, state.notifiedBuild, state.failedBuildKey, state.diskAlertActive, state.alertKeys))
            return
        }
        val snapshot = ServerLinkLogic.NoticeSnapshot(
            online = false,
            latestPublishedBuild = null,
            currentBuild = Updater.currentBuild(ctx),
            lastBuild = null,
            alerts = emptyList()
        )
        val (notices, newState) = ServerLinkLogic.decideNotices(noticeState(ctx), snapshot)
        saveNoticeState(ctx, newState)
        sendNotices(ctx, notices)
    }

    private fun handledCommandIds(ctx: Context): MutableList<String> =
        prefs(ctx).getString("handled_commands", "").orEmpty()
            .split(",").filter { it.isNotBlank() }.toMutableList()

    private fun rememberCommand(ctx: Context, id: String) {
        val ids = handledCommandIds(ctx)
        if (id !in ids) ids.add(id)
        prefs(ctx).edit()
            .putString("handled_commands", ids.takeLast(50).joinToString(","))
            .apply()
    }

    private fun ack(ctx: Context, commandId: String, status: String, detail: String) {
        try {
            val body = JSONObject().put("status", status).put("detail", detail.take(500))
            request(ctx, "POST", "/api/device/commands/${urlEncode(commandId)}/ack", body)
        } catch (_: Exception) {
            // Ack może się nie udać przy słabej sieci; polecenie jest już
            // zapamiętane lokalnie, więc nie wykona się drugi raz.
        }
    }

    fun journal(ctx: Context, kind: String, detail: String) {
        Journal.add(ctx, "JARVIS", "Serwer: $detail")
        try {
            val body = JSONObject().put("kind", kind).put("detail", detail.take(500))
            request(ctx, "POST", "/api/device/journal", body)
        } catch (_: Exception) {
            // Dziennik na serwerze jest dodatkiem; lokalny wpis już jest.
        }
    }

    private fun executeCommands(ctx: Context, hb: ServerLinkLogic.Heartbeat) =
        executeCommandList(ctx, hb.commands)

    // Polecenia z szybkiego kanału (long-polling) idą dokładnie tą samą
    // ścieżką co z heartbeat: deduplikacja po id, ack i dziennik.
    fun executeFastCommands(
        ctx: Context,
        commands: List<ServerLinkLogic.ServerCommand>
    ) = executeCommandList(ctx.applicationContext, commands)

    private fun executeCommandList(
        ctx: Context,
        commands: List<ServerLinkLogic.ServerCommand>
    ) {
        // Ten sam zamek co heartbeat: polecenie z kanału i z heartbeat
        // nie wykonają się równolegle ani dwa razy.
        synchronized(heartbeatLock) {
        val filtered = ProfessionalLogic.filterCommands(commands, handledCommandIds(ctx))
        for (command in filtered.alreadyHandled) {
            ack(ctx, command.id, "done", "Polecenie już wykonane wcześniej na telefonie.")
        }
        for (command in filtered.toExecute) {
            prefs(ctx).edit()
                .putLong("last_command_at", System.currentTimeMillis())
                .apply()
            var status = "done"
            var detail = ""
            try {
                when (ServerLinkLogic.classifyCommand(command.type)) {
                    ServerLinkLogic.CommandKind.NOTIFY -> {
                        val text = command.message.ifBlank { "Wiadomość z panelu Stark Control." }
                        // Powiadomienia automatyzacji serwera (briefing,
                        // przypomnienie o kopii, alerty, buildy) respektują
                        // przełącznik powiadomień z serwera i otwierają
                        // właściwy panel; ręczna wiadomość z panelu działa
                        // jak dotąd.
                        if (ServerLinkLogic.isAutomationNotify(text) &&
                            !notificationsEnabled(ctx)
                        ) {
                            detail = "Pominięto: powiadomienia z serwera są wyłączone w Centrum serwera."
                        } else {
                            val (title, panel) = ServerLinkLogic.notifyPresentation(text)
                            ServerPoll.notify(
                                ctx, title, text,
                                200 + (command.id.hashCode() and 0x3FF), panel = panel
                            )
                            detail = "Pokazano powiadomienie na telefonie."
                        }
                    }
                    ServerLinkLogic.CommandKind.CHECK_UPDATE -> {
                        val release = Updater.check(channel(ctx))
                        val current = Updater.currentBuild(ctx)
                        val latest = release.build
                        detail = when {
                            latest == null -> "Nie udało się odczytać wersji z kanału ${channel(ctx)}."
                            latest > current -> "Dostępna aktualizacja build-$latest (masz build-$current, kanał ${channel(ctx)})."
                            latest == current -> "Masz aktualną wersję build-$current (kanał ${channel(ctx)})."
                            else -> "Kanał ${channel(ctx)} ma build-$latest, telefon ma nowszy build-$current."
                        }
                        ServerPoll.notify(ctx, "Sprawdzenie aktualizacji", detail, 1400 + (command.id.hashCode() and 0xFF))
                    }
                    ServerLinkLogic.CommandKind.BACKUP_SETTINGS -> {
                        // Hasła kopii nigdy nie przechowujemy, więc panel nie
                        // może sam wywołać wysyłki: prosimy użytkownika.
                        ServerPoll.notify(
                            ctx,
                            "Panel prosi o kopię ustawień",
                            "Otwórz Centrum serwera i wyślij zaszyfrowaną kopię ustawień, podając hasło kopii, sir.",
                            1700 + (command.id.hashCode() and 0xFF)
                        )
                        detail = "Oczekuje na hasło użytkownika w Centrum serwera (hasło nie jest przechowywane na telefonie)."
                    }
                    ServerLinkLogic.CommandKind.MORNING_BRIEFING -> {
                        // Poranny briefing z automatyzacji serwera: treść z
                        // polecenia (jeśli jest) plus lokalne dane telefonu.
                        // Powiadomienia z serwera są domyślnie włączone;
                        // wyłączony przełącznik w Centrum serwera je wstrzymuje.
                        if (!notificationsEnabled(ctx)) {
                            detail = "Pominięto: powiadomienia z serwera są wyłączone w Centrum serwera."
                        } else {
                            val body = JarvisAutomations.briefingBody(ctx, command.message)
                            ServerPoll.notify(
                                ctx, "Poranny briefing Jarvisa", body,
                                JarvisAutomations.NOTIF_MORNING, panel = "automations"
                            )
                            detail = "Pokazano poranny briefing na telefonie."
                        }
                    }
                    ServerLinkLogic.CommandKind.BACKUP_REMINDER -> {
                        // Wieczorne przypomnienie o kopii ustawień. Hasła
                        // kopii nigdy nie przechowujemy, więc automatyzacja
                        // tylko przypomina; wysyłka wymaga hasła użytkownika
                        // w Centrum serwera.
                        if (!notificationsEnabled(ctx)) {
                            detail = "Pominięto: powiadomienia z serwera są wyłączone w Centrum serwera."
                        } else {
                            val body = JarvisAutomations.backupReminderBody(ctx, command.message)
                            ServerPoll.notify(
                                ctx, "Kopia ustawień — przypomnienie Jarvisa", body,
                                JarvisAutomations.NOTIF_EVENING, panel = "server"
                            )
                            detail = "Pokazano przypomnienie o kopii; wysyłka wymaga hasła użytkownika w Centrum serwera (hasło nie jest przechowywane)."
                        }
                    }
                    ServerLinkLogic.CommandKind.SERVER_ALERT -> {
                        // Alert serwera/buildu z automatyzacji jako
                        // powiadomienie HUD; klik otwiera Centrum serwera.
                        if (!notificationsEnabled(ctx)) {
                            detail = "Pominięto: powiadomienia z serwera są wyłączone w Centrum serwera."
                        } else {
                            val text = command.message.ifBlank {
                                "Alert z serwera Stark Control, sir. Szczegóły w Centrum serwera."
                            }
                            ServerPoll.notify(
                                ctx, "Alert serwera Stark", text,
                                1800 + (command.id.hashCode() and 0xFF), panel = "server"
                            )
                            detail = "Pokazano alert serwera na telefonie."
                        }
                    }
                    ServerLinkLogic.CommandKind.STATUS -> {
                        detail = "Stark HUD ${hudVersion(ctx)}, bateria ${batteryPercent(ctx)}%, " +
                            "kanał ${channel(ctx)}, status aktualizacji: ${updateStatus(ctx)}."
                    }
                    ServerLinkLogic.CommandKind.UNKNOWN -> {
                        status = "failed"
                        detail = "Nieznany typ polecenia: ${command.type}"
                    }
                }
            } catch (e: Exception) {
                status = "failed"
                detail = e.message?.take(300) ?: "Błąd wykonania polecenia ${command.type}."
            }
            if (status == "failed") {
                prefs(ctx).edit()
                    .putString("last_command_error", "${command.type}: $detail".take(300))
                    .apply()
            }
            rememberCommand(ctx, command.id)
            ack(ctx, command.id, status, detail)
            journal(ctx, "command_${command.type}", "Polecenie ${command.type}: $status — $detail")
        }
        }
    }

    // Szybki kanał poleceń: long-polling do timeoutSeconds na serwerze.
    // Zwraca polecenia (może być pusta lista po timeoutcie). Starszy
    // serwer bez endpointu zwraca HTTP 404 i kanał pauzuje z fallbackiem
    // do okresowego heartbeat. Wołaj tylko z wątku tła.
    fun waitForCommands(
        ctx: Context,
        timeoutSeconds: Int
    ): List<ServerLinkLogic.ServerCommand> {
        val app = ctx.applicationContext
        if (!isPaired(app)) throw ServerException(401, "Urządzenie nie jest sparowane z serwerem.")
        val timeout = timeoutSeconds.coerceIn(1, 60)
        val (code, text) = request(
            app,
            "GET",
            "/api/device/commands/wait?timeout=$timeout",
            timeoutMs = (timeout + 10) * 1000
        )
        val okText = requireOk(code, text, "szybki kanał poleceń")
        if (okText.isBlank()) return emptyList()
        return ServerLinkLogic.parseCommandsJson(okText)
    }

    // Okresowe sprawdzenie przy otwarciu aplikacji (z ograniczeniem, żeby
    // onResume nie spamował serwera). Alarm co ok. 15 min ustawia ServerPoll.
    fun maybePollOnOpen(ctx: Context) {
        val app = ctx.applicationContext
        if (!isPaired(app)) return
        ServerPoll.schedule(app)
        ServerFastChannel.start(app)
        val last = prefs(app).getLong("last_poll_at", 0L)
        if (System.currentTimeMillis() - last < 60_000L) return
        Thread {
            try {
                heartbeat(app)
            } catch (_: Exception) {
            }
        }.start()
    }

    // ---------- akcje na serwerze ----------

    // Akcje wymagające potwierdzenia w UI: build / backup / backup_verify / rollback.
    fun action(ctx: Context, action: String, releaseId: String? = null): String {
        val body = JSONObject().put("action", action).put("confirm", true)
        if (!releaseId.isNullOrBlank()) body.put("release_id", releaseId)
        val (code, text) = request(ctx, "POST", "/api/device/actions", body, timeoutMs = 30000)
        requireOk(code, text, "akcja $action")
        val root = JsonMini.parseObject(text)
        val message = root?.let {
            listOf(it.str("message"), it.str("detail"), it.str("status"))
                .firstOrNull { s -> s.isNotBlank() }
        }
        val label = when (action) {
            "build" -> "Budowanie aktualizacji zlecone na serwerze, sir."
            "backup" -> "Backup serwera zlecony, sir."
            "backup_verify" -> "Weryfikacja backupu zlecona, sir."
            "rollback" -> "Rollback wydania zlecony na serwerze, sir."
            else -> "Akcja $action zlecona, sir."
        }
        val result = message?.takeIf { it.isNotBlank() } ?: label
        journal(ctx, "action_$action", result)
        return result
    }

    // ---------- pliki ----------

    fun listFiles(ctx: Context): List<ServerLinkLogic.ServerFile> {
        val (code, text) = request(ctx, "GET", "/api/device/files")
        return ServerLinkLogic.parseFiles(requireOk(code, text, "lista plików"))
    }

    // Pobiera plik z serwera do Pobranych (MediaStore, Android 10+) albo do
    // dokumentów aplikacji (starsze wersje). Weryfikuje rozmiar i SHA256,
    // gdy serwer je podał. Zwraca opis miejsca zapisu.
    fun downloadFile(ctx: Context, file: ServerLinkLogic.ServerFile): String {
        val safeName = file.name.substringAfterLast('/').substringAfterLast('\\')
            .ifBlank { "plik-z-serwera" }
        val conn = URL(Updater.SERVER + "/api/device/files/${urlEncode(file.id)}/download")
            .openConnection() as HttpURLConnection
        conn.connectTimeout = 15000
        conn.readTimeout = 120000
        conn.setRequestProperty("Authorization", "Bearer ${token(ctx)}")
        try {
            val code = conn.responseCode
            if (code !in 200..299) {
                val text = conn.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                requireOk(code, text, "pobieranie pliku")
            }
            val digest = MessageDigest.getInstance("SHA-256")
            var total = 0L
            val counting = object : InputStream() {
                private val inner = conn.inputStream
                override fun read(): Int {
                    val b = inner.read()
                    if (b >= 0) {
                        digest.update(b.toByte())
                        total++
                    }
                    return b
                }

                override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                    val read = inner.read(buffer, offset, length)
                    if (read > 0) {
                        digest.update(buffer, offset, read)
                        total += read
                    }
                    return read
                }

                override fun close() = inner.close()
            }
            val where = counting.use { input -> saveDownload(ctx, safeName, input) }
            if (file.size > 0 && total != file.size) {
                throw ServerException(code, "Pobrany plik ma zły rozmiar ($total zamiast ${file.size} bajtów).")
            }
            if (UpdateLogic.isValidSha256(file.sha256)) {
                val actual = digest.digest().joinToString("") { "%02x".format(it) }
                if (actual != file.sha256.lowercase()) {
                    throw ServerException(code, "Pobrany plik nie zgadza się z sumą SHA256 z serwera.")
                }
            }
            journal(ctx, "file_download", "Pobrano plik $safeName (${ServerLinkLogic.bytesLabel(total)}) do: $where")
            return where
        } finally {
            conn.disconnect()
        }
    }

    private fun saveDownload(ctx: Context, name: String, input: InputStream): String {
        if (Build.VERSION.SDK_INT >= 29) {
            val resolver = ctx.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, "application/octet-stream")
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw ServerException(0, "Nie udało się utworzyć pliku w Pobranych.")
            try {
                resolver.openOutputStream(uri)?.use { out -> input.copyTo(out) }
                    ?: throw ServerException(0, "Nie udało się zapisać pliku w Pobranych.")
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
        val dir = ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: ctx.filesDir
        if (!dir.exists()) dir.mkdirs()
        var target = File(dir, name)
        var suffix = 1
        while (target.exists()) {
            target = File(dir, "$name-$suffix")
            suffix++
        }
        target.outputStream().use { out -> input.copyTo(out) }
        return target.absolutePath
    }

    // Wysyła plik wybrany przez użytkownika (SAF) na serwer; limit 100 MB.
    fun uploadFile(ctx: Context, uri: Uri, name: String, size: Long): String {
        if (size > MAX_UPLOAD_BYTES) {
            throw ServerException(413, "Plik ma ${ServerLinkLogic.bytesLabel(size)}, a limit wysyłki to 100 MB.")
        }
        val input = ctx.contentResolver.openInputStream(uri)
            ?: throw ServerException(0, "Nie udało się otworzyć wybranego pliku.")
        val conn = URL(Updater.SERVER + "/api/device/files/upload?name=" + urlEncode(name))
            .openConnection() as HttpURLConnection
        conn.connectTimeout = 15000
        conn.readTimeout = 180000
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.setRequestProperty("Authorization", "Bearer ${token(ctx)}")
        conn.setRequestProperty("Content-Type", "application/octet-stream")
        if (size > 0) conn.setFixedLengthStreamingMode(size)
        else conn.setChunkedStreamingMode(64 * 1024)
        try {
            var sent = 0L
            input.use { source ->
                conn.outputStream.use { out ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = source.read(buffer)
                        if (read <= 0) break
                        sent += read
                        if (sent > MAX_UPLOAD_BYTES) {
                            throw ServerException(413, "Plik przekracza limit wysyłki 100 MB.")
                        }
                        out.write(buffer, 0, read)
                    }
                }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            requireOk(code, text, "wysyłka pliku")
            journal(ctx, "file_upload", "Wysłano plik $name (${ServerLinkLogic.bytesLabel(sent)}) na serwer.")
            return "Wysłano $name (${ServerLinkLogic.bytesLabel(sent)}) na serwer, sir."
        } finally {
            conn.disconnect()
        }
    }

    // ---------- synchronizacja kopii ustawień ----------

    fun fetchSync(ctx: Context): ServerLinkLogic.SyncPayload {
        val (code, text) = request(ctx, "GET", "/api/device/sync", timeoutMs = 30000)
        return ServerLinkLogic.parseSync(requireOk(code, text, "pobieranie kopii"))
            ?: throw ServerException(code, "Serwer zwrócił nieprawidłową odpowiedź synchronizacji.")
    }

    // Wysyła zaszyfrowaną kopię. [baseRevision] to rewizja, którą telefon
    // ostatnio widział — przy konflikcie serwer zwraca 409 i rzucamy
    // SyncConflict zamiast cicho nadpisywać cudzą kopię.
    fun pushSync(ctx: Context, baseRevision: Long, ciphertextBase64: String): ServerLinkLogic.SyncMeta? {
        val body = JSONObject()
            .put("base_revision", baseRevision)
            .put("ciphertext_base64", ciphertextBase64)
            .put("sha256", ServerSync.sha256OfCiphertext(ciphertextBase64))
        val (code, text) = request(ctx, "POST", "/api/device/sync", body, timeoutMs = 30000)
        if (code == 409) throw SyncConflict(ServerLinkLogic.parseConflictRevision(text))
        requireOk(code, text, "wysyłka kopii")
        val meta = ServerLinkLogic.parseSyncMetaFromResponse(text)
        if (meta != null) setSyncRevision(ctx, meta.revision)
        journal(ctx, "sync_push", "Wysłano zaszyfrowaną kopię ustawień (rewizja ${meta?.revision ?: "?"}).")
        return meta
    }

    private fun urlEncode(value: String): String =
        URLEncoder.encode(value, "UTF-8").replace("+", "%20")
}
