package org.floodlight.replay

import java.io.File
import java.io.StringReader
import org.junit.Assert.*
import org.junit.Test

class SyntheticPipelineTest {
    private fun detection(p: SyntheticPipeline, now: Long, capture: Long, key: String,
                          severity: SyntheticSeverity = SyntheticSeverity.WARNING,
                          expiry: Long = now + 500): SubmitResult =
        p.submit(SyntheticInput.Detection(p.generation, now,
            SyntheticNotice(key, severity, capture, now, expiry)))

    @Test fun fixtureMatchesActualDesktopGolden() {
        val assets = File(requireNotNull(System.getProperty("fixtureDir")))
        assertEquals(File(assets, "decision-expected.csv").readText(),
            File(assets, "decision-replay.csv").reader().use { SyntheticDecisionReplay.run(it) })
    }

    @Test fun staleFutureDuplicateAndOverflowCannotCreateCurrentObservation() {
        val p = SyntheticPipeline()
        assertEquals(SubmitResult.STALE, detection(p, Long.MAX_VALUE, Long.MIN_VALUE, "overflow", expiry = Long.MAX_VALUE))
        assertEquals(ObservationState.UNCERTAIN, p.state)
        p.restart()
        assertEquals(SubmitResult.STALE, detection(p, 1, 2, "future"))
        assertEquals(SubmitResult.ACCEPTED, detection(p, 2, 2, "valid"))
        assertEquals(SubmitResult.OUT_OF_ORDER, detection(p, 3, 2, "duplicate"))
        assertEquals(ObservationState.UNCERTAIN, p.state)
    }

    @Test fun restartRejectsOldGenerationsAndClearsQueuedNotices() {
        val p = SyntheticPipeline()
        val old = p.generation
        assertEquals(SubmitResult.ACCEPTED, detection(p, 10, 10, "old"))
        p.restart()
        assertEquals(SubmitResult.OLD_GENERATION, p.submit(SyntheticInput.Detection(old, 11,
            SyntheticNotice("late", SyntheticSeverity.CRITICAL, 11, 11, 99))))
        assertNull(p.pop(11))
        assertEquals(ObservationState.UNAVAILABLE, p.state)
    }

    @Test fun priorityPreemptionCooldownEscalationAndExpiry() {
        val p = SyntheticPipeline()
        assertEquals(SubmitResult.ACCEPTED, detection(p, 0, 0, "warning"))
        assertEquals(SubmitResult.ACCEPTED, detection(p, 1, 1, "critical", SyntheticSeverity.CRITICAL))
        assertEquals("critical", p.pop(1, SyntheticSeverity.WARNING)?.key)
        assertNull(p.pop(1, SyntheticSeverity.WARNING))
        assertEquals("warning", p.pop(2)?.key)
        assertEquals(SubmitResult.ACCEPTED, detection(p, 3, 3, "warning"))
        assertNull(p.pop(3))
        assertEquals(SubmitResult.ACCEPTED, detection(p, 4, 4, "warning", SyntheticSeverity.CRITICAL))
        assertEquals("warning", p.pop(4)?.key)
        assertEquals(SubmitResult.ACCEPTED, detection(p, 5, 5, "late"))
        assertNull(p.pop(206))
        assertEquals(ObservationState.UNCERTAIN, p.state)
    }

    @Test fun higherPriorityEvictsNewestLowestAndEqualPriorityCannotDisplace() {
        val p = SyntheticPipeline(queueLimit = 2)
        assertEquals(SubmitResult.ACCEPTED, detection(p, 1, 1, "old-info", SyntheticSeverity.INFO))
        assertEquals(SubmitResult.ACCEPTED, detection(p, 2, 2, "new-info", SyntheticSeverity.INFO))
        assertEquals(SubmitResult.ACCEPTED_EVICTED, detection(p, 3, 3, "warning"))
        assertEquals(OverflowRecord(3, OverflowAction.QUEUE_EVICTED, "warning",
            SyntheticSeverity.WARNING, "new-info", SyntheticSeverity.INFO), p.lastOverflow)
        assertEquals(SubmitResult.CAPACITY, detection(p, 4, 4, "another-info", SyntheticSeverity.INFO))
        assertEquals(OverflowAction.QUEUE_REJECTED, p.lastOverflow?.action)
        assertEquals(ObservationState.UNCERTAIN, p.state)
        assertEquals(SubmitResult.OUT_OF_ORDER, detection(p, 5, 4, "retry"))
        assertEquals(2L, p.overflowCount)
        assertEquals("warning", p.pop(5)?.key)
        assertEquals("old-info", p.pop(5)?.key)
        assertNull(p.pop(5))
        assertTrue(p.capacityDegraded)
    }

