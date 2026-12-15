package pl.darknespl.starkhud

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

class Rule(var id: Long, var trigger: String, var value: String, var action: String, var enabled: Boolean)

object Auto {
    const val TIME = "TIME"
    const val HEADSET_ON = "HEADSET_ON"
    const val HEADSET_OFF = "HEADSET_OFF"
    const val CHARGER_ON = "CHARGER_ON"
    const val CHARGER_OFF = "CHARGER_OFF"
    const val BATTERY = "BATTERY"
    const val WIFI_ON = "WIFI_ON"
    const val WIFI_OFF = "WIFI_OFF"
    const val BT_ON = "BT_ON"
    const val BT_OFF = "BT_OFF"

    val TRIGGERS = listOf(
        TIME to "Codziennie o godzinie",
        HEADSET_ON to "Podłączenie słuchawek",
        HEADSET_OFF to "Odłączenie słuchawek",
        CHARGER_ON to "Podłączenie ładowarki",
        CHARGER_OFF to "Odłączenie ładowarki",
        BATTERY to "Bateria spada do…",
        WIFI_ON to "Połączenie z Wi-Fi",
        WIFI_OFF to "Utrata Wi-Fi (wyjście z domu)",
        BT_ON to "Połączenie Bluetooth (np. auto)",
        BT_OFF to "Rozłączenie Bluetooth"
    )

    fun load(json: String): MutableList<Rule> {
        val out = ArrayList<Rule>()
        if (json.isBlank()) return defaults()
        try {
            val arr = JSONArray(json)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                out.add(Rule(o.getLong("id"), o.getString("t"), o.optString("v"), o.getString("a"), o.optBoolean("on", true)))
            }
        } catch (_: Exception) {
            return defaults()
        }
        return out
    }

    fun save(list: List<Rule>): String {
        val arr = JSONArray()
        for (r in list) {
            arr.put(JSONObject().put("id", r.id).put("t", r.trigger).put("v", r.value).put("a", r.action).put("on", r.enabled))
        }
        return arr.toString()
    }

    fun defaults(): MutableList<Rule> = mutableListOf(
        Rule(1, HEADSET_ON, "", "graj", false),
        Rule(2, TIME, "23:00", "protokół dobranoc", false),
        Rule(3, CHARGER_ON, "", "ogłoś Zasilanie aktywne, sir.", false),
        Rule(4, WIFI_ON, "", "ogłoś Witaj w domu, sir.", false)
    )

    fun label(trigger: String): String = TRIGGERS.firstOrNull { it.first == trigger }?.second ?: trigger

    fun describe(r: Rule): String {
        val t = when (r.trigger) {
            TIME -> "Codziennie o ${r.value}"
            BATTERY -> "Bateria ≤ ${r.value}%"
            BT_ON -> if (r.value.isBlank()) label(r.trigger) else "Połączenie z BT „${r.value}”"
            BT_OFF -> if (r.value.isBlank()) label(r.trigger) else "Rozłączenie BT „${r.value}”"
            else -> label(r.trigger)
        }
        return "$t  →  ${r.action}"
    }

    fun valid(trigger: String): Boolean = TRIGGERS.any { it.first == trigger }

    fun normTime(s: String): String? {
        val m = Regex("^(\\d{1,2})(?:[:. ](\\d{2}))?$").find(s.trim()) ?: return null
        val h = m.groupValues[1].toInt()
        val mi = m.groupValues[2].toIntOrNull() ?: 0
        if (h > 23 || mi > 59) return null
        return String.format(Locale.US, "%02d:%02d", h, mi)
    }

    /** Parses sentences like "codziennie o 23 protokół dobranoc" or "kiedy podłączę słuchawki to graj". */
    fun parse(original: String): Rule? {
        val text = original.trim()
        val low = text.lowercase(Locale.ROOT)
        fun action(g: String): String = text.substring(text.length - g.length).trim().trim(',').trim()
        val id = System.currentTimeMillis()

        Regex("^codziennie o (\\d{1,2}(?:[:.]\\d{2})?),?\\s+(?:to\\s+)?(.+)$").find(low)?.let { m ->
            val t = normTime(m.groupValues[1]) ?: return null
            return Rule(id, TIME, t, action(m.groupValues[2]), true)
        }
        val w = "(?:kiedy|gdy|jak|jeśli|jesli)"
        val tail = ",?\\s+(?:to\\s+)?(.+)$"
        Regex("^$w (?:podłączę|podłącze|podlacze|podepnę|podepne|założę|zaloze|włożę|wloze) słuchawki$tail").find(low)?.let {
            return Rule(id, HEADSET_ON, "", action(it.groupValues[1]), true)
        }
        Regex("^$w (?:odłączę|odłącze|odlacze|zdejmę|zdejme|wyjmę|wyjme) słuchawki$tail").find(low)?.let {
            return Rule(id, HEADSET_OFF, "", action(it.groupValues[1]), true)
        }
        Regex("^$w (?:podłączę|podłącze|podlacze|podepnę|podepne) (?:ładowarkę|ladowarke|ładowarke|telefon do ładowania)$tail").find(low)?.let {
            return Rule(id, CHARGER_ON, "", action(it.groupValues[1]), true)
        }
        Regex("^$w (?:odłączę|odłącze|odlacze) (?:ładowarkę|ladowarke|ładowarke)$tail").find(low)?.let {
            return Rule(id, CHARGER_OFF, "", action(it.groupValues[1]), true)
        }
        Regex("^$w bateri\\w* spadnie (?:do|poniżej|ponizej) (\\d{1,2})\\s*%?$tail").find(low)?.let {
            return Rule(id, BATTERY, it.groupValues[1], action(it.groupValues[2]), true)
        }
        Regex("^$w (?:połączę|połącze|polacze) się z (?:wi-?fi|wifi|siecią|siecia)$tail").find(low)?.let {
            return Rule(id, WIFI_ON, "", action(it.groupValues[1]), true)
        }
        Regex("^$w (?:stracę|strace|rozłączę|rozlacze) (?:wi-?fi|wifi|sieć|siec)$tail").find(low)?.let {
            return Rule(id, WIFI_OFF, "", action(it.groupValues[1]), true)
        }
        Regex("^$w (?:wyjdę|wyjde|wychodzę|wychodze) z domu$tail").find(low)?.let {
            return Rule(id, WIFI_OFF, "", action(it.groupValues[1]), true)
        }
        Regex("^$w (?:wrócę|wroce|wracam|przyjdę|przyjde|będę|bede) (?:do domu|w domu)$tail").find(low)?.let {
            return Rule(id, WIFI_ON, "", action(it.groupValues[1]), true)
        }
        Regex("^$w (?:wsiądę|wsiade|wsiadam) do (?:auta|samochodu|samochód|auto)$tail").find(low)?.let {
            return Rule(id, BT_ON, "", action(it.groupValues[1]), true)
        }
        Regex("^$w (?:wysiądę|wysiade|wysiadam) z (?:auta|samochodu)$tail").find(low)?.let {
            return Rule(id, BT_OFF, "", action(it.groupValues[1]), true)
        }
        Regex("^$w (?:połączę|połącze|polacze) się z (?:bluetooth|bt)(?: ([^,]+?))?$tail").find(low)?.let {
            return Rule(id, BT_ON, it.groupValues[1].trim(), action(it.groupValues[2]), true)
        }
        return null
    }
}
