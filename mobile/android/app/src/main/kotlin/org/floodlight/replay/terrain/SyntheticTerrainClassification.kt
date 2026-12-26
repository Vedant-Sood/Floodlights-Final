package org.floodlight.replay.terrain

import org.floodlight.replay.vision.Box

enum class SyntheticTerrainState { UNAVAILABLE, STALE, INVALID, UNUSABLE, INDETERMINATE, PENDING, PERSISTENT }
enum class SyntheticTerrainOutcome { ACCEPTED, OLD_GENERATION, STALE, INVALID_CLOCK, UNUSABLE }
class SyntheticTerrainResult internal constructor(val outcome: SyntheticTerrainOutcome, val state: SyntheticTerrainState,
                                                 candidates: List<SyntheticTerrainKind> = emptyList(),
                                                 persistent: List<SyntheticTerrainKind> = emptyList()) {
    val candidates: List<SyntheticTerrainKind> = java.util.Collections.unmodifiableList(candidates.toList())
    val persistent: List<SyntheticTerrainKind> = java.util.Collections.unmodifiableList(persistent.toList())
    val uncertain: Boolean get() = true
}

/** Independent generated-fixture state only: no sensor, model, motion, route or output connection. */
class SyntheticTerrainClassification(private val maxAgeMs: Long, private val maxGapMs: Long = 750) {
    init { require(maxAgeMs in 1..60_000 && maxGapMs in 1..60_000) }
    var generation = 0L
        private set
    private var lastCapture: Long? = null
    private var lastNow: Long? = null
    private var previousMs: Long? = null
    private var acceptedMs: Long? = null
    private var failed = false
    private val streaks = mutableMapOf<SyntheticTerrainKind, Int>()
    private var current = SyntheticTerrainResult(SyntheticTerrainOutcome.ACCEPTED, SyntheticTerrainState.UNAVAILABLE)

    fun restart() {
        check(generation < Long.MAX_VALUE); generation++
        lastCapture = null; lastNow = null; previousMs = null; acceptedMs = null; failed = false; streaks.clear()
        current = SyntheticTerrainResult(SyntheticTerrainOutcome.ACCEPTED, SyntheticTerrainState.UNAVAILABLE)
    }
    private fun clear(outcome: SyntheticTerrainOutcome, state: SyntheticTerrainState): SyntheticTerrainResult {
        streaks.clear(); previousMs = null; acceptedMs = null; current = SyntheticTerrainResult(outcome, state); return current
    }
    private fun invalid(): SyntheticTerrainResult { failed = true; return clear(SyntheticTerrainOutcome.INVALID_CLOCK, SyntheticTerrainState.INVALID) }
    fun missing(sourceGeneration: Long, nowMs: Long): SyntheticTerrainResult {
        if (sourceGeneration != generation) return SyntheticTerrainResult(SyntheticTerrainOutcome.OLD_GENERATION, current.state)
        if (failed || nowMs < 0 || (lastNow != null && nowMs < lastNow!!)) return invalid()
        lastNow = nowMs; return clear(SyntheticTerrainOutcome.ACCEPTED, SyntheticTerrainState.UNAVAILABLE)
    }
    fun observe(sourceGeneration: Long, captureMs: Long, nowMs: Long, rows: Int, columns: Int,
                values: FloatArray?, boxes: List<Box>): SyntheticTerrainResult {
        if (sourceGeneration != generation) return SyntheticTerrainResult(SyntheticTerrainOutcome.OLD_GENERATION, current.state)
        if (failed || nowMs < 0 || captureMs < 0 || captureMs > nowMs ||
            (lastNow != null && nowMs < lastNow!!) || (lastCapture != null && captureMs <= lastCapture!!)) return invalid()
        lastNow = nowMs; lastCapture = captureMs
        if (nowMs - captureMs > maxAgeMs) return clear(SyntheticTerrainOutcome.STALE, SyntheticTerrainState.STALE)
        if (values == null) return clear(SyntheticTerrainOutcome.ACCEPTED, SyntheticTerrainState.UNAVAILABLE)
        if (rows !in 12..128 || columns !in 10..128 || values.size.toLong() != rows.toLong() * columns ||
            values.any { !it.isFinite() } || boxes.size > 256) return clear(SyntheticTerrainOutcome.UNUSABLE, SyntheticTerrainState.UNUSABLE)
        val normalized = normalizeRelativeFixture(RelativeDepth(rows, columns, values))
        if (normalized is RelativeNormalization.Flat) return clear(SyntheticTerrainOutcome.UNUSABLE, SyntheticTerrainState.UNUSABLE)
        val candidates = fixtureTerrainCandidates((normalized as RelativeNormalization.Ready).depth, boxes)
        if (previousMs != null && captureMs - previousMs!! > maxGapMs) streaks.clear()
        previousMs = captureMs; acceptedMs = captureMs
        streaks.keys.retainAll(candidates.toSet())
        for (kind in candidates) streaks[kind] = ((streaks[kind] ?: 0) + 1).coerceAtMost(3)
        val persistent = candidates.filter { (streaks[it] ?: 0) >= 3 }
        val state = when { persistent.isNotEmpty() -> SyntheticTerrainState.PERSISTENT
            candidates.isNotEmpty() -> SyntheticTerrainState.PENDING
            else -> SyntheticTerrainState.INDETERMINATE }
        current = SyntheticTerrainResult(SyntheticTerrainOutcome.ACCEPTED, state, candidates, persistent)
        return current
    }
    fun status(nowMs: Long): SyntheticTerrainResult {
        if (failed || nowMs < 0 || (lastNow != null && nowMs < lastNow!!)) return invalid()
        lastNow = nowMs
        val capture = acceptedMs
        if (capture != null && nowMs - capture > maxAgeMs) return clear(SyntheticTerrainOutcome.STALE, SyntheticTerrainState.STALE)
        return current
    }
}
