package org.floodlight.replay.vision

import org.junit.Assert.*
import org.junit.Test
import java.io.File

class VisionContractTest {
    @Test fun coordinatesAndBoxesAreBoundedAndFinite() {
        Point(0.0, 1.0); Box(0.0, 0.0, 1.0, 1.0)
        for (value in listOf(Double.NaN, Double.POSITIVE_INFINITY, -0.01, 1.01)) {
            assertThrows(IllegalArgumentException::class.java) { Point(value, 0.0) }
            assertThrows(IllegalArgumentException::class.java) { Box(0.0, 0.0, value, 1.0) }
        }
        assertThrows(IllegalArgumentException::class.java) { Box(0.5, 0.0, 0.5, 1.0) }
    }
    @Test fun clockwiseOrientationMapsCornersAndRoundTrips() {
        val p = Point(0.2, 0.3)
        assertEquals(Point(0.7, 0.2), upright(p, Rotation.R90))
        assertEquals(Point(0.8, 0.7), upright(p, Rotation.R180))
        assertEquals(Point(0.3, 0.8), upright(p, Rotation.R270))
        assertEquals(p, upright(p, Rotation.R0))
        val round = upright(upright(p, Rotation.R90), Rotation.R270)
        assertEquals(p.x, round.x, 1e-12); assertEquals(p.y, round.y, 1e-12)
    }
    @Test fun bearingMatchesDesktopPinholeFixturesAndRejectsUnsupported() {
        val fov = Calibration.ApproximateHorizontalFov(90.0)
        val fixture = File(System.getProperty("fixtureDir"), "vision-bearing.csv")
        for (line in fixture.readLines().filter { it.isNotBlank() && !it.startsWith("#") }) {
            val (x, angle, expected) = line.split(",").map { it.toDouble() }
            val calibration = Calibration.ApproximateHorizontalFov(angle)
            assertEquals(expected, (bearing(x, calibration, false) as Bearing.Approximate).degrees, 1e-10)
        }
        assertEquals(Bearing.Unsupported, bearing(0.5, fov, true))
        assertEquals(Bearing.Unsupported, bearing(0.5, Calibration.Unsupported, false))
        assertEquals(Bearing.Unavailable, bearing(0.5, Calibration.Missing, false))
        assertThrows(IllegalArgumentException::class.java) { Calibration.ApproximateHorizontalFov(Double.NaN) }
        assertThrows(IllegalArgumentException::class.java) { Calibration.ApproximateHorizontalFov(180.0) }
        assertThrows(IllegalArgumentException::class.java) { bearing(Double.NaN, fov, false) }
    }
    @Test fun freshEmptyResultIsDistinctFromMissingAndExpires() {
        val clock = VisionClock(200); val capture = VisionCapture(0, 0, 100)
        assertEquals(ClockOutcome.ACCEPTED, clock.capture(capture, 100))
        assertEquals(Evidence.MISSING, clock.evidence)
        assertEquals(ClockOutcome.ACCEPTED, clock.result(VisionResult(capture, 105, emptyList()), 105))
        assertEquals(Evidence.FRESH, clock.check(300))
        assertEquals(Evidence.STALE, clock.check(301))
        assertEquals(ClockOutcome.ACCEPTED, clock.missing(302))
        assertEquals(Evidence.MISSING, clock.evidence)
    }
    @Test fun restartDiscardsPendingAndOldGenerationCannotChangeEvidence() {
        val clock = VisionClock(10); val old = VisionCapture(0, 0, 0)
        assertEquals(ClockOutcome.ACCEPTED, clock.capture(old, 0)); clock.restart()
        assertEquals(ClockOutcome.OLD_GENERATION, clock.result(VisionResult(old, 0, emptyList()), 0))
        assertEquals(Evidence.MISSING, clock.evidence)
        val fresh = VisionCapture(1, 0, 0)
        assertEquals(ClockOutcome.ACCEPTED, clock.capture(fresh, 0))
        assertEquals(ClockOutcome.ACCEPTED, clock.result(VisionResult(fresh, 0, emptyList()), 0))
    }
    @Test fun supersededAndStaleResultsCannotBecomeFresh() {
        val clock = VisionClock(10); val a = VisionCapture(0, 0, 10); val b = VisionCapture(0, 1, 11)
        clock.capture(a, 10); clock.capture(b, 11)
        assertEquals(ClockOutcome.NO_MATCH, clock.result(VisionResult(a, 11, emptyList()), 11))
        assertEquals(Evidence.STALE, clock.check(22))
        assertEquals(ClockOutcome.NO_MATCH, clock.result(VisionResult(b, 12, emptyList()), 22))
        assertEquals(Evidence.STALE, clock.evidence)
        assertEquals(ClockOutcome.STALE, clock.capture(VisionCapture(0, 2, 12), 23))
    }
    @Test fun invalidAndRegressingClocksLatchUntilRestart() {
        val clock = VisionClock(10); val a = VisionCapture(0, 0, 1)
        assertEquals(ClockOutcome.ACCEPTED, clock.capture(a, 1))
        assertEquals(ClockOutcome.OUT_OF_ORDER, clock.result(VisionResult(a, 0, emptyList()), 1))
        val b = VisionCapture(0, 1, 2)
        assertEquals(ClockOutcome.ACCEPTED, clock.capture(b, 2))
        assertEquals(ClockOutcome.INVALID_CLOCK, clock.result(VisionResult(b, 2, emptyList()), 1))
        assertEquals(Evidence.INVALID, clock.check(3)); clock.restart()
        assertEquals(ClockOutcome.ACCEPTED, clock.capture(VisionCapture(1, 0, 0), 0))
    }
    @Test fun overflowBoundsAndResultSnapshots() {
        val clock = VisionClock(10); val a = VisionCapture(0, 1, Long.MAX_VALUE - 5)
        val mutable = mutableListOf(Box(0.0, 0.0, 1.0, 1.0)); val result = VisionResult(a, Long.MAX_VALUE, mutable)
        mutable.clear(); assertEquals(1, result.boxes.size)
        assertEquals(ClockOutcome.ACCEPTED, clock.capture(a, Long.MAX_VALUE - 5))
        assertEquals(ClockOutcome.ACCEPTED, clock.result(result, Long.MAX_VALUE))
        assertEquals(Evidence.FRESH, clock.check(Long.MAX_VALUE))
        assertThrows(IllegalArgumentException::class.java) { VisionResult(a, 0, List(257) { Box(0.0, 0.0, 1.0, 1.0) }) }
    }
    @Test fun timestampAndSequenceMustIncreaseAndResultCannotBeFromFuture() {
        val clock = VisionClock(20); val a = VisionCapture(0, 1, 5)
        clock.capture(a, 5); clock.result(VisionResult(a, 6, emptyList()), 6)
        assertEquals(ClockOutcome.OUT_OF_ORDER, clock.capture(VisionCapture(0, 2, 5), 6))
        assertEquals(Evidence.INVALID, clock.evidence)
        val b = VisionCapture(0, 2, 7); clock.capture(b, 7)
        assertEquals(ClockOutcome.OUT_OF_ORDER, clock.result(VisionResult(b, 9, emptyList()), 8))
        assertEquals(ClockOutcome.OUT_OF_ORDER, clock.capture(VisionCapture(0, 2, 9), 9))
    }
    @Test fun unmatchedResultStillAdvancesAndExpiresPreviousEvidence() {
        val clock = VisionClock(10); val a = VisionCapture(0, 0, 0)
        clock.capture(a, 0); clock.result(VisionResult(a, 0, emptyList()), 0)
        assertEquals(ClockOutcome.NO_MATCH, clock.result(VisionResult(a, 1, emptyList()), 11))
        assertEquals(Evidence.STALE, clock.evidence)
    }
}
