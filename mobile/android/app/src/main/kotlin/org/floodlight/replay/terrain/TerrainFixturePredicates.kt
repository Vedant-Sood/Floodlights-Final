package org.floodlight.replay.terrain

import kotlin.math.abs
import org.floodlight.replay.vision.Box

/** Names describe synthetic fixture candidates only, not actual hazards. */
enum class SyntheticTerrainKind { DROP_OFF, HEAD_HEIGHT, OBSTACLE, STAIRS_DOWN, STAIRS_UP }
internal data class FixtureTerrainBands(val localizedRaw: Boolean, val localizedOccupied: Boolean,
                                        val headRaw: Boolean, val headOccupied: Boolean)

/** Desktop slice, percentile-normalized band and overlap subset on bounded planes. */
internal fun fixtureTerrainBands(depth: RelativeDepth, boxes: List<Box>): FixtureTerrainBands {
    val rows = depth.rows; val columns = depth.columns
    val centerStart = Math.rint(columns * 0.4).toInt(); val centerEnd = Math.rint(columns * 0.6).toInt()
    val sideLeftEnd = columns / 4; val sideRightStart = columns - (columns + 3) / 4
    fun region(rowStart: Int, rowEnd: Int, starts: List<IntRange>): FloatArray {
        val result = ArrayList<Float>()
        for (row in rowStart until rowEnd) for (range in starts) for (col in range) result.add(depth[row, col])
        return result.toFloatArray()
    }
    // In 32-bit arithmetic, as on desktop; otherwise exact limits can fall on the other side.
    fun median(a: FloatArray): Float {
        a.sort(); val m = a.size / 2
        return if (a.size % 2 == 1) a[m] else (a[m - 1] + a[m]) / 2
    }
    val center = listOf(centerStart until centerEnd)
    val sides = listOf(0 until sideLeftEnd, sideRightStart until columns)
    val floor = median(region(rows * 3 / 4, rows, center))
    fun isLocalized(start: Int, end: Int): Boolean {
        val middle = region(start, end, center)
        val side = region(start, end, sides)
        val share = middle.count { it >= 0.82f }.toDouble() / middle.size
        val centerMedian = median(middle)
        return share >= 0.3 && centerMedian >= floor + 0.2f && centerMedian >= median(side) + 0.2f
    }
    return FixtureTerrainBands(isLocalized(rows / 2, rows * 3 / 4), centralOccupied(boxes, 0.62),
        isLocalized(maxOf(1, rows / 9), rows / 3), centralOccupied(boxes, 0.25))
}

/** Candidate ordering only. */
internal fun fixtureTerrainCandidates(depth: RelativeDepth, boxes: List<Box>): List<SyntheticTerrainKind> {
    val rows = depth.rows; val cols = depth.columns
    val up = mutableListOf<Int>(); val down = mutableListOf<Int>(); var drop = false
    for (row in rows / 2 until rows - 1) {
        val y = (row + 1).toDouble() / rows
        val relative = (y - 0.48) / 0.52
        val width = 0.2 + (0.5 - 0.2) * relative
        var count = 0; var rising = 0; var falling = 0
        for (col in 0 until cols) {
            val x = (col + 0.5) / cols
            if (relative !in 0.0..1.0 || abs(x - 0.5) > width / 2) continue
            val change = depth[row + 1, col] - depth[row, col]
            count++; if (change >= 0.2f) rising++; if (change <= -0.2f) falling++
        }
        if (count == 0) continue
        val rise = rising.toDouble() / count; val fall = falling.toDouble() / count
        if (maxOf(rise, fall) >= 0.3) (if (rise >= fall) up else down).add(row)
        if (row >= 2 * rows / 3 && fall >= 0.3) drop = true
    }
    fun regular(positions: List<Int>): Boolean {
        if (positions.size < 3) return false
        val gaps = positions.zipWithNext { a, b -> b - a }
        val low = gaps.minOrNull()!!; val high = gaps.maxOrNull()!!
        return low >= 2 && high <= 1.5 * low
    }
    val result = mutableSetOf<SyntheticTerrainKind>()
    if (regular(up)) result.add(SyntheticTerrainKind.STAIRS_UP)
    if (regular(down)) result.add(SyntheticTerrainKind.STAIRS_DOWN)
    val bands = fixtureTerrainBands(depth, boxes)
    val localized = bands.localizedRaw && !bands.localizedOccupied
    if (drop && SyntheticTerrainKind.STAIRS_DOWN !in result && !localized) result.add(SyntheticTerrainKind.DROP_OFF)
    if (bands.headRaw && !bands.headOccupied) result.add(SyntheticTerrainKind.HEAD_HEIGHT)
    if (localized && result.isEmpty()) result.add(SyntheticTerrainKind.OBSTACLE)
    return result.sorted()
}
