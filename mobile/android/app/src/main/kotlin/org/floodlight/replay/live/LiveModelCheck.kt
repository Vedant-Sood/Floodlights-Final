package org.floodlight.replay.live

import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import org.floodlight.replay.perception.LiveBackends

/** Compares the real models on this phone with desktop results for one generated picture and tone. */
object LiveModelCheck {
    const val BOX_IOU = 0.9
    const val SCORE = 0.08
    const val DEPTH_CORRELATION = 0.98
    const val SOUND_SCORE = 0.05

    /** [argb] is the generated picture; [expected] holds rows written by live_model_fixture.py. */
    fun run(inference: LiveInference, width: Int, height: Int, argb: IntArray, expected: String): String {
        val rows = expected.lines().filter { it.isNotBlank() && !it.startsWith("#") }.map { it.trim().split('|') }
        val bgr = ByteArray(argb.size * 3)
        argb.forEachIndexed { i, p -> bgr[3 * i] = p.toByte(); bgr[3 * i + 1] = (p shr 8).toByte(); bgr[3 * i + 2] = (p shr 16).toByte() }

        inference.detect(width, height, bgr)
        val (found, detectMs) = timed { inference.detect(width, height, bgr) }
        val wanted = rows.filter { it[0] == "object" }
        val objectsMatch = found.size == wanted.size && wanted.all { row ->
            found.any { d ->
                inference.label(d.classId) == row[1] && abs(d.score - row[2].toFloat()) <= SCORE &&
                    iou(floatArrayOf(d.left, d.top, d.right, d.bottom), row.drop(3).map { it.toFloat() }.toFloatArray()) >= BOX_IOU
            }
        }
        inference.depth(width, height, bgr)
        val (plane, depthMs) = timed { inference.depth(width, height, bgr) }
        val samples = rows.filter { it[0] == "depth" }
        val correlation = correlation(samples.map { plane[it[1].toInt() * 96 + it[2].toInt()].toDouble() }, samples.map { it[3].toDouble() })

        val tone = FloatArray(LiveBackends.WINDOW) { (0.4 * sin(2 * PI * 440 * it / 16000)).toFloat() }
        inference.classify(tone)
        val (scores, soundMs) = timed { inference.classify(tone) }
        val worst = rows.filter { it[0] == "sound" }.maxOf { abs(scores[it[1].toInt()] - it[2].toFloat()) }

        val passed = objectsMatch && wanted.isNotEmpty() && correlation >= DEPTH_CORRELATION && worst <= SOUND_SCORE
        return String.format(Locale.US, "AI model check %s. Objects %s (%d ms); depth agreement %.3f (%d ms); largest sound score difference %.3f (%d ms). " +
            "One generated picture and tone; this is not evidence of real-world accuracy.",
            if (passed) "passed" else "failed", if (objectsMatch) "match" else "differ", detectMs, correlation, depthMs, worst, soundMs)
    }

    private fun <T> timed(block: () -> T): Pair<T, Long> {
        val start = System.nanoTime(); val value = block()
        return value to (System.nanoTime() - start) / 1_000_000
    }
    private fun iou(a: FloatArray, b: FloatArray): Float {
        val overlap = max(0f, min(a[2], b[2]) - max(a[0], b[0])) * max(0f, min(a[3], b[3]) - max(a[1], b[1]))
        return overlap / ((a[2] - a[0]) * (a[3] - a[1]) + (b[2] - b[0]) * (b[3] - b[1]) - overlap)
    }
    internal fun correlation(a: List<Double>, b: List<Double>): Double {
        if (a.size < 2 || a.size != b.size) return 0.0
        val ma = a.average(); val mb = b.average()
        val top = a.indices.sumOf { (a[it] - ma) * (b[it] - mb) }
        return top / sqrt(max(1e-12, a.sumOf { (it - ma) * (it - ma) } * b.sumOf { (it - mb) * (it - mb) }))
    }
}
