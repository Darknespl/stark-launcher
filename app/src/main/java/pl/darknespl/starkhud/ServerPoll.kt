package pl.darknespl.starkhud

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock

// Okresowe sprawdzanie serwera Stark Control bez WorkManagera (brak takiej
// zależności w projekcie): AlarmManager w trybie inexact co ok. 15 minut
// plus sprawdzenie przy otwarciu aplikacji. To NIE jest push — polecenia
// z panelu i powiadomienia docierają przy najbliższym sprawdzeniu, a po
// restarcie telefonu alarm wraca dopiero po pierwszym otwarciu Stark HUD
// (świadomie bez uprawnienia RECEIVE_BOOT_COMPLETED).
object ServerPoll {

    const val CHANNEL_ID = "stark_server"
    const val CHANNEL_NAME = "Serwer Stark"
    private const val REQUEST_CODE = 741

    private fun pendingIntent(ctx: Context): PendingIntent {
        val intent = Intent(ctx, ServerPollReceiver::class.java)
        return PendingIntent.getBroadcast(
            ctx,
            REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    // Ustawia okresowy alarm, gdy urządzenie jest sparowane; inaczej kasuje.
    fun schedule(ctx: Context) {
        val app = ctx.applicationContext
        val alarm = app.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        if (!ServerLink.isPaired(app)) {
            alarm.cancel(pendingIntent(app))
            return
        }
        val intervalMs = ServerLink.pollIntervalSeconds(app) * 1000L
        try {
            alarm.setInexactRepeating(
                AlarmManager.ELAPSED_REALTIME_WAKEUP,
                SystemClock.elapsedRealtime() + intervalMs,
                intervalMs,
                pendingIntent(app)
            )
        } catch (_: Exception) {
            // Brak zgody na alarmy dokładne nie dotyczy trybu inexact, ale
            // gdyby producent zablokował alarm, polling przy otwarciu
            // aplikacji nadal działa.
        }
    }

    fun cancel(ctx: Context) {
        val app = ctx.applicationContext
        val alarm = app.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        try {
            alarm.cancel(pendingIntent(app))
        } catch (_: Exception) {
        }
    }

    // Powiadomienie Androida w kanale „Serwer Stark”; klik otwiera Centrum
    // serwera albo wskazany panel (np. "automations" dla briefingu).
    fun notify(ctx: Context, title: String, body: String, id: Int, panel: String = "server") {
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
                .apply { description = "Nowy build, awarie i polecenia z panelu Stark Control" }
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
        val notification = Notification.Builder(app, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(Notification.BigTextStyle().bigText(body))
            .setContentIntent(pending)
            .setAutoCancel(true)
            .build()
        try {
            nm.notify(id, notification)
        } catch (_: Exception) {
        }
    }
}

// Odbiornik alarmu okresowego sprawdzania; heartbeat leci w wątku tła.
class ServerPollReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val app = context.applicationContext
        if (!ServerLink.isPaired(app)) return
        val pending = goAsync()
        Thread {
            try {
                ServerLink.heartbeat(app)
            } catch (_: Exception) {
                // Stan offline i ewentualne powiadomienie ustawia ServerLink.
            } finally {
                ServerPoll.schedule(app)
                pending.finish()
            }
        }.start()
    }
}
