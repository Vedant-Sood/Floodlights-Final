package org.floodlight.replay.yolox

import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/** Fixture-only 416 FP32 YOLOX Nano arithmetic; no model runtime or live pipeline. */
object YoloXFixtureAdapter {
    const val SIZE = 416
    const val ROWS = 3549
    const val FEATURES = 85
    class Prepared internal constructor(val width: Int, val height: Int, internal val canvasSize: Int, private val data: FloatArray) {
        fun value(channel: Int, y: Int, x: Int): Float {
            require(channel in 0..2 && y in 0 until canvasSize && x in 0 until canvasSize)
            return data[channel * canvasSize * canvasSize + y * canvasSize + x]
        }
        fun copyNchw(): FloatArray = data.copyOf()
    }
    data class ClassSpec(val id: Int, val label: String, val threshold: Float) {
        init { require(id in 0..79 && label.isNotBlank() && label.length <= 80 && threshold.isFinite() && threshold in 0f..1f) }
    }
    data class FixtureDetection(val classId: Int, val label: String, val score: Float,
                                val left: Double, val top: Double, val right: Double, val bottom: Double)
    private data class Candidate(val row: Int, val spec: ClassSpec, val score: Float,
                                 val x: Double, val y: Double, val w: Double, val h: Double)

    /** Unsigned interleaved BGR bytes; bilinear pixel-center resize, uint8 round, top-left pad. */
    fun prepare(width: Int, height: Int, bgr: ByteArray): Prepared = prepareFixture(width, height, bgr, SIZE)

    /** Smaller synthetic canvas enables reference comparisons; not a supported model shape. */
    internal fun prepareFixture(width: Int, height: Int, bgr: ByteArray, canvasSize: Int): Prepared {
        require(canvasSize in 1..SIZE)
        require(width in 1..4096 && height in 1..4096 && width.toLong() * height <= 4_194_304)
        require(bgr.size.toLong() == width.toLong() * height * 3)
        val scale = min(canvasSize.toDouble() / width, canvasSize.toDouble() / height)
        val targetWidth = max(1, (width * scale).toInt())
        val targetHeight = max(1, (height * scale).toInt())
        val plane = canvasSize * canvasSize
        val output = FloatArray(3 * plane) { 114f }
        // Per-column positions are computed once; the arithmetic is unchanged.
        val left = IntArray(targetWidth); val right = IntArray(targetWidth); val share = DoubleArray(targetWidth)
        for (x in 0 until targetWidth) {
            val sourceX = (x + 0.5) * width / targetWidth - 0.5
            val xFloor = floor(sourceX).toInt()
            left[x] = xFloor.coerceIn(0, width - 1) * 3; right[x] = (xFloor + 1).coerceIn(0, width - 1) * 3
            share[x] = sourceX - xFloor
        }
        for (y in 0 until targetHeight) {
            val sourceY = (y + 0.5) * height / targetHeight - 0.5
            val yFloor = floor(sourceY).toInt()
            val upper = yFloor.coerceIn(0, height - 1) * width * 3; val lower = (yFloor + 1).coerceIn(0, height - 1) * width * 3
            val fy = sourceY - yFloor
            for (x in 0 until targetWidth) {
                val l = left[x]; val r = right[x]; val fx = share[x]
                var at = y * canvasSize + x
                for (channel in 0..2) {
                    val top = (bgr[upper + l + channel].toInt() and 255) * (1 - fx) + (bgr[upper + r + channel].toInt() and 255) * fx
                    val bottom = (bgr[lower + l + channel].toInt() and 255) * (1 - fx) + (bgr[lower + r + channel].toInt() and 255) * fx
                    // Values are weighted means of 0..255, so truncating after adding a half rounds half up.
                    output[at] = (top * (1 - fy) + bottom * fy + 0.5).toInt().toFloat()
                    at += plane
                }
            }
        }
        return Prepared(targetWidth, targetHeight, canvasSize, output)
    }

    /** Decodes a supplied [3549,85] fixture tensor; per-class NMS is fixture-only. */
    fun decode(output: FloatArray, prepared: Prepared, classes: List<ClassSpec>): List<FixtureDetection> {
        require(prepared.canvasSize == SIZE)
        require(output.size == ROWS * FEATURES && output.all { it.isFinite() })
        require(classes.isNotEmpty() && classes.size <= 80 && classes.map { it.id }.toSet().size == classes.size)
        val specs = classes.sortedBy { it.id }
        val candidates = mutableListOf<Candidate>()
        for (row in 0 until ROWS) {
            val base = row * FEATURES
            var best = specs.first(); var score = output[base + 4] * output[base + 5 + best.id]
            for (spec in specs.drop(1)) {
                val candidate = output[base + 4] * output[base + 5 + spec.id]
                if (candidate > score) { best = spec; score = candidate }
            }
            if (!score.isFinite() || score < best.threshold || score <= 0f) continue
            val stride: Int; val offset: Int; val cells: Int
            when {
                row < 2704 -> { stride = 8; offset = row; cells = 52 }
                row < 3380 -> { stride = 16; offset = row - 2704; cells = 26 }
                else -> { stride = 32; offset = row - 3380; cells = 13 }
            }
            val cx = (output[base].toDouble() + offset % cells) * stride
            val cy = (output[base + 1].toDouble() + offset / cells) * stride
            val w = exp(output[base + 2].toDouble().coerceIn(-10.0, 10.0)) * stride
            val h = exp(output[base + 3].toDouble().coerceIn(-10.0, 10.0)) * stride
            candidates.add(Candidate(row, best, score, cx - w / 2, cy - h / 2, w, h))
        }
        val result = mutableListOf<FixtureDetection>()
        for (spec in specs) {
            val kept = mutableListOf<Candidate>()
            val sorted = candidates.filter { it.spec.id == spec.id }.sortedWith(compareByDescending<Candidate> { it.score }.thenBy { it.row })
            for (candidate in sorted) {
                if (kept.any { overlap(it, candidate) > 0.5 }) continue
                kept.add(candidate)
                val left = (candidate.x / prepared.width).coerceIn(0.0, 1.0)
                val top = (candidate.y / prepared.height).coerceIn(0.0, 1.0)
                val right = ((candidate.x + candidate.w) / prepared.width).coerceIn(0.0, 1.0)
                val bottom = ((candidate.y + candidate.h) / prepared.height).coerceIn(0.0, 1.0)
                if (right > left && bottom > top) result.add(FixtureDetection(spec.id, spec.label, candidate.score, left, top, right, bottom))
            }
        }
        return java.util.Collections.unmodifiableList(result)
    }
    private fun overlap(a: Candidate, b: Candidate): Double {
        val w = max(0.0, min(a.x + a.w, b.x + b.w) - max(a.x, b.x))
        val h = max(0.0, min(a.y + a.h, b.y + b.h) - max(a.y, b.y))
        val intersection = w * h
        val union = a.w * a.h + b.w * b.h - intersection
        return if (union > 0) intersection / union else 0.0
    }
}
