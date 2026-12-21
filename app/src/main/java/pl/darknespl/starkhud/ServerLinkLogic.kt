package pl.darknespl.starkhud

// Czysta logika połączenia z serwerem Stark Control (bez Androida i sieci),
// żeby dało się ją testować jednostkowo: kanał aktualizacji, parsowanie
// odpowiedzi heartbeat/poleceń, decyzje o powiadomieniach (bez duplikatów)
// i klasyfikacja poleceń z panelu. Odpowiedzi serwera traktujemy
// defensywnie: każde pole może nie istnieć albo mieć inny typ, a parser
// nigdy nie rzuca wyjątkiem na danych z sieci.
object ServerLinkLogic {

    const val CHANNEL_STABLE = "stable"
    const val CHANNEL_BETA = "beta"

    // Domyślny kanał aktualizacji — jak dotąd stable, także po aktualizacji aplikacji.
    const val DEFAULT_CHANNEL = CHANNEL_STABLE

    // Tylko jawne "beta" włącza kanał beta; wszystko inne (też brak) to stable.
    fun normalizeChannel(raw: String?): String =
        if (raw?.trim()?.lowercase() == CHANNEL_BETA) CHANNEL_BETA else CHANNEL_STABLE

    fun manifestPath(channel: String?): String =
        "/updates/stark-hud/${normalizeChannel(channel)}/manifest.json"

    // ---------- modele odpowiedzi serwera (wszystko opcjonalne) ----------

    class ServerAlert(val level: String, val code: String, val messagePl: String)

    class ServiceState(val name: String, val state: String)

    class Monitoring(
        val cpuPercent: Double?,
        val ramUsed: Long?,
        val ramTotal: Long?,
        val ramPercent: Double?,
        val diskUsed: Long?,
        val diskTotal: Long?,
        val diskPercent: Double?,
        val uptimeSeconds: Long?,
        val load: String,
        val services: List<ServiceState>,
        val cert: String,
        val vpsExpiresAt: String,
        val vpsDaysLeft: Int?,
        val alerts: List<ServerAlert>
    )

    class BuildInfo(
        val branch: String,
        val commit: String,
        val status: String,
        val startedAt: String,
        val buildNumber: Int?,
        val publish: String
    ) {
        // Klucz do wykrywania nowego padniętego buildu bez duplikatów powiadomień.
        val failureKey: String
            get() = "${buildNumber ?: "?"}|${status.lowercase()}|$startedAt|$commit"

        val isFailed: Boolean
            get() = status.lowercase() in setOf("failed", "failure", "error", "cancelled", "canceled")

        val isRunning: Boolean
            get() = status.lowercase() in setOf("running", "building", "queued", "pending", "in_progress")
    }

    class BuildState(
        val current: BuildInfo?,
        val last: BuildInfo?,
        val queuePending: Int?,
        val queueItems: List<String>
    )

    class ReleaseInfo(
        val id: String,
        val channel: String,
        val version: String,
        val buildNumber: Int?,
        val notes: String,
        val published: Boolean,
        val publishedAt: String,
        val size: Long,
        val sha256: String,
        val downloads: Long
    )

    class ServerFile(
        val id: String,
        val name: String,
        val size: Long,
        val sha256: String,
        val public: Boolean,
        val downloads: Long,
        val createdAt: String,
        val source: String
    )

    class ServerEvent(val id: String, val ts: String, val kind: String, val detail: String)

    class ServerCommand(
        val id: String,
        val type: String,
        val message: String,
        val status: String,
        val createdAt: String
    )

    // Reguła automatyzacji zdefiniowana na serwerze Stark Control (jeśli
    // serwer udostępnia listę w heartbeat jako "automations"). Telefon ją
    // tylko pokazuje; włączanie/wyłączanie odbywa się w panelu Stark
    // Control, a wykonanie dociera jako polecenie (commands).
    class ServerAutomation(
        val id: String,
        val name: String,
        val type: String,
        val enabled: Boolean,
        val schedule: String,
        val description: String,
        val lastRun: String,
        val nextRun: String
    )

    class SyncMeta(
        val revision: Long,
        val updatedAt: String,
        val deviceId: String,
        val size: Long,
        val sha256: String
    )

