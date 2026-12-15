package pl.darknespl.starkhud

import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Natural cloud voice via Gemini TTS (needs the user's Gemini API key). Returns 24 kHz 16-bit mono PCM. */
object GeminiTts {
    val VOICES = listOf("Charon", "Orus", "Iapetus", "Algenib", "Fenrir", "Puck", "Enceladus", "Rasalgethi")

    fun synth(key: String, model: String, voice: String, text: String): ByteArray {
        val prompt = "Say in a calm, refined, slightly dry-witted tone of a British AI butler, in Polish: $text"
        val body = JSONObject()
            .put("contents", JSONArray().put(JSONObject().put("parts", JSONArray().put(JSONObject().put("text", prompt)))))
            .put(
                "generationConfig", JSONObject()
                    .put("responseModalities", JSONArray().put("AUDIO"))
                    .put(
                        "speechConfig", JSONObject().put(
                            "voiceConfig", JSONObject().put("prebuiltVoiceConfig", JSONObject().put("voiceName", voice))
                        )
                    )
            )
        val c = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent").openConnection() as HttpURLConnection
        c.requestMethod = "POST"
        c.connectTimeout = 10000
        c.readTimeout = 30000
        c.doOutput = true
        c.setRequestProperty("Content-Type", "application/json")
        c.setRequestProperty("x-goog-api-key", key)
        try {
            c.outputStream.use { it.write(body.toString().toByteArray()) }
            if (c.responseCode !in 200..299) throw IllegalStateException("HTTP ${c.responseCode}")
            val txt = c.inputStream.bufferedReader().use { it.readText() }
            val parts = JSONObject(txt).getJSONArray("candidates").getJSONObject(0).getJSONObject("content").getJSONArray("parts")
            for (i in 0 until parts.length()) {
                val inline = parts.getJSONObject(i).optJSONObject("inlineData") ?: continue
                return Base64.decode(inline.getString("data"), Base64.DEFAULT)
            }
            throw IllegalStateException("brak audio")
        } finally {
            c.disconnect()
        }
    }
}
