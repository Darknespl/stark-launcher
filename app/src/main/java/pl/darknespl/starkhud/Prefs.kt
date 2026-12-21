package pl.darknespl.starkhud

import android.content.Context

class Prefs(ctx: Context) {
    private val p = ctx.getSharedPreferences("stark", Context.MODE_PRIVATE)

    companion object {
        /** Secrets and privacy-sensitive/device-local records never enter backups. */
        val EXCLUDED_BACKUP_KEYS = setOf(
            "geminiKey", "geminiKeyEnc", "crash", "scamHistory", "screenHistory",
            "habitEvents", "tvMac", "tvHost", "tvAppUrl", "widgetIds", "lastCrashAt", "parking"
        )
    }

    fun hasFavorites(): Boolean = p.contains("fav")

    var favorites: List<String>
        get() = (p.getString("fav", "") ?: "").split("|").filter { it.isNotBlank() }
        set(v) = p.edit().putString("fav", v.joinToString("|")).apply()

    var hidden: Set<String>
        get() = p.getStringSet("hidden", null)?.toSet() ?: emptySet()
        set(v) = p.edit().putStringSet("hidden", HashSet(v)).apply()

    fun count(key: String): Int = p.getInt("c_$key", 0)

    fun bump(key: String) = p.edit().putInt("c_$key", count(key) + 1).apply()

    var city: String
        get() = p.getString("city", "Warszawa") ?: "Warszawa"
        set(v) = p.edit().putString("city", v).apply()

    var lat: Float
        get() = p.getFloat("lat", 52.23f)
        set(v) = p.edit().putFloat("lat", v).apply()

    var lon: Float
        get() = p.getFloat("lon", 21.01f)
        set(v) = p.edit().putFloat("lon", v).apply()

    var voiceReplies: Boolean
        get() = p.getBoolean("voice", true)
        set(v) = p.edit().putBoolean("voice", v).apply()

    var lastUpdateCheck: Long
        get() = p.getLong("upd", 0L)
        set(v) = p.edit().putLong("upd", v).apply()

    /** Źródło ostatniego sprawdzenia aktualizacji (Stark Control / GitHub zapasowo). */
    var updateSource: String
        get() = p.getString("updSource", "") ?: ""
        set(v) = p.edit().putString("updSource", v).apply()

    /** Wynik ostatniego sprawdzenia aktualizacji, pokazywany w ustawieniach. */
    var updateResult: String
        get() = p.getString("updResult", "") ?: ""
        set(v) = p.edit().putString("updResult", v).apply()

    var nightMode: String
        get() = p.getString("night", "auto") ?: "auto"
        set(v) = p.edit().putString("night", v).apply()

    var briefDay: String
        get() = p.getString("brief", "") ?: ""
        set(v) = p.edit().putString("brief", v).apply()

    var theme: String
        get() = p.getString("theme", "jarvis") ?: "jarvis"
        set(v) = p.edit().putString("theme", v).apply()

    var voiceIndex: Int
        get() = p.getInt("voiceIdx", -1)
        set(v) = p.edit().putInt("voiceIdx", v).apply()

    var voiceFx: Boolean
        get() = p.getBoolean("voiceFx", true)
        set(v) = p.edit().putBoolean("voiceFx", v).apply()

    var ping: Boolean
        get() = p.getBoolean("ping", true)
        set(v) = p.edit().putBoolean("ping", v).apply()

    var sounds: Boolean
        get() = p.getBoolean("sounds", true)
        set(v) = p.edit().putBoolean("sounds", v).apply()

    var onboarded: Boolean
        get() = p.getBoolean("onboarded", false)
        set(v) = p.edit().putBoolean("onboarded", v).apply()

    var lowWarned: Boolean
        get() = p.getBoolean("lowWarned", false)
        set(v) = p.edit().putBoolean("lowWarned", v).apply()

    var crash: String
        get() = p.getString("crash", "") ?: ""
        set(v) = p.edit().putString("crash", v).commit().let { }

    var aiMode: String
        get() = p.getString("aiMode", "auto") ?: "auto"
        set(v) = p.edit().putString("aiMode", v).apply()