    class Heartbeat(
        val serverTime: String,
        val deviceName: String,
        val monitoring: Monitoring?,
        val build: BuildState?,
        val alerts: List<ServerAlert>,
        val releases: List<ReleaseInfo>,
        val files: List<ServerFile>,
        val events: List<ServerEvent>,
        val latestEventId: String,
        val commands: List<ServerCommand>,
        val automations: List<ServerAutomation> = emptyList(),
        val sync: SyncMeta?,
        val pollIntervalSeconds: Long,
        val notificationsNote: String
    ) {
        // Najnowszy opublikowany build w danym kanale (albo null).
        fun latestPublishedBuild(channel: String?): Int? =
            releases
                .filter { it.published && normalizeChannel(it.channel) == normalizeChannel(channel) }
                .mapNotNull { it.buildNumber }
                .maxOrNull()

        fun allAlerts(): List<ServerAlert> =
            (alerts + (monitoring?.alerts ?: emptyList()))
                .distinctBy { "${it.level}|${it.code}|${it.messagePl}" }
    }

    class PairResult(val deviceId: String, val token: String, val serverTime: String)

    class SyncPayload(val meta: SyncMeta?, val ciphertextBase64: String)

    // ---------- parsowanie ----------

    fun parsePair(json: String): PairResult? {
        val root = JsonMini.parseObject(json) ?: return null
        val deviceId = root.str("device_id")
        val token = root.str("token")
        if (deviceId.isBlank() || token.isBlank()) return null
        return PairResult(deviceId, token, root.str("server_time"))
    }

    // Komunikat błędu z odpowiedzi serwera {"error": "..."}; pusty, gdy brak.
    fun parseError(json: String): String =
        JsonMini.parseObject(json)?.str("error").orEmpty()

    // Rewizja z odpowiedzi 409 przy konflikcie synchronizacji; null, gdy brak.
    fun parseConflictRevision(json: String): Long? =
        JsonMini.parseObject(json)?.longOrNull("current_revision")

    fun parseSync(json: String): SyncPayload? {
        val root = JsonMini.parseObject(json) ?: return null
        val sync = root.obj("sync") ?: return SyncPayload(null, "")
        return SyncPayload(parseSyncMeta(sync), sync.str("ciphertext_base64"))
    }

    // Meta synchronizacji z odpowiedzi POST /api/device/sync ({"ok":true,"sync":{...}}).
    fun parseSyncMetaFromResponse(json: String): SyncMeta? {
        val root = JsonMini.parseObject(json) ?: return null
        return root.obj("sync")?.let { parseSyncMeta(it) }
    }

    private fun parseSyncMeta(o: Map<String, Any?>): SyncMeta = SyncMeta(
        revision = o.longOrNull("revision") ?: 0L,
        updatedAt = o.str("updated_at"),
        deviceId = o.str("device_id"),
        size = o.longOrNull("size") ?: 0L,
        sha256 = o.str("sha256")
    )

    fun parseFiles(json: String): List<ServerFile> {
        val root = JsonMini.parse(json) ?: return emptyList()
        val arr = when (root) {
            is List<*> -> root
            is Map<*, *> -> root.arr("files")
            else -> emptyList()
        }
        return arr.mapNotNull { (it as? Map<*, *>)?.let { m -> parseFile(m.asStringMap()) } }
    }

    private fun parseFile(o: Map<String, Any?>): ServerFile = ServerFile(
        id = o.str("id"),
        name = o.str("name").ifBlank { "plik" },
        size = o.longOrNull("size") ?: 0L,
        sha256 = o.str("sha256"),
        public = o.bool("public"),
        downloads = o.longOrNull("downloads") ?: 0L,
        createdAt = o.str("created_at"),
        source = o.str("source")
    )

    private fun parseAlerts(arr: List<Any?>): List<ServerAlert> =
        arr.mapNotNull { item ->
            val o = (item as? Map<*, *>)?.asStringMap() ?: return@mapNotNull null
            ServerAlert(
                level = o.str("level").ifBlank { "info" },
                code = o.str("code"),
                messagePl = o.str("message_pl").ifBlank { o.str("message") }
            )
        }

    private fun parseBuildInfo(o: Map<String, Any?>?): BuildInfo? {
        if (o == null) return null
        val publishRaw = o["publish"]
        val publish = when (publishRaw) {
            is Boolean -> if (publishRaw) "tak" else "nie"
            null -> ""
            else -> publishRaw.toString()
        }
        return BuildInfo(
            branch = o.str("branch"),
            commit = o.str("commit").take(12),
            status = o.str("status"),
            startedAt = o.str("started_at"),
            buildNumber = o.intOrNull("build_number")
                ?: UpdateLogic.parseVersionBuild(o.str("build_number"))
                ?: UpdateLogic.parseVersionBuild(o.str("version")),
            publish = publish
        )
    }

