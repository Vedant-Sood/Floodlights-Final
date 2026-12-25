package org.floodlight.replay.opencv

import java.io.InputStreamReader
import kotlin.math.abs
import kotlin.math.ln
import org.floodlight.replay.depth.DepthFixtureAdapter
import org.floodlight.replay.yolox.YoloXFixtureAdapter
import org.junit.Assert.*
import org.junit.Test

/** Compares actual Kotlin fixture primitives with supplied OpenCV 5.1.0 toy vectors. */
class OpenCvReferenceTest {
    private fun lines(name: String): List<List<String>> {
        val stream = requireNotNull(javaClass.classLoader!!.getResourceAsStream("opencv-reference/$name"))
        return InputStreamReader(stream, Charsets.UTF_8).use { it.readLines().map { line -> line.split(",") } }
    }
    @Test fun detectorLinearResizeReportsKnownOneLevelDifferences() {
        val input = ByteArray(3 * 2 * 3)
        for (f in lines("source.csv")) {
            val x = f[0].toInt(); val y = f[1].toInt()
            for (c in 0..2) input[(y * 3 + x) * 3 + c] = f[2 + c].toInt().toByte()
        }
        val prepared = YoloXFixtureAdapter.prepareFixture(3, 2, input, 8)
        assertEquals(8, prepared.width); assertEquals(5, prepared.height)
        var differences = 0; var maxDifference = 0
        for (f in lines("detector.csv")) {
            val x = f[0].toInt(); val y = f[1].toInt()
            for (c in 0..2) {
                val difference = abs(prepared.value(c, y, x).toInt() - f[2 + c].toInt())
                if (difference != 0) differences++
                maxDifference = maxOf(maxDifference, difference)
            }
        }
        assertEquals(19, differences); assertEquals(1, maxDifference)
        assertThrows(IllegalArgumentException::class.java) {
            YoloXFixtureAdapter.decode(FloatArray(3549 * 85), prepared, listOf(YoloXFixtureAdapter.ClassSpec(0, "fixture", 0f)))
        }
    }
    @Test fun actualDecoderMatchesToyPerClassNmsAndTieOrder() {
        val fixtures = lines("nms.csv")
        val tensor = FloatArray(3549 * 85)
        for (f in fixtures) {
            val i = f[0].toInt(); val x = f[1].toDouble(); val y = f[2].toDouble()
            val w = f[3].toDouble(); val h = f[4].toDouble(); val score = f[5].toFloat(); val cls = f[6].toInt()
            val base = i * 85
            tensor[base] = ((x + w / 2) / 8 - i).toFloat()
            tensor[base + 1] = ((y + h / 2) / 8).toFloat()
            tensor[base + 2] = ln(w / 8).toFloat(); tensor[base + 3] = ln(h / 8).toFloat()
            tensor[base + 4] = 1f; tensor[base + 5 + cls] = score
        }
        val prepared = YoloXFixtureAdapter.prepare(416, 416, ByteArray(416 * 416 * 3))
        val result = YoloXFixtureAdapter.decode(tensor, prepared,
            listOf(YoloXFixtureAdapter.ClassSpec(0, "zero", 0f), YoloXFixtureAdapter.ClassSpec(1, "one", 0f)))
        val expected = fixtures.filter { it[7].toInt() >= 0 }.sortedBy { it[7].toInt() }
        assertEquals(listOf(0, 4, 2, 3), expected.map { it[0].toInt() }); assertEquals(expected.size, result.size)
        for (i in expected.indices) {
            val f = expected[i]; val found = result[i]
            val x = f[1].toDouble(); val y = f[2].toDouble(); val w = f[3].toDouble(); val h = f[4].toDouble()
            assertEquals(f[6].toInt(), found.classId); assertEquals(x / 416, found.left, 1e-6)
            assertEquals(y / 416, found.top, 1e-6); assertEquals((x + w) / 416, found.right, 1e-6)
            assertEquals((y + h) / 416, found.bottom, 1e-6)
        }
    }
    @Test fun depthTargetAndRgbNormalizationOnSuppliedCubicPixels() {
        assertEquals(DepthFixtureAdapter.Size(224, 154), DepthFixtureAdapter.target(3, 2))
        assertEquals(DepthFixtureAdapter.Size(28, 224), DepthFixtureAdapter.target(5, 32))
        assertEquals(DepthFixtureAdapter.Size(56, 224), DepthFixtureAdapter.target(7, 32))
        assertSame(DepthFixtureAdapter.Preparation.UnsupportedResize, DepthFixtureAdapter.prepareUnresized(3, 2, ByteArray(18)))
        val data = ByteArray(224 * 154 * 3); val rows = lines("depth-norm.csv")
        for (f in rows) {
            val x = f[0].toInt(); val y = f[1].toInt(); val base = (y * 224 + x) * 3
            data[base] = f[4].toInt().toByte(); data[base + 1] = f[3].toInt().toByte(); data[base + 2] = f[2].toInt().toByte()
        }
        val p = (DepthFixtureAdapter.prepareResized(224, 154, 224, 154, data) as DepthFixtureAdapter.Preparation.Ready).input
        for (f in rows) for (c in 0..2) assertEquals(f[5 + c].toFloat(), p.value(c, f[1].toInt(), f[0].toInt()), 2e-6f)
    }
    @Test fun depthLinearPrimitiveMatchesSuppliedToyAndProductionSizePlanes() {
        val plane = floatArrayOf(0f, 1f, 2f, 3f, 4f, 5f)
        for ((name, size) in listOf("linear-small.csv" to (6 to 4), "linear-96x54.csv" to (96 to 54))) {
            val result = DepthFixtureAdapter.linearResizeFixture(plane, 3, 2, size.first, size.second)
            for (f in lines(name)) {
                val x = f[0].toInt(); val y = f[1].toInt()
                assertEquals(name, f[2].toFloat(), result[y * size.first + x], 2e-6f)
            }
        }
    }
}
