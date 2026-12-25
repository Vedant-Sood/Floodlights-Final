package org.floodlight.replay.tracking

import java.io.File
import org.floodlight.replay.vision.Box
import org.junit.Assert.*
import org.junit.Test

class ReplayTrackerTest {
    private fun d(category: String = "a", x: Double = 0.0, right: Double = 0.4) = Detection(category, Box(x, 0.0, right, 1.0))
    @Test fun stationaryDesktopFixtureAndIdentityUncertain() {
        val tracker = ReplayTracker()
        val file = File(System.getProperty("fixtureDir"), "tracking-parity.csv")
        for (line in file.readLines().filter { it.isNotBlank() && !it.startsWith("#") }) {
            val x = line.split(",")
            val values = if (x[1] == "X") emptyList() else listOf(Detection(x[1], Box(x[2].toDouble(), x[3].toDouble(), x[4].toDouble(), x[5].toDouble())))
            val result = tracker.frame(0, x[0].toLong(), values)
            val actual = result.observations.singleOrNull()?.let { (if (it.association == Association.NEW) "N" else "M") + it.trackId } ?: "-"
            assertEquals(line, x[6], actual); assertTrue(result.observations.all { it.identityUncertain })
        }
    }
    @Test fun crossingAssignmentsRemainUncertain() {
        val tracker = ReplayTracker()
        val first = tracker.frame(0, 0, listOf(d(x = 0.0, right = 0.75), d(x = 0.25, right = 1.0)))
        assertEquals(listOf(1L, 2L), first.observations.map { it.trackId })
        val crossing = tracker.frame(0, 1, listOf(d(x = 0.125, right = 0.875), d(x = 0.125, right = 0.875)))
        assertEquals(listOf(1L, 2L), crossing.observations.map { it.trackId })
        assertEquals(listOf(0, 1), crossing.observations.map { it.detectionIndex })
        assertTrue(crossing.observations.all { it.association == Association.MATCHED && it.identityUncertain })
    }
    @Test fun occludedMissingAndEmptyDoNotRefreshTrack() {
        val tracker = ReplayTracker(); tracker.frame(0, 0, listOf(d()))
        assertEquals(FrameStatus.MISSING, tracker.frame(0, 100, null).status)
        assertEquals(FrameStatus.OBSERVED, tracker.frame(0, 200, emptyList()).status)
        val recovered = tracker.frame(0, 700, listOf(d())).observations.single()
        assertEquals(1L, recovered.trackId); assertEquals(Association.MATCHED, recovered.association)
        tracker.frame(0, 800, null)
        val expired = tracker.frame(0, 1401, listOf(d())).observations.single()
        assertEquals(2L, expired.trackId); assertEquals(Association.NEW, expired.association)
    }
    @Test fun duplicateDetectionsTieDeterministically() {
        val tracker = ReplayTracker(); tracker.frame(0, 0, listOf(d()))
        val duplicate = tracker.frame(0, 1, listOf(d(), d()))
        assertEquals(listOf(Association.MATCHED, Association.NEW), duplicate.observations.map { it.association })
        assertEquals(listOf(1L, 2L), duplicate.observations.map { it.trackId })
        assertTrue(duplicate.observations.all { it.identityUncertain })
    }
    @Test fun categoryAndExactIouBoundaryAreRespected() {
        val tracker = ReplayTracker(); tracker.frame(0, 0, listOf(d(right = 1.0)))
        assertEquals(0.25, iou(d(right = 1.0).box, d(x = 0.75, right = 1.0).box), 0.0)
        assertEquals(Association.MATCHED, tracker.frame(0, 1, listOf(d(x = 0.75, right = 1.0))).observations.single().association)
        assertEquals(Association.NEW, tracker.frame(0, 2, listOf(d(category = "b", x = 0.75, right = 1.0))).observations.single().association)
    }
    @Test fun boundedCapacityRejectsNewButKeepsExisting() {
        val tracker = ReplayTracker(1); tracker.frame(0, 0, listOf(d()))
        val result = tracker.frame(0, 1, listOf(d(), d(category = "b")))
        assertEquals(FrameStatus.CAPACITY, result.status); assertEquals(1, result.rejected)
        assertEquals(1L, result.observations.single().trackId)
        val after = tracker.frame(0, 702, listOf(d(category = "b")))
        assertEquals(FrameStatus.OBSERVED, after.status); assertEquals(2L, after.observations.single().trackId)
        assertThrows(IllegalArgumentException::class.java) { tracker.frame(0, 703, List(65) { d() }) }
    }
    @Test fun oldGenerationAndDuplicateClockAreRejected() {
        val tracker = ReplayTracker(); tracker.frame(0, 2, listOf(d()))
        assertEquals(FrameStatus.INVALID_CLOCK, tracker.frame(0, 2, listOf(d())).status)
        assertEquals(FrameStatus.INVALID_CLOCK, tracker.frame(0, 3, listOf(d())).status)
        tracker.restart()
        assertEquals(FrameStatus.OLD_GENERATION, tracker.frame(0, 99, listOf(d())).status)
        val observed = tracker.frame(1, 0, listOf(d())).observations.single()
        assertEquals(1L, observed.generation); assertEquals(1L, observed.trackId)
        assertEquals(FrameStatus.INVALID_CLOCK, tracker.frame(1, -1, null).status)
    }
    @Test fun maximumTimeAndGeometryValidation() {
        val tracker = ReplayTracker(); tracker.frame(0, Long.MAX_VALUE - 700, listOf(d()))
        assertEquals(Association.MATCHED, tracker.frame(0, Long.MAX_VALUE, listOf(d())).observations.single().association)
        assertThrows(IllegalArgumentException::class.java) { Box(Double.NaN, 0.0, 1.0, 1.0) }
        assertThrows(IllegalArgumentException::class.java) { Detection("", d().box) }
    }
}