    fun parseCommands(arr: List<Any?>): List<ServerCommand> =
        arr.mapNotNull { item ->
            val o = (item as? Map<*, *>)?.asStringMap() ?: return@mapNotNull null
            val id = o.str("id")
            val type = o.str("type").trim().lowercase()
            if (id.isBlank() || type.isBlank()) return@mapNotNull null
            ServerCommand(
                id = id,
                type = type,
                message = o.str("message"),
                status = o.str("status"),
                createdAt = o.str("created_at")
            )
        }

    // Lista reguł automatyzacji z heartbeat ("automations"). Serwer może
    // nazywać pola różnie, więc czytamy kilka wariantów i nigdy nie rzucamy.
    // Brak listy (starszy Stark Control) = pusta lista, działają reguły
    // telefonu z ekranu Automatyzacje Jarvisa.
    fun parseAutomations(arr: List<Any?>): List<ServerAutomation> =
        arr.mapNotNull { item ->
            val o = (item as? Map<*, *>)?.asStringMap() ?: return@mapNotNull null
            val type = o.str("type").ifBlank { o.str("kind") }.trim().lowercase()
            val name = o.str("name").ifBlank { o.str("title") }
                .ifBlank { automationTypeLabel(type) }
            if (name.isBlank() && type.isBlank()) return@mapNotNull null
            ServerAutomation(
                id = o.str("id"),
                name = name,
                type = type,
                enabled = when {
                    o.containsKey("enabled") -> o.bool("enabled")
                    o.containsKey("on") -> o.bool("on")
                    o.containsKey("active") -> o.bool("active")
                    else -> true
                },
                schedule = o.str("schedule").ifBlank { o.str("time") }
                    .ifBlank { o.str("hour") }.ifBlank { o.str("cron") },
                description = o.str("description").ifBlank { o.str("detail") },
                lastRun = o.str("last_run").ifBlank { o.str("lastRun") },
                nextRun = o.str("next_run").ifBlank { o.str("nextRun") }
            )
        }

    // Polska nazwa znanego typu reguły/polecenia automatyzacji.
    fun automationTypeLabel(type: String): String = when (classifyCommand(type)) {
        CommandKind.MORNING_BRIEFING -> "Poranny briefing"
        CommandKind.BACKUP_REMINDER -> "Wieczorne przypomnienie o kopii ustawień"
        CommandKind.SERVER_ALERT -> "Alert serwera/buildu"
        CommandKind.BACKUP_SETTINGS -> "Prośba o kopię ustawień"
        CommandKind.CHECK_UPDATE -> "Sprawdzenie aktualizacji"
        CommandKind.NOTIFY -> "Powiadomienie z panelu"
        CommandKind.STATUS -> "Status telefonu"
        CommandKind.UNKNOWN -> type
    }

    // Polecenia z pełnej odpowiedzi heartbeat (albo samej listy).
    fun parseCommandsJson(json: String): List<ServerCommand> {
        val root = JsonMini.parse(json) ?: return emptyList()
        return when (root) {
            is List<*> -> parseCommands(root)
            is Map<*, *> -> parseCommands(root.arr("commands"))
            else -> emptyList()
        }
    }

