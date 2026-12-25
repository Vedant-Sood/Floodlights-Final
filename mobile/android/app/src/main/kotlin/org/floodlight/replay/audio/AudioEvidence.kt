package org.floodlight.replay.audio

/** Model-neutral fixture scores; no category or threshold asserts a real event. */
data class AudioScore(val label: String, val value: Double) {
    init { require(label.isNotBlank() && label.length <= 80 && value.isFinite() && value in 0.0..1.0) }
}

/** Start inclusive, end exclusive, in one monotonic millisecond clock domain. */
data class AudioWindow(val generation: Long, val sequence: Long, val startMs: Long, val endMs: Long)
enum class AudioStatus { MISSING, UNAVAILABLE, OBSERVED, STALE, INVALID }
enum class AudioOutcome { ACCEPTED, OLD_GENERATION, NO_MATCH, STALE, OUT_OF_ORDER, INVALID_CLOCK }
enum class Direction { UNKNOWN }
class AudioObservation internal constructor(
    val status: AudioStatus,
    scores: List<AudioScore> = emptyList(),
    val window: AudioWindow? = null,
    val resultMs: Long? = null,
) {
    val scores: List<AudioScore> = java.util.Collections.unmodifiableList(scores.toList())
    val endMs: Long? get() = window?.endMs
    /** Mono never supplies directional evidence. */
    val direction: Direction get() = Direction.UNKNOWN
}

/** Single-caller fixture replay; only one pending window and one result are retained. */
class AudioEvidenceReplay(private val maxAgeMs: Long) {
    init { require(maxAgeMs in 1..60_000) }
    var generation = 0L
        private set
    private var lastNow: Long? = null
    private var lastStart: Long? = null
    private var lastEnd: Long? = null
    private var lastSequence: Long? = null
    private var lastResult: Long? = null
    private var pending: AudioWindow? = null
    private var observation = AudioObservation(AudioStatus.MISSING)
    private var clockFailed = false

    fun restart() {
        check(generation < Long.MAX_VALUE)
        generation++
        lastNow = null; lastStart = null; lastEnd = null; lastSequence = null; lastResult = null
        pending = null; observation = AudioObservation(AudioStatus.MISSING); clockFailed = false
    }
    private fun advance(now: Long): Boolean {
        if (clockFailed || now < 0 || (lastNow != null && now < lastNow!!)) {
            clockFailed = true; pending = null; observation = AudioObservation(AudioStatus.INVALID)
            return false
        }
        lastNow = now
        if (observation.endMs != null && now - observation.endMs!! > maxAgeMs) {
            observation = AudioObservation(AudioStatus.STALE)
        }
        return true
    }
    private fun fresh(end: Long, now: Long) = now >= end && now - end <= maxAgeMs

    fun window(window: AudioWindow, nowMs: Long): AudioOutcome {
        if (window.generation != generation) return AudioOutcome.OLD_GENERATION
        if (!advance(nowMs)) return AudioOutcome.INVALID_CLOCK
        if (window.sequence < 0 || window.startMs < 0 || window.endMs <= window.startMs ||
            window.endMs > nowMs || window.endMs - window.startMs > 60_000 ||
            (lastSequence != null && window.sequence <= lastSequence!!) ||
            (lastStart != null && window.startMs <= lastStart!!) ||
            (lastEnd != null && window.endMs <= lastEnd!!)) {
            pending = null; observation = AudioObservation(AudioStatus.INVALID)
            return AudioOutcome.OUT_OF_ORDER
        }
        lastStart = window.startMs; lastEnd = window.endMs; lastSequence = window.sequence
        pending = null
        if (!fresh(window.endMs, nowMs)) { observation = AudioObservation(AudioStatus.STALE); return AudioOutcome.STALE }
        pending = window; observation = AudioObservation(AudioStatus.MISSING)
        return AudioOutcome.ACCEPTED
    }

    /** Empty scores are an observed empty score set, not proof of quiet or safety. */
    fun result(window: AudioWindow, resultMs: Long, nowMs: Long, scores: List<AudioScore>): AudioOutcome {
        if (window.generation != generation) return AudioOutcome.OLD_GENERATION
        require(scores.size <= 64 && scores.map { it.label }.toSet().size == scores.size)
        if (!advance(nowMs)) return AudioOutcome.INVALID_CLOCK
        if (pending != window) return AudioOutcome.NO_MATCH
        pending = null
        if (resultMs < window.endMs || resultMs > nowMs || (lastResult != null && resultMs <= lastResult!!)) {
            observation = AudioObservation(AudioStatus.INVALID); return AudioOutcome.OUT_OF_ORDER
        }
        lastResult = resultMs
        if (!fresh(window.endMs, nowMs)) { observation = AudioObservation(AudioStatus.STALE); return AudioOutcome.STALE }
        observation = AudioObservation(AudioStatus.OBSERVED, scores, window, resultMs)
        return AudioOutcome.ACCEPTED
    }

    fun missing(sourceGeneration: Long, nowMs: Long): AudioOutcome = setState(sourceGeneration, nowMs, AudioStatus.MISSING)
    fun unavailable(sourceGeneration: Long, nowMs: Long): AudioOutcome = setState(sourceGeneration, nowMs, AudioStatus.UNAVAILABLE)
    private fun setState(sourceGeneration: Long, nowMs: Long, status: AudioStatus): AudioOutcome {
        if (sourceGeneration != generation) return AudioOutcome.OLD_GENERATION
        if (!advance(nowMs)) return AudioOutcome.INVALID_CLOCK
        pending = null; observation = AudioObservation(status); return AudioOutcome.ACCEPTED
    }
    fun status(nowMs: Long): AudioObservation {
        if (!advance(nowMs)) return observation
        if (pending != null && !fresh(pending!!.endMs, nowMs)) {
            pending = null; observation = AudioObservation(AudioStatus.STALE)
        }
        return observation
    }
}

/** Independent fixture records: no co-occurrence association or severity escalation. */
data class VisualFixture(val label: String, val severity: Int) {
    init { require(label.isNotBlank() && label.length <= 80 && severity in 0..3) }
}
class IndependentEvidence(visual: List<VisualFixture>, val audio: AudioObservation) {
    init { require(visual.size <= 64) }
    val visual: List<VisualFixture> = java.util.Collections.unmodifiableList(visual.toList())
    // No model-neutral mechanism here establishes a shared source.
    val commonSourceKnown: Boolean get() = false
}