    var geminiKey: String
        get() {
            val enc = p.getString("geminiKeyEnc", "") ?: ""
            if (enc.isNotEmpty()) return SecureKey.decrypt(enc)
            // Migrate a plaintext key stored by older versions.
            val plain = p.getString("geminiKey", "") ?: ""
            if (plain.isNotEmpty()) {
                p.edit().putString("geminiKeyEnc", SecureKey.encrypt(plain)).remove("geminiKey").apply()
            }
            return plain
        }
        set(v) {
            val e = p.edit().remove("geminiKey")
            if (v.isEmpty()) e.remove("geminiKeyEnc") else e.putString("geminiKeyEnc", SecureKey.encrypt(v))
            e.apply()
        }

    var scamShield: Boolean
        get() = p.getBoolean("scamShield", true)
        set(v) = p.edit().putBoolean("scamShield", v).apply()

    var morningBriefing: Boolean
        get() = p.getBoolean("morningBriefing", true)
        set(v) = p.edit().putBoolean("morningBriefing", v).apply()

    var geminiModel: String
        get() = p.getString("geminiModel", "gemini-flash-latest") ?: "gemini-flash-latest"
        set(v) = p.edit().putString("geminiModel", v).apply()

    var memory: List<String>
        get() = (p.getString("memory", "") ?: "").split("\n").filter { it.isNotBlank() }
        set(v) = p.edit().putString("memory", v.joinToString("\n")).apply()

    var notes: List<String>
        get() = (p.getString("notes", "") ?: "").split("\n").filter { it.isNotBlank() }
        set(v) = p.edit().putString("notes", v.joinToString("\n")).apply()

    var rules: String
        get() = p.getString("rules", "") ?: ""
        set(v) = p.edit().putString("rules", v).apply()

    var history: List<String>
        get() = (p.getString("history", "") ?: "").split("\n").filter { it.isNotBlank() }
        set(v) = p.edit().putString("history", v.joinToString("\n")).apply()

    var proactive: Boolean
        get() = p.getBoolean("proactive", true)
        set(v) = p.edit().putBoolean("proactive", v).apply()

    var wakeWord: Boolean
        get() = p.getBoolean("wakeWord", false)
        set(v) = p.edit().putBoolean("wakeWord", v).apply()

    var proDone: Set<String>
        get() = p.getStringSet("proDone", null)?.toSet() ?: emptySet()
        set(v) = p.edit().putStringSet("proDone", HashSet(v)).apply()

    var lastSeenBuild: Int
        get() = p.getInt("lastSeenBuild", 0)
        set(v) = p.edit().putInt("lastSeenBuild", v).apply()

    var hideStatusBar: Boolean
        get() = p.getBoolean("hideBar", true)
        set(v) = p.edit().putBoolean("hideBar", v).apply()

    var cloudVoice: Boolean
        get() = p.getBoolean("cloudVoice", false)
        set(v) = p.edit().putBoolean("cloudVoice", v).apply()

    var ttsVoice: String
        get() = p.getString("ttsVoice", "Charon") ?: "Charon"
        set(v) = p.edit().putString("ttsVoice", v).apply()

    var ttsModel: String
        get() = p.getString("ttsModel", "gemini-2.5-flash-preview-tts") ?: "gemini-2.5-flash-preview-tts"
        set(v) = p.edit().putString("ttsModel", v).apply()

    var conversation: Boolean
        get() = p.getBoolean("conversation", true)
        set(v) = p.edit().putBoolean("conversation", v).apply()

    var chat: String
        get() = p.getString("chat", "") ?: ""
        set(v) = p.edit().putString("chat", v).apply()

    fun exportJson(): String {
        val root = org.json.JSONObject()
        for ((k, v) in p.all) {
            // Secrets, crash traces and anti-scam history never leave the app
            // through manual export or automatic settings backups.
            if (k in EXCLUDED_BACKUP_KEYS) continue
            val o = org.json.JSONObject()
            when (v) {
                is String -> { o.put("t", "s"); o.put("v", v) }
                is Int -> { o.put("t", "i"); o.put("v", v) }
                is Long -> { o.put("t", "l"); o.put("v", v) }
                is Float -> { o.put("t", "f"); o.put("v", v.toDouble()) }
                is Boolean -> { o.put("t", "b"); o.put("v", v) }
                is Set<*> -> { o.put("t", "ss"); o.put("v", org.json.JSONArray(v.map { it.toString() })) }
                else -> continue
            }
            root.put(k, o)
        }
        return root.toString(2)
    }

