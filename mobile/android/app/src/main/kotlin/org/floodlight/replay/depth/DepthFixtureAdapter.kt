package org.floodlight.replay.depth

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import org.floodlight.replay.terrain.RelativeDepth
import org.floodlight.replay.terrain.RelativeNormalization
import org.floodlight.replay.terrain.normalizeRelativeFixture

/** Generated-fixture arithmetic only. No runtime, model or sensor. */
object DepthFixtureAdapter {
    private const val LONG_SIDE = 224
    private const val OUT_WIDTH = 96
    private const val OUT_HEIGHT = 54
    data class Size(val width: Int, val height: Int)
    class Prepared internal constructor(val size: Size, private val data: FloatArray) {
        fun value(channel: Int, y: Int, x: Int): Float {
            require(channel in 0..2 && y in 0 until size.height && x in 0 until size.width)
            return data[channel * size.width * size.height + y * size.width + x]
        }
        fun copyNchw(): FloatArray = data.copyOf()
    }
    sealed interface Preparation {
        data class Ready(val input: Prepared) : Preparation
        data object InvalidInput : Preparation
        data object UnsupportedResize : Preparation
    }
    sealed interface Decoded {
        data class Relative(val raw: RelativeDepth, val normalized: RelativeDepth) : Decoded
        data object Flat : Decoded
        data object InvalidValues : Decoded
        data object UnsupportedShape : Decoded
    }

    /** Mirrors Python round-to-even and the desktop long-side/multiple-of-14 rule. */
    fun target(width: Int, height: Int): Size? {
        if (width !in 1..4096 || height !in 1..4096 || width.toLong() * height > 4_194_304) return null
        val scale = LONG_SIDE.toDouble() / max(width, height)
        return Size(max(14, 14 * Math.rint(width * scale / 14).toInt()),
            max(14, 14 * Math.rint(height * scale / 14).toInt()))
    }

    /** Caller supplies generated BGR pixels already at target size; no bicubic resize is done. */
    fun prepareResized(originalWidth: Int, originalHeight: Int, resizedWidth: Int, resizedHeight: Int,
                       bgr: ByteArray): Preparation {
        val target = target(originalWidth, originalHeight) ?: return Preparation.InvalidInput
        if (resizedWidth != target.width || resizedHeight != target.height) return Preparation.UnsupportedResize
        if (bgr.size.toLong() != target.width.toLong() * target.height * 3) return Preparation.InvalidInput
        val plane = target.width * target.height
        val data = FloatArray(3 * plane)
        val mean = floatArrayOf(0.485f, 0.456f, 0.406f)
        val std = floatArrayOf(0.229f, 0.224f, 0.225f)
        for (i in 0 until plane) for (channel in 0..2) {
            val rgb = bgr[3 * i + (2 - channel)].toInt() and 255
            data[channel * plane + i] = (rgb / 255f - mean[channel]) / std[channel]
        }
        return Preparation.Ready(Prepared(target, data))
    }

    /** Explicitly refuses to pretend unresized inputs have undergone desktop bicubic resizing. */
    fun prepareUnresized(width: Int, height: Int, bgr: ByteArray): Preparation {
        val target = target(width, height) ?: return Preparation.InvalidInput
        if (target.width != width || target.height != height) return Preparation.UnsupportedResize
        return prepareResized(width, height, width, height, bgr)
    }

    /** Explicit opt-in approximation for generated fixtures; not an OpenCV parity or runtime claim. */
    fun prepareBicubicFixture(width: Int, height: Int, bgr: ByteArray): Preparation {
        val size = target(width, height) ?: return Preparation.InvalidInput
        if (bgr.size.toLong() != width.toLong() * height * 3) return Preparation.InvalidInput
        val resized = bicubicResizeFixture(width, height, bgr, size.width, size.height)
        return prepareResized(width, height, size.width, size.height, resized)
    }

