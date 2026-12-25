package org.floodlight.replay.yolox

import java.io.File
import kotlin.math.ln
import org.junit.Assert.*
import org.junit.Test

class YoloXFixtureAdapterTest {
    private val a = YoloXFixtureAdapter
    private val car = YoloXFixtureAdapter.ClassSpec(2, "car", 0.4f)
    private fun image(w: Int, h: Int, pixel: ByteArray = byteArrayOf(12, 45, 197.toByte())) =
        ByteArray(w * h * 3) { pixel[it % 3] }
    private fun row(tensor: FloatArray, index: Int, cx: Float, cy: Float, w: Float, h: Float, obj: Float, classId: Int, score: Float) {
        val p = index * a.FEATURES
        tensor[p] = cx; tensor[p + 1] = cy; tensor[p + 2] = w; tensor[p + 3] = h
        tensor[p + 4] = obj; tensor[p + 5 + classId] = score
    }
    @Test fun bgrNchwAndTopLeftPad() {
        val p = a.prepare(200, 100, image(200, 100))
        assertEquals(416, p.width); assertEquals(208, p.height)
        assertEquals(12f, p.value(0, 5, 5), 0f); assertEquals(45f, p.value(1, 5, 5), 0f)
        assertEquals(197f, p.value(2, 5, 5), 0f); assertEquals(114f, p.value(2, 400, 5), 0f)
        val copied = p.copyNchw(); copied[0] = 0f; assertEquals(12f, p.value(0, 0, 0), 0f)
    }
    @Test fun identityResizePreservesEveryGeneratedBgrByte() {
        val input = ByteArray(416 * 416 * 3) { ((it * 31 + 17) and 255).toByte() }
        val p = a.prepare(416, 416, input)
        for (y in 0 until 416) for (x in 0 until 416) for (c in 0..2)
            assertEquals((input[(y * 416 + x) * 3 + c].toInt() and 255).toFloat(), p.value(c, y, x), 0f)
    }
    @Test fun generatedDesktopFormulaFixturesCoverAllStrides() {
        val file = File(System.getProperty("fixtureDir"), "yolox-geometry.csv")
        for (line in file.readLines().filter { it.isNotBlank() && !it.startsWith("#") }) {
            val f = line.split(","); val index = f[0].toInt(); val w = f[1].toInt(); val h = f[2].toInt()
            val output = FloatArray(a.ROWS * a.FEATURES)
            row(output, index, 0f, 0f, f[3].toFloat(), f[4].toFloat(), 0.9f, 2, 0.9f)
            val detected = a.decode(output, a.prepare(w, h, image(w, h)), listOf(car)).single()
            val actual = listOf(detected.left, detected.top, detected.right, detected.bottom)
            for (i in 0..3) assertEquals(line, f[i + 5].toDouble(), actual[i], 1e-6)
            assertEquals(0.81f, detected.score, 1e-6f)
        }
    }
    @Test fun finiteThresholdAndPerClassNms() {
        val tensor = FloatArray(a.ROWS * a.FEATURES)
        val log = ln(4.0).toFloat()
        row(tensor, 10, 0f, 0f, log, log, 0.9f, 2, 0.9f)
        row(tensor, 11, -1f, 0f, log, log, 0.8f, 2, 0.9f)
        row(tensor, 12, -2f, 0f, log, log, 0.9f, 0, 0.8f)
        val person = YoloXFixtureAdapter.ClassSpec(0, "person", 0.4f)
        val result = a.decode(tensor, a.prepare(416, 416, image(416, 416)), listOf(car, person))
        assertEquals(listOf("person", "car"), result.map { it.label })
        assertTrue(result.all { it.left < it.right && it.top < it.bottom })
        tensor[10 * a.FEATURES + 7] = 0.1f
        assertEquals(2, a.decode(tensor, a.prepare(416, 416, image(416, 416)), listOf(car, person)).size)
    }
    @Test fun rejectsMalformedOrNonfiniteInputs() {
        assertThrows(IllegalArgumentException::class.java) { a.prepare(0, 10, ByteArray(0)) }
        assertThrows(IllegalArgumentException::class.java) { a.prepare(2, 2, ByteArray(3)) }
        val p = a.prepare(1, 1, image(1, 1))
        assertThrows(IllegalArgumentException::class.java) { a.decode(FloatArray(1), p, listOf(car)) }
        val tensor = FloatArray(a.ROWS * a.FEATURES); tensor[tensor.lastIndex] = Float.NaN
        assertThrows(IllegalArgumentException::class.java) { a.decode(tensor, p, listOf(car)) }
        assertThrows(IllegalArgumentException::class.java) { a.decode(FloatArray(a.ROWS * a.FEATURES), p, listOf(car, car)) }
        assertThrows(IllegalArgumentException::class.java) { YoloXFixtureAdapter.ClassSpec(80, "x", 0.5f) }
    }
    @Test fun extremeExponentClampingAndDegenerateClipping() {
        val tensor = FloatArray(a.ROWS * a.FEATURES)
        row(tensor, 100, 0f, 0f, 100f, 100f, 1f, 2, 1f)
        row(tensor, 101, 1e20f, 1e20f, -100f, -100f, 1f, 2, 1f)
        val result = a.decode(tensor, a.prepare(1, 1, image(1, 1)), listOf(car))
        assertEquals(1, result.size); assertEquals(0.0, result[0].left, 0.0); assertEquals(1.0, result[0].right, 0.0)
    }
    @Test fun bilinearCornersAndMidpointFixture() {
        val input = byteArrayOf(0, 0, 0, 100, 100, 100, 100, 100, 100, 200.toByte(), 200.toByte(), 200.toByte())
        val p = a.prepare(2, 2, input)
        assertEquals(0f, p.value(0, 0, 0), 0f); assertEquals(200f, p.value(0, 415, 415), 0f)
        assertEquals(100f, p.value(0, 208, 208), 1f)
    }
}
