package org.floodlight.replay.audio.resample

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import org.floodlight.replay.audio.Direction

/** Generated mono PCM only; no Android capture or source-clock mapping. */
enum class ResampleStatus { READY, OLD_GENERATION, MISSING, UNSUPPORTED_RATE, UNSUPPORTED_CHANNELS, INVALID, DISCONTINUITY, OVERFLOW }
class ResampledBlock internal constructor(val generation: Long, val sourceRate: Int, val sourceStartSample: Long,
    val outputStartSample: Long, val startMs: Long, val endMs: Long, private val output: FloatArray) {
    fun copySamples(): FloatArray = output.copyOf()
    val direction: Direction get() = Direction.UNKNOWN
}
data class ResampleResult(val status: ResampleStatus, val block: ResampledBlock? = null)

/** 100 ms blocks. One generation owns one rate; invalid/lost samples latch until restart.
 * A windowed-sinc low-pass and linear interpolation follow the desktop mono equations.
 * Double accumulation differs from NumPy float32 convolution; production parity is unverified. */
class FixtureMonoResampler(private var baseMs: Long = 0) {
    init { require(baseMs >= 0) }
    var generation = 0L
        private set
    private var rate: Int? = null
    private var inputCount = 0L
    private var outputCount = 0L
    private var blocks = 0L
    private var history = FloatArray(0)
    private var kernel = FloatArray(0)
    private var failure: ResampleStatus? = null

    fun restart(newBaseMs: Long = 0) {
        require(newBaseMs >= 0); check(generation < Long.MAX_VALUE)
        generation++; baseMs = newBaseMs; rate = null; inputCount = 0; outputCount = 0; blocks = 0
        history.fill(0f); history = FloatArray(0); kernel = FloatArray(0); failure = null
    }
    private fun fail(status: ResampleStatus): ResampleResult {
        failure = status; history.fill(0f); return ResampleResult(status)
    }
    fun discontinuity(sourceGeneration: Long): ResampleResult {
        if (sourceGeneration != generation) return ResampleResult(ResampleStatus.OLD_GENERATION)
        failure?.let { return ResampleResult(it) }
        return fail(ResampleStatus.DISCONTINUITY)
    }
    fun append(sourceGeneration: Long, sourceStartSample: Long, sourceRate: Int, channels: Int, samples: FloatArray?): ResampleResult {
        if (sourceGeneration != generation) return ResampleResult(ResampleStatus.OLD_GENERATION)
        failure?.let { return ResampleResult(it) }
        if (samples == null) return fail(ResampleStatus.MISSING)
        if (sourceRate !in listOf(16_000, 44_100, 48_000)) return fail(ResampleStatus.UNSUPPORTED_RATE)
        if (channels != 1) return fail(ResampleStatus.UNSUPPORTED_CHANNELS)
        if (rate != null && rate != sourceRate) return fail(ResampleStatus.DISCONTINUITY)
        if (sourceStartSample != inputCount) return fail(ResampleStatus.DISCONTINUITY)
        val expected = sourceRate / 10
        if (samples.size != expected || samples.any { !it.isFinite() || it < -1f || it > 1f }) return fail(ResampleStatus.INVALID)
        if (inputCount > Long.MAX_VALUE - expected || outputCount > Long.MAX_VALUE - 1600 ||
            blocks > (Long.MAX_VALUE - 100) / 100) return fail(ResampleStatus.OVERFLOW)
        val elapsed = blocks * 100
        if (baseMs > Long.MAX_VALUE - elapsed - 100) return fail(ResampleStatus.OVERFLOW)
        if (rate == null) {
            rate = sourceRate
            if (sourceRate != 16_000) {
                val half = sourceRate / 500
                history = FloatArray(2 * half)
                val taps = DoubleArray(2 * half + 1) { index ->
                    val x = (index - half).toDouble() * 14_400.0 / sourceRate
                    val sinc = if (x == 0.0) 1.0 else sin(PI * x) / (PI * x)
                    sinc * (0.54 - 0.46 * cos(2 * PI * index / (2 * half)))
                }
                val sum = taps.sum()
                kernel = FloatArray(taps.size) { (taps[it] / sum).toFloat() }
            }
        }
        val output = if (sourceRate == 16_000) samples.copyOf() else {
            val data = FloatArray(history.size + samples.size)
            history.copyInto(data); samples.copyInto(data, history.size)
            val filtered = FloatArray(samples.size)
            for (i in filtered.indices) {
                var sum = 0.0
                for (j in kernel.indices) sum += data[i + j].toDouble() * kernel[kernel.lastIndex - j].toDouble()
                filtered[i] = sum.toFloat()
            }
            data.copyInto(history, 0, data.size - history.size, data.size)
            FloatArray(1600) { i ->
                val position = i.toDouble() * sourceRate / 16_000
                val low = floor(position).toInt(); val high = (low + 1).coerceAtMost(filtered.lastIndex)
                (filtered[low].toDouble() + (filtered[high].toDouble() - filtered[low].toDouble()) * (position - low)).toFloat()
            }
        }
        if (output.any { !it.isFinite() }) return fail(ResampleStatus.INVALID)
        val result = ResampledBlock(generation, sourceRate, inputCount, outputCount, baseMs + elapsed,
            baseMs + elapsed + 100, output)
        inputCount += expected; outputCount += 1600; blocks++
        return ResampleResult(ResampleStatus.READY, result)
    }
}