    fun parseHeartbeat(json: String): Heartbeat? {
        val root = JsonMini.parseObject(json) ?: return null
        val mon = root.obj("monitoring")?.let { m ->
            val ram = m.obj("ram")
            val disk = m.obj("disk")
            val servicesObj = m.obj("services")
            val loadRaw = m["load"]
            val load = when (loadRaw) {
                is List<*> -> loadRaw.joinToString(" ") { trimNumber(it) }
                null -> ""
                else -> loadRaw.toString()
            }
            val certRaw = m["cert"]
            val cert = when (certRaw) {
                is Map<*, *> -> {
                    val c = certRaw.asStringMap()
                    listOf(c.str("status"), c.str("expires_at"), c.str("domain"))
                        .filter { it.isNotBlank() }.joinToString(" · ")
                }
                null -> ""
                else -> certRaw.toString()
            }
            Monitoring(
                cpuPercent = m.doubleOrNull("cpu_percent"),
                ramUsed = ram?.longOrNull("used"),
                ramTotal = ram?.longOrNull("total"),
                ramPercent = ram?.doubleOrNull("percent"),
                diskUsed = disk?.longOrNull("used"),
                diskTotal = disk?.longOrNull("total"),
                diskPercent = disk?.doubleOrNull("percent"),
                uptimeSeconds = m.longOrNull("uptime_seconds"),
                load = load,
                services = servicesObj?.entries
                    ?.map { ServiceState(it.key, it.value?.toString().orEmpty().ifBlank { "unknown" }) }
                    ?.sortedBy { it.name }
                    ?: emptyList(),
                cert = cert,
                vpsExpiresAt = m.str("vps_expires_at"),
                vpsDaysLeft = m.intOrNull("vps_days_left"),
                alerts = parseAlerts(m.arr("alerts"))
            )
        }
        val build = root.obj("build")?.let { b ->
            val queue = b.obj("queue")
            BuildState(
                current = parseBuildInfo(b.obj("current")),
                last = parseBuildInfo(b.obj("last")),
                queuePending = queue?.intOrNull("pending"),
                queueItems = queue?.arr("items")?.map { item ->
                    when (item) {
                        is Map<*, *> -> {
                            val o = item.asStringMap()
                            listOf(o.str("branch"), o.str("status"), o.str("commit").take(7))
                                .filter { it.isNotBlank() }.joinToString(" · ")
                                .ifBlank { "build w kolejce" }
                        }
                        else -> item?.toString().orEmpty()
                    }
                }?.filter { it.isNotBlank() } ?: emptyList()
            )
        }
        val releases = root.arr("releases").mapNotNull { item ->
            val o = (item as? Map<*, *>)?.asStringMap() ?: return@mapNotNull null
            val version = o.str("version")
            ReleaseInfo(
                id = o.str("id"),
                channel = normalizeChannel(o.str("channel")),
                version = version,
                buildNumber = UpdateLogic.parseVersionBuild(version),
                notes = o.str("notes").take(500),
                published = o.bool("published"),
                publishedAt = o.str("published_at"),
                size = o.longOrNull("size") ?: 0L,
                sha256 = o.str("sha256"),
                downloads = o.longOrNull("downloads") ?: 0L
            )
        }
        val events = root.arr("events").mapNotNull { item ->
            val o = (item as? Map<*, *>)?.asStringMap() ?: return@mapNotNull null
            ServerEvent(o.str("id"), o.str("ts"), o.str("kind"), o.str("detail"))
        }
        return Heartbeat(
            serverTime = root.str("server_time"),
            deviceName = root.obj("device")?.str("name").orEmpty(),
            monitoring = mon,
            build = build,
            alerts = parseAlerts(root.arr("alerts")),
            releases = releases,
            files = root.arr("files").mapNotNull {
                (it as? Map<*, *>)?.asStringMap()?.let { m -> parseFile(m) }
            },
            events = events,
            latestEventId = root.str("latest_event_id"),
            commands = parseCommands(root.arr("commands")),
            automations = parseAutomations(root.arr("automations")),
            sync = root.obj("sync")?.let { parseSyncMeta(it) },
            pollIntervalSeconds = root.longOrNull("poll_interval_seconds") ?: 900L,
            notificationsNote = root.str("notifications_note")
        )
    }

    private fun trimNumber(v: Any?): String {
        val d = (v as? Number)?.toDouble() ?: return v?.toString().orEmpty()
        return if (d == d.toLong().toDouble()) d.toLong().toString()
        else String.format(java.util.Locale.US, "%.2f", d)
    }

    // ---------- polecenia z panelu ----------

    enum class CommandKind {
        NOTIFY, CHECK_UPDATE, BACKUP_SETTINGS, STATUS,
        MORNING_BRIEFING, BACKUP_REMINDER, SERVER_ALERT, UNKNOWN
    }

    // Typy poleceń z panelu Stark Control. Automatyzacje Jarvisa mają
    // kanoniczne nazwy morning_briefing / evening_backup_reminder /
    // server_alert; przyjmujemy też aliasy, myślniki i prefiks
    // "automation_", żeby serwer i telefon nie musiały zgadywać się co do
    // jednej pisowni. Nieznany typ nadal jest UNKNOWN (ack failed).
    fun classifyCommand(type: String): CommandKind {
        val normalized = type.trim().lowercase()
            .replace('-', '_').replace(' ', '_')
            .removePrefix("automation_")
        return when (normalized) {
            "notify" -> CommandKind.NOTIFY
            "check_update" -> CommandKind.CHECK_UPDATE
            "backup_settings" -> CommandKind.BACKUP_SETTINGS
            "status" -> CommandKind.STATUS
            "morning_briefing", "briefing", "daily_briefing", "poranny_briefing" ->
                CommandKind.MORNING_BRIEFING
            "evening_backup_reminder", "backup_reminder",
            "settings_backup_reminder", "przypomnienie_kopii" ->
                CommandKind.BACKUP_REMINDER
            "server_alert", "build_alert", "automation_alert", "alert",
            "build_failed_alert" -> CommandKind.SERVER_ALERT
            else -> CommandKind.UNKNOWN
        }
    }

