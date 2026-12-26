package org.floodlight.replay.live

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import org.floodlight.replay.vision.Box

/** Area-averaged gray thumbnail of an upright BGR frame. */
class GrayThumb private constructor(val width: Int, val height: Int, private val data: IntArray) {
    operator fun get(x: Int, y: Int): Int = data[y * width + x]
    val mean: Double by lazy { data.average() }

    /** Variance of the 4-neighbour Laplacian, as in the desktop blur check. */
    fun laplacianVariance(): Double {
        var sum = 0.0; var squares = 0.0; var n = 0
        for (y in 1 until height - 1) for (x in 1 until width - 1) {
            val v = (this[x - 1, y] + this[x + 1, y] + this[x, y - 1] + this[x, y + 1] - 4 * this[x, y]).toDouble()
            sum += v; squares += v * v; n++
        }
        val m = sum / n
        return squares / n - m * m
    }

    companion object {
        const val LONG = 160
        fun of(width: Int, height: Int, bgr: ByteArray): GrayThumb {
            require(width >= 1 && height >= 1 && bgr.size.toLong() == width.toLong() * height * 3)
            val scale = min(1.0, LONG.toDouble() / max(width, height))
            val w = max(1, (width * scale).toInt()); val h = max(1, (height * scale).toInt())
            val out = IntArray(w * h)
            for (y in 0 until h) {
                val y0 = y * height / h; val y1 = max(y0 + 1, (y + 1) * height / h)
                for (x in 0 until w) {
                    val x0 = x * width / w; val x1 = max(x0 + 1, (x + 1) * width / w)
                    var total = 0L
                    for (sy in y0 until y1) for (sx in x0 until x1) {
                        val i = (sy * width + sx) * 3
                        total += 114 * (bgr[i].toInt() and 255) + 587 * (bgr[i + 1].toInt() and 255) +
                            299 * (bgr[i + 2].toInt() and 255)
                    }
                    out[y * w + x] = (total / ((y1 - y0) * (x1 - x0)) / 1000).toInt()
                }
            }
            return GrayThumb(w, h, out)
        }
    }
}

/**
 * Notices a camera that keeps sending the same picture. A real sensor always has some noise, so a
 * still scene gives slightly different bytes each time; only exact copies count. A covered or
 * overexposed lens can give copies too, but [frameIssue] reports those. A restart does not reset
 * it, because the same old picture may come again. Detector thread only.
 */
class FrozenPicture {
    private var last = -1L
    private var sinceMs = -1L
    private var copies = 0

    fun check(bgr: ByteArray, captureMs: Long): Boolean {
        val sum = java.util.zip.CRC32().apply { update(bgr) }.value
        if (sum != last || sinceMs < 0 || captureMs < sinceMs) { last = sum; sinceMs = captureMs; copies = 0 } else copies++
        return copies >= COPIES && captureMs - sinceMs >= FROZEN_MS
    }
    companion object { const val FROZEN_MS = 3000L; const val COPIES = 6 }
}

enum class FrameIssue(val text: String) {
    DARK("Too dark to see. Hazard detection limited."),
    BLUR("Camera blocked or blurry. Hazard detection limited."),
}

fun frameIssue(thumb: GrayThumb): FrameIssue? = when {
    thumb.mean < 25 -> FrameIssue.DARK
    thumb.laplacianVariance() < 20 -> FrameIssue.BLUR
    else -> null
}

/**
 * Block matching on textured background patches, using the desktop limits for shift and spread.
 * It is not the desktop optical flow. Any doubt, including too little texture, means not stable.
 */
class CameraStability {
    private var last: GrayThumb? = null
    private var lastBoxes: List<Box> = emptyList()
    private var lastMs = 0L

    fun reset() { last = null; lastBoxes = emptyList() }

    fun stable(thumb: GrayThumb, boxes: List<Box>, captureMs: Long): Boolean {
        val previous = last; val excluded = lastBoxes; val gap = captureMs - lastMs
        last = thumb; lastBoxes = boxes; lastMs = captureMs
        if (previous == null || gap !in 1..350 || previous.width != thumb.width || previous.height != thumb.height) return false
        if (abs(previous.mean - thumb.mean) > 30) return false
        val shifts = mutableListOf<Pair<Int, Int>>()
        var y = REACH
        while (y + PATCH + REACH <= thumb.height) {
            var x = REACH
            while (x + PATCH + REACH <= thumb.width) {
                if (excluded.none { covers(it, x, y, thumb) } && textured(previous, x, y)) match(previous, thumb, x, y)?.let(shifts::add)
                x += PATCH + 2
            }
            y += PATCH + 2
        }
        if (shifts.size < 8) return false
        val mx = shifts.map { it.first }.sorted()[shifts.size / 2]
        val my = shifts.map { it.second }.sorted()[shifts.size / 2]
        val spread = shifts.map { hypot((it.first - mx).toDouble(), (it.second - my).toDouble()) }.sorted()[(shifts.size - 1) * 8 / 10]
        return hypot(mx.toDouble(), my.toDouble()) <= 3 && spread <= 4
    }

    private fun covers(box: Box, x: Int, y: Int, t: GrayThumb): Boolean =
        x < box.right * t.width + 4 && x + PATCH > box.left * t.width - 4 &&
            y < box.bottom * t.height + 4 && y + PATCH > box.top * t.height - 4

    /** Needs contrast in both directions; a plain edge can slide along itself unnoticed. */
    private fun textured(t: GrayThumb, x: Int, y: Int): Boolean {
        var gx = 0; var gy = 0
        for (j in 0 until PATCH - 1) for (i in 0 until PATCH - 1) {
            gx += abs(t[x + i + 1, y + j] - t[x + i, y + j]); gy += abs(t[x + i, y + j + 1] - t[x + i, y + j])
        }
        return min(gx, gy) >= 3 * (PATCH - 1) * (PATCH - 1)
    }

    private fun match(a: GrayThumb, b: GrayThumb, x: Int, y: Int): Pair<Int, Int>? {
        var best = Int.MAX_VALUE; var shift = 0 to 0
        for (dy in -REACH..REACH) for (dx in -REACH..REACH) {
            var cost = 0
            for (j in 0 until PATCH) for (i in 0 until PATCH) cost += abs(a[x + i, y + j] - b[x + i + dx, y + j + dy])
            if (cost < best || (cost == best && abs(dx) + abs(dy) < abs(shift.first) + abs(shift.second))) { best = cost; shift = dx to dy }
        }
        return shift.takeIf { best <= 12 * PATCH * PATCH }
    }
    private companion object { const val PATCH = 10; const val REACH = 6 }
}
