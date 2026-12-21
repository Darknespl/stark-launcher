package pl.darknespl.starkhud

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.os.BatteryManager
import android.os.Build
import android.os.SystemClock
import android.provider.Settings

// Warstwa Androida Automatyzacji Jarvisa: alarmy reguł telefonu,
// powiadomienia HUD i wykonanie reguł. Czyste decyzje są w AutomationLogic.
//
// Bez WorkManagera i bez nowych uprawnień (jak ServerPoll): reguły dzienne
// ustawia AlarmManager w trybie niedokładnym (setAndAllowWhileIdle), więc
// briefing/przypomnienie mogą przesunąć się o kilka minut, a po restarcie
// telefonu alarmy wracają po pierwszym otwarciu Stark HUD. Niska bateria
// jest sprawdzana okresowo co ok. 30 minut oraz przy otwarciu aplikacji i
// przy zmianie poziomu baterii w HUD. Żadna reguła sama nie zmienia
// ustawień telefonu; hasło kopii ustawień nigdy nie jest przechowywane.
object JarvisAutomations {

    const val CHANNEL_ID = "jarvis_automations"
    const val CHANNEL_NAME = "Automatyzacje Jarvisa"

    const val EXTRA_RULE = "automation_rule"

    private const val REQ_MORNING = 751
    private const val REQ_EVENING = 752
    private const val REQ_BATTERY = 753
    private const val BATTERY_CHECK_MS = 30L * 60L * 1000L

    const val NOTIF_MORNING = 1751
    const val NOTIF_EVENING = 1752
    const val NOTIF_BATTERY = 1753
    const val NOTIF_TEST = 1754

    fun settings(ctx: Context): AutomationLogic.Settings {
        val p = Prefs(ctx)
        return AutomationLogic.Settings(
            morningEnabled = p.autoMorningEnabled,
            morningTime = p.autoMorningTime,
            eveningBackupEnabled = p.autoEveningBackupEnabled,
            eveningBackupTime = p.autoEveningBackupTime,
            lowBatteryEnabled = p.autoLowBatteryEnabled,
            lowBatteryThreshold = p.autoLowBatteryThreshold
        )
    }

    fun activeLocalCount(ctx: Context): Int = settings(ctx).activeCount

    // ---------- planowanie alarmów ----------

    private fun pendingIntent(ctx: Context, requestCode: Int, rule: String): PendingIntent {
        val intent = Intent(ctx, AutomationReceiver::class.java)
            .putExtra(EXTRA_RULE, rule)
        return PendingIntent.getBroadcast(
            ctx,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    // Ustawia alarmy włączonych reguł i kasuje alarmy wyłączonych. Wołane
    // przy otwarciu aplikacji, po zmianie ustawień reguł i po wykonaniu
    // reguły dziennej (następny termin = jutro o tej samej godzinie).
    fun schedule(ctx: Context) {
        val app = ctx.applicationContext
        val alarm = app.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val s = settings(app)
        val now = System.currentTimeMillis()
        try {
            if (s.morningEnabled) {
                alarm.setAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    AutomationLogic.nextDailyMillis(now, s.morningTime),
                    pendingIntent(app, REQ_MORNING, AutomationLogic.RULE_MORNING_BRIEFING)
                )
            } else {
                alarm.cancel(pendingIntent(app, REQ_MORNING, AutomationLogic.RULE_MORNING_BRIEFING))
            }
            if (s.eveningBackupEnabled) {
                alarm.setAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    AutomationLogic.nextDailyMillis(now, s.eveningBackupTime),
                    pendingIntent(app, REQ_EVENING, AutomationLogic.RULE_EVENING_BACKUP)
                )
            } else {
                alarm.cancel(pendingIntent(app, REQ_EVENING, AutomationLogic.RULE_EVENING_BACKUP))
            }
            if (s.lowBatteryEnabled) {
                alarm.setInexactRepeating(
                    AlarmManager.ELAPSED_REALTIME_WAKEUP,
                    SystemClock.elapsedRealtime() + BATTERY_CHECK_MS,
                    BATTERY_CHECK_MS,
                    pendingIntent(app, REQ_BATTERY, AutomationLogic.RULE_LOW_BATTERY)
                )
            } else {
                alarm.cancel(pendingIntent(app, REQ_BATTERY, AutomationLogic.RULE_LOW_BATTERY))
            }
        } catch (_: Exception) {
            // Gdyby producent zablokował alarm, reguły nadal działają przy
            // otwarciu aplikacji (checkOnOpen) i z akcji testowych.
        }
    }

