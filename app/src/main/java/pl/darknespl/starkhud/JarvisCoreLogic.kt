package pl.darknespl.starkhud

// Czysta logika rozmowy z Jarvis Core na serwerze Seweryna (bez Androida
// i sieci), żeby dało się ją testować jednostkowo: stany ekranu, parsowanie
// odpowiedzi API (/jarvis/api/chat|stt|history|status), budowanie ciał
// żądań, walidacja tokenu i szybkie komendy. Odpowiedzi serwera traktujemy
// defensywnie: każde pole może nie istnieć albo mieć inny typ, a parser
// nigdy nie rzuca wyjątkiem na danych z sieci.
//
// Autoryzacja: Jarvis Core NIE przyjmuje tokenu urządzenia Stark Control
// (osobna tabela tokenów po stronie serwera). Telefon używa własnego tokenu
// Jarvisa (Bearer, generowanego raz w panelu /jarvis/ przyciskiem
// „TOKEN DLA TELEFONU/MALINKI”), wklejanego raz na ekranie JARVIS i trzymanego
// zaszyfrowanym kluczem Android Keystore poza eksportem ustawień.
object JarvisCoreLogic {

    // Ścieżki API pod adresem serwera z Updater.SERVER (jedno źródło adresu).
    const val CHAT_PATH = "/jarvis/api/chat"
    const val STT_PATH = "/jarvis/api/stt"
    const val TTS_PATH = "/jarvis/api/tts"
    const val HISTORY_PATH = "/jarvis/api/history"
    const val STATUS_PATH = "/jarvis/api/status"
    const val PANEL_PATH = "/jarvis/"

    // Źródło wiadomości widoczne w historii Jarvisa na serwerze.
    const val SOURCE = "telefon-hud"

    // Serwer przycina wiadomość do 4000 znaków; robimy to samo lokalnie.
    const val MAX_MESSAGE_CHARS = 4000

    // Limit nagrania: serwer odrzuca audio base64 dłuższe niż 8 mln znaków.
    const val MAX_RECORDING_SECONDS = 30

    // ---------- stany ekranu rozmowy ----------

    enum class State { IDLE, LISTENING, THINKING, SPEAKING }

    fun stateLabel(state: State): String = when (state) {
        State.IDLE -> "GOTOWY"
        State.LISTENING -> "SŁUCHAM…"
        State.THINKING -> "MYŚLĘ…"
        State.SPEAKING -> "MÓWIĘ…"
    }

    // Dozwolone przejścia: nagrywanie tylko z bezczynności, myślenie po
    // wysłaniu/nagraniu, mówienie po odpowiedzi, powrót do bezczynności
    // zawsze (stop/błąd/koniec odtwarzania).
    fun canTransition(from: State, to: State): Boolean = when (to) {
        State.IDLE -> true
        State.LISTENING -> from == State.IDLE
        State.THINKING -> from == State.IDLE || from == State.LISTENING
        State.SPEAKING -> from == State.THINKING || from == State.IDLE
    }

    // ---------- token Jarvisa ----------

    // Wklejony token może mieć białe znaki i prefiks „Bearer ” z panelu.
    fun normalizeToken(raw: String?): String {
        var t = raw.orEmpty().trim()
        if (t.startsWith("Bearer ", ignoreCase = true)) t = t.substring(7).trim()
        return t.filterNot { it.isWhitespace() }
    }

    // Tokeny generowane przez panel mają prefiks jarvis_ i są długie;
    // odrzucamy oczywiste pomyłki (np. wklejony kod parowania) przed zapisem.
    fun isPlausibleToken(raw: String?): Boolean {
        val t = normalizeToken(raw)
        return t.startsWith("jarvis_") && t.length >= 24
    }

    // ---------- modele odpowiedzi ----------

    class ChatReply(val reply: String, val brain: String)

    class HistoryMessage(val role: String, val text: String) {
        val fromJarvis: Boolean get() = role == "jarvis"
    }

