package pl.darknespl.starkhud

import android.content.Context
import java.io.File
import java.text.Normalizer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Long-term memory: everything said to and by J.A.R.V.I.S., searchable by keywords (stored only on the phone). */
object Journal {

    class Entry(val time: Long, val who: String, val text: String)

    private const val MAX = 1500
    private val lock = Any()
    private var cache: MutableList<Entry>? = null

    private fun file(ctx: Context) = File(ctx.filesDir, "journal.tsv")

    fun add(ctx: Context, who: String, text: String) {
        val t = text.replace('\t', ' ').replace('\n', ' ').trim()
        if (t.isEmpty() || t.length > 600) return
        synchronized(lock) {
            try {
                val f = file(ctx)
                val now = System.currentTimeMillis()
                f.appendText("$now\t$who\t$t\n")
                cache?.add(Entry(now, who, t))
                if (f.length() > 400_000) {
                    val lines = f.readLines()
                    f.writeText(lines.takeLast(MAX).joinToString("\n", postfix = "\n"))
                    cache = null
                }
            } catch (_: Exception) {
            }
        }
    }

    fun all(ctx: Context): List<Entry> = synchronized(lock) {
        cache?.let { return it.toList() }
        try {
            val f = file(ctx)
            val list = if (!f.exists()) ArrayList() else f.readLines().mapNotNull { l ->
                val p = l.split('\t', limit = 3)
                if (p.size < 3) null else Entry(p[0].toLongOrNull() ?: 0L, p[1], p[2])
            }.toMutableList()
            cache = list
            list.toList()
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun size(ctx: Context): Int = all(ctx).size

    fun clear(ctx: Context) = synchronized(lock) {
        try {
            file(ctx).delete()
            cache = null
        } catch (_: Exception) {
        }
    }

    private val STOP = setOf(
        "jarvis", "sir", "czy", "jak", "jaki", "jaka", "jakie", "co", "kto", "gdzie", "kiedy", "ten", "ta", "to", "tego",
        "się", "sie", "nie", "tak", "jest", "był", "byl", "była", "byla", "mam", "mnie", "mój", "moj", "moja", "moje",
        "ja", "ty", "on", "ona", "dla", "na", "w", "we", "z", "ze", "do", "od", "o", "i", "a", "ale", "że", "ze", "mi",
        "mówiłem", "mowilem", "mówiłam", "mowilam", "powiedziałem", "powiedzialem", "pamiętasz", "pamietasz", "ostatnio",
        "temu", "proszę", "prosze", "przypomnij", "powiedz", "wiesz", "wiem", "the", "pamięci", "pamieci", "szukaj"
    )

    private val stopNorm by lazy { STOP.map { norm(it) }.toSet() }

    private fun norm(s: String): String =
        Normalizer.normalize(s.lowercase(Locale.ROOT).replace("ł", "l"), Normalizer.Form.NFD).replace(Regex("\\p{M}"), "")

    /** Crude Polish stemming: compare the first 5 letters of each word. */
    private fun stems(s: String): Set<String> =
        norm(s).split(Regex("[^a-z0-9]+"))
            .filter { it.length >= 3 && it !in stopNorm }
            .map { it.take(5) }
            .toSet()

    private val dayFmt = SimpleDateFormat("d MMM, HH:mm", Locale("pl", "PL"))

    fun stamp(t: Long): String = dayFmt.format(Date(t))

    /** Best matching memories for the query (journal + notes + facts), newest first among equals. */
    fun search(ctx: Context, query: String, notes: List<String>, facts: List<String>, n: Int = 6): List<String> {
        val q = stems(query)
        if (q.isEmpty()) return emptyList()
        val scored = ArrayList<Triple<Int, Long, String>>()
        val now = System.currentTimeMillis()
        for (e in all(ctx)) {
            if (now - e.time < 10_000) continue
            val sc = stems(e.text).count { it in q }
            if (sc > 0) scored.add(Triple(sc, e.time, "${stamp(e.time)} ${if (e.who == "U") "użytkownik" else "JARVIS"}: ${e.text}"))
        }
        for (nt in notes) {
            val time = nt.substringBefore('|').toLongOrNull() ?: 0L
            val body = nt.substringAfter('|')
            val sc = stems(body).count { it in q }
            if (sc > 0) scored.add(Triple(sc + 1, time, "notatka" + (if (time > 0) " z ${stamp(time)}" else "") + ": $body"))
        }
        for (f in facts) {
            val sc = stems(f).count { it in q }
            if (sc > 0) scored.add(Triple(sc + 1, Long.MAX_VALUE, "fakt: $f"))
        }
        return scored.sortedWith(compareByDescending<Triple<Int, Long, String>> { it.first }.thenByDescending { it.second })
            .map { it.third }
            .distinct()
            .take(n)
    }
}
