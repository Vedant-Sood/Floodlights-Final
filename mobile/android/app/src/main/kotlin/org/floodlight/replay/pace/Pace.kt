package org.floodlight.replay.pace

import kotlin.math.asin
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/** One pace is one step. The length is an average, so counts are approximate. */
object Pace {
    val LENGTHS_M = 0.25..1.3

    /** Average length, or null when the numbers are not believable. */
    fun length(paces: Int, distanceM: Double): Double? =
        if (paces <= 0 || !distanceM.isFinite()) null else (distanceM / paces).takeIf { it in LENGTHS_M }

    fun count(distanceM: Double, paceM: Double) = max(1, (distanceM / paceM).roundToInt())

    /** Reads "7.2", "7,2 m", "24 ft" or "24 feet" as meters. */
    fun meters(text: String): Double? {
        val match = Regex("""\s*([0-9]{1,4}(?:[.,][0-9]{1,3})?)\s*(m|meters?|metres?|ft|feet|foot|cm)?\s*""", RegexOption.IGNORE_CASE).matchEntire(text) ?: return null
        val value = match.groupValues[1].replace(',', '.').toDouble()
        return when (match.groupValues[2].lowercase()) { "ft", "feet", "foot" -> value * 0.3048; "cm" -> value / 100; else -> value }
    }

    /** Adds paces to phrases such as "about 40 meters". */
    fun addTo(text: String, paceM: Double?): String = if (paceM == null) text else
        Regex("""about (\d+) meters""").replace(text) { "${it.value} or ${count(it.groupValues[1].toDouble(), paceM)} paces" }
}

/** Counts steps as peaks in the size of the phone's acceleration. */
class StepCounter {
    private var slow = Double.NaN
    private var fast = 0.0
    private var lastNs = 0L
    private var stepNs = Long.MIN_VALUE / 2
    private var high = false
    var steps = 0
        private set

    /** Returns true on a new step. */
    fun add(tNs: Long, x: Float, y: Float, z: Float): Boolean {
        val size = sqrt((x * x + y * y + z * z).toDouble())
        if (slow.isNaN()) { slow = size; fast = size; lastNs = tNs; return false }
        val dt = ((tNs - lastNs) / 1e9).coerceIn(0.0, 0.2); lastNs = tNs
        slow += (size - slow) * min(1.0, dt / 1.0)
        fast += (size - fast) * min(1.0, dt / 0.08)
        val change = fast - slow
        if (change < 0) high = false
        if (high || change < 0.8 || tNs - stepNs < 300_000_000L) return false
        high = true; stepNs = tNs; steps++
        return true
    }
}

/** The last two seconds of tilt, so a picture is matched with the tilt it was taken at. */
class TiltHistory {
    private val times = LongArray(SIZE) { Long.MIN_VALUE }
    private val values = arrayOfNulls<DoubleArray>(SIZE)
    private var next = 0
    @Synchronized fun add(atMs: Long, up: DoubleArray) { times[next] = atMs; values[next] = up; next = (next + 1) % SIZE }
    @Synchronized fun clear() { times.fill(Long.MIN_VALUE); values.fill(null) }

    /** The reading nearest to [atMs], or null when none is within [NEAR_MS]. */
    @Synchronized fun at(atMs: Long): DoubleArray? {
        var best = -1; var gap = NEAR_MS + 1
        for (i in 0 until SIZE) if (values[i] != null) { val off = kotlin.math.abs(times[i] - atMs); if (off < gap) { gap = off; best = i } }
        return if (best < 0) null else values[best]
    }
    companion object { const val SIZE = 128; const val NEAR_MS = 150L }
}

/**
 * Distance to where something meets a level floor, from the tilt of the phone and its height.
 * It is wrong for raised objects, slopes and stairs, so it only adds words to a warning.
 */
class Ranger(val paceM: Double, private val heightM: Double, private val up: (Long) -> DoubleArray?) {
    init { require(paceM in Pace.LENGTHS_M && heightM in 0.3..2.2) }

    /** [atMs] is when the picture was taken. [u], [v] are picture fractions from the top left. Null when level with the horizon or too far. */
    fun floorDistance(atMs: Long, u: Double, v: Double, hfovDeg: Double, vfovDeg: Double): Double? {
        val high = up(atMs) ?: return null
        if (hfovDeg !in 20.0..150.0 || vfovDeg !in 20.0..150.0) return null
        val x = (2 * u - 1) * tan(Math.toRadians(hfovDeg / 2)); val y = (1 - 2 * v) * tan(Math.toRadians(vfovDeg / 2))
        // The camera looks away from the screen, along minus z.
        val down = -(x * high[0] + y * high[1] - high[2]) / hypot(hypot(x, y), 1.0)
        if (down < sin(Math.toRadians(8.0))) return null
        return (heightM / tan(asin(min(1.0, down)))).takeIf { it <= FARTHEST_M }
    }

    /** [sizeM] is the farthest distance that fits the object's usual size. */
    fun words(atMs: Long, box: org.floodlight.replay.vision.Box, onFloor: Boolean, sizeM: ClosedFloatingPointRange<Double>?, hfovDeg: Double, vfovDeg: Double): String? {
        val floor = if (onFloor) floorDistance(atMs, (box.left + box.right) / 2, min(1.0, box.bottom), hfovDeg, vfovDeg) else null
        // Its base is below the picture, so it is nearer than the lowest visible floor.
        if (floor != null && box.bottom > 0.985) return "within " + paces(ceil(floor / paceM).toInt())
        val best = when {
            floor != null && sizeM != null -> min(floor, sizeM.endInclusive)
            floor != null -> floor
            sizeM != null && sizeM.endInclusive <= FARTHEST_M -> (sizeM.start + sizeM.endInclusive) / 2
            else -> return null
        }
        return "about " + paces(Pace.count(best, paceM))
    }
    private fun paces(n: Int) = if (n <= 1) "1 pace" else "$n paces"

    companion object { const val FARTHEST_M = 7.0 }
}
