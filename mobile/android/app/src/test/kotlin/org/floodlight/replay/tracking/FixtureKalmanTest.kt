package org.floodlight.replay.tracking

import org.floodlight.replay.vision.Box
import org.junit.Assert.*
import org.junit.Test

class FixtureKalmanTest {
    private fun box(values: List<Double>) = Box(values[0], values[1], values[2], values[3])
    @Test fun matchesRationalDesktopEquationFixturesIncludingPredictionAndHistory() {
        val lines = javaClass.classLoader!!.getResourceAsStream("tracking/kalman-formula.csv")!!
            .bufferedReader().readLines().filter { it.isNotBlank() && !it.startsWith("#") }
        assertEquals(12, lines.size)
        var filter: FixtureKalman? = null
        for ((index, line) in lines.withIndex()) {
            val f = line.split(','); val time = f[0].toLong()
            val measurement = if (f[1] == "-") null else box(f[1].split(':').map { it.toDouble() })
            if (index == 0) filter = FixtureKalman(measurement!!, time)
            else {
                assertTrue(line, filter!!.predict(time))
                if (measurement != null) assertTrue(line, filter.update(measurement, time))
            }
            val view = filter!!.view()
            for (i in 0..3) {
                assertEquals(line, f[2 + i].toDouble(), view.position[i], 1e-12)
                assertEquals(line, f[6 + i].toDouble(), view.velocity[i], 1e-12)
                assertTrue(view.position[i].isFinite() && view.velocity[i].isFinite())
            }
            assertEquals(line, f[10].split(':').map { it.toLong() }, view.history.map { it.captureMs })
            assertTrue(view.identityUncertain)
        }
    }
    @Test fun boundedFilterAndSnapshotsAreIndependent() {
        val b = Box(0.1, 0.1, 0.4, 0.4); val f = FixtureKalman(b, 0)
        val old = f.view(); assertTrue(f.predict(100)); assertTrue(f.update(Box(0.2, 0.1, 0.5, 0.4), 100))
        assertEquals(listOf(0L), old.history.map { it.captureMs }); assertEquals(0.1, old.position[0], 0.0)
        assertTrue(f.view().velocity[0] > 0.0)
        assertFalse(f.predict(99)); assertFalse(f.predict(801)); assertFalse(f.update(b, 99))
    }
    @Test fun trackerOcclusionExpiryAndRestartDiscardHistory() {
        val tracker = ReplayTracker(); fun d(x: Double) = Detection("a", Box(x, 0.1, x + 0.3, 0.4))
        val first = tracker.frame(0, 0, listOf(d(0.1))).observations.single()
        val next = tracker.frame(0, 100, listOf(d(0.13))).observations.single()
        assertEquals(Association.MATCHED, next.association); assertEquals(listOf(0L, 100L), next.filter.history.map { it.captureMs })
        assertTrue(next.filter.velocity[0] > 0.0); assertTrue(first.filter.velocity.all { it == 0.0 })
        assertEquals(FrameStatus.MISSING, tracker.frame(0, 200, null).status)
        assertTrue(tracker.frame(0, 300, emptyList()).observations.isEmpty())
        val returned = tracker.frame(0, 800, listOf(d(0.17))).observations.single()
        assertEquals(Association.MATCHED, returned.association); assertEquals(listOf(0L, 100L, 800L), returned.filter.history.map { it.captureMs })
        val expired = tracker.frame(0, 1501, listOf(d(0.17))).observations.single()
        assertEquals(Association.NEW, expired.association); assertEquals(listOf(1501L), expired.filter.history.map { it.captureMs })
        tracker.restart(); assertEquals(FrameStatus.OLD_GENERATION, tracker.frame(0, 1600, listOf(d(0.17))).status)
        assertEquals(listOf(0L), tracker.frame(1, 0, listOf(d(0.1))).observations.single().filter.history.map { it.captureMs })
    }
    @Test fun matchedPredictionRemainsUncertain() {
        val tracker = ReplayTracker(); fun d(x: Double) = Detection("a", Box(x, 0.1, x + 0.2, 0.4))
        for ((i, x) in listOf(0.0, 0.1, 0.2, 0.3).withIndex()) {
            val t = tracker.frame(0, i * 200L, listOf(d(x))).observations.single()
            if (i > 0) assertEquals(Association.MATCHED, t.association)
        }
        assertTrue(iou(d(0.3).box, d(0.17).box) < 0.25)
        val predicted = tracker.frame(0, 800, listOf(d(0.17))).observations.single()
        assertEquals(Association.MATCHED, predicted.association)
        assertTrue(predicted.identityUncertain && predicted.filter.identityUncertain)
    }
}