    @Test fun criticalCanDisplaceLowerButNotEqualCritical() {
        val p = SyntheticPipeline(queueLimit = 1)
        assertEquals(SubmitResult.ACCEPTED, detection(p, 1, 1, "low", SyntheticSeverity.INFO))
        assertEquals(SubmitResult.ACCEPTED_EVICTED, detection(p, 2, 2, "critical", SyntheticSeverity.CRITICAL))
        assertEquals("low", p.lastOverflow?.displacedKey)
        assertEquals(SubmitResult.CAPACITY, detection(p, 3, 3, "second-critical", SyntheticSeverity.CRITICAL))
        assertEquals(OverflowAction.QUEUE_REJECTED, p.lastOverflow?.action)
        assertEquals("second-critical", p.lastOverflow?.incomingKey)
        assertNull(p.lastOverflow?.displacedKey)
        assertEquals("critical", p.pop(3)?.key)
        assertNull(p.pop(3))
    }

    @Test fun expiredAndStaleQueuedItemsArePrunedBeforeCapacityDecision() {
        val p = SyntheticPipeline(queueLimit = 1)
        assertEquals(SubmitResult.ACCEPTED, detection(p, 1, 1, "expires", expiry = 2))
        assertEquals(SubmitResult.ACCEPTED, detection(p, 2, 2, "replaces-expired", expiry = 1000))
        assertFalse(p.capacityDegraded)
        assertEquals(SubmitResult.ACCEPTED, detection(p, 203, 203, "replaces-stale", expiry = 1000))
        assertFalse(p.capacityDegraded)
        assertEquals("replaces-stale", p.pop(203)?.key)
    }

    @Test fun fullHistoryPrefersHigherSeverityAndReportsLostCooldown() {
        val p = SyntheticPipeline(historyLimit = 1)
        assertEquals(SubmitResult.ACCEPTED, detection(p, 1, 1, "info", SyntheticSeverity.INFO))
        assertEquals("info", p.pop(1)?.key)
        assertEquals(SubmitResult.ACCEPTED, detection(p, 2, 2, "warning"))
        assertEquals("warning", p.pop(2)?.key)
        assertEquals(OverflowRecord(2, OverflowAction.HISTORY_EVICTED, "warning",
            SyntheticSeverity.WARNING, "info", SyntheticSeverity.INFO), p.lastOverflow)
        assertEquals(SubmitResult.ACCEPTED, detection(p, 3, 3, "critical", SyntheticSeverity.CRITICAL))
        assertEquals("critical", p.pop(3)?.key)
        assertEquals("warning", p.lastOverflow?.displacedKey)
        assertEquals(SubmitResult.ACCEPTED, detection(p, 4, 4, "other-critical", SyntheticSeverity.CRITICAL))
        assertNull(p.pop(4))
        assertEquals(OverflowAction.HISTORY_BLOCKED, p.lastOverflow?.action)
        assertEquals("other-critical", p.lastOverflow?.incomingKey)
        assertEquals(SyntheticSeverity.CRITICAL, p.lastOverflow?.incomingSeverity)
        val decisions = p.overflowCount
        assertNull(p.pop(4))
        assertEquals(decisions + 1, p.overflowCount)
        assertTrue(p.capacityDegraded)
        assertNull(p.pop(15_003)) // blocked notice is now stale; history has aged out
        assertEquals(SubmitResult.ACCEPTED, detection(p, 15_004, 15_004, "after"))
        assertEquals("after", p.pop(15_004)?.key)
        assertTrue(p.capacityDegraded) // degradation is latched until restart
        p.restart()
        assertFalse(p.capacityDegraded)
        assertEquals(0L, p.overflowCount)
        assertNull(p.lastOverflow)
    }