    class StatusInfo(val version: String, val brain: String)

    private fun str(v: Any?): String = (v as? String)?.trim().orEmpty()

    fun parseChat(json: String): ChatReply? {
        val o = JsonMini.parseObject(json) ?: return null
        val reply = str(o["reply"])
        if (reply.isEmpty()) return null
        return ChatReply(reply, str(o["brain"]))
    }

    fun parseStt(json: String): String {
        val o = JsonMini.parseObject(json) ?: return ""
        return str(o["text"])
    }

    fun parseHistory(json: String): List<HistoryMessage> {
        val o = JsonMini.parseObject(json) ?: return emptyList()
        val arr = o["messages"] as? List<*> ?: return emptyList()
        return arr.mapNotNull { item ->
            val m = item as? Map<*, *> ?: return@mapNotNull null
            val text = str(m["text"])
            if (text.isEmpty()) null else HistoryMessage(str(m["role"]), text)
        }
    }

    fun parseStatus(json: String): StatusInfo? {
        val o = JsonMini.parseObject(json) ?: return null
        if (o["ok"] != true) return null
        val brain = when {
            o["gemini"] == true -> "GEMINI"
            o["local_model"] == true -> "MODEL LOKALNY"
            else -> "DEMO"
        }
        return StatusInfo(str(o["version"]), brain)
    }

    // Etykieta „mózgu” z odpowiedzi czatu do małego podpisu pod wiadomością.
    fun brainLabel(brain: String?): String = when (brain?.trim()?.lowercase()) {
        "gemini" -> "GEMINI"
        "local", "lokalny", "model lokalny" -> "MODEL LOKALNY"
        "demo" -> "DEMO"
        "core" -> "STARK CORE"
        "rule", "regula", "reguła" -> "KOMENDA"
        else -> brain?.trim()?.uppercase().orEmpty()
    }

    // ---------- ciała żądań ----------

    fun chatBody(message: String): String = JsonMini.stringify(
        mapOf(
            "message" to message.trim().take(MAX_MESSAGE_CHARS),
            "source" to SOURCE
        )
    )

    fun sttBody(audioBase64: String, mime: String): String = JsonMini.stringify(
        mapOf("audio" to audioBase64, "mime" to mime)
    )

    fun ttsBody(text: String): String = JsonMini.stringify(mapOf("text" to text))

    // ---------- szybkie komendy ----------

    // Przyciski na ekranie JARVIS: etykieta -> wiadomość do Jarvisa Core.
    val QUICK_COMMANDS: List<Pair<String, String>> = listOf(
        "STATUS" to "status",
        "BRIEFING" to "briefing",
        "BATERIA" to "bateria",
        "MALINKA" to "jak tam malinka?"
    )

    // ---------- błędy po polsku, bez cichego milczenia ----------

    fun errorMessage(httpCode: Int, body: String?): String {
        val serverError = JsonMini.parseObject(body.orEmpty())?.let { str(it["error"]) }.orEmpty()
        return when (httpCode) {
            401, 403 ->
                "Serwer odrzucił token Jarvisa, sir. Wygeneruj nowy token w panelu " +
                    "Jarvisa na serwerze i wklej go tutaj jeszcze raz."
            400 -> serverError.ifEmpty { "Serwer odrzucił żądanie (400)." }
            404 -> "Nie znalazłem API Jarvisa na serwerze (404). Czy Jarvis Core działa?"
            in 500..599 -> serverError.ifEmpty { "Jarvis Core zwrócił błąd serwera ($httpCode)." }
            else -> serverError.ifEmpty { "Jarvis Core zwrócił kod $httpCode." }
        }
    }

    fun networkErrorMessage(): String =
        "Nie mogę połączyć się z Jarvisem na serwerze, sir. Sprawdź internet w telefonie " +
            "i czy serwer Stark działa."
}
