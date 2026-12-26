package org.floodlight.replay.audio.events

import java.util.Locale
import org.floodlight.replay.audio.AudioWindow
import org.floodlight.replay.audio.Direction
import org.floodlight.replay.vision.ClockOutcome
import org.floodlight.replay.vision.Evidence
import org.floodlight.replay.vision.VisionCapture
import org.floodlight.replay.vision.VisionClock
import org.floodlight.replay.vision.VisionResult

/** Fixture categories are supplied directly; they do not classify audio or drive alerts. */
enum class FixtureAudioCategory { HORN, SIREN, ALARM, SHOUT, GLASS_BREAK, ENGINE_INTENSIFYING }
data class FixtureEventScore(val category: FixtureAudioCategory, val score: Double) {
    init { require(score.isFinite() && score in 0.0..1.0) }
}
/** Supplied synthetic label; the ASCII restriction makes case folding exact within this subset. */
data class FixtureLabelScore(val label: String, val score: Double)
sealed interface FixtureGrouping {
    data class Ready(val scores: List<FixtureEventScore>) : FixtureGrouping
    data object Missing : FixtureGrouping
    data object Invalid : FixtureGrouping
    data object UnsupportedText : FixtureGrouping
}

/** Desktop group order, substring rules and max aggregation, for bounded printable ASCII only. */
fun groupSyntheticLabels(labels: List<FixtureLabelScore>?): FixtureGrouping {
    if (labels == null) return FixtureGrouping.Missing
    if (labels.size > 521 || labels.any { it.label.isEmpty() || it.label.length > 80 || !it.score.isFinite() || it.score !in 0.0..1.0 }) return FixtureGrouping.Invalid
    if (labels.any { label -> label.label.any { it.code !in 32..126 } }) return FixtureGrouping.UnsupportedText
    val rules = listOf(
        FixtureAudioCategory.HORN to listOf("vehicle horn", "car alarm", "truck horn", "honk"),
        FixtureAudioCategory.SIREN to listOf("siren", "ambulance", "fire truck", "emergency vehicle"),
        FixtureAudioCategory.ALARM to listOf("alarm", "smoke detector", "buzzer"),
        FixtureAudioCategory.SHOUT to listOf("shout", "yell", "scream"),
        FixtureAudioCategory.GLASS_BREAK to listOf("glass", "shatter"),
        FixtureAudioCategory.ENGINE_INTENSIFYING to listOf("engine", "motor vehicle"),
    )
    val grouped = mutableMapOf<FixtureAudioCategory, Double>()
    for ((label, score) in labels) {
        val lower = label.lowercase(Locale.ROOT)
        val category = rules.firstOrNull { (_, patterns) -> patterns.any { it in lower } }?.first ?: continue
        grouped[category] = maxOf(score, grouped[category] ?: 0.0)
    }
    return FixtureGrouping.Ready(java.util.Collections.unmodifiableList(
        FixtureAudioCategory.entries.mapNotNull { category -> grouped[category]?.let { FixtureEventScore(category, it) } }))
}

enum class FixtureAudioSeverity { SIMULATED_WARNING, SIMULATED_CRITICAL }
data class FixtureAudioEvent(val category: FixtureAudioCategory, val score: Double, val endMs: Long,
                             val severity: FixtureAudioSeverity = FixtureAudioSeverity.SIMULATED_WARNING) {
    val direction: Direction get() = Direction.UNKNOWN
    val uncertain: Boolean get() = true
}
enum class PersistenceStatus { MISSING, UNAVAILABLE, OBSERVED, STALE, INVALID }
enum class LoudnessStatus { AVAILABLE, MISSING }
enum class PersistenceOutcome { ACCEPTED, OLD_GENERATION, STALE, INVALID_CLOCK, INVALID_INPUT }
class PersistenceSnapshot internal constructor(val status: PersistenceStatus, val endMs: Long?, events: List<FixtureAudioEvent>,
                                               val loudnessStatus: LoudnessStatus = LoudnessStatus.MISSING) {
    val events: List<FixtureAudioEvent> = java.util.Collections.unmodifiableList(events.toList())
}
data class PersistenceResult(val outcome: PersistenceOutcome, val snapshot: PersistenceSnapshot)

/** [needed] of the last [windows] scores must reach [threshold], or the newest one [alone]. */
data class SoundRule(val windows: Int, val needed: Int, val threshold: Double, val alone: Double? = null) {
    init { require(needed in 1..windows && threshold in 0.0..1.0 && (alone == null || alone in threshold..1.0)) }
}

/**
 * Single-caller synthetic score replay; timestamps use a caller-supplied monotonic clock. Without
 * [rules] it decides like the desktop app, which has one threshold and a window every 480 ms.
 */