    // Silnik reguł Stark Control wysyła akcje jako polecenia "notify"
    // z gotową treścią (np. "Jarvis, poranny briefing: ..."). Rozpoznajemy
    // je po treści, żeby powiadomienie HUD miało właściwy tytuł i otwierało
    // właściwy panel, a przełącznik powiadomień z serwera je wstrzymywał.
    // Ręczna wiadomość z panelu (bez prefiksu automatyzacji) działa jak dotąd.
    fun isAutomationNotify(message: String): Boolean {
        val text = message.trim().lowercase()
        return text.startsWith("jarvis:") || text.startsWith("jarvis,") ||
            text.startsWith("[test] jarvis")
    }

    // Tytuł powiadomienia i panel po kliknięciu dla polecenia "notify".
    fun notifyPresentation(message: String): Pair<String, String> {
        val text = message.lowercase()
        return when {
            "poranny briefing" in text -> "Poranny briefing Jarvisa" to "automations"
            "przypomnienie o kopii" in text ->
                "Kopia ustawień — przypomnienie Jarvisa" to "server"
            "alert serwera" in text -> "Alert serwera Stark" to "server"
            "build stark hud padł" in text -> "Build na serwerze padł" to "server"
            "nowy stark hud" in text -> "Nowy build Stark HUD" to "server"
            "niska bateria" in text || "bateria telefonu" in text ->
                "Niska bateria — Jarvis" to "automations"
            else -> "Wiadomość z panelu Stark Control" to "server"
        }
    }

    // ---------- decyzje o powiadomieniach (bez duplikatów) ----------

    enum class NoticeKind {
        NEW_BUILD, BUILD_FAILED, SERVER_OFFLINE, SERVER_BACK, DISK_ALERT, SERVER_ALERT
    }

    class Notice(val kind: NoticeKind, val title: String, val body: String)

    // Zapamiętany stan do decyzji powiadomień. [serverOnline] null = jeszcze
    // nie wiemy (przed pierwszym udanym heartbeat) — wtedy nie straszymy
    // powiadomieniem o niedostępności, bo to może być brak sieci telefonu.
    class NoticeState(
        val serverOnline: Boolean? = null,
        val notifiedBuild: Int = 0,
        val failedBuildKey: String = "",
        val diskAlertActive: Boolean = false,
        // Klucze aktywnych alertów serwera (poziom warning i wyżej, poza
        // dyskiem obsługiwanym osobno), połączone znakiem \u001F. Nowy klucz
        // = jedno powiadomienie; zniknięcie alertu kasuje klucz, więc jego
        // powrót powiadomi ponownie.
        val alertKeys: String = ""
    )

    class NoticeSnapshot(
        val online: Boolean,
        val latestPublishedBuild: Int?,
        val currentBuild: Int,
        val lastBuild: BuildInfo?,
        val alerts: List<ServerAlert>
    )

