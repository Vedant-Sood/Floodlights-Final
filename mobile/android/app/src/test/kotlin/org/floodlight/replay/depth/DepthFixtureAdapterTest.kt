package org.floodlight.replay.depth

import java.io.File
import org.floodlight.replay.terrain.*
import org.floodlight.replay.vision.*
import org.junit.Assert.*
import org.junit.Test

class DepthFixtureAdapterTest {
    private val a = DepthFixtureAdapter
    private fun prepared(): DepthFixtureAdapter.Prepared {
        val pixels = ByteArray(224 * 126 * 3) { byteArrayOf(0, 127, 255.toByte())[it % 3] }
        return (a.prepareResized(320, 180, 224, 126, pixels) as DepthFixtureAdapter.Preparation.Ready).input
    }
    private fun ramp() = FloatArray(224 * 126) { (it % 224) / 223f }
    @Test fun generatedDimensionsAndRgbNormalization() {
        val file = File(System.getProperty("fixtureDir"), "depth-contract.csv")
        for (line in file.readLines().filter { it.isNotBlank() && !it.startsWith("#") }) {
            val f = line.split(","); val width = f[0].toInt(); val height = f[1].toInt()
            val tw = f[2].toInt(); val th = f[3].toInt()
            assertEquals(DepthFixtureAdapter.Size(tw, th), a.target(width, height))
            val bgr = byteArrayOf(f[4].toInt().toByte(), f[5].toInt().toByte(), f[6].toInt().toByte())
            val pixels = ByteArray(tw * th * 3) { bgr[it % 3] }
            val p = (a.prepareResized(width, height, tw, th, pixels) as DepthFixtureAdapter.Preparation.Ready).input
            for (c in 0..2) assertEquals(line, f[7 + c].toFloat(), p.value(c, th - 1, tw - 1), 2e-6f)
            val copy = p.copyNchw(); copy[0] = 123f; assertNotEquals(123f, p.value(0, 0, 0))
        }
    }
    @Test fun noPretendBicubicResizeAndInvalidShapes() {
        assertSame(DepthFixtureAdapter.Preparation.UnsupportedResize, a.prepareUnresized(320, 180, ByteArray(320 * 180 * 3)))
        assertSame(DepthFixtureAdapter.Preparation.UnsupportedResize, a.prepareResized(320, 180, 224, 112, ByteArray(0)))
        assertSame(DepthFixtureAdapter.Preparation.InvalidInput, a.prepareResized(320, 180, 224, 126, ByteArray(1)))
        assertSame(DepthFixtureAdapter.Preparation.InvalidInput, a.prepareUnresized(0, 1, ByteArray(0)))
        assertSame(DepthFixtureAdapter.Preparation.InvalidInput, a.prepareUnresized(4096, 4096, ByteArray(0)))
        assertTrue(a.prepareUnresized(224, 126, ByteArray(224 * 126 * 3)) is DepthFixtureAdapter.Preparation.Ready)
    }
    @Test fun generatedOutputReferenceAndNonmetricSemantics() {
        val p = prepared(); val decoded = a.decode(p, 1, 126, 224, ramp()) as DepthFixtureAdapter.Decoded.Relative
        val file = File(System.getProperty("fixtureDir"), "depth-output.csv")
        for (line in file.readLines().filter { it.isNotBlank() && !it.startsWith("#") }) {
            val f = line.split(","); val x = f[0].toInt()
            assertEquals(line, f[1].toFloat(), decoded.raw[0, x], 2e-6f)
            assertEquals(line, f[2].toFloat(), decoded.normalized[53, x], 2e-6f)
        }
        assertTrue(decoded.normalized[20, 90] > decoded.normalized[20, 5])
    }
    @Test fun flatAndNonfiniteOutputAreExplicit() {
        val p = prepared()
        assertSame(DepthFixtureAdapter.Decoded.Flat, a.decode(p, 1, 126, 224, FloatArray(126 * 224) { 7f }))
        val almostFlat = FloatArray(126 * 224) { if (it % 2 == 0) 0f else 1e-6f }
        assertSame(DepthFixtureAdapter.Decoded.Flat, a.decode(p, 1, 126, 224, almostFlat))
        val invalid = ramp(); invalid[100] = Float.NaN
        assertSame(DepthFixtureAdapter.Decoded.InvalidValues, a.decode(p, 1, 126, 224, invalid))
        invalid[100] = Float.POSITIVE_INFINITY
        assertSame(DepthFixtureAdapter.Decoded.InvalidValues, a.decode(p, 1, 126, 224, invalid))
    }
    @Test fun unsupportedBatchDimensionsAndLengthAreNotInterpreted() {
        val p = prepared()
        assertSame(DepthFixtureAdapter.Decoded.UnsupportedShape, a.decode(p, 2, 126, 224, ramp()))
        assertSame(DepthFixtureAdapter.Decoded.UnsupportedShape, a.decode(p, 1, 224, 126, ramp()))
        assertSame(DepthFixtureAdapter.Decoded.UnsupportedShape, a.decode(p, 1, 126, 224, FloatArray(1)))
    }
    @Test fun replayPassesOnlyValidRelativeOutputToTerrain() {
        var called = 0
        val replay = DepthFixtureReplay(20, TerrainFixtureAdapter { d, _ ->
            called++; assertTrue(d[0, 95] > d[0, 0]); FixtureAssessment.Uncertain
        })
        val p = prepared(); val c = VisionCapture(0, 0, 1)
        val good = replay.submit(c, 1, 1, emptyList(), p, 1, 126, 224, ramp())
        assertEquals(ClockOutcome.ACCEPTED, good.clock); assertTrue(good.depth is DepthFixtureAdapter.Decoded.Relative)
        assertEquals(TerrainStatus.UNCERTAIN, good.terrain!!.status); assertEquals(1, called)
        val flat = replay.submit(VisionCapture(0, 1, 2), 2, 2, emptyList(), p, 1, 126, 224, FloatArray(126 * 224))
        assertSame(DepthFixtureAdapter.Decoded.Flat, flat.depth); assertEquals(TerrainStatus.UNAVAILABLE, flat.terrain!!.status)
        assertEquals(1, called)
        val bad = ramp(); bad[0] = Float.NaN
        val invalid = replay.submit(VisionCapture(0, 2, 3), 3, 3, emptyList(), p, 1, 126, 224, bad)
        assertSame(DepthFixtureAdapter.Decoded.InvalidValues, invalid.depth); assertEquals(TerrainStatus.UNAVAILABLE, invalid.terrain!!.status)
        assertEquals(1, called)
    }
    @Test fun staleInvalidResultAndRestartDoNotLeakDepth() {
        var called = 0; val replay = DepthFixtureReplay(5, TerrainFixtureAdapter { _, _ -> called++; FixtureAssessment.Uncertain })
        val p = prepared(); val stale = replay.submit(VisionCapture(0, 0, 1), 1, 7, emptyList(), p, 1, 126, 224, ramp())
        assertEquals(ClockOutcome.STALE, stale.clock); assertNull(stale.depth); assertEquals(0, called)
        replay.restart()
        val old = replay.submit(VisionCapture(0, 1, 1), 1, 99, emptyList(), p, 1, 126, 224, ramp())
        assertEquals(ClockOutcome.OLD_GENERATION, old.clock); assertNull(old.depth)
        val invalid = replay.submit(VisionCapture(1, 0, 1), 2, 1, emptyList(), p, 1, 126, 224, ramp())
        assertEquals(ClockOutcome.OUT_OF_ORDER, invalid.clock); assertNull(invalid.depth); assertEquals(0, called)
    }
    @Test fun missingAndShapeFailureDoNotInvokeTerrainAdapter() {
        var called = 0; val replay = DepthFixtureReplay(10, TerrainFixtureAdapter { _, _ -> called++; FixtureAssessment.Uncertain })
        assertEquals(ClockOutcome.ACCEPTED, replay.missing(0, 0))
        val p = prepared(); val result = replay.submit(VisionCapture(0, 0, 1), 1, 1, emptyList(), p, 2, 126, 224, ramp())
        assertSame(DepthFixtureAdapter.Decoded.UnsupportedShape, result.depth)
        assertEquals(TerrainStatus.UNAVAILABLE, result.terrain!!.status); assertEquals(0, called)
        replay.restart(); assertEquals(ClockOutcome.OLD_GENERATION, replay.missing(0, 99))
    }
}
