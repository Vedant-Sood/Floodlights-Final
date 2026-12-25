package org.floodlight.replay.reference

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import kotlin.math.abs
import org.floodlight.replay.depth.DepthFixtureAdapter as Depth
import org.floodlight.replay.yolox.YoloXFixtureAdapter as Yolo
import org.junit.Assert.*
import org.junit.Test

/** Reports exact comparison evidence, not an acceptance tolerance or a production parity test. */
class OpenCvMultisizeAuditTest {
    private fun fields() = javaClass.classLoader!!.getResourceAsStream("opencv-multisize/cases.tsv")!!
        .bufferedReader().readLines().filter { it.isNotBlank() }.map { it.split('\t') }
    private fun ints(s: String) = s.split(',').map { it.toInt() }
    private fun floats(s: String) = s.split(',').map { it.toFloat() }
    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b)
        .joinToString("") { "%02x".format(it.toInt() and 255) }
    private fun save(name: String, bytes: ByteArray) {
        System.getenv("FLOODLIGHT_AUDIT_DIR")?.let { File(it).apply { mkdirs() }.resolve(name).writeBytes(bytes) }
    }
    private fun f32(values: FloatArray): ByteArray {
        val b = ByteBuffer.allocate(values.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        values.forEach { b.putFloat(it) }; return b.array()
    }
    private fun hash(label: String, actual: ByteArray, expected: String) {
        val h = sha(actual)
        println("  $label hash_equal=${h == expected} actual=$h expected=$expected")
    }
    private fun intDiff(label: String, samples: String, pixel: (Int, Int, Int) -> Int) {
        var count = 0; var different = 0; val histogram = sortedMapOf<Int, Int>()
        for (sample in samples.split(';')) {
            val f = ints(sample); val y = f[0]; val x = f[1]
            for (c in 0..2) {
                val actual = pixel(y, x, c); assertTrue(actual in 0..255)
                val delta = actual - f[c + 2]; count++
                if (delta != 0) different++
                histogram[delta] = (histogram[delta] ?: 0) + 1
            }
        }
        println("  $label sampled_different=$different/$count signed_delta_histogram=$histogram")
    }
    private fun floatDiff(label: String, samples: String, value: (Int, Int, Int) -> Float) {
        var count = 0; var exact = 0; var maxAbs = 0.0; var maxRel = 0.0; var zero = 0
        for (sample in samples.split(';')) {
            val f = floats(sample); val y = f[0].toInt(); val x = f[1].toInt()
            for (c in 0 until f.size - 2) {
                val ref = f[c + 2]; val actual = value(y, x, c)
                assertTrue(actual.isFinite()); assertTrue(ref.isFinite()); count++
                if (actual.toRawBits() == ref.toRawBits()) exact++
                val delta = abs(actual.toDouble() - ref.toDouble()); maxAbs = maxOf(maxAbs, delta)
                if (ref == 0f) zero++ else maxRel = maxOf(maxRel, delta / abs(ref.toDouble()))
            }
        }
        println("  $label sampled_bit_equal=$exact/$count max_abs=$maxAbs max_relative_nonzero=$maxRel zero_ref_count=$zero")
    }
    @Test fun compareSixProductionSizeSyntheticReferences() {
        val cases = fields(); assertEquals(6, cases.size)
        for ((index, f) in cases.withIndex()) {
            val (w, h) = ints(f[0]); val source = ints(f[1]).map { it.toByte() }.toByteArray()
            assertEquals(w * h * 3, source.size)
            println("CASE $index input=${w}x$h")
            val detector = Yolo.prepare(w, h, source); val dt = ints(f[2])
            assertEquals(dt[0], detector.width); assertEquals(dt[1], detector.height)
            val det = ByteArray(416 * 416 * 3) { i -> detector.value(i % 3, i / 3 / 416, i / 3 % 416).toInt().toByte() }
            hash("detector_bgr_u8_hwc", det, f[3]); save("$index-detector-bgr-u8-hwc.bin", det)
            val dp: (Int, Int, Int) -> Int = { y, x, c -> det[(y * 416 + x) * 3 + c].toInt() and 255 }
            intDiff("detector_canvas", f[4], dp); intDiff("detector_resized_edge", f[5], dp)
            val t = ints(f[6]); assertEquals(Depth.Size(t[0], t[1]), Depth.target(w, h))
            val bgr = Depth.bicubicResizeFixture(w, h, source, t[0], t[1])
            val rgb = ByteArray(bgr.size) { i -> bgr[i / 3 * 3 + 2 - i % 3] }
            hash("depth_rgb_u8_hwc", rgb, f[7]); save("$index-depth-rgb-u8-hwc.bin", rgb)
            intDiff("depth_rgb", f[8]) { y, x, c -> rgb[(y * t[0] + x) * 3 + c].toInt() and 255 }
            val p = (Depth.prepareResized(w, h, t[0], t[1], bgr) as Depth.Preparation.Ready).input
            val norm = FloatArray(t[0] * t[1] * 3) { i -> p.value(i % 3, i / 3 / t[0], i / 3 % t[0]) }
            val normBytes = f32(norm); hash("depth_normalized_f32le_hwc", normBytes, f[9]); save("$index-depth-normalized-f32le-hwc.bin", normBytes)
            floatDiff("depth_normalized", f[10]) { y, x, c -> norm[(y * t[0] + x) * 3 + c] }
            val plane = floats(f[11]).toFloatArray(); assertEquals(w * h, plane.size)
            val out = Depth.linearResizeFixture(plane, w, h, 96, 54)
            val outBytes = f32(out); hash("depth_output_f32le", outBytes, f[12]); save("$index-depth-output-f32le.bin", outBytes)
            floatDiff("depth_output", f[13]) { y, x, _ -> out[y * 96 + x] }
        }
    }
}
