package pl.darknespl.starkhud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfessionalLogicTest {

    // ---------- format install_id ----------

    @Test
    fun installIdFormat() {
        val id = "3f6b2a90-7c1d-4e5f-8a9b-0123456789ab"
        assertTrue(ProfessionalLogic.isValidInstallId(id))
        assertEquals(id, ProfessionalLogic.normalizeInstallId("  ${id.uppercase()}  "))
        assertEquals("3f6b2a90…", ProfessionalLogic.installIdShort(id))
        assertFalse(ProfessionalLogic.isValidInstallId(null))
        assertFalse(ProfessionalLogic.isValidInstallId(""))
        assertFalse(ProfessionalLogic.isValidInstallId("nie-uuid"))
        // IMEI / numer seryjny to nie jest poprawny ID instalacji.
        assertFalse(ProfessionalLogic.isValidInstallId("356938035643809"))
        assertNull(ProfessionalLogic.normalizeInstallId("3f6b2a90-7c1d-4e5f-8a9b"))
        assertEquals("—", ProfessionalLogic.installIdShort("śmieci"))
    }

    // ---------- backoff ----------

    @Test
    fun backoffDoublesToCap() {
        assertEquals(5_000L, ProfessionalLogic.backoffMs(0, 0.5))
        assertEquals(10_000L, ProfessionalLogic.backoffMs(1, 0.5))
        assertEquals(20_000L, ProfessionalLogic.backoffMs(2, 0.5))
        assertEquals(40_000L, ProfessionalLogic.backoffMs(3, 0.5))
        assertEquals(60_000L, ProfessionalLogic.backoffMs(4, 0.5))
        assertEquals(60_000L, ProfessionalLogic.backoffMs(20, 0.5))
        assertEquals(5_000L, ProfessionalLogic.backoffMs(-3, 0.5))
    }

    @Test
    fun backoffJitterStaysInBounds() {
        assertEquals(4_000L, ProfessionalLogic.backoffMs(0, 0.0))
        assertEquals(6_000L, ProfessionalLogic.backoffMs(0, 1.0))
        // Jitter poza zakresem jest przycinany, sufit 60 s obowiązuje zawsze.
        assertEquals(4_000L, ProfessionalLogic.backoffMs(0, -1.0))
        assertEquals(60_000L, ProfessionalLogic.backoffMs(9, 1.0))
        assertTrue(ProfessionalLogic.backoffMs(2, 0.25) in 16_000L..24_000L)
    }

    // ---------- decyzja start/stop kanału ----------

    private fun decide(
        paired: Boolean = true,
        network: Boolean = true,
        battery: Int = 80,
        charging: Boolean = false,
        powerSave: Boolean = false,
        unsupported: Boolean = false,
        auth: Boolean = false
    ) = ProfessionalLogic.channelDecision(
        paired, network, battery, charging, powerSave, unsupported, auth
    )

    @Test
    fun channelRunsWhenPairedOnlineAndCharged() {
        assertEquals(ProfessionalLogic.ChannelDecision.RUN, decide())
        // Brak danych o baterii nie pauzuje kanału.
        assertEquals(ProfessionalLogic.ChannelDecision.RUN, decide(battery = -1))
        // Niska bateria przy ładowaniu też nie pauzuje.
        assertEquals(
            ProfessionalLogic.ChannelDecision.RUN,
            decide(battery = 10, charging = true)
        )
        assertEquals(
            ProfessionalLogic.ChannelDecision.RUN,
            decide(battery = ProfessionalLogic.LOW_BATTERY_PERCENT)
        )
    }

    @Test
    fun channelPausesForPairingNetworkBatteryAndPowerSave() {
        assertEquals(
            ProfessionalLogic.ChannelDecision.PAUSED_NOT_PAIRED,
            decide(paired = false)
        )
        assertEquals(
            ProfessionalLogic.ChannelDecision.PAUSED_NO_NETWORK,
            decide(network = false)
        )
        assertEquals(
            ProfessionalLogic.ChannelDecision.PAUSED_LOW_BATTERY,
            decide(battery = 14)
        )
        assertEquals(
            ProfessionalLogic.ChannelDecision.PAUSED_POWER_SAVE,
            decide(powerSave = true, charging = true)
        )
        assertEquals(
            ProfessionalLogic.ChannelDecision.PAUSED_UNSUPPORTED,
            decide(unsupported = true)
        )
        assertEquals(
            ProfessionalLogic.ChannelDecision.PAUSED_AUTH,
            decide(auth = true)
        )
        // Bez parowania nic nie startuje, nawet przy sieci i pełnej baterii.
        assertEquals(
            ProfessionalLogic.ChannelDecision.PAUSED_NOT_PAIRED,
            decide(paired = false, network = false, battery = 5, powerSave = true)
        )
    }

    // ---------- deduplikacja poleceń ----------

    private fun command(id: String, status: String = "pending") =
        ServerLinkLogic.ServerCommand(id, "notify", "wiadomość", status, "")

    @Test
    fun commandDeduplication() {
        val filtered = ProfessionalLogic.filterCommands(
            listOf(
                command("c1"),
                command("c2"),
                command("c1"), // duplikat w tej samej paczce
                command("c3", "done"), // zakończone na serwerze
                command("c4", "failed"),
                command(""), // bez id
                command("c5")
            ),
            handledIds = listOf("c2", "c9")
        )
        assertEquals(listOf("c1", "c5"), filtered.toExecute.map { it.id })
        assertEquals(listOf("c2"), filtered.alreadyHandled.map { it.id })
    }

    @Test
    fun commandDeduplicationEmptyAndAllHandled() {
        val empty = ProfessionalLogic.filterCommands(emptyList(), emptyList())
        assertTrue(empty.toExecute.isEmpty())
        assertTrue(empty.alreadyHandled.isEmpty())
        val all = ProfessionalLogic.filterCommands(
            listOf(command("a"), command("b")),
            handledIds = listOf("a", "b")
        )
        assertTrue(all.toExecute.isEmpty())
        assertEquals(listOf("a", "b"), all.alreadyHandled.map { it.id })
    }

    // ---------- redakcja raportu ----------

    @Test
    fun reportRedactionRemovesSecrets() {
        val report = """
            Stark HUD — raport diagnostyki
            Authorization: Bearer abcdef1234567890token
            token=sekretny-token-123
            hasło: moje-haslo-kopii
            kod parowania: ABCD-1234
            install_id: 3f6b2a90-7c1d-4e5f-8a9b-0123456789ab
            device_id=dev-987654321
            klucz: AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA
            java.lang.IllegalStateException: boom
                at pl.darknespl.starkhud.MainActivity.onCreate(MainActivity.kt:340)
        """.trimIndent()
        val redacted = ProfessionalLogic.redactReport(report)
        assertFalse(redacted.contains("abcdef1234567890token"))
        assertFalse(redacted.contains("sekretny-token-123"))
        assertFalse(redacted.contains("moje-haslo-kopii"))
        assertFalse(redacted.contains("ABCD-1234"))
        assertFalse(redacted.contains("3f6b2a90-7c1d-4e5f-8a9b-0123456789ab"))
        assertFalse(redacted.contains("dev-987654321"))
        assertFalse(redacted.contains("AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"))
        // Diagnoza zostaje: wyjątek i miejsce w kodzie.
        assertTrue(redacted.contains("IllegalStateException"))
        assertTrue(redacted.contains("MainActivity.onCreate"))
        assertTrue(redacted.contains("[ukryto]"))
    }

    @Test
    fun reportRedactionKeepsNormalText() {
        val text = "Wersja HUD: build-116\nBateria: 80%\nSzybki kanał: AKTYWNY"
        assertEquals(text, ProfessionalLogic.redactReport(text))
    }

    // ---------- retencja dziennika awarii ----------

    @Test
    fun crashRetentionKeepsNewestWithinAgeAndLimit() {
        val now = 1_800_000_000_000L
        val day = 24L * 60 * 60 * 1000
        val entries = (0 until 15).map { i ->
            ProfessionalLogic.CrashEntry(now - i * day, "awaria $i")
        } + listOf(
            ProfessionalLogic.CrashEntry(now - 40 * day, "za stara"),
            ProfessionalLogic.CrashEntry(now, "  ")
        )
        val pruned = ProfessionalLogic.pruneCrashEntries(entries, now)
        assertEquals(ProfessionalLogic.CRASH_MAX_ENTRIES, pruned.size)
        assertEquals("awaria 0", pruned.first().trace)
        assertFalse(pruned.any { it.trace == "za stara" })
        assertTrue(pruned.zipWithNext().all { (a, b) -> a.timestampMs >= b.timestampMs })
    }
}
