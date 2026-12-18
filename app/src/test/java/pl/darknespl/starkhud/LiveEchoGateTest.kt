package pl.darknespl.starkhud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveEchoGateTest {

    private fun frame(amplitude: Int): ByteArray {
        // 20 ms of 16 kHz PCM16 mono. Alternating sign gives RMS ~= amplitude.
        val out = ByteArray(640)
        for (i in 0 until 320) {
            val sample = if (i % 2 == 0) amplitude else -amplitude
            out[i * 2] = (sample and 0xFF).toByte()
            out[i * 2 + 1] = ((sample shr 8) and 0xFF).toByte()
        }
        return out
    }

    @Test
    fun echoBelowThresholdDoesNotInterrupt() {
        val gate = LiveEchoGate("normalna")
        repeat(50) {
            val result = gate.process(frame(1_800), playbackActive = true, hangoverActive = false)
            assertEquals(LiveEchoGate.Decision.SEND_SILENCE, result.decision)
        }
    }

    @Test
    fun sustainedLoudSpeechInterruptsAfterConfirmation() {
        val gate = LiveEchoGate("normalna")
        var result = gate.process(frame(10_000), playbackActive = true, hangoverActive = false)
        repeat(10) {
            result = gate.process(frame(10_000), playbackActive = true, hangoverActive = false)
            assertEquals(LiveEchoGate.Decision.SEND_SILENCE, result.decision)
        }
        result = gate.process(frame(10_000), playbackActive = true, hangoverActive = false)
        assertEquals(LiveEchoGate.Decision.BARGE_IN, result.decision)
        assertTrue(result.preRoll.isNotEmpty())
        // Once open, following speech goes through raw.
        assertEquals(
            LiveEchoGate.Decision.SEND_RAW,
            gate.process(frame(10_000), playbackActive = true, hangoverActive = false).decision
        )
    }

    @Test
    fun isolatedClickDoesNotInterrupt() {
        val gate = LiveEchoGate("normalna")
        assertEquals(
            LiveEchoGate.Decision.SEND_SILENCE,
            gate.process(frame(12_000), playbackActive = true, hangoverActive = false).decision
        )
        repeat(20) {
            assertEquals(
                LiveEchoGate.Decision.SEND_SILENCE,
                gate.process(frame(500), playbackActive = true, hangoverActive = false).decision
            )
        }
    }

    @Test
    fun hangoverKeepsGateClosedAfterPlayback() {
        val gate = LiveEchoGate("normalna")
        repeat(10) {
            assertEquals(
                LiveEchoGate.Decision.SEND_SILENCE,
                gate.process(frame(1_800), playbackActive = false, hangoverActive = true).decision
            )
        }
        assertEquals(
            LiveEchoGate.Decision.SEND_RAW,
            gate.process(frame(1_800), playbackActive = false, hangoverActive = false).decision
        )
    }

    @Test
    fun resetClearsCandidateAndSensitivityCycles() {
        val gate = LiveEchoGate("normalna")
        repeat(11) { gate.process(frame(10_000), playbackActive = true, hangoverActive = false) }
        gate.reset()
        assertEquals(
            LiveEchoGate.Decision.SEND_SILENCE,
            gate.process(frame(10_000), playbackActive = true, hangoverActive = false).decision
        )
        assertEquals("wysoka", LiveEchoGate.nextSensitivity("normalna"))
        assertEquals("niska", LiveEchoGate.nextSensitivity("wysoka"))
        assertEquals("normalna", LiveEchoGate.normalizeSensitivity("coś innego"))
    }
}