    /** Pixel-center 4x4 cubic convolution (a=-0.75), replicated edges, half-up rounding and uint8 saturation. */
    internal fun bicubicResizeFixture(width: Int, height: Int, bgr: ByteArray, outWidth: Int, outHeight: Int): ByteArray {
        require(width in 1..4096 && height in 1..4096 && width.toLong() * height <= 4_194_304)
        require(outWidth in 1..224 && outHeight in 1..224 && bgr.size.toLong() == width.toLong() * height * 3)
        fun weight(distance: Double): Double {
            val x = abs(distance); val a = -0.75
            return when {
                x <= 1.0 -> (a + 2) * x * x * x - (a + 3) * x * x + 1
                x < 2.0 -> a * x * x * x - 5 * a * x * x + 8 * a * x - 4 * a
                else -> 0.0
            }
        }
        val output = ByteArray(outWidth * outHeight * 3)
        for (y in 0 until outHeight) {
            val sy = (y + 0.5) * height / outHeight - 0.5; val iy = floor(sy).toInt()
            for (x in 0 until outWidth) {
                val sx = (x + 0.5) * width / outWidth - 0.5; val ix = floor(sx).toInt()
                for (channel in 0..2) {
                    var value = 0.0
                    for (dy in -1..2) for (dx in -1..2) {
                        val py = (iy + dy).coerceIn(0, height - 1)
                        val px = (ix + dx).coerceIn(0, width - 1)
                        val sample = bgr[(py * width + px) * 3 + channel].toInt() and 255
                        value += sample * weight(sy - (iy + dy)) * weight(sx - (ix + dx))
                    }
                    output[(y * outWidth + x) * 3 + channel] = floor(value + 0.5).coerceIn(0.0, 255.0).toInt().toByte()
                }
            }
        }
        return output
    }

    /** Supplied [1,height,width] fixture output, followed by pixel-center linear resize to 96×54.
     * Relative values are uncalibrated, non-metric and not comparable between frames. */
    fun decode(prepared: Prepared, batch: Int, rows: Int, columns: Int, output: FloatArray): Decoded {
        if (batch != 1 || rows != prepared.size.height || columns != prepared.size.width ||
            output.size.toLong() != rows.toLong() * columns) return Decoded.UnsupportedShape
        if (!output.all { it.isFinite() }) return Decoded.InvalidValues
        val resized = linearResizeFixture(output, columns, rows, OUT_WIDTH, OUT_HEIGHT)
        if (!resized.all { it.isFinite() }) return Decoded.InvalidValues
        val raw = RelativeDepth(OUT_HEIGHT, OUT_WIDTH, resized)
        return when (val normalized = normalizeRelativeFixture(raw)) {
            RelativeNormalization.Flat -> Decoded.Flat
            is RelativeNormalization.Ready -> Decoded.Relative(raw, normalized.depth)
        }
    }

    /** Shared fixture interpolation primitive; no OpenCV implementation is invoked. */
    internal fun linearResizeFixture(output: FloatArray, columns: Int, rows: Int, outWidth: Int, outHeight: Int): FloatArray {
        require(columns in 1..224 && rows in 1..224 && outWidth in 1..224 && outHeight in 1..224)
        require(output.size == rows * columns && output.all { it.isFinite() })
        val resized = FloatArray(outWidth * outHeight)
        for (y in 0 until outHeight) {
            val sy = (y + 0.5) * rows / outHeight - 0.5
            val yFloor = floor(sy).toInt(); val y0 = yFloor.coerceIn(0, rows - 1); val y1 = (yFloor + 1).coerceIn(0, rows - 1)
            val fy = sy - yFloor
            for (x in 0 until outWidth) {
                val sx = (x + 0.5) * columns / outWidth - 0.5
                val xFloor = floor(sx).toInt(); val x0 = xFloor.coerceIn(0, columns - 1); val x1 = (xFloor + 1).coerceIn(0, columns - 1)
                val fx = sx - xFloor
                val top = output[y0 * columns + x0].toDouble() * (1 - fx) + output[y0 * columns + x1].toDouble() * fx
                val bottom = output[y1 * columns + x0].toDouble() * (1 - fx) + output[y1 * columns + x1].toDouble() * fx
                resized[y * outWidth + x] = (top * (1 - fy) + bottom * fy).toFloat()
            }
        }
        return resized
    }
}