    // Zwraca powiadomienia do wysłania i nowy stan. Ta sama sytuacja drugi
    // raz z rzędu nie generuje duplikatu; powrót serwera i nowy build
    // powiadamiają dokładnie raz.
    fun decideNotices(state: NoticeState, snap: NoticeSnapshot): Pair<List<Notice>, NoticeState> {
        val notices = ArrayList<Notice>()
        var online = state.serverOnline
        var notifiedBuild = state.notifiedBuild
        var failedKey = state.failedBuildKey
        var diskActive = state.diskAlertActive
        var alertKeys = state.alertKeys

        if (!snap.online) {
            if (online == true) {
                notices.add(
                    Notice(
                        NoticeKind.SERVER_OFFLINE,
                        "Serwer Stark niedostępny",
                        "Nie udało się połączyć z serwerem Stark Control, sir. Sprawdzę ponownie przy kolejnym okresowym sprawdzeniu."
                    )
                )
            }
            online = false
            return notices to NoticeState(online, notifiedBuild, failedKey, diskActive, alertKeys)
        }

        if (online == false) {
            notices.add(
                Notice(
                    NoticeKind.SERVER_BACK,
                    "Serwer Stark znów działa",
                    "Połączenie z serwerem Stark Control wróciło, sir."
                )
            )
        }
        online = true

        val latest = snap.latestPublishedBuild
        if (latest != null && latest > snap.currentBuild && latest > notifiedBuild) {
            notices.add(
                Notice(
                    NoticeKind.NEW_BUILD,
                    "Nowy build Stark HUD",
                    "Na serwerze czeka build-$latest (masz build-${snap.currentBuild}), sir. Zainstalujesz go w Ustawieniach albo komendą „aktualizuj”."
                )
            )
            notifiedBuild = latest
        } else if (latest != null && latest <= snap.currentBuild && latest > notifiedBuild) {
            // Build już zainstalowany: nie powiadamiaj o nim później wstecz.
            notifiedBuild = latest
        }

        val last = snap.lastBuild
        if (last != null && last.isFailed && last.failureKey != failedKey) {
            val label = last.buildNumber?.let { "build-$it" } ?: "ostatni build"
            notices.add(
                Notice(
                    NoticeKind.BUILD_FAILED,
                    "Build na serwerze padł",
                    "Stark Build: $label zakończył się statusem ${last.status.ifBlank { "failed" }}, sir. Szczegóły w Centrum serwera."
                )
            )
            failedKey = last.failureKey
        }

        val diskAlert = snap.alerts.firstOrNull {
            it.code.lowercase().contains("disk") || it.messagePl.lowercase().contains("dysk")
        }
        if (diskAlert != null && !diskActive) {
            notices.add(
                Notice(
                    NoticeKind.DISK_ALERT,
                    "Mało miejsca na serwerze",
                    diskAlert.messagePl.ifBlank { "Na dysku serwera Stark Control kończy się miejsce, sir." }
                )
            )
            diskActive = true
        } else if (diskAlert == null) {
            diskActive = false
        }

        // Pozostałe alerty serwera/buildów (warning i wyżej, poza dyskiem):
        // jedno powiadomienie HUD na nowy zestaw alertów, bez duplikatów
        // przy kolejnych heartbeat z tym samym alertem.
        val serverAlerts = snap.alerts.filter { alert ->
            alert.level.lowercase() in setOf("warning", "warn", "error", "critical") &&
                !alert.code.lowercase().contains("disk") &&
                !alert.messagePl.lowercase().contains("dysk")
        }
        val currentKeys = serverAlerts
            .map { "${it.level.lowercase()}|${it.code}|${it.messagePl}" }
            .distinct()
        val knownKeys = alertKeys.split("\u001F").filter { it.isNotBlank() }.toSet()
        val newAlerts = serverAlerts.filter {
            "${it.level.lowercase()}|${it.code}|${it.messagePl}" !in knownKeys
        }
        if (newAlerts.isNotEmpty()) {
            notices.add(
                Notice(
                    NoticeKind.SERVER_ALERT,
                    "Alert serwera Stark",
                    newAlerts.joinToString("; ") {
                        it.messagePl.ifBlank { it.code.ifBlank { "Alert serwera" } }
                    } + ", sir. Szczegóły w Centrum serwera."
                )
            )
        }
        alertKeys = currentKeys.joinToString("\u001F")

        return notices to NoticeState(online, notifiedBuild, failedKey, diskActive, alertKeys)
    }

    // ---------- formatowanie (UI i odpowiedzi Jarvisa) ----------

    fun percentLabel(v: Double?): String =
        if (v == null) "—" else "${v.toInt().coerceIn(0, 100)}%"

    fun bytesLabel(bytes: Long?): String {
        if (bytes == null || bytes < 0) return "—"
        val units = arrayOf("B", "KB", "MB", "GB", "TB")
        var value = bytes.toDouble()
        var i = 0
        while (value >= 1024 && i < units.lastIndex) {
            value /= 1024
            i++
        }
        return if (i == 0) "$bytes B"
        else String.format(java.util.Locale.US, "%.1f %s", value, units[i])
    }

    fun uptimeLabel(seconds: Long?): String {
        if (seconds == null || seconds < 0) return "—"
        val days = seconds / 86400
        val hours = (seconds % 86400) / 3600
        val mins = (seconds % 3600) / 60
        return when {
            days > 0 -> "${days} d ${hours} h"
            hours > 0 -> "${hours} h ${mins} min"
            else -> "${mins} min"
        }
    }

    fun buildLabel(info: BuildInfo?): String {
        if (info == null) return "brak danych"
        val parts = ArrayList<String>()
        info.buildNumber?.let { parts.add("build-$it") }
        if (info.status.isNotBlank()) parts.add(info.status)
        if (info.branch.isNotBlank()) parts.add(info.branch)
        if (info.commit.isNotBlank()) parts.add(info.commit.take(7))
        return parts.joinToString(" · ").ifBlank { "brak danych" }
    }

