package org.floodlight.replay.terrain

import kotlin.math.abs
import org.floodlight.replay.vision.Box

/**
 * Port of floodlight/core/hazards/ground.py: things that stand on the floor and have no name.
 * A flat floor is a plane in relative inverse depth, so an object is nearer than the floor
 * predicted behind it. This gives no distance, and no result never means a clear path.
 */
object GroundObjects {
    private const val TOLERANCE = 0.035
    private const val SUPPORT = 0.3
    private const val SLOPE = 0.7
    private const val RISE = 0.07
    private const val NEAR = 0.2
    private const val ROWS = 3
    private const val WIDTH = 0.06
    private const val WIDEST = 0.75

    /** [base] is where it would meet the floor, as a fraction from the top; above 1 is out of the picture. */
    data class Span(val left: Double, val right: Double, val base: Double = Double.NaN) { val center get() = (left + right) / 2 }
    internal class Plane(val across: Double, val down: Double, val offset: Double) {
        fun at(col: Int, row: Int) = across * col + down * row + offset
    }

    /** Fixed trial points, the same as on desktop. */
    internal fun floor(depth: RelativeDepth): Plane? {
        val rows = depth.rows; val cols = depth.columns; val top = rows / 2
        val count = (rows - top) * cols
        var state = 12345L; var best = 0; var chosen: Plane? = null
        val x = DoubleArray(3); val y = DoubleArray(3); val z = DoubleArray(3)
        repeat(80) {
            for (i in 0..2) {
                state = (state * 1103515245 + 12345) % 2147483648
                val place = ((state shr 8) % count).toInt()
                val row = top + place / cols; val col = place % cols
                x[i] = col.toDouble(); y[i] = row.toDouble(); z[i] = depth[row, col].toDouble()
            }
            val det = (x[1] - x[0]) * (y[2] - y[0]) - (x[2] - x[0]) * (y[1] - y[0])
            if (abs(det) < 50) return@repeat
            val across = ((z[1] - z[0]) * (y[2] - y[0]) - (z[2] - z[0]) * (y[1] - y[0])) / det
            val down = ((x[1] - x[0]) * (z[2] - z[0]) - (x[2] - x[0]) * (z[1] - z[0])) / det
            if (down * rows < SLOPE || abs(across) * cols > 0.6 * down * rows) return@repeat
            val plane = Plane(across, down, z[0] - across * x[0] - down * y[0])
            var inside = 0; var below = 0
            for (row in top until rows) for (col in 0 until cols) {
                val error = depth[row, col].toDouble() - plane.at(col, row)
                if (abs(error) <= TOLERANCE) inside++
                if (error < -2 * TOLERANCE) below++
            }
            val score = inside - 2 * below
            if (inside >= SUPPORT * count && score > best) { best = score; chosen = plane }
        }
        return chosen
    }

    /** Null when no floor is visible. */
    fun find(depth: RelativeDepth, boxes: List<Box>): List<Span>? {
        val rows = depth.rows; val cols = depth.columns
        if (rows < 12 || cols < 10) return null
        val floor = floor(depth) ?: return null
        val top = maxOf(rows / 4, (-floor.offset / floor.down).toInt() - 3)
        fun raised(row: Int, col: Int): Boolean {
            val value = depth[row, col].toDouble()
            return row >= top && value >= NEAR && value - floor.at(col, row) >= RISE
        }
        val solid = BooleanArray(cols) { col -> (top until rows).count { raised(it, col) } >= ROWS }
        val found = mutableListOf<Span>()
        var start = -1
        for (col in 0..cols) {
            if (col < cols && solid[col]) { if (start < 0) start = col; continue }
            if (start < 0) continue
            val from = start; start = -1
            val span = Span(from.toDouble() / cols, col.toDouble() / cols)
            val width = span.right - span.left
            val named = boxes.sumOf { maxOf(0.0, minOf(span.right, it.right) - maxOf(span.left, it.left)) }
            if (span.left >= 0.7 || span.right <= 0.3 || width < WIDTH || named >= 0.5 * width) continue
            if (width > WIDEST) {
                val part = mutableListOf<Double>(); var first = rows
                for (row in top until rows) for (c in from until col) if (raised(row, c)) {
                    part.add(depth[row, c].toDouble()); first = minOf(first, row)
                }
                val behind = mutableListOf<Double>()
                for (row in maxOf(0, first - 6) until maxOf(1, first - 2)) for (c in from until col) behind.add(depth[row, c].toDouble())
                // Nothing visible above a wide shape: probably a wall.
                if (median(behind) > median(part) - 0.1) continue
            }
            val near = mutableListOf<Double>()
            for (row in top until rows) for (c in from until col) if (raised(row, c)) near.add(depth[row, c].toDouble())
            val base = ((median(near) - floor.offset - floor.across * (from + col) / 2) / floor.down + 0.5) / rows
            found.add(span.copy(base = base))
        }
        return found
    }

    private fun median(values: MutableList<Double>): Double {
        values.sort(); val m = values.size / 2
        return if (values.size % 2 == 1) values[m] else (values[m - 1] + values[m]) / 2
    }
}

/** Reports the widest unnamed object once it persists over three depth pictures. */
class GroundObjectTracker {
    private var streak = 0
    private var lastMs = 0L
    private var lastCenter = 0.0

    fun restart() { streak = 0 }

    fun observe(rows: Int, columns: Int, plane: FloatArray, boxes: List<Box>, captureMs: Long): GroundObjects.Span? {
        val depth = (normalizeRelativeFixture(RelativeDepth(rows, columns, plane)) as? RelativeNormalization.Ready)?.depth
        val span = depth?.let { GroundObjects.find(it, boxes) }?.maxByOrNull { it.right - it.left }
        if (span == null) { streak = 0; return null }
        val same = streak > 0 && captureMs - lastMs <= 900 && abs(span.center - lastCenter) <= 0.2
        streak = if (same) streak + 1 else 1
        lastMs = captureMs; lastCenter = span.center
        return span.takeIf { streak >= 3 }
    }
}