    // Sprawdzenie przy otwarciu aplikacji: przywraca alarmy po restarcie
    // telefonu i łapie niską baterię bez czekania na okresowy alarm.
    fun checkOnOpen(ctx: Context) {
        schedule(ctx)
        checkBattery(ctx)
    }

    // ---------- powiadomienia HUD ----------

    // Powiadomienie automatyzacji; klik otwiera wskazany panel HUD
    // ("automations" albo "server"). [batteryAction] dokleja przycisk
    // otwierający systemowe ustawienia baterii — decyzję o trybie
    // oszczędnym podejmuje tam użytkownik, aplikacja niczego nie zmienia.
    fun notify(
        ctx: Context,
        title: String,
        body: String,
        id: Int,
        panel: String = "automations",
        batteryAction: Boolean = false
    ) {
        val app = ctx.applicationContext
        if (Build.VERSION.SDK_INT >= 33 &&
            app.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) return
        val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return
        // minSdk 26, więc kanały powiadomień są zawsze dostępne.
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, CHANNEL_NAME, NotificationManager.IMPORTANCE_DEFAULT)
                .apply {
                    description =
                        "Poranny briefing, przypomnienie o kopii ustawień i propozycja oszczędzania baterii"
                }
        )
        val openIntent = Intent(app, MainActivity::class.java).apply {
            putExtra("open_panel", panel)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val pending = PendingIntent.getActivity(
            app,
            id,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = Notification.Builder(app, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(Notification.BigTextStyle().bigText(body))
            .setContentIntent(pending)
            .setAutoCancel(true)
        if (batteryAction) {
            batterySettingsIntent().let { settingsIntent ->
                val actionPending = PendingIntent.getActivity(
                    app,
                    id + 500,
                    settingsIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                builder.addAction(
                    Notification.Action.Builder(
                        Icon.createWithResource(app, R.drawable.ic_launcher),
                        "Ustawienia baterii",
                        actionPending
                    ).build()
                )
            }
        }
        try {
            nm.notify(id, builder.build())
        } catch (_: Exception) {
        }
    }

    // Systemowe ustawienia oszczędzania baterii. Gdy producent ich nie
    // udostępnia, wywołujący łapie wyjątek startActivity i otwiera ogólny
    // ekran baterii (android.intent.action.POWER_USAGE_SUMMARY).
    fun batterySettingsIntent(): Intent = Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS)

    // ---------- wykonanie reguł ----------

    // Poranny briefing z danych dostępnych w tle (bez pogody i kalendarza —
    // te dokłada wersja w aplikacji). [extra] to np. treść przysłana przez
    // serwer w poleceniu morning_briefing.
    fun briefingBody(ctx: Context, extra: String = "", test: Boolean = false): String {
        val app = ctx.applicationContext
        val prefs = Prefs(app)
        val openTasks = try {
            MegaLogic.decodeTasks(prefs.tasks).count { !it.done }
        } catch (_: Exception) {
            -1
        }
        val serverSummary = if (ServerLink.isPaired(app)) ServerLink.lastSummary(app) else ""
        return AutomationLogic.briefingText(
            batteryPercent = ServerLink.batteryPercent(app),
            charging = isCharging(app),
            openTasks = openTasks,
            serverSummary = serverSummary,
            extra = extra,
            test = test
        )
    }

    fun fireMorningBriefing(ctx: Context, extra: String = "", test: Boolean = false): String {
        val app = ctx.applicationContext
        val body = briefingBody(app, extra, test)
        notify(
            app,
            if (test) "TEST · Poranny briefing Jarvisa" else "Poranny briefing Jarvisa",
            body,
            if (test) NOTIF_TEST else NOTIF_MORNING,
            panel = "automations"
        )
        if (!test) Journal.add(app, "JARVIS", "Automatyzacja: poranny briefing.")
        return body
    }

    fun backupReminderBody(ctx: Context, extra: String = "", test: Boolean = false): String {
        val app = ctx.applicationContext
        val lastLocal = try {
            SettingsBackup.describeLatest(app)
        } catch (_: Exception) {
            ""
        }
        return AutomationLogic.backupReminderText(
            lastLocalBackupLabel = lastLocal,
            serverRevision = if (ServerLink.isPaired(app)) ServerLink.syncRevision(app) else 0L,
            extra = extra,
            test = test
        )
    }

    // Przypomnienie o kopii: tylko powiadomienie. Wysyłka kopii wymaga hasła
    // podanego przez użytkownika w Centrum serwera — hasła nie przechowujemy,
    // więc automatyzacja sama kopii nie wyśle.
    fun fireEveningBackupReminder(
        ctx: Context,
        extra: String = "",
        test: Boolean = false
    ): String {
        val app = ctx.applicationContext
        val body = backupReminderBody(app, extra, test)
        notify(
            app,
            if (test) "TEST · Kopia ustawień" else "Kopia ustawień — przypomnienie Jarvisa",
            body,
            if (test) NOTIF_TEST else NOTIF_EVENING,
            panel = "server"
        )
        if (!test) Journal.add(app, "JARVIS", "Automatyzacja: wieczorne przypomnienie o kopii ustawień.")
        return body
    }

    fun isCharging(ctx: Context): Boolean {
        return try {
            val intent = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
            status == BatteryManager.BATTERY_STATUS_CHARGING ||
                status == BatteryManager.BATTERY_STATUS_FULL
        } catch (_: Exception) {
            false
        }
    }

    // Kontrola reguły niskiej baterii. Zwraca treść propozycji, gdy właśnie
    // wysłano powiadomienie; null w przeciwnym razie. Niczego nie zmienia
    // w ustawieniach telefonu — to wyłącznie propozycja dla użytkownika.
    fun checkBattery(
        ctx: Context,
        levelPercent: Int = -1,
        charging: Boolean? = null
    ): String? {
        val app = ctx.applicationContext
        val prefs = Prefs(app)
        val level = if (levelPercent in 0..100) levelPercent else ServerLink.batteryPercent(app)
        val decision = AutomationLogic.batteryDecision(
            enabled = prefs.autoLowBatteryEnabled,
            levelPercent = level,
            charging = charging ?: isCharging(app),
            threshold = prefs.autoLowBatteryThreshold,
            alreadyNotified = prefs.autoBatteryNotified
        )
        return when (decision) {
            AutomationLogic.BatteryDecision.NOTIFY -> {
                prefs.autoBatteryNotified = true
                val body = AutomationLogic.lowBatteryText(level, prefs.autoLowBatteryThreshold)
                notify(
                    app,
                    "Niska bateria — propozycja Jarvisa",
                    body,
                    NOTIF_BATTERY,
                    panel = "automations",
                    batteryAction = true
                )
                Journal.add(app, "JARVIS", "Automatyzacja: propozycja oszczędzania baterii przy $level%.")
                body
            }
            AutomationLogic.BatteryDecision.RESET -> {
                prefs.autoBatteryNotified = false
                null
            }
            AutomationLogic.BatteryDecision.NONE -> null
        }
    }

    // Akcja testowa: prawdziwe powiadomienie HUD z wymyśloną treścią,
    // jawnie oznaczone jako TEST. Nic nie jest wysyłane na serwer.
    fun fireTestNotification(ctx: Context): String {
        val body = "TEST — tak wygląda powiadomienie Automatyzacji Jarvisa, sir. " +
            "Nic nie zostało wysłane ani zmienione."
        notify(ctx, "TEST · Automatyzacje Jarvisa", body, NOTIF_TEST, panel = "automations")
        return body
    }

    // Wykonanie reguły dziennej z alarmu, z ochroną przed podwójnym
    // odpaleniem tego samego dnia. Po wykonaniu planuje następny termin.
    fun fireDailyRule(ctx: Context, rule: String) {
        val app = ctx.applicationContext
        val prefs = Prefs(app)
        val today = AutomationLogic.dayKey(System.currentTimeMillis())
        when (rule) {
            AutomationLogic.RULE_MORNING_BRIEFING -> {
                if (AutomationLogic.shouldFireDaily(
                        prefs.autoMorningEnabled, prefs.autoMorningLastDay, today
                    )
                ) {
                    prefs.autoMorningLastDay = today
                    fireMorningBriefing(app)
                }
            }
            AutomationLogic.RULE_EVENING_BACKUP -> {
                if (AutomationLogic.shouldFireDaily(
                        prefs.autoEveningBackupEnabled, prefs.autoEveningBackupLastDay, today
                    )
                ) {
                    prefs.autoEveningBackupLastDay = today
                    fireEveningBackupReminder(app)
                }
            }
            AutomationLogic.RULE_LOW_BATTERY -> checkBattery(app)
        }
        schedule(app)
    }
}

// Odbiornik alarmów Automatyzacji Jarvisa (reguły telefonu, bez parowania
// z serwerem). Eksportowany=false w manifeście, bez nowych uprawnień.
class AutomationReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val rule = intent?.getStringExtra(JarvisAutomations.EXTRA_RULE).orEmpty()
        if (rule.isBlank()) return
        try {
            JarvisAutomations.fireDailyRule(context.applicationContext, rule)
        } catch (_: Exception) {
            // Alarm nie może wywrócić aplikacji; następne otwarcie HUD
            // zaplanuje reguły od nowa (checkOnOpen).
        }
    }
}
