package org.floodlight.replay.audio

import java.io.File
import org.junit.Assert.*
import org.junit.Test

class AudioEvidenceTest {
    @Test fun overlappingDesktopWindowsAndUnknownDirection() {
        val replay = AudioEvidenceReplay(200)
        val fixture = File(System.getProperty("fixtureDir"), "audio-windows.csv")
        for (line in fixture.readLines().filter { it.isNotBlank() && !it.startsWith("#") }) {
            val (sequence, start, end) = line.split(",").map { it.toLong() }
            val w = AudioWindow(0, sequence, start, end)
            assertEquals(AudioOutcome.ACCEPTED, replay.window(w, end))
            assertEquals(AudioOutcome.ACCEPTED, replay.result(w, end, end, listOf(AudioScore("tone", 0.1))))
            assertEquals(Direction.UNKNOWN, replay.status(end).direction)
        }
    }
    @Test fun observedLowOrEmptyScoresDifferFromMissingAndUnavailable() {
        val replay = AudioEvidenceReplay(100); assertEquals(AudioStatus.MISSING, replay.status(0).status)
        replay.unavailable(0, 0); assertEquals(AudioStatus.UNAVAILABLE, replay.status(0).status)
        val a = AudioWindow(0, 0, 0, 10); replay.window(a, 10)
        replay.result(a, 10, 10, listOf(AudioScore("fixture", 0.0)))
        assertEquals(AudioStatus.OBSERVED, replay.status(10).status)
        assertEquals(0.0, replay.status(10).scores.single().value, 0.0)
        assertEquals(a, replay.status(10).window); assertEquals(10L, replay.status(10).resultMs)
        val b = AudioWindow(0, 1, 5, 15); replay.window(b, 15); replay.result(b, 15, 15, emptyList())
        assertEquals(AudioStatus.OBSERVED, replay.status(15).status)
        assertTrue(replay.status(15).scores.isEmpty())
        replay.missing(0, 15); assertEquals(AudioStatus.MISSING, replay.status(15).status)
    }
    @Test fun finiteScoresAndImmutableSnapshots() {
        for (x in listOf(Double.NaN, Double.POSITIVE_INFINITY, -0.1, 1.1)) {
            assertThrows(IllegalArgumentException::class.java) { AudioScore("x", x) }
        }
        val replay = AudioEvidenceReplay(10); val w = AudioWindow(0, 0, 0, 1)
        replay.window(w, 1); val scores = mutableListOf(AudioScore("x", 1.0))
        replay.result(w, 1, 1, scores); scores.clear()
        assertEquals(1, replay.status(1).scores.size)
        assertThrows(UnsupportedOperationException::class.java) { (replay.status(1).scores as MutableList).clear() }
    }
    @Test fun stalePendingAndCompletedEvidenceExpireFromWindowEnd() {
        val replay = AudioEvidenceReplay(10); val a = AudioWindow(0, 0, 0, 5)
        replay.window(a, 5); assertEquals(AudioStatus.MISSING, replay.status(15).status)
        assertEquals(AudioStatus.STALE, replay.status(16).status)
        assertEquals(AudioOutcome.NO_MATCH, replay.result(a, 16, 16, emptyList()))
        val b = AudioWindow(0, 1, 6, 17); replay.window(b, 17)
        replay.result(b, 17, 17, emptyList())
        assertEquals(AudioStatus.OBSERVED, replay.status(27).status)
        assertEquals(AudioStatus.STALE, replay.status(28).status)
    }
    @Test fun supersededWindowCannotSupplyResult() {
        val replay = AudioEvidenceReplay(20); val a = AudioWindow(0, 0, 0, 10); val b = AudioWindow(0, 1, 5, 15)
        replay.window(a, 10); replay.window(b, 15)
        assertEquals(AudioOutcome.NO_MATCH, replay.result(a, 15, 15, listOf(AudioScore("x", 1.0))))
        assertEquals(AudioStatus.MISSING, replay.status(15).status)
        assertEquals(AudioOutcome.ACCEPTED, replay.result(b, 15, 15, emptyList()))
    }
    @Test fun duplicateOutOfOrderAndFutureResultsRejected() {
        val replay = AudioEvidenceReplay(50); val a = AudioWindow(0, 0, 0, 10)
        replay.window(a, 10); replay.result(a, 10, 10, emptyList())
        assertEquals(AudioOutcome.OUT_OF_ORDER, replay.window(a, 10))
        assertEquals(AudioStatus.INVALID, replay.status(10).status)
        val b = AudioWindow(0, 1, 5, 15); replay.window(b, 15)
        assertEquals(AudioOutcome.OUT_OF_ORDER, replay.result(b, 17, 16, emptyList()))
        assertEquals(AudioStatus.INVALID, replay.status(16).status)
    }
    @Test fun clockFailureLatchesAndRestartRejectsOldGeneration() {
        val replay = AudioEvidenceReplay(20); val a = AudioWindow(0, 0, 0, 10)
        replay.window(a, 10); assertEquals(AudioStatus.INVALID, replay.status(9).status)
        assertEquals(AudioOutcome.INVALID_CLOCK, replay.unavailable(0, 11))
        replay.restart()
        assertEquals(AudioOutcome.OLD_GENERATION, replay.result(a, 10, 10, emptyList()))
        assertEquals(AudioStatus.MISSING, replay.status(0).status)
        assertEquals(AudioOutcome.OLD_GENERATION, replay.unavailable(0, 100))
        assertEquals(AudioStatus.MISSING, replay.status(0).status)
        assertEquals(AudioOutcome.ACCEPTED, replay.window(AudioWindow(1, 0, 0, 1), 1))
    }
    @Test fun duplicateLabelsAndCapacityRejectedBeforeConsumption() {
        val replay = AudioEvidenceReplay(20); val w = AudioWindow(0, 0, 0, 1); replay.window(w, 1)
        assertThrows(IllegalArgumentException::class.java) { replay.result(w, 1, 1, listOf(AudioScore("x", 0.1), AudioScore("x", 0.2))) }
        assertThrows(IllegalArgumentException::class.java) { replay.result(w, 1, 1, List(65) { AudioScore("$it", 0.1) }) }
        assertEquals(AudioOutcome.ACCEPTED, replay.result(w, 1, 1, emptyList()))
    }
    @Test fun independentConcurrentEventsCannotAssociateOrEscalate() {
        val replay = AudioEvidenceReplay(10); val w = AudioWindow(0, 0, 0, 1)
        replay.window(w, 1); replay.result(w, 1, 1, listOf(AudioScore("fixture sound", 1.0)))
        val source = mutableListOf(VisualFixture("fixture object", 1)); val evidence = IndependentEvidence(source, replay.status(1))
        source.clear(); assertEquals(1, evidence.visual.single().severity)
        assertEquals("fixture sound", evidence.audio.scores.single().label)
        assertFalse(evidence.commonSourceKnown); assertEquals(Direction.UNKNOWN, evidence.audio.direction)
    }
    @Test fun timestampOverflowAndWindowBounds() {
        val replay = AudioEvidenceReplay(10); val w = AudioWindow(0, 0, Long.MAX_VALUE - 2, Long.MAX_VALUE - 1)
        assertEquals(AudioOutcome.ACCEPTED, replay.window(w, Long.MAX_VALUE - 1))
        assertEquals(AudioOutcome.ACCEPTED, replay.result(w, Long.MAX_VALUE, Long.MAX_VALUE, emptyList()))
        assertEquals(AudioStatus.OBSERVED, replay.status(Long.MAX_VALUE).status)
        replay.restart()
        assertEquals(AudioOutcome.OUT_OF_ORDER, replay.window(AudioWindow(1, 0, 0, 60_001), 60_001))
    }
}
