package org.floodlight.replay.yamnet

import org.floodlight.replay.audio.AudioScore
import org.floodlight.replay.audio.AudioWindow
import org.floodlight.replay.audio.Direction

/** Fixture-only 16 kHz mono waveform windows; no resampling, microphone or model execution. */
enum class WindowStatus { READY, MISSING, OLD_GENERATION, UNSUPPORTED_RATE, UNSUPPORTED_CHANNELS, INVALID, DISCONTINUITY, OVERFLOW }
class FixturePcmWindow internal constructor(val window: AudioWindow, private val samples: FloatArray) {
    fun copySamples(): FloatArray = samples.copyOf()
    val direction: Direction get() = Direction.UNKNOWN
}
data class WindowBatch(val status: WindowStatus, val windows: List<FixturePcmWindow> = emptyList())

/** Single-caller contiguous generated PCM. Lost/invalid data latches until restart. */
class FixturePcmStream(private var baseMs: Long = 0) {
    companion object { const val RATE = 16_000; const val WINDOW = 15_360; const val HOP = 7_680; const val MAX_CHUNK = 30_720 }
    init { require(baseMs >= 0) }
    var generation = 0L
        private set
    private val pending = FloatArray(WINDOW)
    private var count = 0
    private var total = 0L
    private var offset = 0L
    private var sequence = 0L
    private var failure: WindowStatus? = null

    fun restart(newBaseMs: Long = 0) {
        require(newBaseMs >= 0); check(generation < Long.MAX_VALUE)
        generation++; baseMs = newBaseMs; count = 0; total = 0; offset = 0; sequence = 0; failure = null
        pending.fill(0f)
    }
    private fun fail(status: WindowStatus): WindowBatch {
        failure = status; count = 0; pending.fill(0f)
        return WindowBatch(status)
    }
    fun append(sourceGeneration: Long, startSample: Long, rate: Int, channels: Int, samples: FloatArray?): WindowBatch {
        if (sourceGeneration != generation) return WindowBatch(WindowStatus.OLD_GENERATION)
        failure?.let { return WindowBatch(it) }
        if (samples == null) return fail(WindowStatus.MISSING)
        if (rate != RATE) return fail(WindowStatus.UNSUPPORTED_RATE)
        if (channels != 1) return fail(WindowStatus.UNSUPPORTED_CHANNELS)
        if (startSample != total) return fail(WindowStatus.DISCONTINUITY)
        if (samples.size > MAX_CHUNK || samples.any { !it.isFinite() || it < -1f || it > 1f }) return fail(WindowStatus.INVALID)
        if (total > Long.MAX_VALUE - samples.size) return fail(WindowStatus.OVERFLOW)
        val windows = if (count + samples.size < WINDOW) 0 else 1 + (count + samples.size - WINDOW) / HOP
        if (windows > 0) {
            val advance = WINDOW.toLong() + (windows - 1L) * HOP
            if (offset > Long.MAX_VALUE - advance || sequence > Long.MAX_VALUE - windows) return fail(WindowStatus.OVERFLOW)
            val lastEndMs = (offset + advance) / 16
            if (baseMs > Long.MAX_VALUE - lastEndMs) return fail(WindowStatus.OVERFLOW)
        }
        val result = mutableListOf<FixturePcmWindow>()
        for (value in samples) {
            pending[count++] = value
            if (count == WINDOW) {
                val startMs = baseMs + offset / 16
                val endMs = baseMs + (offset + WINDOW) / 16
                result.add(FixturePcmWindow(AudioWindow(generation, sequence++, startMs, endMs), pending.copyOf()))
                System.arraycopy(pending, HOP, pending, 0, HOP)
                count = HOP; offset += HOP
            }
        }
        total += samples.size
        return WindowBatch(WindowStatus.READY, java.util.Collections.unmodifiableList(result))
    }
}

/** Model-independent fixture mapping, preserving the supplied label order. */
object YamNetFixtureScores {
    const val CLASSES = 521
    const val MAX_ROWS = 32
    data class Label(val index: Int, val name: String) {
        init { require(index in 0 until CLASSES && name.isNotBlank() && name.length <= 80) }
    }
    sealed interface Result {
        data class Ready(val scores: List<AudioScore>) : Result
        data object UnsupportedShape : Result
        data object InvalidValues : Result
    }
    /** Supplied row-major [rows,521] fixture scores; strict [0,1] is stronger than desktop's finite-only check. */
    fun decode(rows: Int, columns: Int, values: FloatArray, labels: List<Label>): Result {
        require(labels.isNotEmpty() && labels.size <= 64 && labels.map { it.index }.toSet().size == labels.size &&
            labels.map { it.name }.toSet().size == labels.size)
        if (rows !in 1..MAX_ROWS || columns != CLASSES || values.size.toLong() != rows.toLong() * columns) return Result.UnsupportedShape
        if (values.any { !it.isFinite() || it < 0f || it > 1f }) return Result.InvalidValues
        val scores = labels.map { label ->
            var best = values[label.index]
            for (row in 1 until rows) best = maxOf(best, values[row * CLASSES + label.index])
            AudioScore(label.name, best.toDouble())
        }
        return Result.Ready(java.util.Collections.unmodifiableList(scores))
    }
}