    // Krótka odpowiedź Jarvisa o stanie serwera (komendy „serwer”/„sprawdź serwer”).
    fun spokenSummary(hb: Heartbeat, currentBuild: Int, channel: String?): String {
        val parts = ArrayList<String>()
        val mon = hb.monitoring
        if (mon != null) {
            parts.add(
                "Serwer działa, sir. CPU ${percentLabel(mon.cpuPercent)}, " +
                    "RAM ${percentLabel(mon.ramPercent)}, dysk ${percentLabel(mon.diskPercent)}."
            )
            val down = mon.services.filter { it.state.lowercase() != "active" }
            if (down.isNotEmpty()) {
                parts.add("Usługi nieaktywne: ${down.joinToString(", ") { it.name }}.")
            }
            mon.vpsDaysLeft?.let { parts.add("VPS ważny jeszcze $it dni.") }
        } else {
            parts.add("Serwer odpowiada, sir, ale nie przysłał danych monitoringu.")
        }
        val latest = hb.latestPublishedBuild(channel)
        when {
            latest == null -> Unit
            latest > currentBuild ->
                parts.add("Czeka nowy build-$latest w kanale ${normalizeChannel(channel)} (masz build-$currentBuild).")
            else -> parts.add("Masz aktualny build-$currentBuild.")
        }
        val alerts = hb.allAlerts().filter { it.level.lowercase() in setOf("warning", "warn", "error", "critical") }
        if (alerts.isNotEmpty()) {
            parts.add("Alerty: ${alerts.joinToString("; ") { it.messagePl.ifBlank { it.code } }}.")
        }
        return parts.joinToString(" ")
    }

    fun spokenLastBuild(hb: Heartbeat): String {
        val current = hb.build?.current
        val last = hb.build?.last
        return when {
            current != null && current.isRunning ->
                "Na serwerze właśnie buduje się ${buildLabel(current)}, sir."
            last != null ->
                "Ostatni build na serwerze: ${buildLabel(last)}, sir."
            else -> "Serwer nie ma jeszcze żadnego buildu, sir."
        }
    }
}

// Minimalny parser JSON (obiekty, tablice, stringi, liczby, bool, null)
// bez zależności od Androida — org.json w testach jednostkowych jest
// atrapą rzucającą wyjątki, a odpowiedzi serwera chcemy testować naprawdę.
// Zwraca Map<String, Any?> / List<Any?> / String / Double / Boolean / null;
// przy błędnym wejściu zwraca null zamiast rzucać.
object JsonMini {

    fun parse(json: String): Any? {
        if (json.isBlank() || json.length > 4 * 1024 * 1024) return null
        return try {
            val p = Parser(json)
            val value = p.value()
            p.skipWs()
            if (!p.atEnd()) null else value
        } catch (_: Exception) {
            null
        }
    }

    @Suppress("UNCHECKED_CAST")
    fun parseObject(json: String): Map<String, Any?>? = parse(json) as? Map<String, Any?>

    // Serializacja wartości z [parse] z powrotem do JSON (do czyszczenia eksportu ustawień).
    fun stringify(value: Any?): String {
        val out = StringBuilder()
        write(value, out)
        return out.toString()
    }

    private fun write(value: Any?, out: StringBuilder) {
        when (value) {
            null -> out.append("null")
            is Boolean -> out.append(value.toString())
            is Number -> {
                val d = value.toDouble()
                if (d == d.toLong().toDouble() && kotlin.math.abs(d) < 1e15) out.append(d.toLong().toString())
                else out.append(d.toString())
            }
            is String -> writeString(value, out)
            is Map<*, *> -> {
                out.append('{')
                var first = true
                for ((k, v) in value) {
                    if (!first) out.append(',')
                    first = false
                    writeString(k.toString(), out)
                    out.append(':')
                    write(v, out)
                }
                out.append('}')
            }
            is List<*> -> {
                out.append('[')
                value.forEachIndexed { i, v ->
                    if (i > 0) out.append(',')
                    write(v, out)
                }
                out.append(']')
            }
            else -> writeString(value.toString(), out)
        }
    }

    private fun writeString(s: String, out: StringBuilder) {
        out.append('"')
        for (c in s) {
            when (c) {
                '"' -> out.append("\\\"")
                '\\' -> out.append("\\\\")
                '\n' -> out.append("\\n")
                '\r' -> out.append("\\r")
                '\t' -> out.append("\\t")
                '\b' -> out.append("\\b")
                '\u000C' -> out.append("\\f")
                else -> if (c.code < 0x20) out.append(String.format("\\u%04x", c.code)) else out.append(c)
            }
        }
        out.append('"')
    }

    private class Parser(private val s: String) {
        private var i = 0

        fun atEnd(): Boolean = i >= s.length

        fun skipWs() {
            while (i < s.length && s[i] in " \t\n\r") i++
        }

        fun value(): Any? {
            skipWs()
            if (i >= s.length) throw IllegalArgumentException("koniec danych")
            return when (s[i]) {
                '{' -> obj()
                '[' -> arr()
                '"' -> string()
                't' -> literal("true", true)
                'f' -> literal("false", false)
                'n' -> literal("null", null)
                else -> number()
            }
        }