class SyntheticAudioPersistence(private val threshold: Double, private val maxAgeMs: Long, private val indoors: Boolean = false,
                                rules: Map<FixtureAudioCategory, SoundRule> = emptyMap(), private val kept: Int = 8) {
    private val rules = FixtureAudioCategory.entries.associateWith {
        rules[it] ?: SoundRule(3, 2, threshold, if (it == FixtureAudioCategory.HORN) maxOf(0.8, threshold) else null)
    }
    init { require(kept >= this.rules.values.maxOf { it.windows }) }
    init { require(threshold.isFinite() && threshold in 0.0..1.0 && maxAgeMs in 1..60_000) }
    var generation = 0L
        private set
    private data class Sample(val endMs: Long, val scores: Map<FixtureAudioCategory, Double>, val loudnessDb: Double?)
    private val history = ArrayDeque<Sample>()
    private var lastWindow: AudioWindow? = null
    private var lastNow: Long? = null
    private var lastResult: Long? = null
    private var failed = false
    private var snapshot = PersistenceSnapshot(PersistenceStatus.MISSING, null, emptyList())

    fun restart() {
        check(generation < Long.MAX_VALUE); generation++
        history.clear(); lastWindow = null; lastNow = null; lastResult = null; failed = false
        snapshot = PersistenceSnapshot(PersistenceStatus.MISSING, null, emptyList())
    }
    private fun set(status: PersistenceStatus) {
        history.clear(); snapshot = PersistenceSnapshot(status, null, emptyList())
    }
    private fun invalid(): PersistenceResult {
        failed = true; set(PersistenceStatus.INVALID)
        return PersistenceResult(PersistenceOutcome.INVALID_CLOCK, snapshot)
    }
    private fun time(nowMs: Long): Boolean {
        if (failed || nowMs < 0 || (lastNow != null && nowMs < lastNow!!)) return false
        lastNow = nowMs; return true
    }
    fun resetEvidence(sourceGeneration: Long, nowMs: Long, unavailable: Boolean): PersistenceResult {
        if (sourceGeneration != generation) return PersistenceResult(PersistenceOutcome.OLD_GENERATION, snapshot)
        if (!time(nowMs)) return invalid()
        set(if (unavailable) PersistenceStatus.UNAVAILABLE else PersistenceStatus.MISSING)
        return PersistenceResult(PersistenceOutcome.ACCEPTED, snapshot)
    }
    private fun validateWindow(window: AudioWindow, resultMs: Long, nowMs: Long): PersistenceResult? {
        if (window.generation != generation) return PersistenceResult(PersistenceOutcome.OLD_GENERATION, snapshot)
        if (!time(nowMs)) return invalid()
        val old = lastWindow
        if (window.sequence < 0 || window.startMs < 0 || window.endMs <= window.startMs ||
            window.endMs > nowMs || window.endMs - window.startMs > 60_000 || resultMs < window.endMs || resultMs > nowMs ||
            (lastResult != null && resultMs <= lastResult!!) ||
            (old != null && (window.sequence <= old.sequence || window.startMs <= old.startMs || window.endMs <= old.endMs))) return invalid()
        lastWindow = window; lastResult = resultMs
        if (nowMs - window.endMs > maxAgeMs) {
            set(PersistenceStatus.STALE); return PersistenceResult(PersistenceOutcome.STALE, snapshot)
        }
        return null
    }
    /** Synthetic dBFS summary, not a PCM calculation; absent values cannot support engine history. */
    fun submit(window: AudioWindow, resultMs: Long, nowMs: Long, scores: List<FixtureEventScore>, loudnessDb: Double? = null): PersistenceResult {
        validateWindow(window, resultMs, nowMs)?.let { return it }
        if (scores.size > FixtureAudioCategory.entries.size || scores.map { it.category }.toSet().size != scores.size ||
            (loudnessDb != null && (!loudnessDb.isFinite() || loudnessDb !in -120.0..120.0))) {
            set(PersistenceStatus.INVALID); return PersistenceResult(PersistenceOutcome.INVALID_INPUT, snapshot)
        }
        if (history.isNotEmpty() && window.endMs - history.last().endMs > 1000) history.clear()
        val grouped = scores.associate { it.category to it.score }
        history.addLast(Sample(window.endMs, grouped, loudnessDb))
        if (history.size > kept) history.removeFirst()
        val events = mutableListOf<FixtureAudioEvent>()
        for (category in FixtureAudioCategory.entries) {
            val current = grouped[category] ?: continue
            val rule = rules.getValue(category)
            if (current <= 0.0 || current < rule.threshold) continue
            val qualifying = history.takeLast(rule.windows).mapNotNull { it.scores[category] }.filter { it > 0.0 && it >= rule.threshold }
            if (qualifying.size < rule.needed && !(rule.alone != null && current >= rule.alone)) continue
            if (category == FixtureAudioCategory.ENGINE_INTENSIFYING) {
                val currentDb = loudnessDb ?: continue
                var pastDb: Double? = null
                for (sample in history.reversed()) {
                    val level = sample.loudnessDb ?: break // never bridge an unavailable summary
                    if (window.endMs - sample.endMs >= 1900) { pastDb = level; break }
                }
                if (pastDb == null || currentDb - pastDb <= 6.0) continue
            }
            val severity = if (category == FixtureAudioCategory.ALARM && indoors)
                FixtureAudioSeverity.SIMULATED_CRITICAL else FixtureAudioSeverity.SIMULATED_WARNING
            events.add(FixtureAudioEvent(category, qualifying.maxOrNull()!!, window.endMs, severity))
        }
        snapshot = PersistenceSnapshot(PersistenceStatus.OBSERVED, window.endMs, events,
            if (loudnessDb == null) LoudnessStatus.MISSING else LoudnessStatus.AVAILABLE)
        return PersistenceResult(PersistenceOutcome.ACCEPTED, snapshot)
    }
    /** Grouping failures clear evidence; they never become an observed quiet window. */
    fun submitLabels(window: AudioWindow, resultMs: Long, nowMs: Long,
                     labels: List<FixtureLabelScore>?, loudnessDb: Double? = null): PersistenceResult {
        return when (val grouping = groupSyntheticLabels(labels)) {
            is FixtureGrouping.Ready -> submit(window, resultMs, nowMs, grouping.scores, loudnessDb)
            FixtureGrouping.Missing, FixtureGrouping.Invalid, FixtureGrouping.UnsupportedText -> {
                validateWindow(window, resultMs, nowMs)?.let { return it }
                if (grouping == FixtureGrouping.Missing) {
                    set(PersistenceStatus.UNAVAILABLE); PersistenceResult(PersistenceOutcome.ACCEPTED, snapshot)
                } else {
                    set(PersistenceStatus.INVALID); PersistenceResult(PersistenceOutcome.INVALID_INPUT, snapshot)
                }
            }
        }
    }
    fun status(nowMs: Long): PersistenceResult {
        if (!time(nowMs)) return invalid()
        val end = snapshot.endMs
        if (end != null && nowMs - end > maxAgeMs) {
            set(PersistenceStatus.STALE); return PersistenceResult(PersistenceOutcome.STALE, snapshot)
        }
        return PersistenceResult(PersistenceOutcome.ACCEPTED, snapshot)
    }
}

