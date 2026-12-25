package org.floodlight.replay.terrain

import org.floodlight.replay.vision.Box

/** Synthetic intermediate predicate, not a terrain classification or an alert. */
enum class LocalizedFixtureState { UNAVAILABLE, STALE, INVALID, UNUSABLE, INDETERMINATE, OCCLUDED, CANDIDATE_PENDING, CANDIDATE_PERSISTENT }
enum class LocalizedFixtureOutcome { ACCEPTED, OLD_GENERATION, INVALID_CLOCK, STALE, UNUSABLE }
data class LocalizedFixtureResult(val outcome: LocalizedFixtureOutcome, val state: LocalizedFixtureState, val streak: Int = 0) {
    val uncertain: Boolean get() = true
}

/** Single-caller generated replay. No model, camera, physical distance, or hazard output. */
class SyntheticLocalizedTerrain(private val maxAgeMs: Long) {
    init { require(maxAgeMs in 1..60_000) }
    var generation = 0L
        private set
    private var lastCapture: Long? = null
    private var lastNow: Long? = null
    private var previousCandidateMs: Long? = null
    private var acceptedMs: Long? = null
    private var streak = 0
    private var failed = false
    private var state = LocalizedFixtureState.UNAVAILABLE

    fun restart() {
        check(generation < Long.MAX_VALUE); generation++
        lastCapture = null; lastNow = null; previousCandidateMs = null; acceptedMs = null
        streak = 0; failed = false; state = LocalizedFixtureState.UNAVAILABLE
    }
    private fun clear(newState: LocalizedFixtureState) {
        state = newState; streak = 0; previousCandidateMs = null; acceptedMs = null
    }
    fun missing(frameGeneration: Long, nowMs: Long): LocalizedFixtureResult {
        if (frameGeneration != generation) return LocalizedFixtureResult(LocalizedFixtureOutcome.OLD_GENERATION, state, streak)
        if (failed || nowMs < 0 || (lastNow != null && nowMs < lastNow!!)) return invalid()
        lastNow = nowMs; clear(LocalizedFixtureState.UNAVAILABLE)
        return LocalizedFixtureResult(LocalizedFixtureOutcome.ACCEPTED, state)
    }
    private fun invalid(): LocalizedFixtureResult {
        failed = true; clear(LocalizedFixtureState.INVALID)
        return LocalizedFixtureResult(LocalizedFixtureOutcome.INVALID_CLOCK, state)
    }
    fun observe(frameGeneration: Long, captureMs: Long, nowMs: Long, rows: Int, columns: Int,
                values: FloatArray?, boxes: List<Box>): LocalizedFixtureResult {
        if (frameGeneration != generation) return LocalizedFixtureResult(LocalizedFixtureOutcome.OLD_GENERATION, state, streak)
        if (failed || nowMs < 0 || captureMs < 0 || captureMs > nowMs ||
            (lastNow != null && nowMs < lastNow!!) || (lastCapture != null && captureMs <= lastCapture!!)) return invalid()
        lastNow = nowMs; lastCapture = captureMs
        if (nowMs - captureMs > maxAgeMs) {
            clear(LocalizedFixtureState.STALE); return LocalizedFixtureResult(LocalizedFixtureOutcome.STALE, state)
        }
        if (values == null) { clear(LocalizedFixtureState.UNAVAILABLE); return LocalizedFixtureResult(LocalizedFixtureOutcome.ACCEPTED, state) }
        if (rows !in 12..128 || columns !in 10..128 || values.size.toLong() != rows.toLong() * columns ||
            !values.all { it.isFinite() } || boxes.size > 256) {
            clear(LocalizedFixtureState.UNUSABLE); return LocalizedFixtureResult(LocalizedFixtureOutcome.UNUSABLE, state)
        }
        val normalized = normalizeRelativeFixture(RelativeDepth(rows, columns, values))
        if (normalized is RelativeNormalization.Flat) {
            clear(LocalizedFixtureState.UNUSABLE); return LocalizedFixtureResult(LocalizedFixtureOutcome.UNUSABLE, state)
        }
        val depth = (normalized as RelativeNormalization.Ready).depth
        val bands = fixtureTerrainBands(depth, boxes)
        val rawCandidate = bands.localizedRaw
        val occupied = bands.localizedOccupied
        acceptedMs = captureMs
        if (!rawCandidate || occupied) {
            streak = 0; previousCandidateMs = null
            state = if (rawCandidate && occupied) LocalizedFixtureState.OCCLUDED else LocalizedFixtureState.INDETERMINATE
        } else {
            if (previousCandidateMs == null || captureMs - previousCandidateMs!! > 750) streak = 0
            streak = (streak + 1).coerceAtMost(3); previousCandidateMs = captureMs
            state = if (streak >= 3) LocalizedFixtureState.CANDIDATE_PERSISTENT else LocalizedFixtureState.CANDIDATE_PENDING
        }
        return LocalizedFixtureResult(LocalizedFixtureOutcome.ACCEPTED, state, streak)
    }
    fun status(nowMs: Long): LocalizedFixtureResult {
        if (failed || nowMs < 0 || (lastNow != null && nowMs < lastNow!!)) return invalid()
        lastNow = nowMs
        val capture = acceptedMs
        if (capture != null && nowMs - capture > maxAgeMs) { clear(LocalizedFixtureState.STALE); return LocalizedFixtureResult(LocalizedFixtureOutcome.STALE, state) }
        return LocalizedFixtureResult(LocalizedFixtureOutcome.ACCEPTED, state, streak)
    }
}
