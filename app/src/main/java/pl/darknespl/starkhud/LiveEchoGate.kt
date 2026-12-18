package pl.darknespl.starkhud

import kotlin.math.sqrt

/**
 * Local echo gate for Gemini Live.
 *
 * While Jarvis is audible through the phone speaker, the microphone can hear
 * Jarvis himself. Sending that echo to Gemini makes the server-side VAD emit
 * `interrupted`, so Jarvis cuts off his own sentence. This gate therefore
 * replaces microphone audio with silence during playback (and for a short
 * hangover afterwards) until it sees sustained, clearly louder speech from
 * the user. A short pre-roll is kept so the beginning of a real interruption
 * is not lost when the gate opens.
 */
class LiveEchoGate(
    sensitivity: String = SENSITIVITY_NORMAL,
    private val frameMs: Long = 20L
) {
    enum class Decision { SEND_RAW, SEND_SILENCE, BARGE_IN }

    data class Result(
        val decision: Decision,
        val preRoll: List<ByteArray> = emptyList()
    )

    private data class Thresholds(
        val rms: Double,
        val peak: Double,
        val confirmMs: Long
    )

    private val thresholds = when (normalizeSensitivity(sensitivity)) {
        SENSITIVITY_LOW -> Thresholds(rms = 0.16, peak = 0.35, confirmMs = 320L)
        SENSITIVITY_HIGH -> Thresholds(rms = 0.07, peak = 0.20, confirmMs = 160L)
        else -> Thresholds(rms = 0.11, peak = 0.28, confirmMs = 240L)
    }

    private var loudMs = 0L
    private var bargeInOpen = false
    private var quietMs = 0L
    private val preRoll = ArrayDeque<ByteArray>()

    fun process(frame: ByteArray, playbackActive: Boolean, hangoverActive: Boolean): Result {
        if (!playbackActive && !hangoverActive) {
            resetCandidate()
            bargeInOpen = false
            quietMs = 0L
            return Result(Decision.SEND_RAW)
        }

        remember(frame)
        val (rms, peak) = levels(frame)
        val clearlySpeech = rms >= thresholds.rms && peak >= thresholds.peak

        if (bargeInOpen) {
            if (clearlySpeech) {
                quietMs = 0L
            } else {
                quietMs += frameMs
                if (quietMs >= CLOSE_AFTER_QUIET_MS) {
                    bargeInOpen = false
                    quietMs = 0L
                    resetCandidate()
                    return Result(Decision.SEND_SILENCE)
                }
            }
            return Result(Decision.SEND_RAW)
        }

        if (!clearlySpeech) {
            // Allow one short dip inside a word, but do not let isolated
            // clicks or a single echo peak accumulate into an interruption.
            loudMs = maxOf(0L, loudMs - frameMs * 2)
            return Result(Decision.SEND_SILENCE)
        }

        loudMs += frameMs
        if (loudMs < thresholds.confirmMs) return Result(Decision.SEND_SILENCE)

        bargeInOpen = true
        quietMs = 0L
        resetCandidate()
        val flushed = preRoll.toList()
        preRoll.clear()
        return Result(Decision.BARGE_IN, flushed)
    }

    fun reset() {
        resetCandidate()
        bargeInOpen = false
        quietMs = 0L
        preRoll.clear()
    }

    private fun resetCandidate() {
        loudMs = 0L
        if (!bargeInOpen) preRoll.clear()
    }

    private fun remember(frame: ByteArray) {
        preRoll.addLast(frame.copyOf())
        val maxFrames = (PRE_ROLL_MS / frameMs).toInt().coerceAtLeast(1)
        while (preRoll.size > maxFrames) preRoll.removeFirst()
    }

    companion object {
        const val SENSITIVITY_LOW = "niska"
        const val SENSITIVITY_NORMAL = "normalna"
        const val SENSITIVITY_HIGH = "wysoka"
        const val HANGOVER_MS = 450L
        private const val PRE_ROLL_MS = 400L
        private const val CLOSE_AFTER_QUIET_MS = 700L

        fun normalizeSensitivity(value: String): String = when (value.trim().lowercase()) {
            SENSITIVITY_LOW, "low" -> SENSITIVITY_LOW
            SENSITIVITY_HIGH, "high" -> SENSITIVITY_HIGH
            else -> SENSITIVITY_NORMAL
        }

        fun nextSensitivity(value: String): String = when (normalizeSensitivity(value)) {
            SENSITIVITY_LOW -> SENSITIVITY_NORMAL
            SENSITIVITY_NORMAL -> SENSITIVITY_HIGH
            else -> SENSITIVITY_LOW
        }

        /** RMS and peak of little-endian PCM16, both normalized to 0..1. */
        fun levels(frame: ByteArray): Pair<Double, Double> {
            val samples = frame.size / 2
            if (samples == 0) return 0.0 to 0.0
            var sumSquares = 0.0
            var peak = 0.0
            var i = 0
            while (i + 1 < frame.size) {
                val sample = ((frame[i + 1].toInt() shl 8) or (frame[i].toInt() and 0xFF)) / 32768.0
                sumSquares += sample * sample
                val abs = kotlin.math.abs(sample)
                if (abs > peak) peak = abs
                i += 2
            }
            return sqrt(sumSquares / samples) to peak
        }
    }
}
