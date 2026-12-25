package org.floodlight.replay.earcons

import kotlin.math.PI
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** The desktop alert tones, synthesized on the device from the same pattern table. */
enum class Earcon(
    val title: String, val meaning: String,
    private val frequencies: IntArray, private val seconds: Double, private val gapSeconds: Double,
) {
    CRITICAL("Critical", "Critical alert. Pause and assess the immediate hazard.",
        intArrayOf(880, 1320, 880, 1320, 880, 1320), 0.045, 0.02),
    WARNING("Warning", "Warning. A possible hazard may need attention.", intArrayOf(700, 700, 700), 0.08, 0.06),
    INFO("Information", "Information.", intArrayOf(330), 0.3, 0.0),
    NAV_TURN("Navigation turn", "Navigation turn practice. Route guidance is inactive.",
        intArrayOf(392, 784, 392), 0.1, 0.02),
    DEGRADED("Degraded sensing", "Some sensing is limited or unavailable.",
        intArrayOf(530, 370, 280), 0.09, 0.025),
    ACK("Acknowledged", "Acknowledged.", intArrayOf(1600, 1600), 0.03, 0.05),
    LISTENING("Listening", "Listening earcon practice. The microphone is inactive.",
        intArrayOf(500, 630, 800, 1000, 1260), 0.04, 0.0);

    /** Spinner rows use this. */
    override fun toString() = title

    /** Mono samples in -0.4..0.4 with an 8 ms click-free envelope. */
    fun synthesize(): DoubleArray {
        val toneFrames = (RATE * seconds).roundToInt()
        val step = toneFrames + (RATE * gapSeconds).roundToInt()
        val out = DoubleArray(step * frequencies.size)
        frequencies.forEachIndexed { index, frequency ->
            for (i in 0 until toneFrames) {
                val t = i / RATE.toDouble()
                val envelope = min(1.0, min(t, seconds - t) / 0.008)
                out[index * step + i] = 0.4 * envelope * sin(2 * PI * frequency * t)
            }
        }
        return out
    }

    fun pcm16(): ShortArray = synthesize().let { s -> ShortArray(s.size) { (s[it] * 32767).roundToInt().toShort() } }

    companion object { const val RATE = 24000 }
}
