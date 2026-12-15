package pl.darknespl.starkhud

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

object Weather {

    fun geocode(city: String): Triple<String, Double, Double>? {
        val url = URL(
            "https://geocoding-api.open-meteo.com/v1/search?count=1&language=pl&name=" +
                URLEncoder.encode(city, "UTF-8")
        )
        val arr = JSONObject(get(url)).optJSONArray("results") ?: return null
        if (arr.length() == 0) return null
        val o = arr.getJSONObject(0)
        return Triple(o.getString("name"), o.getDouble("latitude"), o.getDouble("longitude"))
    }

    fun current(lat: Double, lon: Double): Pair<Double, Int> {
        val url = URL(
            "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon&current=temperature_2m,weather_code"
        )
        val c = JSONObject(get(url)).getJSONObject("current")
        return Pair(c.getDouble("temperature_2m"), c.getInt("weather_code"))
    }

    class Day(val max: Double, val min: Double, val code: Int, val rain: Int)

    fun forecast(lat: Double, lon: Double): List<Day> {
        val url = URL(
            "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon" +
                "&daily=temperature_2m_max,temperature_2m_min,weather_code,precipitation_probability_max&timezone=auto&forecast_days=3"
        )
        val d = JSONObject(get(url)).getJSONObject("daily")
        val mx = d.getJSONArray("temperature_2m_max")
        val mn = d.getJSONArray("temperature_2m_min")
        val wc = d.getJSONArray("weather_code")
        val pr = d.optJSONArray("precipitation_probability_max")
        val out = ArrayList<Day>()
        for (i in 0 until mx.length()) {
            out.add(Day(mx.optDouble(i), mn.optDouble(i), wc.optInt(i), pr?.optInt(i, 0) ?: 0))
        }
        return out
    }

    fun describe(code: Int): String = when (code) {
        0 -> "bezchmurnie"
        1, 2 -> "małe zachmurzenie"
        3 -> "pochmurno"
        45, 48 -> "mgła"
        in 51..57 -> "mżawka"
        in 61..67 -> "deszcz"
        in 71..77 -> "śnieg"
        in 80..82 -> "przelotny deszcz"
        85, 86 -> "przelotny śnieg"
        in 95..99 -> "burza"
        else -> "brak danych"
    }

    private fun get(u: URL): String {
        val c = u.openConnection() as HttpURLConnection
        c.connectTimeout = 8000
        c.readTimeout = 8000
        try {
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally {
            c.disconnect()
        }
    }
}
