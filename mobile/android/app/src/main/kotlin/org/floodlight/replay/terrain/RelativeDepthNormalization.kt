package org.floodlight.replay.terrain

import kotlin.math.floor
import kotlin.math.min

/** Relative per-plane values only; never calibrated or comparable between captures. */
sealed interface RelativeNormalization {
    data class Ready(val depth: RelativeDepth) : RelativeNormalization
    data object Flat : RelativeNormalization
}

/** Desktop percentile interpolation and clipping subset on finite fixture values. */
fun normalizeRelativeFixture(raw: RelativeDepth): RelativeNormalization {
    val n = raw.rows * raw.columns
    val input = FloatArray(n) { raw[it / raw.columns, it % raw.columns] }
    val sorted = input.copyOf(); sorted.sort()
    fun percentile(p: Double): Double {
        val index = (n - 1) * p
        val low = floor(index).toInt(); val high = min(sorted.lastIndex, low + 1)
        return sorted[low].toDouble() + (sorted[high].toDouble() - sorted[low].toDouble()) * (index - low)
    }
    val far = percentile(0.02); val near = percentile(0.98)
    if (near - far <= 1e-5) return RelativeNormalization.Flat
    val values = FloatArray(n) { ((input[it].toDouble() - far) / (near - far)).coerceIn(0.0, 1.0).toFloat() }
    return RelativeNormalization.Ready(RelativeDepth(raw.rows, raw.columns, values))
}
