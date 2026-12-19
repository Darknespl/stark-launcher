package pl.darknespl.starkhud

import android.app.ActivityOptions
import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/** Feeds the Stark status bar and notification center with the phone's notifications. */
class NotifService : NotificationListenerService() {

    class ActionItem(
        val title: String,
        val intent: PendingIntent?,
        val needsReply: Boolean
    )

    class Item(
        val key: String,
        val pkg: String,
        val app: String,
        val title: String,
        val text: String,
        val time: Long,
        val icon: Bitmap?,
        val clearable: Boolean,
        val intent: PendingIntent?,
        val groupKey: String? = null,
        val actions: List<ActionItem> = emptyList()
    )

    companion object {
        @Volatile
        var instance: NotifService? = null

        @Volatile
        var items: List<Item> = emptyList()
            private set

        private val listeners = LinkedHashSet<() -> Unit>()
        private val main = Handler(Looper.getMainLooper())

        fun listen(l: () -> Unit) = synchronized(listeners) { listeners.add(l) }
        fun unlisten(l: () -> Unit) = synchronized(listeners) { listeners.remove(l) }

        private fun fire() {
            val ls = synchronized(listeners) { listeners.toList() }
            main.post { ls.forEach { it() } }
        }

        fun enabled(ctx: Context): Boolean = try {
            Settings.Secure.getString(ctx.contentResolver, "enabled_notification_listeners")?.contains(ctx.packageName) == true
        } catch (_: Exception) {
            false
        }

        fun open(ctx: Context, it: Item) {
            val pi = it.intent ?: return
            try {
                if (Build.VERSION.SDK_INT >= 34) {
                    val o = ActivityOptions.makeBasic()
                        .setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
                    pi.send(ctx, 0, null, null, null, null, o.toBundle())
                } else {
                    pi.send()
                }
            } catch (_: Exception) {
            }
            if (it.clearable) dismiss(it)
        }

        fun dismiss(it: Item) {
            try {
                instance?.cancelNotification(it.key)
            } catch (_: Exception) {
            }
        }

        fun dismissAll() {
            try {
                instance?.cancelAllNotifications()
            } catch (_: Exception) {
            }
        }

        /** Snoozing is Android's public-API way to mute one notification. */
        fun snooze(it: Item, hours: Int = 1) {
            try {
                instance?.snoozeNotification(it.key, TylkoStarkLogic.snoozeDurationMs(hours))
            } catch (_: Exception) {
            }
        }

        fun runAction(ctx: Context, item: Item, action: ActionItem) {
            if (action.needsReply) {
                // RemoteInput replies need the originating app's UI; opening
                // the notification is safer than sending an empty reply.
                open(ctx, item)
                return
            }
            val pi = action.intent ?: return
            try {
                if (Build.VERSION.SDK_INT >= 34) {
                    val o = ActivityOptions.makeBasic()
                        .setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
                    pi.send(ctx, 0, null, null, null, null, o.toBundle())
                } else {
                    pi.send()
                }
            } catch (_: Exception) {
            }
        }
    }

    private val icons = HashMap<String, Bitmap?>()

    override fun onListenerConnected() {
        instance = this
        rebuild()
    }

    override fun onListenerDisconnected() {
        instance = null
        items = emptyList()
        fire()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) = rebuild()

    override fun onNotificationRemoved(sbn: StatusBarNotification?) = rebuild()

    private fun toBitmap(d: Drawable?): Bitmap? {
        if (d == null) return null
        return try {
            val s = (24 * resources.displayMetrics.density).toInt()
            val b = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
            val c = Canvas(b)
            d.setBounds(0, 0, s, s)
            d.draw(c)
            b
        } catch (_: Exception) {
            null
        }
    }

    private fun iconFor(sbn: StatusBarNotification): Bitmap? {
        // Icon.getResId() exists from API 28; minSdk is 26.
        val rid = if (Build.VERSION.SDK_INT >= 28) {
            try {
                sbn.notification.smallIcon?.resId ?: 0
            } catch (_: Exception) {
                sbn.id
            }
        } else {
            sbn.id
        }
        val k = sbn.packageName + ":" + rid
        if (icons.containsKey(k)) return icons[k]
        val b = try {
            toBitmap(sbn.notification.smallIcon?.loadDrawable(this))
        } catch (_: Exception) {
            null
        } ?: try {
            toBitmap(packageManager.getApplicationIcon(sbn.packageName))
        } catch (_: Exception) {
            null
        }
        icons[k] = b
        return b
    }

    private fun rebuild() {
        val list = try {
            activeNotifications ?: emptyArray()
        } catch (_: Exception) {
            emptyArray()
        }
        val out = ArrayList<Item>()
        for (sbn in list) {
            if (sbn.packageName == packageName) continue
            val n = sbn.notification
            if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) continue
            val ex = n.extras
            val title = ex.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
            val text = (ex.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: ex.getCharSequence(Notification.EXTRA_TEXT))?.toString().orEmpty()
            if (title.isEmpty() && text.isEmpty()) continue
            val app = try {
                packageManager.getApplicationLabel(packageManager.getApplicationInfo(sbn.packageName, 0)).toString()
            } catch (_: Exception) {
                sbn.packageName
            }
            val actions = n.actions?.mapNotNull { action ->
                val label = action.title?.toString()?.trim().orEmpty()
                if (label.isEmpty()) null else ActionItem(
                    label,
                    action.actionIntent,
                    !action.remoteInputs.isNullOrEmpty()
                )
            } ?: emptyList()
            out.add(
                Item(
                    sbn.key,
                    sbn.packageName,
                    app,
                    title,
                    text,
                    sbn.postTime,
                    iconFor(sbn),
                    sbn.isClearable,
                    n.contentIntent,
                    sbn.groupKey,
                    actions
                )
            )
        }
        items = out.sortedByDescending { it.time }
        fire()
    }
}