    fun importJson(json: String) {
        val root = org.json.JSONObject(json)
        val e = p.edit()
        val keys = root.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            // Never import secrets, crash data or anti-scam history from a settings file.
            if (k in EXCLUDED_BACKUP_KEYS) continue
            val o = root.getJSONObject(k)
            when (o.getString("t")) {
                "s" -> e.putString(k, o.getString("v"))
                "i" -> e.putInt(k, o.getInt("v"))
                "l" -> e.putLong(k, o.getLong("v"))
                "f" -> e.putFloat(k, o.getDouble("v").toFloat())
                "b" -> e.putBoolean(k, o.getBoolean("v"))
                "ss" -> {
                    val arr = o.getJSONArray("v")
                    val set = HashSet<String>()
                    for (i in 0 until arr.length()) set.add(arr.getString(i))
                    e.putStringSet(k, set)
                }
            }
        }
        e.apply()
    }

    var stepDay: String
        get() = p.getString("stepDay", "") ?: ""
        set(v) = p.edit().putString("stepDay", v).apply()

    var stepBase: Float
        get() = p.getFloat("stepBase", 0f)
        set(v) = p.edit().putFloat("stepBase", v).apply()

    /** "lat;lon;time;accuracy;note" of the parked car. */

    var notifAsked: Boolean
        get() = p.getBoolean("notifAsked", false)
        set(v) = p.edit().putBoolean("notifAsked", v).apply()

    /** Experimental Stark status bar over all apps (needs the agent accessibility service). */
    var globalBar: Boolean
        get() = p.getBoolean("globalBar", true)
        set(v) = p.edit().putBoolean("globalBar", v).apply()

    /** Full-screen Stark interface: immersive launcher, own bars/panels and overlays. */
    var fullHud: Boolean
        get() = p.getBoolean("fullHud", false)
        set(v) = p.edit().putBoolean("fullHud", v).apply()

    /** True after the user confirmed the first full-HUD activation. */
    var fullHudConfirmed: Boolean
        get() = p.getBoolean("fullHudConfirmed", false)
        set(v) = p.edit().putBoolean("fullHudConfirmed", v).apply()

    /** Optional inward edge swipes over other apps (needs the agent service). */
    var edgeGestures: Boolean
        get() = p.getBoolean("edgeGestures", false)
        set(v) = p.edit().putBoolean("edgeGestures", v).apply()

    /**
     * Opt-in "TYLKO STARK" shell mode. Missing values from older versions
     * resolve to false, so an update never changes the current interface.
     */
    var tylkoStark: Boolean
        get() = TylkoStarkLogic.resolveModeEnabled(
            if (p.contains("tylkoStark")) p.getBoolean("tylkoStark", false) else null
        )
        set(v) = p.edit().putBoolean("tylkoStark", v).apply()

    /** Optional Stark screen shown after Android's own unlock. Default off. */
    var starkLockScreen: Boolean
        get() = p.getBoolean("starkLockScreen", false)
        set(v) = p.edit().putBoolean("starkLockScreen", v).apply()

    /** Packages where Stark gesture strips must never appear. */
    var gestureExceptions: Set<String>
        get() = TylkoStarkLogic.normalizeExceptions(p.getStringSet("gestureExceptions", null) ?: emptySet())
        set(v) = p.edit()
            .putStringSet("gestureExceptions", HashSet(TylkoStarkLogic.normalizeExceptions(v)))
            .apply()

    fun gestureAction(zone: TylkoStarkLogic.GestureZone): TylkoStarkLogic.GestureAction =
        TylkoStarkLogic.GestureAction.fromId(
            p.getString("gesture_${zone.id}", null),
            zone.defaultAction
        )

    fun setGestureAction(zone: TylkoStarkLogic.GestureZone, action: TylkoStarkLogic.GestureAction) {
        p.edit().putString("gesture_${zone.id}", action.id).apply()
    }

    /** Privacy-limited, redacted anti-scam history; excluded from backups. */
    var scamHistory: String
        get() = p.getString("scamHistory", "") ?: ""
        set(v) = p.edit().putString("scamHistory", v).apply()

    /** Serialized user-defined voice protocols (see PackageLogic). */
    var customProtocols: String
        get() = p.getString("customProtocols", "") ?: ""
        set(v) = p.edit().putString("customProtocols", v).apply()

    /** Daily automatic settings backup in app-private storage. */
    var autoBackup: Boolean
        get() = p.getBoolean("autoBackup", true)
        set(v) = p.edit().putBoolean("autoBackup", v).apply()

    var lastAutoBackup: Long
        get() = p.getLong("lastAutoBackup", 0L)
        set(v) = p.edit().putLong("lastAutoBackup", v).apply()

    // ---------- maximum package after #56 ----------

    var liveModel: String
        get() = p.getString("liveModel", "gemini-live-1") ?: "gemini-live-1"
        set(v) = p.edit().putString("liveModel", v.trim()).apply()

    var liveVoice: String
        get() = p.getString("liveVoice", "Charon") ?: "Charon"
        set(v) = p.edit().putString("liveVoice", v).apply()

    var liveBargeSensitivity: String
        get() = LiveEchoGate.normalizeSensitivity(p.getString("liveBargeSensitivity", LiveEchoGate.SENSITIVITY_NORMAL) ?: LiveEchoGate.SENSITIVITY_NORMAL)
        set(v) = p.edit().putString("liveBargeSensitivity", LiveEchoGate.normalizeSensitivity(v)).apply()

    var tasks: String
        get() = p.getString("tasks", "") ?: ""
        set(v) = p.edit().putString("tasks", v).apply()

    var eveningBriefing: Boolean
        get() = p.getBoolean("eveningBriefing", true)
        set(v) = p.edit().putBoolean("eveningBriefing", v).apply()

    var eveningBriefDay: String
        get() = p.getString("eveningBriefDay", "") ?: ""
        set(v) = p.edit().putString("eveningBriefDay", v).apply()

    // ---------- Automatyzacje Jarvisa (reguły telefonu) ----------
    // Nowe reguły są domyślnie WYŁĄCZONE, także po aktualizacji aplikacji:
    // włącza je dopiero użytkownik w ekranie Automatyzacje Jarvisa.
    // Ustawienia jadą w kopii ustawień jak inne preferencje; hasła kopii
    // tu nie ma i nigdy nie będzie.

    var autoMorningEnabled: Boolean
        get() = p.getBoolean("autoMorningEnabled", false)
        set(v) = p.edit().putBoolean("autoMorningEnabled", v).apply()

    var autoMorningTime: String
        get() = AutomationLogic.timeOrDefault(
            p.getString("autoMorningTime", null), AutomationLogic.DEFAULT_MORNING_TIME
        )
        set(v) = p.edit().putString(
            "autoMorningTime",
            AutomationLogic.timeOrDefault(v, AutomationLogic.DEFAULT_MORNING_TIME)
        ).apply()

    var autoEveningBackupEnabled: Boolean
        get() = p.getBoolean("autoEveningBackupEnabled", false)
        set(v) = p.edit().putBoolean("autoEveningBackupEnabled", v).apply()

    var autoEveningBackupTime: String
        get() = AutomationLogic.timeOrDefault(
            p.getString("autoEveningBackupTime", null), AutomationLogic.DEFAULT_EVENING_TIME
        )
        set(v) = p.edit().putString(
            "autoEveningBackupTime",
            AutomationLogic.timeOrDefault(v, AutomationLogic.DEFAULT_EVENING_TIME)
        ).apply()

    var autoLowBatteryEnabled: Boolean
        get() = p.getBoolean("autoLowBatteryEnabled", false)
        set(v) = p.edit().putBoolean("autoLowBatteryEnabled", v).apply()

    var autoLowBatteryThreshold: Int
        get() = AutomationLogic.normalizeThreshold(
            p.getInt("autoLowBatteryThreshold", AutomationLogic.DEFAULT_BATTERY_THRESHOLD)
        )
        set(v) = p.edit().putInt(
            "autoLowBatteryThreshold", AutomationLogic.normalizeThreshold(v)
        ).apply()

    // Stan wykonania (ochrona przed podwójnym odpaleniem tego samego dnia
    // i przed spamem propozycji baterii w jednym cyklu rozładowania).
    var autoMorningLastDay: String
        get() = p.getString("autoMorningLastDay", "") ?: ""
        set(v) = p.edit().putString("autoMorningLastDay", v).apply()

    var autoEveningBackupLastDay: String
        get() = p.getString("autoEveningBackupLastDay", "") ?: ""
        set(v) = p.edit().putString("autoEveningBackupLastDay", v).apply()

    var autoBatteryNotified: Boolean
        get() = p.getBoolean("autoBatteryNotified", false)
        set(v) = p.edit().putBoolean("autoBatteryNotified", v).apply()

    var habitLearning: Boolean
        get() = p.getBoolean("habitLearning", true)
        set(v) = p.edit().putBoolean("habitLearning", v).apply()

    var habitEvents: String
        get() = p.getString("habitEvents", "") ?: ""
        set(v) = p.edit().putString("habitEvents", v).apply()

    var screenHistory: String
        get() = p.getString("screenHistory", "") ?: ""
        set(v) = p.edit().putString("screenHistory", v).apply()

    var folders: String
        get() = p.getString("folders", "") ?: ""
        set(v) = p.edit().putString("folders", v).apply()

    var pinnedApps: List<String>
        get() = (p.getString("pinnedApps", "") ?: "").split("|").filter { it.isNotBlank() }
        set(v) = p.edit().putString("pinnedApps", v.distinct().take(24).joinToString("|")).apply()

    var iconStyle: String
        get() {
            val stored = if (p.contains("iconStyle")) p.getString("iconStyle", null) else null
            val explicit = p.getBoolean("iconStyleExplicit", false)
            val version = p.getInt("iconStyleVersion", 0)
            val resolved = MegaLogic.resolveIconStyle(stored, explicit, version)
            if (version < MegaLogic.ICON_STYLE_MIGRATION_VERSION || stored != resolved) {
                // One-time repair for the #66 regression. The explicit flag is
                // left untouched, so a later conscious choice is never undone.
                p.edit()
                    .putString("iconStyle", resolved)
                    .putInt("iconStyleVersion", MegaLogic.ICON_STYLE_MIGRATION_VERSION)
                    .apply()
            }
            return resolved
        }
        set(v) {
            p.edit()
                .putString("iconStyle", MegaLogic.normalizeIconStyle(v))
                .putBoolean("iconStyleExplicit", true)
                .putInt("iconStyleVersion", MegaLogic.ICON_STYLE_MIGRATION_VERSION)
                .apply()
        }

    var reducedMotion: Boolean
        get() = p.getBoolean("reducedMotion", false)
        set(v) = p.edit().putBoolean("reducedMotion", v).apply()

    var bootAnimation: Boolean
        get() = p.getBoolean("bootAnimation", true)
        set(v) = p.edit().putBoolean("bootAnimation", v).apply()

    var widgetIds: String
        get() = p.getString("widgetIds", "") ?: ""
        set(v) = p.edit().putString("widgetIds", v).apply()

    var biometricLock: Boolean
        get() = p.getBoolean("biometricLock", false)
        set(v) = p.edit().putBoolean("biometricLock", v).apply()

    var lastCrashAt: Long
        get() = p.getLong("lastCrashAt", 0L)
        set(v) = p.edit().putLong("lastCrashAt", v).apply()

    var tvMac: String
        get() = p.getString("tvMac", "") ?: ""
        set(v) = p.edit().putString("tvMac", v.trim()).apply()

    var tvHost: String
        get() = p.getString("tvHost", "") ?: ""
        set(v) = p.edit().putString("tvHost", v.trim()).apply()

    var tvAppUrl: String
        get() = p.getString("tvAppUrl", "") ?: ""
        set(v) = p.edit().putString("tvAppUrl", v.trim()).apply()

    var tvModel: String
        get() = p.getString("tvModel", "") ?: ""
        set(v) = p.edit().putString("tvModel", v.trim().take(80)).apply()

    var findPhoneEnabled: Boolean
        get() = p.getBoolean("findPhoneEnabled", false)
        set(v) = p.edit().putBoolean("findPhoneEnabled", v).apply()

    var findPhoneMode: String
        get() = p.getString("findPhoneMode", "gwizd") ?: "gwizd"
        set(v) = p.edit().putString("findPhoneMode", v).apply()

    var findPhoneSensitivity: Float
        get() = p.getFloat("findPhoneSensitivity", 1f)
        set(v) = p.edit().putFloat("findPhoneSensitivity", v.coerceIn(0.5f, 2f)).apply()

    var helmetCaptions: Boolean
        get() = p.getBoolean("helmetCaptions", false)
        set(v) = p.edit().putBoolean("helmetCaptions", v).apply()

    var captionLanguage: String
        get() = p.getString("captionLanguage", "en") ?: "en"
        set(v) = p.edit().putString("captionLanguage", v).apply()

    var radarRadiusM: Int
        get() = p.getInt("radarRadiusM", 1000)
        set(v) = p.edit().putInt("radarRadiusM", v.coerceIn(300, 3000)).apply()
}
