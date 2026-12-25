package org.floodlight.replay.opencv

import java.io.InputStreamReader
import kotlin.math.abs
import org.floodlight.replay.depth.*
import org.floodlight.replay.terrain.*
import org.floodlight.replay.vision.*
import org.junit.Assert.*
import org.junit.Test

class DepthBicubicFixtureTest {
    private fun lines(name: String): List<List<String>> {
        val stream = requireNotNull(javaClass.classLoader!!.getResourceAsStream("opencv-reference/$name"))
        return InputStreamReader(stream, Charsets.UTF_8).use { it.readLines().map { line -> line.split(",") } }
    }
    private fun source(): ByteArray {
        val input = ByteArray(3 * 2 * 3)
        for (f in lines("source.csv")) {
            val x = f[0].toInt(); val y = f[1].toInt()
            for (c in 0..2) input[(y * 3 + x) * 3 + c] = f[2 + c].toInt().toByte()
        }
        return input
    }
    @Test fun suppliedOpenCvToyBicubicHasBoundedOneLevelDifferences() {
        val output = DepthFixtureAdapter.bicubicResizeFixture(3, 2, source(), 28, 14)
        var different = 0; var largest = 0
        val mean = floatArrayOf(0.485f, 0.456f, 0.406f); val std = floatArrayOf(0.229f, 0.224f, 0.225f)
        for (f in lines("depth-norm.csv")) {
            val x = f[0].toInt(); val y = f[1].toInt()
            for (rgb in 0..2) {
                val value = output[(y * 28 + x) * 3 + (2 - rgb)].toInt() and 255
                val expected = f[2 + rgb].toInt(); val diff = abs(value - expected)
                if (diff != 0) different++
                largest = maxOf(largest, diff)
                assertEquals(f[5 + rgb].toFloat(), (value / 255f - mean[rgb]) / std[rgb], 0.018f)
            }
        }
        println("OpenCV 5.1 toy bicubic: $different of 1176 BGR values differ; maximum $largest")
        assertEquals(31, different); assertEquals(1, largest)
    }
    @Test fun identityConstantsAndSaturationAreBounded() {
        val input = source()
        assertArrayEquals(input, DepthFixtureAdapter.bicubicResizeFixture(3, 2, input, 3, 2))
        for (constant in listOf(0, 1, 114, 255)) {
            val out = DepthFixtureAdapter.bicubicResizeFixture(1, 1, ByteArray(3) { constant.toByte() }, 17, 9)
            assertTrue(out.all { (it.toInt() and 255) == constant })
        }
        val highContrast = byteArrayOf(0, 0, 0, 255.toByte(), 255.toByte(), 255.toByte())
        val out = DepthFixtureAdapter.bicubicResizeFixture(2, 1, highContrast, 32, 1)
        assertEquals(0, out.first().toInt() and 255); assertEquals(255, out.last().toInt() and 255)
        assertThrows(IllegalArgumentException::class.java) { DepthFixtureAdapter.bicubicResizeFixture(2, 1, highContrast, 225, 1) }
        assertThrows(IllegalArgumentException::class.java) { DepthFixtureAdapter.bicubicResizeFixture(2, 1, ByteArray(1), 2, 1) }
    }
    @Test fun explicitBicubicFixturePreparationCanFeedFakeTerrainReplay() {
        assertSame(DepthFixtureAdapter.Preparation.UnsupportedResize, DepthFixtureAdapter.prepareUnresized(3, 2, source()))
        assertSame(DepthFixtureAdapter.Preparation.InvalidInput, DepthFixtureAdapter.prepareBicubicFixture(3, 2, ByteArray(1)))
        val ready = DepthFixtureAdapter.prepareBicubicFixture(3, 2, source()) as DepthFixtureAdapter.Preparation.Ready
        assertEquals(DepthFixtureAdapter.Size(224, 154), ready.input.size)
        var calls = 0
        val replay = DepthFixtureReplay(10, TerrainFixtureAdapter { _, _ -> calls++; FixtureAssessment.Uncertain })
        val output = FloatArray(224 * 154) { (it % 224) / 223f }
        val result = replay.submit(VisionCapture(0, 0, 0), 0, 0, emptyList(), ready.input, 1, 154, 224, output)
        assertEquals(ClockOutcome.ACCEPTED, result.clock); assertTrue(result.depth is DepthFixtureAdapter.Decoded.Relative)
        assertEquals(TerrainStatus.UNCERTAIN, result.terrain!!.status); assertEquals(1, calls)
    }
}
