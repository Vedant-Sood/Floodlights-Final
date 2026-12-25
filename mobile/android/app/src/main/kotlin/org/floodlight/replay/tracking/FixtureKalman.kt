package org.floodlight.replay.tracking

import org.floodlight.replay.vision.Box

/** A generated replay observation; coordinates are normalized image coordinates, not meters. */
data class BoxSample(val captureMs: Long, val box: Box)
class FilterView internal constructor(position: DoubleArray, velocity: DoubleArray, history: List<BoxSample>) {
    val position: List<Double> = java.util.Collections.unmodifiableList(position.toList())
    val velocity: List<Double> = java.util.Collections.unmodifiableList(velocity.toList())
    val history: List<BoxSample> = java.util.Collections.unmodifiableList(history.toList())
    val identityUncertain: Boolean get() = true
}

/** Fixture-only desktop equations. Each coordinate has a 2x2 independent covariance block.
 * State is [left,top,right,bottom, corresponding velocities], in normalized units/second.
 * No measurement is fabricated for an unobserved frame. Single caller, bounded by tracker TTL. */
internal class FixtureKalman(initial: Box, initialMs: Long) {
    init { require(initialMs >= 0) }
    private val position = initial.components()
    private val velocity = DoubleArray(4)
    private val pp = DoubleArray(4) { 0.02 }
    private val pv = DoubleArray(4)
    private val vp = DoubleArray(4)
    private val vv = DoubleArray(4) { 0.02 }
    private var predictedMs = initialMs
    private val history = ArrayDeque<BoxSample>().apply { add(BoxSample(initialMs, initial)) }

    fun predict(timeMs: Long): Boolean {
        if (timeMs < predictedMs || timeMs - predictedMs > 700) return false
        val dt = (timeMs - predictedMs).toDouble() / 1000.0
        for (i in 0..3) {
            position[i] += dt * velocity[i]
            val oldPp = pp[i]; val oldPv = pv[i]; val oldVp = vp[i]; val oldVv = vv[i]
            pp[i] = oldPp + dt * oldPv + dt * oldVp + dt * dt * oldVv + 0.001
            pv[i] = oldPv + dt * oldVv
            vp[i] = oldVp + dt * oldVv
            vv[i] = oldVv + 0.001
        }
        predictedMs = timeMs
        return finite()
    }
    fun update(box: Box, timeMs: Long): Boolean {
        if (timeMs != predictedMs) return false
        val measurement = box.components()
        for (i in 0..3) {
            val denominator = pp[i] + 0.003
            if (!denominator.isFinite() || denominator <= 0.0) return false
            val kp = pp[i] / denominator; val kv = vp[i] / denominator
            val residual = measurement[i] - position[i]
            position[i] += kp * residual; velocity[i] += kv * residual
            val oldPp = pp[i]; val oldPv = pv[i]; val oldVp = vp[i]; val oldVv = vv[i]
            pp[i] = oldPp - kp * oldPp; pv[i] = oldPv - kp * oldPv
            vp[i] = oldVp - kv * oldPp; vv[i] = oldVv - kv * oldPv
        }
        if (!finite()) return false
        if (history.size == 8) history.removeFirst()
        history.addLast(BoxSample(timeMs, box))
        return true
    }
    fun view() = FilterView(position.copyOf(), velocity.copyOf(), history.toList())
    private fun finite() = listOf(position, velocity, pp, pv, vp, vv).all { a -> a.all { it.isFinite() } }
}
internal fun Box.components() = doubleArrayOf(left, top, right, bottom)