        private fun literal(word: String, result: Any?): Any? {
            if (!s.startsWith(word, i)) throw IllegalArgumentException("zły literał")
            i += word.length
            return result
        }

        private fun obj(): Map<String, Any?> {
            val map = LinkedHashMap<String, Any?>()
            i++ // {
            skipWs()
            if (i < s.length && s[i] == '}') {
                i++
                return map
            }
            while (true) {
                skipWs()
                val key = string()
                skipWs()
                if (i >= s.length || s[i] != ':') throw IllegalArgumentException("brak :")
                i++
                map[key] = value()
                skipWs()
                if (i >= s.length) throw IllegalArgumentException("niedomknięty obiekt")
                when (s[i]) {
                    ',' -> i++
                    '}' -> {
                        i++
                        return map
                    }
                    else -> throw IllegalArgumentException("zły separator obiektu")
                }
            }
        }

        private fun arr(): List<Any?> {
            val list = ArrayList<Any?>()
            i++ // [
            skipWs()
            if (i < s.length && s[i] == ']') {
                i++
                return list
            }
            while (true) {
                list.add(value())
                skipWs()
                if (i >= s.length) throw IllegalArgumentException("niedomknięta tablica")
                when (s[i]) {
                    ',' -> i++
                    ']' -> {
                        i++
                        return list
                    }
                    else -> throw IllegalArgumentException("zły separator tablicy")
                }
            }
        }

        private fun string(): String {
            if (i >= s.length || s[i] != '"') throw IllegalArgumentException("brak cudzysłowu")
            i++
            val out = StringBuilder()
            while (i < s.length) {
                val c = s[i++]
                when (c) {
                    '"' -> return out.toString()
                    '\\' -> {
                        if (i >= s.length) throw IllegalArgumentException("urwany escape")
                        when (val e = s[i++]) {
                            '"' -> out.append('"')
                            '\\' -> out.append('\\')
                            '/' -> out.append('/')
                            'b' -> out.append('\b')
                            'f' -> out.append('\u000C')
                            'n' -> out.append('\n')
                            'r' -> out.append('\r')
                            't' -> out.append('\t')
                            'u' -> {
                                if (i + 4 > s.length) throw IllegalArgumentException("zły unicode")
                                val code = s.substring(i, i + 4).toIntOrNull(16)
                                    ?: throw IllegalArgumentException("zły unicode")
                                out.append(code.toChar())
                                i += 4
                            }
                            else -> throw IllegalArgumentException("zły escape $e")
                        }
                    }
                    else -> out.append(c)
                }
            }
            throw IllegalArgumentException("niedomknięty string")
        }

        private fun number(): Double {
            val start = i
            if (i < s.length && s[i] == '-') i++
            while (i < s.length && (s[i].isDigit() || s[i] in ".eE+-")) i++
            if (start == i) throw IllegalArgumentException("zła wartość")
            return s.substring(start, i).toDoubleOrNull()
                ?: throw IllegalArgumentException("zła liczba")
        }
    }
}

// Pomocnicze odczyty z map JsonMini: defensywne, nigdy nie rzucają.

@Suppress("UNCHECKED_CAST")
internal fun Map<*, *>.asStringMap(): Map<String, Any?> = this as Map<String, Any?>

internal fun Map<String, Any?>.str(key: String): String = when (val v = this[key]) {
    is String -> v
    is Number -> {
        val d = v.toDouble()
        if (d == d.toLong().toDouble()) d.toLong().toString() else d.toString()
    }
    is Boolean -> v.toString()
    else -> ""
}

internal fun Map<String, Any?>.longOrNull(key: String): Long? = when (val v = this[key]) {
    is Number -> v.toLong()
    is String -> v.trim().toLongOrNull() ?: v.trim().toDoubleOrNull()?.toLong()
    else -> null
}

internal fun Map<String, Any?>.intOrNull(key: String): Int? = longOrNull(key)?.toInt()

internal fun Map<String, Any?>.doubleOrNull(key: String): Double? = when (val v = this[key]) {
    is Number -> v.toDouble()
    is String -> v.trim().toDoubleOrNull()
    else -> null
}

internal fun Map<String, Any?>.bool(key: String): Boolean = when (val v = this[key]) {
    is Boolean -> v
    is String -> v.trim().lowercase() in setOf("true", "1", "yes", "tak")
    is Number -> v.toDouble() != 0.0
    else -> false
}

@Suppress("UNCHECKED_CAST")
internal fun Map<String, Any?>.obj(key: String): Map<String, Any?>? = this[key] as? Map<String, Any?>

internal fun Map<*, *>.arr(key: String): List<Any?> =
    (this[key] as? List<*>)?.toList() ?: emptyList()
