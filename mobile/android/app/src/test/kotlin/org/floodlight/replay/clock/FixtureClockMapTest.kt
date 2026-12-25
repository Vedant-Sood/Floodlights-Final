package org.floodlight.replay.clock

import org.floodlight.replay.integration.IntegratedReplay
import org.floodlight.replay.terrain.*
import org.floodlight.replay.vision.*
import org.junit.Assert.*
import org.junit.Test

class FixtureClockMapTest {
    private fun clock(domain: SourceDomain = SourceDomain.BOOT, tolerance: Long = 0) =
        FixtureClockMap(domain, maxMappingAgeMs = 20, maxCaptureAgeMs = 30,
            maxGapMs = 20, toleranceMs = tolerance, maxBracketMs = 5)
    @Test fun unknownOffsetDomainAndMissingAreDistinct() {
        val c = clock()
        assertEquals(MappingStatus.UNKNOWN_OFFSET, c.map(0, SourceDomain.BOOT, 0, 0).status)
        assertEquals(MappingStatus.WRONG_DOMAIN, c.observe(0, SourceDomain.MONOTONIC, 0, 0, 0, 100))
        assertEquals(MappingStatus.MAPPED, c.observe(0, SourceDomain.BOOT, 100, 10, 10, 10))
        assertEquals(MappingStatus.MISSING, c.missing(0, SourceDomain.BOOT, 10))
        assertEquals(MappingStatus.MISSING, c.map(0, SourceDomain.BOOT, 100, 10).status)
        assertEquals(MappingStatus.MISSING, c.observe(0, SourceDomain.BOOT, 101, 11, 11, 11))
        c.restart()
        assertEquals(MappingStatus.MAPPED, c.observe(1, SourceDomain.BOOT, 101, 11, 11, 11))
    }
    @Test fun bracketAndToleranceRemainIntervalNotFabricatedPrecision() {
        val c = clock(tolerance = 2)
        assertEquals(MappingStatus.MAPPED, c.observe(0, SourceDomain.BOOT, 100, 10, 12, 12))
        val m = c.map(0, SourceDomain.BOOT, 95, 12)
        assertEquals(MappingStatus.MAPPED, m.status); assertEquals(3L, m.earliestMs); assertEquals(9L, m.latestMs)
        assertNull(m.exactFixtureMs())
    }
    @Test fun staleMappingAndStaleCaptureAreRejected() {
        val c = clock(); c.observe(0, SourceDomain.BOOT, 100, 50, 50, 50)
        assertEquals(MappingStatus.STALE, c.map(0, SourceDomain.BOOT, 100, 71).status)
        c.restart(); c.observe(1, SourceDomain.BOOT, 100, 50, 50, 50)
        assertEquals(MappingStatus.STALE, c.map(1, SourceDomain.BOOT, 70, 51).status)
        assertEquals(MappingStatus.INVALID, c.map(1, SourceDomain.BOOT, 101, 51).status)
    }
    @Test fun backwardAndLargeDiscontinuitiesLatchUntilRestart() {
        val c = clock(); c.observe(0, SourceDomain.BOOT, 100, 10, 10, 10)
        assertEquals(MappingStatus.DISCONTINUITY, c.observe(0, SourceDomain.BOOT, 99, 11, 11, 11))
        assertEquals(MappingStatus.DISCONTINUITY, c.map(0, SourceDomain.BOOT, 100, 12).status)
        c.restart(); c.observe(1, SourceDomain.BOOT, 100, 10, 10, 10)
        assertEquals(MappingStatus.DISCONTINUITY, c.observe(1, SourceDomain.BOOT, 121, 31, 31, 31))
        c.restart(); c.observe(2, SourceDomain.BOOT, 100, 10, 10, 10)
        assertEquals(MappingStatus.DISCONTINUITY, c.observe(2, SourceDomain.BOOT, 110, 11, 11, 11))
    }
    @Test fun targetClockRegressionAndOldGenerationCannotMutateCurrentState() {
        val c = clock(SourceDomain.MONOTONIC); c.observe(0, SourceDomain.MONOTONIC, 100, 10, 10, 10)
        assertEquals(MappingStatus.DISCONTINUITY, c.map(0, SourceDomain.MONOTONIC, 100, 9).status)
        c.restart()
        assertEquals(MappingStatus.OLD_GENERATION, c.observe(0, SourceDomain.MONOTONIC, 0, 0, 0, 999))
        assertEquals(MappingStatus.MAPPED, c.observe(1, SourceDomain.MONOTONIC, 0, 0, 0, 0))
    }
    @Test fun invalidBracketsAndOverflowAreRejected() {
        val c = clock(tolerance = 2)
        assertEquals(MappingStatus.INVALID, c.observe(0, SourceDomain.BOOT, 1, 0, 6, 6))
        assertEquals(MappingStatus.DISCONTINUITY, c.observe(0, SourceDomain.BOOT, 2, 7, 7, 7))
        c.restart()
        assertEquals(MappingStatus.MAPPED, c.observe(1, SourceDomain.BOOT, Long.MAX_VALUE, Long.MAX_VALUE - 1, Long.MAX_VALUE - 1, Long.MAX_VALUE - 1))
        assertEquals(MappingStatus.INVALID, c.map(1, SourceDomain.BOOT, Long.MAX_VALUE, Long.MAX_VALUE).status)
    }
    @Test fun exactSyntheticPointCanEnterExistingHarness() {
        val c = clock(); c.observe(0, SourceDomain.BOOT, 100, 10, 10, 10)
        val mapped = c.map(0, SourceDomain.BOOT, 95, 20).exactFixtureMs()!!
        val h = IntegratedReplay(TerrainFixtureAdapter { _, _ -> FixtureAssessment.Uncertain })
        val result = h.vision(VisionCapture(0, 0, mapped), 20, 20, emptyList(), null).value!!
        assertEquals(ClockOutcome.ACCEPTED, result.clock)
        assertEquals(TerrainStatus.UNAVAILABLE, result.terrain!!.status)
        assertNull(h.selectSynthetic(0, 20).value)
    }
    @Test fun equalSyntheticRatesRemainStableWithinGap() {
        val c = clock(); c.observe(0, SourceDomain.BOOT, 100, 10, 10, 10)
        assertEquals(MappingStatus.MAPPED, c.observe(0, SourceDomain.BOOT, 105, 15, 15, 15))
        assertEquals(14L, c.map(0, SourceDomain.BOOT, 104, 15).exactFixtureMs())
    }
}
