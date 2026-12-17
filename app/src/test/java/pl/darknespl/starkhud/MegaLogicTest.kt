package pl.darknespl.starkhud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class MegaLogicTest {

    @Test
    fun tasksRoundTripAndSort() {
        val now = 1_700_000_000_000L
        val tasks = listOf(
            MegaLogic.HudTask(1, "Później", now + 10_000, false, now),
            MegaLogic.HudTask(2, "Po terminie", now - 10_000, false, now),
            MegaLogic.HudTask(3, "Gotowe", now - 20_000, true, now)
        )
        val decoded = MegaLogic.decodeTasks(MegaLogic.encodeTasks(tasks))
        assertEquals(tasks, decoded)
        assertEquals(listOf(2L, 1L, 3L), MegaLogic.sortTasks(decoded, now).map { it.id })
        assertTrue(MegaLogic.taskSummary(decoded, now).contains("po terminie"))
    }

    @Test
    fun taskCommandParsesRelativeReminder() {
        val now = 1_700_000_000_000L
        val task = MegaLogic.parseTaskCommand("przypomnij mi za 30 minut kupić mleko", now)
        assertNotNull(task)
        assertEquals("kupić mleko", task!!.title)
        assertEquals(now + 30 * 60_000L, task.dueMs)
        assertNull(MegaLogic.parseTaskCommand("pogoda", now))
    }

    @Test
    fun memoryAddRemoveAndDedupe() {
        var facts = MegaLogic.addMemoryFact(emptyList(), "Trening mam we wtorki.")
        facts = MegaLogic.addMemoryFact(facts, "trening mam we wtorki")
        assertEquals(1, facts.size)
        val (after, removed) = MegaLogic.removeMemoryFact(facts, "wtorki")
        assertTrue(after.isEmpty())
        assertEquals("Trening mam we wtorki", removed)
    }

    @Test
    fun habitsOnlyLearnSafeCommands() {
        assertEquals("protokół dobranoc", MegaLogic.cleanHabitCommand("Protokół dobranoc!"))
        assertNull(MegaLogic.cleanHabitCommand("zadzwoń do mamy"))
        assertNull(MegaLogic.cleanHabitCommand("agent wyślij wiadomość"))
        val events = (1..3).map { MegaLogic.HabitEvent("protokół dobranoc", 23, it.toLong()) }
        val suggestions = MegaLogic.habitSuggestions(events)
        assertEquals(1, suggestions.size)
        assertEquals(23, suggestions[0].hour)
        assertEquals(events, MegaLogic.decodeHabitEvents(MegaLogic.encodeHabitEvents(events)))
    }

    @Test
    fun screenTextRedactsSecretsAndLimits() {
        val raw = """
            Cześć, zadzwoń pod +48 600 100 200
            Kod BLIK: 123456
            https://example.com/secret
            jan@example.com
            44051401359
        """.trimIndent()
        val redacted = MegaLogic.redactScreenText(raw)
        assertFalse(redacted.contains("600"))
        assertFalse(redacted.contains("123456"))
        assertFalse(redacted.contains("example.com"))
        assertFalse(redacted.contains("jan@example.com"))
        assertFalse(redacted.contains("44051401359"))
        assertEquals(MegaLogic.ScreenAction.REPLY, MegaLogic.screenActionFor("odpowiedz mu"))
        assertTrue(MegaLogic.screenPrompt(MegaLogic.ScreenAction.SUMMARY, redacted).contains("po redakcji"))
    }

    @Test
    fun encryptedBackupRoundTripAndWrongPasswordFails() {
        val plain = "{\"theme\":{\"t\":\"s\",\"v\":\"jarvis\"}}"
        val encrypted = MegaLogic.encryptBackup(plain, "bardzo-dobre-haslo".toCharArray())
        assertTrue(MegaLogic.isEncryptedBackup(encrypted))
        assertFalse(encrypted.contains("jarvis"))
        assertEquals(plain, MegaLogic.decryptBackup(encrypted, "bardzo-dobre-haslo".toCharArray()))
        try {
            MegaLogic.decryptBackup(encrypted, "zle-haslo-123".toCharArray())
            fail("Wrong password must fail")
        } catch (_: Exception) {
            // AES-GCM authentication failure is expected.
        }
    }

    @Test
    fun foldersAndIconStyles() {
        var folders = MegaLogic.upsertFolder(emptyList(), "Praca", "com.example.app/.Main")
        folders = MegaLogic.upsertFolder(folders, "praca", "com.example.two/.Main")
        assertEquals(1, folders.size)
        assertEquals(2, folders[0].appKeys.size)
        assertEquals(folders, MegaLogic.decodeFolders(MegaLogic.encodeFolders(folders)))
        assertEquals("hud", MegaLogic.nextIconStyle("oryginalne"))
        assertEquals("oryginalne", MegaLogic.nextIconStyle("kontur"))
        // #66 regression: no conscious choice means the pre-#66 HUD style.
        assertEquals("hud", MegaLogic.resolveIconStyle(null, explicit = false, migrationVersion = 0))
        assertEquals("hud", MegaLogic.resolveIconStyle("oryginalne", explicit = false, migrationVersion = 0))
        // A conscious choice made after the fix is preserved, including originals.
        assertEquals("oryginalne", MegaLogic.resolveIconStyle("oryginalne", explicit = true, migrationVersion = 1))
        assertEquals("mono", MegaLogic.resolveIconStyle("mono", explicit = true, migrationVersion = 1))
        // Migrated default stays HUD; invalid values never fall back to system icons.
        assertEquals("hud", MegaLogic.resolveIconStyle("hud", explicit = false, migrationVersion = 1))
        assertEquals("hud", MegaLogic.normalizeIconStyle(null))
        assertEquals("hud", MegaLogic.normalizeIconStyle("nieznany"))
        assertEquals("kontur", MegaLogic.normalizeIconStyle(" KONTUR "))
    }

    @Test
    fun radarGeometry() {
        val distance = MegaLogic.haversineMeters(52.2297, 21.0122, 52.2397, 21.0122)
        assertTrue(distance in 1_000.0..1_200.0)
        assertTrue(MegaLogic.bearingDegrees(52.2297, 21.0122, 52.2397, 21.0122) < 1.0)
        assertEquals(-10.0, MegaLogic.relativeBearing(350.0, 340.0), 0.001)
        assertNotNull(MegaLogic.radarScreenX(0.0, 20.0, 70.0))
        assertNull(MegaLogic.radarScreenX(0.0, 60.0, 70.0))
        assertEquals("N", MegaLogic.compassLabel(359.0))
        assertEquals("1,5 km", MegaLogic.distanceLabel(1500.0))
    }

    @Test
    fun soundDetectionGates() {
        assertTrue(
            MegaLogic.isWhistleFrame(
                MegaLogic.AudioFeatures(rms = 0.08, peakRatio = 9.0, dominantHz = 1800.0, highBandRatio = 0.4),
                noiseFloor = 0.01
            )
        )
        assertFalse(
            MegaLogic.isWhistleFrame(
                MegaLogic.AudioFeatures(rms = 0.08, peakRatio = 2.0, dominantHz = 1800.0, highBandRatio = 0.4),
                noiseFloor = 0.01
            )
        )
        assertTrue(
            MegaLogic.isClapFrame(
                MegaLogic.AudioFeatures(rms = 0.12, peakRatio = 2.0, dominantHz = 2500.0, highBandRatio = 0.55),
                previousRms = 0.03,
                noiseFloor = 0.01
            )
        )
        val gate = MegaLogic.DoubleEventGate()
        assertFalse(gate.onHit(1_000))
        assertFalse(gate.onHit(1_050))
        assertTrue(gate.onHit(1_500))
    }

    @Test
    fun tvValidationAndWakePacket() {
        val mac = MegaLogic.parseMac("AA:BB:CC:DD:EE:FF")
        assertNotNull(mac)
        val packet = MegaLogic.wakeOnLanPacket(mac!!)
        assertEquals(102, packet.size)
        assertTrue(packet.take(6).all { it == 0xFF.toByte() })
        assertEquals(0xAA.toByte(), packet[6])
        assertNull(MegaLogic.parseMac("AA:BB:CC"))
        assertTrue(MegaLogic.isPrivateIpv4("192.168.1.20"))
        assertFalse(MegaLogic.isPrivateIpv4("8.8.8.8"))
        val device = MegaLogic.parseSsdpResponse(
            "HTTP/1.1 200 OK\r\nLOCATION: http://192.168.1.20:8008/ssdp/device-desc.xml\r\nSERVER: VIDAA\r\n\r\n"
        )
        assertNotNull(device)
        assertEquals("192.168.1.20", device!!.host)
        assertEquals(
            "http://192.168.1.20:8008/apps/YouTube",
            MegaLogic.dialAppUrl("http://192.168.1.20:8008/apps/", "YouTube")
        )
        assertNull(MegaLogic.dialAppUrl("http://8.8.8.8/apps/", "YouTube"))
    }

    @Test
    fun diagnosticsRedactApiKey() {
        val out = MegaLogic.redactDiagnostic("api_key=AIza123456789012345678901234567890 token: abc")
        assertFalse(out.contains("AIza"))
        assertFalse(out.contains("abc"))
    }
}
