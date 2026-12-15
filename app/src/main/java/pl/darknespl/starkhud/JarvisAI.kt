package pl.darknespl.starkhud

import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.prompt.Generation
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

class Turn(val user: String, val reply: String)

object JarvisAI {

    private val nano by lazy { Generation.getClient() }

    /** 0 = available, 1 = downloadable, 2 = downloading, 3 = unavailable */
    suspend fun nanoState(): Int {
        return try {
            when (nano.checkStatus()) {
                FeatureStatus.AVAILABLE -> 0
                FeatureStatus.DOWNLOADABLE -> 1
                FeatureStatus.DOWNLOADING -> 2
                else -> 3
            }
        } catch (_: Throwable) {
            3
        }
    }

    var lastError: String = ""

    suspend fun downloadNano(progress: (String) -> Unit): Boolean {
        lastError = ""
        return try {
            var total = 0L
            nano.download().collect { st ->
                when (st) {
                    is DownloadStatus.DownloadStarted -> {
                        total = st.bytesToDownload
                        progress("Pobieranie rozpoczęte" + if (total > 0) " (${total / 1_000_000} MB)" else "")
                    }
                    is DownloadStatus.DownloadProgress -> {
                        val done = st.totalBytesDownloaded
                        progress(if (total > 0) "Pobrano ${done * 100 / total}%" else "Pobrano ${done / 1_000_000} MB")
                    }
                    is DownloadStatus.DownloadFailed -> lastError = st.e.message ?: "nieznany błąd"
                    else -> {}
                }
            }
            nanoState() == 0
        } catch (t: Throwable) {
            lastError = t.message ?: t.javaClass.simpleName
            false
        }
    }

    suspend fun askNano(system: String, history: List<Turn>, question: String): String? {
        if (nanoState() != 0) return null
        val sb = StringBuilder()
        sb.append(system).append("\n\n")
        for (t in history.takeLast(4)) {
            sb.append("Użytkownik: ").append(t.user).append("\n")
            sb.append("JARVIS: ").append(t.reply).append("\n")
        }
        sb.append("Użytkownik: ").append(question).append("\nJARVIS:")
        return try {
            val r = nano.generateContent(sb.toString())
            r.candidates.firstOrNull()?.text?.trim()
        } catch (_: Throwable) {
            null
        }
    }

    /** Ask Gemini about a camera image (JPEG, base64). */
    fun askVision(key: String, model: String, system: String, question: String, jpegB64: String): String {
        val parts = JSONArray()
            .put(JSONObject().put("inline_data", JSONObject().put("mime_type", "image/jpeg").put("data", jpegB64)))
            .put(JSONObject().put("text", question))
        val body = JSONObject()
            .put("system_instruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
            .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", parts)))
            .put("generationConfig", JSONObject().put("temperature", 0.4).put("maxOutputTokens", 800))
        return post(key, model, body)
    }

    fun askCloud(key: String, model: String, system: String, history: List<Turn>, question: String, maxTokens: Int = 500, json: Boolean = false): String {
        val contents = JSONArray()
        for (t in history.takeLast(8)) {
            contents.put(JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", t.user))))
            contents.put(JSONObject().put("role", "model").put("parts", JSONArray().put(JSONObject().put("text", t.reply))))
        }
        contents.put(JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", question))))
        val body = JSONObject()
            .put("system_instruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
            .put("contents", contents)
            .put("generationConfig", JSONObject().put("temperature", if (json) 0.2 else 0.6).put("maxOutputTokens", maxTokens).apply {
                if (json) put("responseMimeType", "application/json")
            })
        return post(key, model, body)
    }

    private fun post(key: String, model: String, body: JSONObject): String {
        val url = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
        val c = url.openConnection() as HttpURLConnection
        c.requestMethod = "POST"
        c.connectTimeout = 10000
        c.readTimeout = 30000
        c.doOutput = true
        c.setRequestProperty("Content-Type", "application/json")
        c.setRequestProperty("x-goog-api-key", key)
        try {
            c.outputStream.use { it.write(body.toString().toByteArray()) }
            val code = c.responseCode
            val stream = if (code in 200..299) c.inputStream else c.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
            if (code !in 200..299) {
                val msg = try {
                    JSONObject(text).getJSONObject("error").optString("message")
                } catch (_: Exception) {
                    text.take(200)
                }
                throw IllegalStateException("HTTP $code: $msg")
            }
            val partsArr = JSONObject(text).getJSONArray("candidates").getJSONObject(0)
                .getJSONObject("content").getJSONArray("parts")
            val out = StringBuilder()
            for (i in 0 until partsArr.length()) {
                val pt = partsArr.getJSONObject(i)
                if (!pt.optBoolean("thought", false)) out.append(pt.optString("text"))
            }
            return out.toString().trim()
        } finally {
            c.disconnect()
        }
    }
}