    @Test fun historyEvictsOldestAmongLowestSeverityDeterministically() {
        val p = SyntheticPipeline(historyLimit = 2)
        assertEquals(SubmitResult.ACCEPTED, detection(p, 1, 1, "older", SyntheticSeverity.INFO))
        assertEquals("older", p.pop(1)?.key)
        assertEquals(SubmitResult.ACCEPTED, detection(p, 2, 2, "newer", SyntheticSeverity.INFO))
        assertEquals("newer", p.pop(2)?.key)
        assertEquals(SubmitResult.ACCEPTED, detection(p, 3, 3, "warning"))
        assertEquals("warning", p.pop(3)?.key)
        assertEquals(OverflowAction.HISTORY_EVICTED, p.lastOverflow?.action)
        assertEquals("older", p.lastOverflow?.displacedKey)
    }

    @Test fun failureAndRestartPreserveThenResetOverflowEvidence() {
        val p = SyntheticPipeline(queueLimit = 1)
        assertEquals(SubmitResult.ACCEPTED, detection(p, 1, 1, "critical", SyntheticSeverity.CRITICAL))
        assertEquals(SubmitResult.CAPACITY, detection(p, 2, 2, "rejected", SyntheticSeverity.WARNING))
        val overflow = p.lastOverflow
        val failure = SyntheticDetector { throw IllegalStateException("fixture failure") }
        assertEquals(SubmitResult.DETECTOR_FAILURE, p.detect(SyntheticSample(p.generation, 3, 3), 3, failure))
        assertEquals(ObservationState.UNAVAILABLE, p.state)
        assertEquals(overflow, p.lastOverflow)
        assertEquals("critical", p.pop(3)?.key)
        assertNull(p.pop(2)) // backward clock clears the queue, but not the overflow evidence
        assertEquals(ObservationState.UNAVAILABLE, p.state)
        assertEquals(overflow, p.lastOverflow)
        assertEquals(SubmitResult.CLOCK_ERROR, detection(p, 4, 4, "later"))
        p.restart()
        assertNull(p.lastOverflow)
        assertFalse(p.capacityDegraded)
    }

    @Test fun backwardClockFailsClosedUntilRestart() {
        val p = SyntheticPipeline()
        assertEquals(SubmitResult.ACCEPTED, detection(p, 10, 10, "queued"))
        assertNull(p.pop(9))
        assertEquals(ObservationState.UNAVAILABLE, p.state)
        assertEquals(SubmitResult.CLOCK_ERROR, detection(p, 20, 20, "later"))
        p.restart()
        assertEquals(SubmitResult.ACCEPTED, detection(p, 20, 20, "new"))
    }

    @Test fun syntheticDetectorIsNotCalledForStaleOrPreviousGenerationSamples() {
        val p = SyntheticPipeline()
        var calls = 0
        val detector = SyntheticDetector {
            calls++
            SyntheticDetectorEvent.Notice("fake", SyntheticSeverity.WARNING, 500)
        }
        assertEquals(SubmitResult.STALE, p.detect(SyntheticSample(p.generation, 0, 0), 201, detector))
        assertEquals(0, calls)
        val old = p.generation
        p.restart()
        assertEquals(SubmitResult.OLD_GENERATION, p.detect(SyntheticSample(old, 1, 1), 1, detector))
        assertEquals(0, calls)
        assertEquals(SubmitResult.ACCEPTED, p.detect(SyntheticSample(p.generation, 2, 2), 2, detector))
        assertEquals(1, calls)
        assertEquals("fake", p.pop(2)?.key)
    }

    @Test fun detectorCannotReturnAResultAcrossAReentrantRestart() {
        val p = SyntheticPipeline()
        val sample = SyntheticSample(p.generation, 1, 1)
        val detector = SyntheticDetector {
            p.restart()
            SyntheticDetectorEvent.Notice("old", SyntheticSeverity.CRITICAL, 200)
        }
        assertEquals(SubmitResult.OLD_GENERATION, p.detect(sample, 1, detector))
        assertEquals(ObservationState.UNAVAILABLE, p.state)
        assertNull(p.pop(1))
    }

