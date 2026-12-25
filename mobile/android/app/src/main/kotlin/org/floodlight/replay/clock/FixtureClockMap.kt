package org.floodlight.replay.clock

/** Synthetic domains only; no platform clock is read or assumed equivalent. */
enum class SourceDomain { BOOT, MONOTONIC }
enum class MappingStatus { MAPPED, MISSING, UNKNOWN_OFFSET, STALE, DISCONTINUITY, OLD_GENERATION, WRONG_DOMAIN, INVALID }
data class Mapping(val status: MappingStatus, val earliestMs: Long? = null, val latestMs: Long? = null) {
    /** Exact fixture points only; interval estimates must not be rounded into a precise capture. */
    fun exactFixtureMs(): Long? = if (status == MappingStatus.MAPPED && earliestMs == latestMs) earliestMs else null
}

/**
 * Single-caller fixture adapter. Paired samples bound target monotonic time around a source
 * reading. Between synthetic samples this assumes identical millisecond rates; it does not
 * establish device clock precision, drift, suspend behavior or synchronization.
 */
class FixtureClockMap(
    private val domain: SourceDomain,
    private val maxMappingAgeMs: Long,
    private val maxCaptureAgeMs: Long,
    private val maxGapMs: Long,
    private val toleranceMs: Long,
    private val maxBracketMs: Long,
) {
    init {
        require(maxMappingAgeMs in 1..60_000 && maxCaptureAgeMs in 1..60_000 &&
            maxGapMs in 1..60_000 && toleranceMs in 0..60_000 && maxBracketMs in 0..60_000)
    }
    private data class Sample(val source: Long, val before: Long, val after: Long)
    var generation: Long = 0
        private set
    private var sample: Sample? = null
    private var lastNow: Long? = null
    private var failed = false
    private var missing = false

    fun restart() {
        check(generation < Long.MAX_VALUE)
        generation++; sample = null; lastNow = null; failed = false; missing = false
    }
    private fun gate(gen: Long, sourceDomain: SourceDomain, now: Long): MappingStatus? {
        if (gen != generation) return MappingStatus.OLD_GENERATION
        if (sourceDomain != domain) return MappingStatus.WRONG_DOMAIN
        if (failed) return MappingStatus.DISCONTINUITY
        if (now < 0 || (lastNow != null && now < lastNow!!)) {
            failed = true; sample = null; return MappingStatus.DISCONTINUITY
        }
        lastNow = now
        return null
    }
    fun missing(gen: Long, sourceDomain: SourceDomain, now: Long): MappingStatus {
        gate(gen, sourceDomain, now)?.let { return it }
        sample = null; missing = true
        return MappingStatus.MISSING
    }
    fun observe(gen: Long, sourceDomain: SourceDomain, sourceMs: Long,
                targetBeforeMs: Long, targetAfterMs: Long, now: Long): MappingStatus {
        gate(gen, sourceDomain, now)?.let { return it }
        if (missing) return MappingStatus.MISSING
        if (sourceMs < 0 || targetBeforeMs < 0 || targetAfterMs < targetBeforeMs ||
            targetAfterMs > now || targetAfterMs - targetBeforeMs > maxBracketMs ||
            now - targetAfterMs > maxMappingAgeMs) {
            failed = true; sample = null; return MappingStatus.INVALID
        }
        val old = sample
        if (old != null) {
            if (sourceMs <= old.source || targetBeforeMs < old.before || targetAfterMs < old.after ||
                sourceMs - old.source > maxGapMs || targetAfterMs - old.after > maxGapMs) {
                failed = true; sample = null; return MappingStatus.DISCONTINUITY
            }
            val sourceDelta = sourceMs - old.source
            val lower = targetBeforeMs - old.after
            val upper = targetAfterMs - old.before
            // Nonnegative terms make each difference safe; compare without adding tolerance.
            if ((sourceDelta < lower && lower - sourceDelta > toleranceMs) ||
                (sourceDelta > upper && sourceDelta - upper > toleranceMs)) {
                failed = true; sample = null; return MappingStatus.DISCONTINUITY
            }
        }
        sample = Sample(sourceMs, targetBeforeMs, targetAfterMs); missing = false
        return MappingStatus.MAPPED
    }
    fun map(gen: Long, sourceDomain: SourceDomain, captureMs: Long, now: Long): Mapping {
        gate(gen, sourceDomain, now)?.let { return Mapping(it) }
        val anchor = sample ?: return Mapping(if (missing) MappingStatus.MISSING else MappingStatus.UNKNOWN_OFFSET)
        if (now - anchor.after > maxMappingAgeMs) return Mapping(MappingStatus.STALE)
        if (captureMs < 0 || captureMs > anchor.source) return Mapping(MappingStatus.INVALID)
        val ageAtAnchor = anchor.source - captureMs
        if (ageAtAnchor > anchor.before) return Mapping(MappingStatus.INVALID)
        val baseEarliest = anchor.before - ageAtAnchor
        val baseLatest = anchor.after - ageAtAnchor
        if (baseEarliest < toleranceMs || baseLatest > Long.MAX_VALUE - toleranceMs) return Mapping(MappingStatus.INVALID)
        val earliest = baseEarliest - toleranceMs
        val latest = baseLatest + toleranceMs
        if (latest > now) return Mapping(MappingStatus.INVALID)
        // Entire interval must be fresh, not merely its midpoint or upper endpoint.
        if (now - earliest > maxCaptureAgeMs) return Mapping(MappingStatus.STALE)
        return Mapping(MappingStatus.MAPPED, earliest, latest)
    }
}
