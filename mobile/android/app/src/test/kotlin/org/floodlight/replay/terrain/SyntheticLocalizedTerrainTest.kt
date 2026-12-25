package org.floodlight.replay.terrain

import org.floodlight.replay.vision.Box
import org.junit.Assert.*
import org.junit.Test

class SyntheticLocalizedTerrainTest {
    private fun plane(kind: String = "middle", rows: Int = 60, cols: Int = 100): FloatArray {
        val a = FloatArray(rows * cols) { 0.1f }
        val left = Math.rint(cols * 0.4).toInt(); val right = Math.rint(cols * 0.6).toInt()
        for (y in rows / 2 until rows * 3 / 4) {
            for (x in left until right) if (kind != "flat" && (kind != "weak" || x == left)) a[y * cols + x] = 0.9f
            if (kind == "side_high") {
                for (x in 0 until cols / 4) a[y * cols + x] = 0.9f
                for (x in cols - (cols + 3) / 4 until cols) a[y * cols + x] = 0.9f
            }
        }
        if (kind == "floor_high") for (y in rows * 3 / 4 until rows) for (x in left until right) a[y * cols + x] = 0.9f
        return a
    }
    private val occupied = listOf(Box(0.4, 0.6, 0.6, 0.7))
    private fun eval(t: SyntheticLocalizedTerrain, at: Long, a: FloatArray? = plane(), boxes: List<Box> = emptyList()) =
        t.observe(0, at, at, 60, 100, a, boxes)

