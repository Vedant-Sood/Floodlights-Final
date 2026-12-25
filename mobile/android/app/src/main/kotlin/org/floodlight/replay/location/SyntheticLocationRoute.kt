package org.floodlight.replay.location

/** Test-only, generated inputs. No sensor, persistence, directions, or hazard connections. */
data class SyntheticCoordinate(val latitude: Double, val longitude: Double) {
    fun valid(): Boolean = latitude.isFinite() && longitude.isFinite() &&
        latitude in -90.0..90.0 && longitude in -180.0..180.0
}

data class SyntheticFix(
    val generation: Long,
    val capturedMs: Long,
    val coordinate: SyntheticCoordinate,
    /** Null means unknown; this is not equivalent to zero error. */
    val accuracyMeters: Double?,
)

enum class FixState { UNAVAILABLE, UNKNOWN_ACCURACY, WEAK, FRESH, STALE }
enum class FixAcceptance { ACCEPTED, INVALID, OLD_GENERATION, FUTURE_GENERATION, OUT_OF_ORDER, FUTURE, STALE, CLOCK_ERROR }

/** A single-generation monotonic replay clock, not an Android source-clock mapping. */
class SyntheticLocationReplay(private val maxAgeMs: Long = 5_000) {
    init { require(maxAgeMs >= 0) }
    var generation: Long = 0
        private set
    private var lastCapture = -1L
    private var lastNow = -1L
    private var fix: SyntheticFix? = null

    fun restart(): Boolean {
        if (generation == Long.MAX_VALUE) { fix = null; return false }
        generation++; lastCapture = -1; lastNow = -1; fix = null
        return true
    }

    fun unavailable() { fix = null }

    fun submit(value: SyntheticFix, nowMs: Long): FixAcceptance {
        if (value.generation < generation) return FixAcceptance.OLD_GENERATION
        if (value.generation > generation) return FixAcceptance.FUTURE_GENERATION
        if (nowMs < 0 || nowMs < lastNow) { fix = null; return FixAcceptance.CLOCK_ERROR }
        lastNow = nowMs
        if (value.capturedMs < 0 || !value.coordinate.valid() ||
            (value.accuracyMeters != null && (!value.accuracyMeters.isFinite() || value.accuracyMeters < 0))) {
            fix = null; return FixAcceptance.INVALID
        }
        if (value.capturedMs > nowMs) { fix = null; return FixAcceptance.FUTURE }
        if (value.capturedMs <= lastCapture) { fix = null; return FixAcceptance.OUT_OF_ORDER }
        lastCapture = value.capturedMs
        if (nowMs - value.capturedMs > maxAgeMs) { fix = null; return FixAcceptance.STALE }
        fix = value
        return FixAcceptance.ACCEPTED
    }

    fun state(nowMs: Long): FixState {
        if (nowMs < 0 || nowMs < lastNow) { fix = null; return FixState.UNAVAILABLE }
        lastNow = nowMs
        val current = fix ?: return FixState.UNAVAILABLE
        if (nowMs < current.capturedMs || nowMs - current.capturedMs > maxAgeMs) {
            fix = null; return FixState.STALE
        }
        val accuracy = current.accuracyMeters ?: return FixState.UNKNOWN_ACCURACY
        return if (accuracy > 30.0) FixState.WEAK else FixState.FRESH
    }
}

/** Sequence is supplied explicitly and checked; no sorting or interpolation takes place. */
data class ImportedSyntheticPoint(val sequence: Int, val coordinate: SyntheticCoordinate)
enum class RouteState { EMPTY, READY, ACTIVE, CANCELLED }
enum class RouteImport { ACCEPTED, INVALID_SIZE, INVALID_ORDER, INVALID_COORDINATE }

class SyntheticSavedRoute {
    companion object { const val MAX_POINTS = 10_000 }
    private var points: List<SyntheticCoordinate> = emptyList()
    var state: RouteState = RouteState.EMPTY
        private set

    /** Failure clears any prior route, including an active one. Points are snapshotted. */
    fun importPoints(input: List<ImportedSyntheticPoint>): RouteImport {
        points = emptyList(); state = RouteState.EMPTY
        if (input.size !in 2..MAX_POINTS) return RouteImport.INVALID_SIZE
        for ((i, point) in input.withIndex()) {
            if (point.sequence != i) return RouteImport.INVALID_ORDER
            if (!point.coordinate.valid()) return RouteImport.INVALID_COORDINATE
        }
        points = input.map { it.coordinate.copy() }
        state = RouteState.READY
        return RouteImport.ACCEPTED
    }

    fun start(): Boolean {
        if (state != RouteState.READY) return false
        state = RouteState.ACTIVE; return true
    }

    /** Cancellation deletes the in-memory copy; it emits no warning or directions. */
    fun cancel() { points = emptyList(); state = RouteState.CANCELLED }
    fun snapshot(): List<SyntheticCoordinate> = points.toList()
}
