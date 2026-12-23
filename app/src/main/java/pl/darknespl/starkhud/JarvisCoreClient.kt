package pl.darknespl.starkhud

import android.content.Context
import android.util.Base64
import java.net.HttpURLConnection
import java.net.URL

// Klient Jarvis Core na własnym serwerze Seweryna (panel /jarvis/, API
// /jarvis/api/*). Adres bierzemy z Updater.SERVER — jedno źródło, jak
// aktualizacje i ServerLink. Autoryzacja własnym tokenem Jarvisa (Bearer
// z panelu); token urządzenia Stark Control tu nie działa, bo serwer trzyma
// tokeny Jarvisa osobno. Token leży zaszyfrowany kluczem Android Keystore
// (SecureKey) w OSOBNYM pliku preferencji „stark_jarvis”, więc nigdy nie
// trafia do eksportu/kopii ustawień (Prefs czyta tylko plik „stark”) ani
// do kodu aplikacji. Wszystkie metody sieciowe są blokujące: wątek tła.
object JarvisCoreClient {

    private const val PREFS = "stark_jarvis"
    private const val KEY_TOKEN_ENC = "token_enc"
    private const val KEY_VOICE = "voice_enabled"

    class JarvisException(val httpCode: Int, message: String) : Exception(message)

    private fun prefs(ctx: Context) =
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    // ---------- token i ustawienia lokalne ----------

    fun hasToken(ctx: Context): Boolean = token(ctx).isNotBlank()

    private fun token(ctx: Context): String =
        SecureKey.decrypt(prefs(ctx).getString(KEY_TOKEN_ENC, "").orEmpty())

    fun saveToken(ctx: Context, raw: String): Boolean {
        val t = JarvisCoreLogic.normalizeToken(raw)
        if (!JarvisCoreLogic.isPlausibleToken(t)) return false
        prefs(ctx).edit().putString(KEY_TOKEN_ENC, SecureKey.encrypt(t)).apply()
        return true
    }

    fun clearToken(ctx: Context) {
        prefs(ctx).edit().remove(KEY_TOKEN_ENC).apply()
    }

    // Głos odpowiedzi domyślnie włączony (TTS serwera, zapasowo głos telefonu).
    fun voiceEnabled(ctx: Context): Boolean = prefs(ctx).getBoolean(KEY_VOICE, true)

    fun setVoiceEnabled(ctx: Context, enabled: Boolean) {
        prefs(ctx).edit().putBoolean(KEY_VOICE, enabled).apply()
    }

    fun panelUrl(): String = Updater.SERVER + JarvisCoreLogic.PANEL_PATH

    // ---------- API (blokujące, wątek tła) ----------

    fun status(ctx: Context): JarvisCoreLogic.StatusInfo? =
        JarvisCoreLogic.parseStatus(request(ctx, "GET", JarvisCoreLogic.STATUS_PATH, null, 15_000).decodeToString())

    fun history(ctx: Context): List<JarvisCoreLogic.HistoryMessage> =
        JarvisCoreLogic.parseHistory(request(ctx, "GET", JarvisCoreLogic.HISTORY_PATH, null, 15_000).decodeToString())

    fun chat(ctx: Context, message: String): JarvisCoreLogic.ChatReply {
        val body = request(ctx, "POST", JarvisCoreLogic.CHAT_PATH, JarvisCoreLogic.chatBody(message), 90_000)
        return JarvisCoreLogic.parseChat(body.decodeToString())
            ?: throw JarvisException(0, "Jarvis odpowiedział pustą wiadomością, sir. Spróbuj jeszcze raz.")
    }

    // Nagranie z mikrofonu (audio/mp4 z MediaRecordera) -> transkrypcja serwera.
    fun transcribe(ctx: Context, audio: ByteArray, mime: String): String {
        val b64 = Base64.encodeToString(audio, Base64.NO_WRAP)
        val body = request(ctx, "POST", JarvisCoreLogic.STT_PATH, JarvisCoreLogic.sttBody(b64, mime), 90_000)
        return JarvisCoreLogic.parseStt(body.decodeToString())
    }

    // Tekst odpowiedzi -> WAV z głosem Gemini TTS po stronie serwera.
    fun speakWav(ctx: Context, text: String): ByteArray =
        request(ctx, "POST", JarvisCoreLogic.TTS_PATH, JarvisCoreLogic.ttsBody(text), 90_000)

    private fun request(
        ctx: Context,
        method: String,
        path: String,
        jsonBody: String?,
        readTimeoutMs: Int
    ): ByteArray {
        val conn = (URL(Updater.SERVER + path).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 15_000
            readTimeout = readTimeoutMs
            setRequestProperty("Accept", "application/json, audio/wav")
            val t = token(ctx)
            if (t.isNotBlank()) setRequestProperty("Authorization", "Bearer $t")
            if (jsonBody != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
            }
        }
        try {
            if (jsonBody != null) {
                conn.outputStream.use { it.write(jsonBody.toByteArray(Charsets.UTF_8)) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val bytes = stream?.use { it.readBytes() } ?: ByteArray(0)
            if (code !in 200..299) {
                throw JarvisException(code, JarvisCoreLogic.errorMessage(code, bytes.decodeToString()))
            }
            return bytes
        } catch (e: JarvisException) {
            throw e
        } catch (e: Exception) {
            throw JarvisException(0, JarvisCoreLogic.networkErrorMessage())
        } finally {
            conn.disconnect()
        }
    }
}
