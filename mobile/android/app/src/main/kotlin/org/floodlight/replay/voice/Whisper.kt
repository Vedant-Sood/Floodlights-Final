package org.floodlight.replay.voice

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Whisper base.en on up to six seconds of 16 kHz sound. Port of floodlight/models/adapters/commands.py. */
object Whisper {
    const val RATE = 16000
    const val LONGEST = 6 * RATE
    const val BANDS = 80
    const val FRAMES = 3000
    private const val WINDOW = 400
    private const val HOP = 160
    private const val BINS = 201

    private val filters: Array<DoubleArray> by lazy {
        val step = ln(6.4) / 27
        val hz = DoubleArray(BANDS + 2) { i ->
            val mel = i * (15 + ln(8.0) / step) / (BANDS + 1)
            if (mel < 15) mel * 1000 / 15 else 1000 * exp((mel - 15) * step)
        }
        Array(BANDS) { b ->
            DoubleArray(BINS) { k ->
                val up = (k * 40.0 - hz[b]) / (hz[b + 1] - hz[b]); val down = (hz[b + 2] - k * 40.0) / (hz[b + 2] - hz[b + 1])
                max(0.0, min(up, down)) * 2 / (hz[b + 2] - hz[b])
            }
        }
    }
    private val window = DoubleArray(WINDOW) { 0.5 - 0.5 * cos(2 * PI * it / WINDOW) }
    private val cosines = DoubleArray(WINDOW) { cos(2 * PI * it / WINDOW) }
    private val sines = DoubleArray(WINDOW) { sin(2 * PI * it / WINDOW) }

    /** Row by row: 80 bands of 3000 frames. */
    fun logMel(pcm: FloatArray): FloatArray {
        require(pcm.size in 1600..LONGEST)
        val used = (pcm.size + 199) / HOP + 1
        val log = FloatArray(BANDS * FRAMES) { -10f }
        val part = DoubleArray(WINDOW); val power = DoubleArray(BINS)
        for (frame in 0 until used) {
            for (i in 0 until WINDOW) {
                // Mirrored before the start and silent after the end.
                val at = kotlin.math.abs(frame * HOP + i - 200)
                part[i] = if (at < pcm.size) pcm[at] * window[i] else 0.0
            }
            for (k in 0 until BINS) {
                var real = 0.0; var imaginary = 0.0; var turn = 0
                for (i in 0 until WINDOW) { real += part[i] * cosines[turn]; imaginary += part[i] * sines[turn]; turn += k; if (turn >= WINDOW) turn -= WINDOW }
                power[k] = real * real + imaginary * imaginary
            }
            for (b in 0 until BANDS) {
                var sum = 0.0; val filter = filters[b]
                for (k in 0 until BINS) sum += filter[k] * power[k]
                log[b * FRAMES + frame] = log10(max(sum, 1e-10)).toFloat()
            }
        }
        val floor = log.max() - 8
        for (i in log.indices) log[i] = (max(log[i], floor) + 4) / 4
        return log
    }

    private const val START = 50257L; private const val PLAIN = 50362L
    private const val NOTHING = 50361; private const val END = 50256; private const val SPACE = 220

    /** Picks the likeliest word pieces. [next] scores the piece after the given ones. */
    fun words(vocabulary: Array<ByteArray?>, next: (LongArray) -> FloatArray): String {
        var tokens = longArrayOf(START, PLAIN)
        repeat(24) { turn ->
            val scores = next(tokens)
            if (turn == 0) {
                if (scores.indices.maxByOrNull { scores[it] } == NOTHING) return ""
                scores[SPACE] = Float.NEGATIVE_INFINITY
            }
            var best = 0
            for (i in 1..END) if (scores[i] > scores[best]) best = i
            if (best == END) return tokens.drop(2).map { vocabulary[it.toInt()] ?: ByteArray(0) }
                .fold(ByteArray(0)) { all, part -> all + part }.toString(Charsets.UTF_8).trim()
            tokens += best.toLong()
        }
        return ""
    }

    /** GPT-2 word pieces store bytes as printable characters. */
    fun vocabulary(entries: Iterable<Pair<String, Int>>): Array<ByteArray?> {
        val direct = (33..126) + (161..172) + (174..255)
        val bytes = HashMap<Char, Byte>()
        for (b in direct) bytes[b.toChar()] = b.toByte()
        ((0..255) - direct.toSet()).forEachIndexed { i, b -> bytes[(256 + i).toChar()] = b.toByte() }
        val out = arrayOfNulls<ByteArray>(END)
        for ((word, id) in entries) if (id < END) {
            require(id >= 0) { "unexpected word number" }
            out[id] = ByteArray(word.length) { requireNotNull(bytes[word[it]]) { "unexpected word piece" } }
        }
        return out
    }
}

/** Collects one spoken command and notices when it has ended. */
class Utterance {
    enum class State { WAITING, SPEAKING, DONE, SILENT }
    private val sound = FloatArray(Whisper.LONGEST)
    private val levels = mutableListOf<Double>()
    private var size = 0
    private var levelled = 0

    fun add(samples: ShortArray, count: Int): State {
        for (i in 0 until min(count, sound.size - size)) sound[size++] = samples[i] / 32768f
        while (size - levelled >= BLOCK) {
            var mean = 0.0; for (i in levelled until levelled + BLOCK) mean += sound[i]
            mean /= BLOCK
            var sum = 0.0; for (i in levelled until levelled + BLOCK) sum += (sound[i] - mean) * (sound[i] - mean)
            levels.add(kotlin.math.sqrt(sum / BLOCK)); levelled += BLOCK
        }
        if (levels.isEmpty()) return State.WAITING
        // The quietest moment shows the background, even when it comes after the words.
        val limit = max(0.006, 2.5 * levels.min())
        val spoken = levels.count { it > limit }
        if (spoken >= 2 && levels.takeLast(8).none { it > limit }) return State.DONE
        if (size >= sound.size) return if (levels.max() > 0.006) State.DONE else State.SILENT
        if (levels.size >= 45 && spoken < 2 && levels.max() < 0.02) return State.SILENT
        return if (spoken >= 2) State.SPEAKING else State.WAITING
    }
    fun pcm(): FloatArray = sound.copyOf(max(size, 1600))
    fun clear() { sound.fill(0f); size = 0; levelled = 0; levels.clear() }

    private companion object { const val BLOCK = 1600 }
}
