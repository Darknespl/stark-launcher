package pl.darknespl.starkhud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PackageLogicTest {

    @Test
    fun protocolParsingAndSerializationRoundTrip() {
        val commands = PackageLogic.parseProtocolCommands("latarka off; tryb nocny off\npogoda; panel")
        assertEquals(listOf("latarka off", "tryb nocny off", "pogoda", "panel"), commands)

        val protocols = listOf(
            CustomProtocol("Wyjście do pracy", commands),
            CustomProtocol("Wieczór", listOf("motyw mark42", "pauza"))
        )
        assertEquals(protocols, PackageLogic.deserializeProtocols(PackageLogic.serializeProtocols(protocols)))
    }

    @Test
    fun protocolValidationRejectsUnsafeAndDuplicateCommands() {
        assertNull(
            PackageLogic.validateProtocol(
                "Wyjście",
                listOf("latarka off", "pogoda", "open Spotify"),
                emptyList()
            )
        )
        assertTrue(
            PackageLogic.validateProtocol("Zły", listOf("zadzwoń do Anna"), emptyList()) != null
        )
        assertTrue(
            PackageLogic.validateProtocol("Zły", listOf("agent wyślij wiadomość"), emptyList()) != null
        )
        assertTrue(
            PackageLogic.validateProtocol(
                "Wieczór",
                listOf("pauza"),
                listOf(CustomProtocol("wieczór", listOf("graj")))
            ) != null
        )
        assertFalse(PackageLogic.isSafeProtocolCommand("usuń aplikację"))
        assertTrue(PackageLogic.isSafeProtocolCommand("minutnik 10 min"))
    }

    @Test
    fun scamHistoryRedactsLinksAndCodesAndLimitsEntries() {
        val entry = ScamEntry(
            timeMs = 123L,
            score = 95,
            app = "SMS",
            snippet = "Dopłać na https://example.xyz/abc kod 123 456 pilne"
        )
        val encoded = PackageLogic.encodeScamHistory(listOf(entry))
        val decoded = PackageLogic.decodeScamHistory(encoded).single()
        assertEquals(95, decoded.score)
        assertFalse(decoded.snippet.contains("example.xyz"))
        assertFalse(decoded.snippet.contains("123"))
        assertTrue(decoded.snippet.contains("[link]"))
        assertTrue(decoded.snippet.contains("[kod]"))

        var history = emptyList<ScamEntry>()
        repeat(40) { i ->
            history = PackageLogic.addScamEntry(history, entry.copy(timeMs = i.toLong()))
        }
        assertEquals(PackageLogic.MAX_SCAM_HISTORY, history.size)
        assertEquals(39L, history.first().timeMs)
    }

    @Test
    fun backupRotationKeepsNewestSeven() {
        val names = (1..10).map { "stark-settings-202612${10 + it}-120000.json" } +
            listOf("other.json", "stark-settings-20261201-120000.json.tmp")
        val prune = PackageLogic.backupFilesToPrune(names)
        assertEquals(3, prune.size)
        assertTrue(prune.contains("stark-settings-20261211-120000.json"))
        assertFalse(prune.contains("stark-settings-20261220-120000.json"))
    }

    @Test
    fun edgeGestureRequiresInwardHorizontalSwipe() {
        assertEquals("drawer", PackageLogic.edgeGesture("left", 80f, 10f, 48f))
        assertEquals("shade", PackageLogic.edgeGesture("right", -80f, 10f, 48f))
        assertNull(PackageLogic.edgeGesture("left", -80f, 10f, 48f))
        assertNull(PackageLogic.edgeGesture("right", -50f, 80f, 48f))
        assertNull(PackageLogic.edgeGesture("left", 20f, 0f, 48f))
    }

    @Test
    fun offlineCommandsAreClassifiedLocally() {
        assertEquals("torch", PackageLogic.offlineCommandKind("latarka włącz"))
        assertEquals("alarm", PackageLogic.offlineCommandKind("budzik 7:30"))
        assertEquals("timer", PackageLogic.offlineCommandKind("minutnik 10 min"))
        assertEquals("music", PackageLogic.offlineCommandKind("następna"))
        assertEquals("music", PackageLogic.offlineCommandKind("włącz muzykę"))
        assertEquals("call", PackageLogic.offlineCommandKind("zadzwoń do Anna"))
        assertNull(PackageLogic.offlineCommandKind("jaka jest pogoda jutro"))
    }
}
