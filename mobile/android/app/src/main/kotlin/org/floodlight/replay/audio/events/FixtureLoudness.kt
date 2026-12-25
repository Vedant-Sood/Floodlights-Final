package org.floodlight.replay.audio.events

import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sqrt

/** Generated PCM only. No microphone or actual acoustic calibration. */
sealed interface FixtureLoudness {
    data class Value(val dbfs: Double) : FixtureLoudness
    data object Missing : FixtureLoudness
    data object Invalid : FixtureLoudness
}

/** Desktop RMS formula with a -120 dBFS floor; double accumulation is not NumPy bit parity. */
fun syntheticPcmLoudness(samples: FloatArray?): FixtureLoudness {
    if (samples == null) return FixtureLoudness.Missing
    if (samples.size > 15_360 || samples.any { !it.isFinite() }) return FixtureLoudness.Invalid
    if (samples.isEmpty()) return FixtureLoudness.Value(-120.0)
    var sum = 0.0
    for (sample in samples) sum += sample.toDouble() * sample.toDouble()
    val rms = sqrt(sum / samples.size)
    val db = 20 * log10(max(1e-6, rms))
    return if (db.isFinite()) FixtureLoudness.Value(db) else FixtureLoudness.Invalid
}
