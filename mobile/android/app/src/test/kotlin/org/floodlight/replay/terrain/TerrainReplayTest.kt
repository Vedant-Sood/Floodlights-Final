package org.floodlight.replay.terrain

import java.io.File
import org.floodlight.replay.vision.Box
import org.floodlight.replay.vision.ClockOutcome
import org.floodlight.replay.vision.VisionCapture
import org.floodlight.replay.vision.VisionResult
import org.junit.Assert.*
import org.junit.Test

class TerrainReplayTest {
    private fun depth() = RelativeDepth(2, 2, floatArrayOf(1f, 2f, 3f, 4f))
    private fun capture(g: Long, i: Long, t: Long) = VisionCapture(g, i, t)
    private fun result(c: VisionCapture, t: Long, boxes: List<Box> = emptyList()) = VisionResult(c, t, boxes)

    @Test fun relativeDepthIsFiniteBoundedAndCopied() {
        val values = floatArrayOf(-50f, 0f, 4f, 900f)
        val d = RelativeDepth(2, 2, values); values[0] = 99f
        assertEquals(-50f, d[0, 0], 0f)
        assertThrows(IllegalArgumentException::class.java) { RelativeDepth(2, 2, floatArrayOf(1f)) }
        assertThrows(IllegalArgumentException::class.java) { RelativeDepth(129, 1, FloatArray(129)) }
        assertThrows(IllegalArgumentException::class.java) { RelativeDepth(1, 1, floatArrayOf(Float.NaN)) }
        assertThrows(IllegalArgumentException::class.java) { RelativeDepth(1, 1, floatArrayOf(Float.POSITIVE_INFINITY)) }
        assertThrows(IllegalArgumentException::class.java) { d[2, 0] }
    }
    @Test fun desktopCentralOccupancyFixture() {
        val file = File(System.getProperty("fixtureDir"), "terrain-occupied.csv")
        for (line in file.readLines().filter { it.isNotBlank() && !it.startsWith("#") }) {
            val x = line.split(",")
            assertEquals(line, x[5].toBooleanStrict(), centralOccupied(listOf(Box(x[0].toDouble(), x[1].toDouble(), x[2].toDouble(), x[3].toDouble())), x[4].toDouble()))
        }
        assertFalse(centralOccupied(emptyList(), 0.62))
        assertThrows(IllegalArgumentException::class.java) { centralOccupied(emptyList(), Double.NaN) }
    }
    @Test fun candidateIsAlwaysUncertainAndExpires() {
        val replay = TerrainReplay(20) { _, _ -> FixtureAssessment.Candidate("fixture") }
        val c = capture(0, 0, 100)
        assertEquals(ClockOutcome.ACCEPTED, replay.capture(c, 100))
        assertEquals(TerrainStatus.MISSING, replay.status(100).status)
        assertEquals(ClockOutcome.ACCEPTED, replay.complete(result(c, 101), depth(), 101))
        assertEquals(TerrainObservation(TerrainStatus.UNCERTAIN, "fixture"), replay.status(120))
        assertEquals(TerrainObservation(TerrainStatus.STALE), replay.status(121))
    }
    @Test fun centralObstructionSuppressesAdapter() {
        var calls = 0
        val replay = TerrainReplay(50) { _, _ -> calls++; FixtureAssessment.Candidate("fixture") }
        val c = capture(0, 0, 0); replay.capture(c, 0)
        replay.complete(result(c, 1, listOf(Box(0.4, 0.6, 0.6, 0.7))), depth(), 1)
        assertEquals(TerrainStatus.CENTRAL_OBSTRUCTION, replay.status(1).status)
        assertEquals(0, calls)
    }
    @Test fun missingDepthAdapterUnavailableAndExceptionAreUnavailable() {
        val adapters = listOf<TerrainFixtureAdapter>(
            TerrainFixtureAdapter { _, _ -> FixtureAssessment.Unavailable },
            TerrainFixtureAdapter { _, _ -> throw IllegalStateException("fixture failure") },
        )
        for (adapter in adapters) {
            val replay = TerrainReplay(50, adapter); val c = capture(0, 0, 0)
            replay.capture(c, 0); replay.complete(result(c, 0), depth(), 0)
            assertEquals(TerrainStatus.UNAVAILABLE, replay.status(0).status)
        }
        val replay = TerrainReplay(50) { _, _ -> throw AssertionError("must not call") }; val c = capture(0, 0, 0)
        replay.capture(c, 0); replay.complete(result(c, 0), null, 0)
        assertEquals(TerrainStatus.UNAVAILABLE, replay.status(0).status)
    }
    @Test fun restartAndSupersededResultsCannotReuseEvidence() {
        val replay = TerrainReplay(10) { _, _ -> FixtureAssessment.Candidate("x") }
        val a = capture(0, 0, 0); val b = capture(0, 1, 1)
        replay.capture(a, 0); replay.capture(b, 1)
        assertEquals(ClockOutcome.NO_MATCH, replay.complete(result(a, 1), depth(), 1))
        assertEquals(TerrainStatus.MISSING, replay.status(1).status)
        replay.restart()
        assertEquals(ClockOutcome.OLD_GENERATION, replay.complete(result(b, 1), depth(), 1))
        assertEquals(TerrainStatus.MISSING, replay.status(0).status)
        val fresh = capture(1, 0, 0); replay.capture(fresh, 0)
        replay.complete(result(fresh, 0), depth(), 0)
        assertEquals(TerrainStatus.UNCERTAIN, replay.status(0).status)
    }
    @Test fun staleMissingAndRegressedClockInvalidateCandidate() {
        val replay = TerrainReplay(5) { _, _ -> FixtureAssessment.Candidate("x") }
        val a = capture(0, 0, 0); replay.capture(a, 0)
        assertEquals(ClockOutcome.STALE, replay.complete(result(a, 1), depth(), 6))
        assertEquals(TerrainStatus.STALE, replay.status(6).status)
        replay.missing(6); assertEquals(TerrainStatus.MISSING, replay.status(6).status)
        assertEquals(TerrainStatus.INVALID, replay.status(5).status)
        assertEquals(TerrainStatus.INVALID, replay.status(7).status)
        replay.restart(); assertEquals(TerrainStatus.MISSING, replay.status(0).status)
    }
    @Test fun explicitUncertainAndMaximumTimestamp() {
        val replay = TerrainReplay(5) { d, _ -> assertEquals(4f, d[1, 1], 0f); FixtureAssessment.Uncertain }
        val c = capture(0, 0, Long.MAX_VALUE - 1); replay.capture(c, Long.MAX_VALUE - 1)
        replay.complete(result(c, Long.MAX_VALUE), depth(), Long.MAX_VALUE)
        assertEquals(TerrainObservation(TerrainStatus.UNCERTAIN), replay.status(Long.MAX_VALUE))
        assertThrows(IllegalArgumentException::class.java) { FixtureAssessment.Candidate("") }
    }
}