    @Test fun syntheticDetectorFailureReportsUnavailableAndKeepsPriorFreshNotice() {
        val p = SyntheticPipeline()
        assertEquals(SubmitResult.ACCEPTED, detection(p, 1, 1, "queued"))
        val failure = SyntheticDetector { throw IllegalStateException("fixture failure") }
        assertEquals(SubmitResult.DETECTOR_FAILURE, p.detect(SyntheticSample(p.generation, 2, 2), 2, failure))
        assertEquals(ObservationState.UNAVAILABLE, p.state)
        assertEquals("queued", p.pop(2)?.key)
        assertEquals(ObservationState.UNAVAILABLE, p.state)
    }

    @Test fun syntheticDetectorExplicitUncertainAndUnavailableNeverProduceWarnings() {
        val p = SyntheticPipeline()
        val detector = SyntheticDetector { sample ->
            if (sample.index == 1) SyntheticDetectorEvent.Uncertain else SyntheticDetectorEvent.Unavailable
        }
        assertEquals(SubmitResult.ACCEPTED, p.detect(SyntheticSample(p.generation, 1, 1), 1, detector))
        assertEquals(ObservationState.UNCERTAIN, p.state)
        assertNull(p.pop(1))
        assertEquals(SubmitResult.ACCEPTED, p.detect(SyntheticSample(p.generation, 2, 2), 2, detector))
        assertEquals(ObservationState.UNAVAILABLE, p.state)
        assertNull(p.pop(2))
    }

    @Test fun unavailableStateDoesNotSuppressAnAlreadyQueuedFreshNotice() {
        val p = SyntheticPipeline()
        assertEquals(SubmitResult.ACCEPTED, detection(p, 1, 1, "queued"))
        assertEquals(SubmitResult.ACCEPTED,
            p.submit(SyntheticInput.State(p.generation, 2, ObservationState.UNAVAILABLE)))
        assertEquals("queued", p.pop(2)?.key)
        assertEquals(ObservationState.UNAVAILABLE, p.state)
    }

    @Test fun expiredInputCannotAdvanceCaptureHistory() {
        val p = SyntheticPipeline()
        assertEquals(SubmitResult.EXPIRED, detection(p, 1, 1, "expired", expiry = 1))
        assertEquals(SubmitResult.ACCEPTED, detection(p, 2, 1, "current"))
        assertEquals("current", p.pop(2)?.key)
    }

    @Test fun cooldownDoesNotWrapNearMaximumTimestamp() {
        val p = SyntheticPipeline()
        val first = Long.MAX_VALUE - 100
        assertEquals(SubmitResult.ACCEPTED, p.submit(SyntheticInput.Detection(p.generation, first,
            SyntheticNotice("same", SyntheticSeverity.WARNING, first, first, Long.MAX_VALUE))))
        assertEquals("same", p.pop(first)?.key)
        val second = Long.MAX_VALUE - 50
        assertEquals(SubmitResult.ACCEPTED, p.submit(SyntheticInput.Detection(p.generation, second,
            SyntheticNotice("same", SyntheticSeverity.WARNING, second, second, Long.MAX_VALUE))))
        assertNull(p.pop(second))
    }

    @Test fun unavailableDoesNotBecomeClearAndMalformedFixtureFails() {
        val p = SyntheticPipeline()
        assertEquals(SubmitResult.ACCEPTED, p.submit(SyntheticInput.State(p.generation, 0, ObservationState.UNCERTAIN)))
        assertEquals(ObservationState.UNCERTAIN, p.state)
        assertNull(p.pop(0))
        assertThrows(IllegalArgumentException::class.java) { SyntheticDecisionReplay.run(StringReader("invalid,0\n")) }
        assertThrows(IllegalArgumentException::class.java) { SyntheticDecisionReplay.run(StringReader("#" + "x".repeat(256))) }
        assertThrows(IllegalArgumentException::class.java) { SyntheticDecisionReplay.run(StringReader("# comment\n".repeat(257))) }
    }
}
