package pl.darknespl.starkhud

import android.content.ContentUris
import android.content.Context
import android.provider.CalendarContract
import android.provider.ContactsContract
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

object Contacts {
    class Hit(val name: String, val number: String)

    fun find(ctx: Context, query: String): Hit? {
        val q = query.trim().trimEnd('.', ',', '!', '?')
        if (q.isEmpty()) return null
        val candidates = LinkedHashSet<String>()
        candidates.add(q)
        if (q.length >= 4) candidates.add(q.dropLast(1))
        if (q.length >= 5) candidates.add(q.dropLast(2))
        val first = q.substringBefore(' ')
        if (first != q && first.length >= 3) {
            candidates.add(first)
            if (first.length >= 4) candidates.add(first.dropLast(1))
            if (first.length >= 5) candidates.add(first.dropLast(2))
        }
        val proj = arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER
        )
        for (c in candidates) {
            val cur = ctx.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                proj,
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " LIKE ?",
                arrayOf("%$c%"),
                ContactsContract.CommonDataKinds.Phone.IS_SUPER_PRIMARY + " DESC"
            ) ?: continue
            cur.use {
                if (it.moveToFirst()) {
                    val name = it.getString(0) ?: c
                    val num = it.getString(1)
                    if (!num.isNullOrBlank()) return Hit(name, num)
                }
            }
        }
        return null
    }
}

object Cal {
    class Ev(val title: String, val begin: Long, val allDay: Boolean)

    fun upcoming(ctx: Context, hours: Int, max: Int): List<Ev> {
        val now = System.currentTimeMillis()
        val b = CalendarContract.Instances.CONTENT_URI.buildUpon()
        ContentUris.appendId(b, now - 12 * 3600_000L)
        ContentUris.appendId(b, now + hours * 3600_000L)
        val out = ArrayList<Ev>()
        val cur = ctx.contentResolver.query(
            b.build(),
            arrayOf(
                CalendarContract.Instances.TITLE,
                CalendarContract.Instances.BEGIN,
                CalendarContract.Instances.END,
                CalendarContract.Instances.ALL_DAY
            ),
            null, null,
            CalendarContract.Instances.BEGIN + " ASC"
        ) ?: return out
        cur.use {
            while (it.moveToNext() && out.size < max) {
                val end = it.getLong(2)
                if (end < now) continue
                out.add(Ev(it.getString(0) ?: "(bez tytułu)", it.getLong(1), it.getInt(3) == 1))
            }
        }
        return out
    }

    fun dayLabel(ms: Long): String {
        val a = Calendar.getInstance()
        val b = Calendar.getInstance().apply { timeInMillis = ms }
        val diff = (b.get(Calendar.YEAR) * 400 + b.get(Calendar.DAY_OF_YEAR)) - (a.get(Calendar.YEAR) * 400 + a.get(Calendar.DAY_OF_YEAR))
        return when (diff) {
            0 -> "DZIŚ"
            1 -> "JUTRO"
            else -> SimpleDateFormat("EEE d.MM", Locale("pl", "PL")).format(Date(ms)).uppercase(Locale("pl", "PL"))
        }
    }

    fun short(e: Ev): String {
        val time = if (e.allDay) "" else " " + SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(e.begin))
        return dayLabel(e.begin) + time + "  ·  " + e.title
    }

    fun spoken(e: Ev): String {
        val day = dayLabel(e.begin).lowercase(Locale("pl", "PL"))
        val time = if (e.allDay) "" else " o " + SimpleDateFormat("H:mm", Locale.getDefault()).format(Date(e.begin))
        return "$day$time: ${e.title}"
    }
}
