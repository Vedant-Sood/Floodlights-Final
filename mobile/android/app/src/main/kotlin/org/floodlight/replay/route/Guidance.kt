package org.floodlight.replay.route

import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round
import kotlin.math.sin
import kotlin.math.sqrt

data class Point(val lat: Double, val lon: Double) {
    init { require(lat in -90.0..90.0 && lon in -180.0..180.0) { "Invalid coordinates." } }
}
data class Fix(val at: Point, val accuracyM: Double, val headingDeg: Double?, val tMs: Long)
/** [onto] names the way after this step, when a map knows it. */
data class Step(val action: String, val end: Point, val distanceM: Double, val onto: String? = null) { val crossing get() = action == "crossing" }
class Route(val points: List<Point>, val steps: List<Step>) { val totalM get() = steps.sumOf { it.distanceM } }

object Geo {
    private fun rad(v: Double) = Math.toRadians(v)
    private fun mod(v: Double, m: Double) = ((v % m) + m) % m

    fun distance(a: Point, b: Point): Double {
        val hav = sin((rad(a.lat) - rad(b.lat)) / 2).let { it * it } +
            cos(rad(a.lat)) * cos(rad(b.lat)) * sin((rad(a.lon) - rad(b.lon)) / 2).let { it * it }
        return 12742000 * asin(sqrt(min(1.0, hav)))
    }
    fun heading(a: Point, b: Point): Double {
        val lat = rad(a.lat); val y = rad(b.lat); val east = rad(b.lon) - rad(a.lon)
        return mod(Math.toDegrees(atan2(sin(east) * cos(y), cos(lat) * sin(y) - sin(lat) * cos(y) * cos(east))), 360.0)
    }
    /** Signed smallest turn from [from] to [to]; negative is left. */
    fun turn(from: Double, to: Double) = mod(to - from + 180, 360.0) - 180

    fun between(a: Point, b: Point, part: Double) =
        Point(a.lat + (b.lat - a.lat) * part, mod(a.lon + (mod(b.lon - a.lon + 180, 360.0) - 180) * part + 180, 360.0) - 180)

    fun side(relative: Double) = when { abs(relative) > 135 -> "behind you"; relative < -30 -> "to your left"; relative > 30 -> "to your right"; else -> "ahead" }
    fun cardinal(heading: Double) = listOf("north", "northeast", "east", "southeast", "south", "southwest", "west", "northwest")[round(heading / 45).toInt() % 8]

    /** Distance from the line, and position along it, in meters. */
    fun project(at: Point, line: List<Point>): Pair<Double, Double> {
        val best = nearest(at, line)
        return best.error to best.along
    }
    data class Near(val error: Double, val along: Double, val index: Int, val part: Double, val point: Point)

    /** The closest place on the line, after its point [Near.index]. */
    fun nearest(at: Point, line: List<Point>): Near {
        fun x(p: Point) = (mod(p.lon - at.lon + 180, 360.0) - 180) * 111195 * cos(rad(at.lat))
        fun y(p: Point) = (p.lat - at.lat) * 111195
        var error = Double.POSITIVE_INFINITY; var along = 0.0; var walked = 0.0; var index = 0; var share = 0.0
        for (i in 0 until line.size - 1) {
            val a = line[i]; val b = line[i + 1]
            val dx = x(b) - x(a); val dy = y(b) - y(a); val length = distance(a, b)
            val part = (-(x(a) * dx + y(a) * dy) / max(dx * dx + dy * dy, 1e-9)).coerceIn(0.0, 1.0)
            val off = hypot(x(a) + dx * part, y(a) + dy * part); val place = walked + length * part
            if (off < error || (off == error && place < along)) { error = off; along = place; index = i; share = part }
            walked += length
        }
        val a = line[index]; val b = line[minOf(index + 1, line.lastIndex)]
        return Near(error, along, index, share, between(a, b, share))
    }
}

/** Port of floodlight/core/guidance.py. A route says nothing about whether a path is safe. */
class Guidance(private val route: Route) {
    private val ends = route.steps.runningFold(0.0) { sum, step -> sum + step.distanceM }.drop(1)
    private var index = 0
    private var previous: Fix? = null
    private var lastMs = -1L
    private var offSince: Long? = null
    private var lastRequest = -20000L
    private var band = Double.POSITIVE_INFINITY
    private var weak = false
    var arrived = false
        private set
    var next = "Waiting for location."
        private set

    init {
        require(route.points.size >= 2 && route.steps.isNotEmpty()) { "Missing route." }
        require(route.steps.all { it.distanceM > 0 && it.distanceM.isFinite() }) { "Invalid step length." }
    }

    /** Returns a cue worth saying, or null. */
    fun update(fix: Fix, now: Long): String? {
        if (arrived || fix.tMs <= lastMs || now - fix.tMs !in 0..5000) return null
        lastMs = fix.tMs
        if (!(fix.accuracyM in 0.0..30.0)) {
            offSince = null
            next = "GPS weak. Guidance paused."
            if (weak) return null
            weak = true
            return next
        }
        weak = false
        var direction = fix.headingDeg
        val origin = previous ?: fix.also { previous = it }
        if (Geo.distance(origin.at, fix.at) >= max(5.0, origin.accuracyM + fix.accuracyM)) {
            if (direction == null) direction = Geo.heading(origin.at, fix.at)
            previous = fix
        }
        val (error, progress) = Geo.project(fix.at, route.points)
        if (error > 25) {
            val since = offSince ?: now.also { offSince = it }
            next = "Location uncertain. Guidance paused."
            if (now - since >= 5000 && now - lastRequest >= 20000) { lastRequest = now; return "Off route. Guidance paused." }
            return null
        }
        offSince = null
        val before = index
        val announced = band.isFinite()
        while (index < ends.size - 1 && progress > ends[index] + 5) { index++; band = Double.POSITIVE_INFINITY }
        if ((before + (if (announced) 1 else 0) until index).any { route.steps[it].crossing }) { next = CROSSING; return next }
        if (fix.accuracyM <= 10 && Geo.distance(fix.at, route.points.last()) <= 10 && ends.last() - progress <= 12) {
            arrived = true
            next = "Destination nearby. Verify independently."
            return next
        }
        val step = route.steps[index]
        val remaining = max(0.0, ends[index] - progress)
        var cue = ACTIONS.getValue(step.action) + if (step.onto != null && step.action in NAMED) " onto ${step.onto}" else ""
        if (remaining > 15 && !step.crossing) {
            val target = Geo.heading(fix.at, step.end)
            cue += ". Waypoint roughly " + if (direction != null) {
                val relative = Geo.turn(direction, target)
                if (abs(relative) > 120) "behind" else if (relative < -30) "left" else if (relative > 30) "right" else "ahead"
            } else listOf("north", "east", "south", "west")[round(target / 90).toInt() % 4]
        }
        next = "In about ${max(5, round(remaining / 5).toInt() * 5)} meters. $cue"
        val reached = listOf(5.0, 20.0, 50.0).firstOrNull { remaining <= it } ?: Double.POSITIVE_INFINITY
        if (reached >= band) return null
        band = reached
        return next
    }

    companion object {
        private val NAMED = setOf("left", "right", "straight", "turn")
        const val CAUTION = "Route may not include sidewalks. Use caution."
        const val CROSSING = "Possible crossing nearby. Pause and assess independently."
        val ACTIONS = mapOf(
            "left" to "Route bends left", "right" to "Route bends right", "straight" to "Route continues straight",
            "turn" to "Route changes direction", "arrive" to "Destination waypoint", "crossing" to CROSSING,
        )
    }
}
