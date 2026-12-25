package org.floodlight.replay.vision

import kotlin.math.atan
import kotlin.math.tan

/** Normalized image coordinates, x right and y down. Not physical distances. */
data class Point(val x: Double, val y: Double) {
    init { require(x.isFinite() && y.isFinite() && x in 0.0..1.0 && y in 0.0..1.0) }
}

data class Box(val left: Double, val top: Double, val right: Double, val bottom: Double) {
    init {
        Point(left, top); Point(right, bottom)
        require(left < right && top < bottom)
    }
}

/** Clockwise rotation from source pixels to upright pixels. No mirroring is implied. */
enum class Rotation { R0, R90, R180, R270 }
fun upright(point: Point, rotation: Rotation): Point = when (rotation) {
    Rotation.R0 -> point
    Rotation.R90 -> Point(1.0 - point.y, point.x)
    Rotation.R180 -> Point(1.0 - point.x, 1.0 - point.y)
    Rotation.R270 -> Point(point.y, 1.0 - point.x)
}

/** A fixture-only approximation; measured/distorted calibration is deliberately unsupported. */
sealed interface Calibration {
    data class ApproximateHorizontalFov(val degrees: Double) : Calibration {
        init { require(degrees.isFinite() && degrees > 0.0 && degrees < 180.0) }
    }
    data object Missing : Calibration
    data object Unsupported : Calibration
}
sealed interface Bearing {
    data class Approximate(val degrees: Double) : Bearing
    data object Unavailable : Bearing
    data object Unsupported : Bearing
}

/** x is unmirrored, upright, camera-relative: positive bearing points right. */
fun bearing(x: Double, calibration: Calibration, mirrored: Boolean): Bearing {
    require(x.isFinite() && x in 0.0..1.0)
    if (mirrored) return Bearing.Unsupported
    return when (calibration) {
        Calibration.Missing -> Bearing.Unavailable
        Calibration.Unsupported -> Bearing.Unsupported
        is Calibration.ApproximateHorizontalFov -> Bearing.Approximate(
            Math.toDegrees(atan((2 * x - 1) * tan(Math.toRadians(calibration.degrees / 2))))
        )
    }
}

/** Generated fixture metadata; no image bytes or model-specific labels. */
data class VisionCapture(val generation: Long, val sequence: Long, val captureMs: Long)
class VisionResult(val capture: VisionCapture, val resultMs: Long, boxes: List<Box>) {
    init { require(boxes.size <= 256) }
    val boxes: List<Box> = java.util.Collections.unmodifiableList(boxes.toList())
}
enum class Evidence { MISSING, FRESH, STALE, INVALID }
enum class ClockOutcome { ACCEPTED, OLD_GENERATION, OUT_OF_ORDER, NO_MATCH, STALE, INVALID_CLOCK }

/** Single-caller replay clock, one pending input. All times are nonnegative milliseconds in one clock domain. */
class VisionClock(private val maxAgeMs: Long) {
    init { require(maxAgeMs in 1..60_000) }
    var generation = 0L
        private set
    var evidence = Evidence.MISSING
        private set
    private var lastNow: Long? = null
    private var lastCapture: Long? = null
    private var lastSequence: Long? = null
    private var lastResult: Long? = null
    private var pending: VisionCapture? = null
    private var acceptedCapture: Long? = null
    private var failed = false

    fun restart() {
        check(generation < Long.MAX_VALUE)
        generation++
        lastNow = null; lastCapture = null; lastSequence = null; lastResult = null
        pending = null; acceptedCapture = null; failed = false; evidence = Evidence.MISSING
    }
    private fun advance(now: Long): Boolean {
        if (failed || now < 0 || (lastNow != null && now < lastNow!!)) {
            failed = true; pending = null; acceptedCapture = null; evidence = Evidence.INVALID
            return false
        }
        lastNow = now
        if (acceptedCapture != null && !fresh(acceptedCapture!!, now)) {
            acceptedCapture = null; evidence = Evidence.STALE
        }
        return true
    }
    private fun fresh(capture: Long, now: Long) = now >= capture && now - capture <= maxAgeMs

    fun capture(input: VisionCapture, now: Long): ClockOutcome {
        if (input.generation != generation) return ClockOutcome.OLD_GENERATION
        if (!advance(now)) return ClockOutcome.INVALID_CLOCK
        if (input.sequence < 0 || input.captureMs < 0 || input.captureMs > now ||
            (lastCapture != null && input.captureMs <= lastCapture!!) ||
            (lastSequence != null && input.sequence <= lastSequence!!)) {
            pending = null; acceptedCapture = null; evidence = Evidence.INVALID
            return ClockOutcome.OUT_OF_ORDER
        }
        lastCapture = input.captureMs; lastSequence = input.sequence
        pending = null; acceptedCapture = null
        if (!fresh(input.captureMs, now)) { evidence = Evidence.STALE; return ClockOutcome.STALE }
        pending = input; evidence = Evidence.MISSING
        return ClockOutcome.ACCEPTED
    }

    fun result(input: VisionResult, now: Long): ClockOutcome {
        if (input.capture.generation != generation) return ClockOutcome.OLD_GENERATION
        if (!advance(now)) return ClockOutcome.INVALID_CLOCK
        if (pending != input.capture) return ClockOutcome.NO_MATCH
        pending = null; acceptedCapture = null
        if (input.resultMs < input.capture.captureMs || input.resultMs > now ||
            (lastResult != null && input.resultMs <= lastResult!!)) {
            evidence = Evidence.INVALID
            return ClockOutcome.OUT_OF_ORDER
        }
        lastResult = input.resultMs
        if (!fresh(input.capture.captureMs, now)) { evidence = Evidence.STALE; return ClockOutcome.STALE }
        acceptedCapture = input.capture.captureMs; evidence = Evidence.FRESH
        return ClockOutcome.ACCEPTED
    }
    fun missing(now: Long): ClockOutcome {
        if (!advance(now)) return ClockOutcome.INVALID_CLOCK
        pending = null; acceptedCapture = null; evidence = Evidence.MISSING
        return ClockOutcome.ACCEPTED
    }
    fun check(now: Long): Evidence {
        if (!advance(now)) return evidence
        if (pending != null && !fresh(pending!!.captureMs, now)) {
            pending = null; evidence = Evidence.STALE
        }
        if (acceptedCapture != null && !fresh(acceptedCapture!!, now)) {
            acceptedCapture = null; evidence = Evidence.STALE
        }
        return evidence
    }
}