    @Test fun rationalDesktopPredicateFixtureAndOddDimensions() {
        val lines = javaClass.classLoader!!.getResourceAsStream("terrain/localized-formula.csv")!!
            .bufferedReader().readLines().filter { it.isNotBlank() && !it.startsWith("#") }
        assertEquals(8, lines.size)
        for (line in lines) {
            val f = line.split(','); val rows = f[1].toInt(); val cols = f[2].toInt()
            val result = SyntheticLocalizedTerrain(100).observe(0, 0, 0, rows, cols, plane(f[0], rows, cols), if (f[3].toBoolean()) occupied else emptyList())
            assertEquals(line, LocalizedFixtureState.valueOf(f[4]), result.state); assertTrue(result.uncertain)
        }
    }
    @Test fun percentileInterpolationClippingAndFlat() {
        val raw = RelativeDepth(1, 100, FloatArray(100) { it.toFloat() })
        val n = (normalizeRelativeFixture(raw) as RelativeNormalization.Ready).depth
        assertEquals(0f, n[0, 0], 0f); assertEquals(0f, n[0, 1], 0f)
        assertEquals(((50.0 - 1.98) / (97.02 - 1.98)).toFloat(), n[0, 50], 1e-7f)
        assertEquals(1f, n[0, 98], 0f); assertEquals(1f, n[0, 99], 0f)
        assertSame(RelativeNormalization.Flat, normalizeRelativeFixture(RelativeDepth(1, 2, floatArrayOf(1f, 1f))))
        assertThrows(IllegalArgumentException::class.java) { RelativeDepth(1, 2, floatArrayOf(Float.NaN, 1f)) }
    }
    @Test fun persistenceGapOverlapAndIndeterminateReset() {
        val t = SyntheticLocalizedTerrain(1000)
        assertEquals(LocalizedFixtureState.CANDIDATE_PENDING, eval(t, 0).state)
        assertEquals(2, eval(t, 750).streak)
        assertEquals(LocalizedFixtureState.CANDIDATE_PERSISTENT, eval(t, 1500).state)
        assertEquals(3, eval(t, 2250).streak)
        assertEquals(LocalizedFixtureState.OCCLUDED, eval(t, 2251, boxes = occupied).state)
        assertEquals(1, eval(t, 2252).streak)
        assertEquals(1, eval(t, 3003).streak)
        assertEquals(LocalizedFixtureState.INDETERMINATE, eval(t, 3004, plane("side_high")).state)
        assertEquals(1, eval(t, 3005).streak)
    }
    @Test fun invalidMissingFlatAndStaleNeverPreserveCandidate() {
        val t = SyntheticLocalizedTerrain(100)
        eval(t, 0); eval(t, 1)
        assertEquals(LocalizedFixtureState.UNAVAILABLE, t.missing(0, 2).state)
        assertEquals(1, eval(t, 3).streak)
        assertEquals(LocalizedFixtureState.UNUSABLE, eval(t, 4, plane("flat")).state)
        assertEquals(1, eval(t, 5).streak)
        val invalid = plane(); invalid[0] = Float.NaN
        assertEquals(LocalizedFixtureOutcome.UNUSABLE, eval(t, 6, invalid).outcome)
        assertEquals(LocalizedFixtureOutcome.UNUSABLE, eval(t, 7, FloatArray(1)).outcome)
        assertEquals(LocalizedFixtureState.UNAVAILABLE, eval(t, 8, null).state)
        assertEquals(LocalizedFixtureState.STALE, t.observe(0, 9, 110, 60, 100, plane(), emptyList()).state)
        assertEquals(1, eval(t, 111).streak)
        assertEquals(LocalizedFixtureState.STALE, t.status(212).state)
    }
    @Test fun timestampsRestartAndOverflowAreFailClosed() {
        val t = SyntheticLocalizedTerrain(1000); eval(t, 1)
        assertEquals(LocalizedFixtureOutcome.INVALID_CLOCK, eval(t, 1).outcome)
        assertEquals(LocalizedFixtureState.INVALID, t.status(2).state)
        t.restart(); assertEquals(LocalizedFixtureOutcome.OLD_GENERATION, t.observe(0, 3, 3, 60, 100, plane(), emptyList()).outcome)
        assertEquals(LocalizedFixtureState.CANDIDATE_PENDING, t.observe(1, Long.MAX_VALUE - 1, Long.MAX_VALUE - 1, 60, 100, plane(), emptyList()).state)
        assertEquals(LocalizedFixtureState.CANDIDATE_PENDING, t.status(Long.MAX_VALUE).state)
        assertEquals(LocalizedFixtureOutcome.INVALID_CLOCK, t.observe(1, 0, 0, 60, 100, plane(), emptyList()).outcome)
    }
    @Test fun extremeFiniteInputsAndBoundsRemainExplicit() {
        val extreme = FloatArray(60 * 100) { if (it % 2 == 0) Float.MAX_VALUE else -Float.MAX_VALUE }
        val t = SyntheticLocalizedTerrain(100)
        assertEquals(LocalizedFixtureState.INDETERMINATE, eval(t, 0, extreme).state)
        assertEquals(LocalizedFixtureOutcome.UNUSABLE, t.observe(0, 1, 1, 11, 100, FloatArray(1100), emptyList()).outcome)
        assertEquals(LocalizedFixtureOutcome.UNUSABLE, t.observe(0, 2, 2, 129, 100, FloatArray(12900), emptyList()).outcome)
        assertEquals(LocalizedFixtureOutcome.UNUSABLE, t.observe(0, 3, 3, 60, 100, plane(), List(257) { occupied.single() }).outcome)
        assertSame(RelativeNormalization.Flat, normalizeRelativeFixture(RelativeDepth(1, 2, floatArrayOf(0f, 0.00001f))))
    }
    @Test fun overlapEdgesMirrorDesktopRule() {
        assertFalse(centralOccupied(listOf(Box(0.0, 0.6, 0.41, 0.7)), 0.62))
        assertFalse(centralOccupied(listOf(Box(0.59, 0.6, 0.8, 0.7)), 0.62))
        assertTrue(centralOccupied(listOf(Box(0.40, 0.62, 0.60, 0.7)), 0.62))
        assertTrue(centralOccupied(listOf(Box(0.40, 0.6, 0.60, 0.62)), 0.62))
    }
}