/** Only synthetic display evidence; no track identity, real detection, direction or output. */
data class SyntheticVisualEvidence(val label: String, val severity: Int, val capturedMs: Long) {
    init { require(label.isNotBlank() && label.length <= 80 && severity in 0..3 && capturedMs >= 0) }
}
enum class VisualFixtureStatus { FRESH, STALE, UNAVAILABLE, INVALID }
data class VisualFixtureSnapshot internal constructor(val status: VisualFixtureStatus, val evidence: SyntheticVisualEvidence?)

/** Reuses the replay vision source clock; accepted generated observations are never real detections. */
class SyntheticVisionFixture(maxAgeMs: Long) {
    private val clock = VisionClock(maxAgeMs)
    private var value: SyntheticVisualEvidence? = null
    val generation: Long get() = clock.generation
    fun restart() { clock.restart(); value = null }
    fun capture(input: VisionCapture, nowMs: Long): ClockOutcome {
        val result = clock.capture(input, nowMs)
        if (result != ClockOutcome.OLD_GENERATION) value = null
        return result
    }
    fun complete(input: VisionResult, label: String, severity: Int, nowMs: Long): ClockOutcome {
        require(label.isNotBlank() && label.length <= 80 && severity in 0..3)
        val result = clock.result(input, nowMs)
        if (result != ClockOutcome.OLD_GENERATION) value = if (result == ClockOutcome.ACCEPTED)
            SyntheticVisualEvidence(label, severity, input.capture.captureMs) else null
        return result
    }
    fun missing(sourceGeneration: Long, nowMs: Long): ClockOutcome {
        if (sourceGeneration != generation) return ClockOutcome.OLD_GENERATION
        value = null; return clock.missing(nowMs)
    }
    fun status(nowMs: Long): VisualFixtureSnapshot {
        val status = when (clock.check(nowMs)) {
            Evidence.FRESH -> if (value != null) VisualFixtureStatus.FRESH else VisualFixtureStatus.UNAVAILABLE
            Evidence.STALE -> VisualFixtureStatus.STALE
            Evidence.INVALID -> VisualFixtureStatus.INVALID
            Evidence.MISSING -> VisualFixtureStatus.UNAVAILABLE
        }
        if (status != VisualFixtureStatus.FRESH) value = null
        return VisualFixtureSnapshot(status, value)
    }
}

data class IndependentSyntheticModalities internal constructor(
    val visualStatus: VisualFixtureStatus,
    val visual: SyntheticVisualEvidence?,
    val audioStatus: PersistenceStatus,
    val audio: List<FixtureAudioEvent>,
) {
    val commonSourceKnown: Boolean get() = false
}

/** Mono has no bearing. Co-occurrence cannot associate or escalate visual evidence. */
fun independentSyntheticModalities(vision: SyntheticVisionFixture, persistence: SyntheticAudioPersistence,
                                   nowMs: Long): IndependentSyntheticModalities {
    require(nowMs >= 0)
    val visual = vision.status(nowMs)
    val audio = persistence.status(nowMs).snapshot
    val events = if (audio.status == PersistenceStatus.OBSERVED) audio.events else emptyList()
    return IndependentSyntheticModalities(visual.status, visual.evidence, audio.status,
        java.util.Collections.unmodifiableList(events.toList()))
}
