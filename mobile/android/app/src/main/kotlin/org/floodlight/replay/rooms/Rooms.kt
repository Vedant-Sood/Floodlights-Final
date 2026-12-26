package org.floodlight.replay.rooms

import kotlin.math.exp
import org.floodlight.replay.live.LiveModel

/** Names the kind of room in view with Places365. It is often unsure and sometimes wrong. */
class Rooms(private val model: LiveModel, private val groups: Map<String, List<Int>>) : AutoCloseable {
    private var steady: Map<String, Double> = emptyMap()

    /** A guess over the last few pictures, or null when unsure. */
    fun look(input: FloatArray): String? {
        val now = scores(model.run(longArrayOf(1, 3, SIDE.toLong(), SIDE.toLong()), input).data, groups)
        steady = if (steady.isEmpty()) now else now.mapValues { (name, value) -> 0.5 * value + 0.5 * steady.getValue(name) }
        return best(steady)
    }
    override fun close() = model.close()

    companion object {
        const val SIDE = 224
        private const val CATEGORIES = 365
        private val MEAN = floatArrayOf(0.485f, 0.456f, 0.406f)
        private val SPREAD = floatArrayOf(0.229f, 0.224f, 0.225f)
        /** Things that suggest a room when they are recognized. */
        val SIGNS = mapOf("bathroom" to listOf("toilet"), "bedroom" to listOf("bed"), "kitchen" to listOf("refrigerator", "oven", "microwave"),
            "living room" to listOf("couch"), "dining room" to listOf("dining table"))

        fun parse(text: String): Map<String, List<Int>> = text.lines().filter { it.isNotBlank() && !it.startsWith("#") }
            .associate { line ->
                val parts = line.split("|"); require(parts.size == 2 && parts[0].isNotBlank()) { "unexpected room row" }
                parts[0] to parts[1].split(",").map(String::toInt).onEach { require(it in 0 until CATEGORIES) { "unexpected room number" } }
            }.also { require(it.size >= 2) { "too few rooms" } }

        fun scores(raw: FloatArray, groups: Map<String, List<Int>>): Map<String, Double> {
            check(raw.size == CATEGORIES) { "unexpected room output" }
            val top = raw.max(); val all = DoubleArray(raw.size) { exp((raw[it] - top).toDouble()) }; val sum = all.sum()
            return groups.mapValues { (_, numbers) -> numbers.sumOf { all[it] } / sum }
        }
        /** Speaks up only when one room clearly leads. */
        fun best(scores: Map<String, Double>): String? {
            val order = scores.entries.sortedByDescending { it.value }
            return order[0].takeIf { it.value >= 0.25 && it.value >= 2 * order[1].value }?.key
        }

        /** The whole picture, upright, shrunk to 224 by 224. [turn] is the clockwise turn that makes it upright. */
        fun input(turn: Int, width: Int, height: Int, bgr: ByteArray): FloatArray {
            val out = FloatArray(3 * SIDE * SIDE); val fine = 4; val steps = SIDE * fine
            for (y in 0 until steps) for (x in 0 until steps) {
                val u = (x + 0.5) / steps; val v = (y + 0.5) / steps
                val sx = when (turn) { 90 -> v; 180 -> 1 - u; 270 -> 1 - v; else -> u }
                val sy = when (turn) { 90 -> 1 - u; 180 -> 1 - v; 270 -> u; else -> v }
                val at = 3 * ((sy * height).toInt() * width + (sx * width).toInt()); val to = y / fine * SIDE + x / fine
                for (c in 0..2) out[c * SIDE * SIDE + to] += (bgr[at + 2 - c].toInt() and 255) / (255f * fine * fine)
            }
            for (c in 0..2) for (i in 0 until SIDE * SIDE) { val k = c * SIDE * SIDE + i; out[k] = (out[k] - MEAN[c]) / SPREAD[c] }
            return out
        }
    }
}
