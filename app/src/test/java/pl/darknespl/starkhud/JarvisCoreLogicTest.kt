package pl.darknespl.starkhud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JarvisCoreLogicTest {

    // ---------- ścieżki API ----------

    @Test
    fun apiPathsPointAtJarvisCore() {
        assertEquals("/jarvis/api/chat", JarvisCoreLogic.CHAT_PATH)
        assertEquals("/jarvis/api/stt", JarvisCoreLogic.STT_PATH)
        assertEquals("/jarvis/api/tts", JarvisCoreLogic.TTS_PATH)
        assertEquals("/jarvis/api/history", JarvisCoreLogic.HISTORY_PATH)
        assertEquals("/jarvis/api/status", JarvisCoreLogic.STATUS_PATH)
    }

    // ---------- stany ekranu ----------

    @Test
    fun stateLabelsArePolish() {
        assertEquals("GOTOWY", JarvisCoreLogic.stateLabel(JarvisCoreLogic.State.IDLE))
        assertEquals("SŁUCHAM…", JarvisCoreLogic.stateLabel(JarvisCoreLogic.State.LISTENING))
        assertEquals("MYŚLĘ…", JarvisCoreLogic.stateLabel(JarvisCoreLogic.State.THINKING))
        assertEquals("MÓWIĘ…", JarvisCoreLogic.stateLabel(JarvisCoreLogic.State.SPEAKING))
    }

    @Test
    fun stateTransitionsFollowConversationFlow() {
        val idle = JarvisCoreLogic.State.IDLE
        val listening = JarvisCoreLogic.State.LISTENING
        val thinking = JarvisCoreLogic.State.THINKING
        val speaking = JarvisCoreLogic.State.SPEAKING
        // głos: gotowy -> słucham -> myślę -> mówię -> gotowy
        assertTrue(JarvisCoreLogic.canTransition(idle, listening))
        assertTrue(JarvisCoreLogic.canTransition(listening, thinking))
        assertTrue(JarvisCoreLogic.canTransition(thinking, speaking))
        assertTrue(JarvisCoreLogic.canTransition(speaking, idle))
        // tekst: gotowy -> myślę
        assertTrue(JarvisCoreLogic.canTransition(idle, thinking))
        // stop/błąd zawsze wraca do gotowego
        assertTrue(JarvisCoreLogic.canTransition(listening, idle))
        assertTrue(JarvisCoreLogic.canTransition(thinking, idle))
        // nie nagrywamy w trakcie myślenia/mówienia i nie mówimy ze słuchania
        assertFalse(JarvisCoreLogic.canTransition(thinking, listening))
        assertFalse(JarvisCoreLogic.canTransition(speaking, listening))
        assertFalse(JarvisCoreLogic.canTransition(listening, speaking))
    }

    // ---------- token ----------

    @Test
    fun tokenNormalizationStripsBearerAndWhitespace() {
        assertEquals("jarvis_abc", JarvisCoreLogic.normalizeToken("  jarvis_abc  "))
        assertEquals("jarvis_abc", JarvisCoreLogic.normalizeToken("Bearer jarvis_abc"))
        assertEquals("jarvis_abc", JarvisCoreLogic.normalizeToken("bearer jarvis_abc\n"))
        assertEquals("", JarvisCoreLogic.normalizeToken(null))
        assertEquals("", JarvisCoreLogic.normalizeToken("   "))
    }

    @Test
    fun plausibleTokenNeedsJarvisPrefixAndLength() {
        assertTrue(JarvisCoreLogic.isPlausibleToken("jarvis_" + "x".repeat(32)))
        assertTrue(JarvisCoreLogic.isPlausibleToken("Bearer jarvis_" + "x".repeat(32)))
        assertFalse(JarvisCoreLogic.isPlausibleToken("jarvis_krotki"))
        assertFalse(JarvisCoreLogic.isPlausibleToken("123456"))
        assertFalse(JarvisCoreLogic.isPlausibleToken(""))
        assertFalse(JarvisCoreLogic.isPlausibleToken(null))
    }

    // ---------- parsowanie odpowiedzi ----------

    @Test
    fun parseChatReadsReplyAndBrain() {
        val r = JarvisCoreLogic.parseChat("""{"reply":"Do usług, sir.","brain":"gemini"}""")
        assertNotNull(r)
        assertEquals("Do usług, sir.", r!!.reply)
        assertEquals("gemini", r.brain)
    }

    @Test
    fun parseChatRejectsEmptyOrBroken() {
        assertNull(JarvisCoreLogic.parseChat("""{"reply":"","brain":"demo"}"""))
        assertNull(JarvisCoreLogic.parseChat("""{"error":"brak"}"""))
        assertNull(JarvisCoreLogic.parseChat("nie json"))
        assertNull(JarvisCoreLogic.parseChat(""))
        assertNull(JarvisCoreLogic.parseChat("""{"reply":123}"""))
    }

    @Test
    fun parseSttReadsTextDefensively() {
        assertEquals("status malinki", JarvisCoreLogic.parseStt("""{"ok":true,"text":"status malinki"}"""))
        assertEquals("", JarvisCoreLogic.parseStt("""{"ok":true,"text":""}"""))
        assertEquals("", JarvisCoreLogic.parseStt("""{"error":"STT: brak klucza"}"""))
        assertEquals("", JarvisCoreLogic.parseStt("śmieci"))
    }

    @Test
    fun parseHistoryKeepsRolesAndSkipsBroken() {
        val h = JarvisCoreLogic.parseHistory(
            """{"messages":[
              {"ts":"2026-12-23T20:00:00","source":"panel","role":"user","text":"status"},
              {"ts":"2026-12-23T20:00:05","source":"panel","role":"jarvis","text":"Wszystko działa, sir."},
              {"role":"jarvis","text":""},
              {"bez":"tekstu"},
              "śmieć"
            ]}"""
        )
        assertEquals(2, h.size)
        assertFalse(h[0].fromJarvis)
        assertEquals("status", h[0].text)
        assertTrue(h[1].fromJarvis)
        assertEquals("Wszystko działa, sir.", h[1].text)
        assertTrue(JarvisCoreLogic.parseHistory("{}").isEmpty())
        assertTrue(JarvisCoreLogic.parseHistory("nie json").isEmpty())
    }

    @Test
    fun parseStatusMapsBrain() {
        val g = JarvisCoreLogic.parseStatus("""{"ok":true,"version":"2.0.0","gemini":true,"local_model":false}""")
        assertNotNull(g)
        assertEquals("2.0.0", g!!.version)
        assertEquals("GEMINI", g.brain)
        assertEquals(
            "MODEL LOKALNY",
            JarvisCoreLogic.parseStatus("""{"ok":true,"gemini":false,"local_model":true}""")!!.brain
        )
        assertEquals(
            "DEMO",
            JarvisCoreLogic.parseStatus("""{"ok":true,"gemini":false,"local_model":false}""")!!.brain
        )
        assertNull(JarvisCoreLogic.parseStatus("""{"ok":false}"""))
        assertNull(JarvisCoreLogic.parseStatus("śmieci"))
    }

    @Test
    fun brainLabels() {
        assertEquals("GEMINI", JarvisCoreLogic.brainLabel("gemini"))
        assertEquals("MODEL LOKALNY", JarvisCoreLogic.brainLabel("local"))
        assertEquals("DEMO", JarvisCoreLogic.brainLabel("demo"))
        assertEquals("STARK CORE", JarvisCoreLogic.brainLabel("core"))
        assertEquals("", JarvisCoreLogic.brainLabel(""))
        assertEquals("", JarvisCoreLogic.brainLabel(null))
    }

    // ---------- ciała żądań ----------

    @Test
    fun chatBodyEscapesAndTrims() {
        val body = JarvisCoreLogic.chatBody("  powiedz \"cześć\" \\ sir  ")
        val parsed = JsonMini.parseObject(body)
        assertNotNull(parsed)
        assertEquals("powiedz \"cześć\" \\ sir", parsed!!["message"])
        assertEquals("telefon-hud", parsed["source"])
    }

    @Test
    fun chatBodyTruncatesToServerLimit() {
        val body = JarvisCoreLogic.chatBody("x".repeat(5000))
        val parsed = JsonMini.parseObject(body)!!
        assertEquals(JarvisCoreLogic.MAX_MESSAGE_CHARS, (parsed["message"] as String).length)
    }

    @Test
    fun sttAndTtsBodies() {
        val stt = JsonMini.parseObject(JarvisCoreLogic.sttBody("QUJD", "audio/mp4"))!!
        assertEquals("QUJD", stt["audio"])
        assertEquals("audio/mp4", stt["mime"])
        val tts = JsonMini.parseObject(JarvisCoreLogic.ttsBody("Do usług, sir."))!!
        assertEquals("Do usług, sir.", tts["text"])
    }

    // ---------- szybkie komendy i błędy ----------

    @Test
    fun quickCommandsIncludeStatusAndBriefing() {
        val labels = JarvisCoreLogic.QUICK_COMMANDS.map { it.first }
        assertTrue(labels.contains("STATUS"))
        assertTrue(labels.contains("BRIEFING"))
        val messages = JarvisCoreLogic.QUICK_COMMANDS.toMap()
        assertEquals("status", messages["STATUS"])
        assertEquals("briefing", messages["BRIEFING"])
    }

    @Test
    fun errorMessagesArePolishAndActionable() {
        assertTrue(JarvisCoreLogic.errorMessage(401, """{"error":"Wymagane logowanie"}""").contains("token"))
        assertTrue(JarvisCoreLogic.errorMessage(403, null).contains("token"))
        assertEquals("Pusta wiadomość", JarvisCoreLogic.errorMessage(400, """{"error":"Pusta wiadomość"}"""))
        assertTrue(JarvisCoreLogic.errorMessage(404, null).contains("404"))
        assertEquals("STT: brak klucza", JarvisCoreLogic.errorMessage(502, """{"error":"STT: brak klucza"}"""))
        assertTrue(JarvisCoreLogic.errorMessage(500, null).contains("500"))
        assertTrue(JarvisCoreLogic.networkErrorMessage().contains("serwer"))
    }
}
