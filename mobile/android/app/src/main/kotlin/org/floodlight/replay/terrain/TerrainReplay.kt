package org.floodlight.replay.terrain

import org.floodlight.replay.vision.Box
import org.floodlight.replay.vision.ClockOutcome
import org.floodlight.replay.vision.Evidence
import org.floodlight.replay.vision.VisionCapture
import org.floodlight.replay.vision.VisionClock
import org.floodlight.replay.vision.VisionResult

/** Relative inverse depth only: higher values mean nearer within this one plane.
 * No units, distance, cross-frame scale or calibration is implied. */
class RelativeDepth(val rows: Int, val columns: Int, values: FloatArray) {
    init { require(rows in 1..128 && columns in 1..128 && values.size == rows * columns) }
    private val data = values.copyOf()
    init { require(data.all { it.isFinite() }) }
    operator fun get(row: Int, column: Int): Float {
        require(row in 0 until rows && column in 0 until columns)
        return data[row * columns + column]
    }
}

/** Desktop _occupied geometry: strict horizontal overlap, inclusive row edges.
 * Coordinates must already be normalized, upright and unmirrored. */
fun centralOccupied(boxes: List<Box>, y: Double): Boolean {
    require(boxes.size <= 256 && y.isFinite() && y in 0.0..1.0)
    return boxes.any { it.left < 0.59 && it.right > 0.41 && it.top <= y && y <= it.bottom }
}

/** Fixture labels carry no production interpretation or alert authority. */
sealed interface FixtureAssessment {
    data object Uncertain : FixtureAssessment
    data object Unavailable : FixtureAssessment
    data class Candidate(val label: String) : FixtureAssessment {
        init { require(label.isNotBlank() && label.length <= 80) }
    }
}
fun interface TerrainFixtureAdapter {
    fun assess(depth: RelativeDepth, boxes: List<Box>): FixtureAssessment
}

enum class TerrainStatus { MISSING, STALE, INVALID, UNAVAILABLE, UNCERTAIN, CENTRAL_OBSTRUCTION }
data class TerrainObservation(val status: TerrainStatus, val candidate: String? = null)

/** Single-caller offline replay. An adapter supplies only synthetic candidates;
 * even an unobstructed candidate remains uncertain. There is no clear/safe state. */
class TerrainReplay(maxAgeMs: Long, private val adapter: TerrainFixtureAdapter) {
    private val clock = VisionClock(maxAgeMs)
    private var observation = TerrainObservation(TerrainStatus.MISSING)
    val generation get() = clock.generation

    fun restart() {
        clock.restart()
        observation = TerrainObservation(TerrainStatus.MISSING)
    }

    fun capture(input: VisionCapture, nowMs: Long): ClockOutcome {
        val outcome = clock.capture(input, nowMs)
        if (outcome != ClockOutcome.OLD_GENERATION) sync()
        return outcome
    }

    fun complete(result: VisionResult, depth: RelativeDepth?, nowMs: Long): ClockOutcome {
        val outcome = clock.result(result, nowMs)
        if (outcome == ClockOutcome.OLD_GENERATION) return outcome
        if (outcome != ClockOutcome.ACCEPTED) {
            sync()
            return outcome
        }
        observation = when {
            depth == null -> TerrainObservation(TerrainStatus.UNAVAILABLE)
            centralOccupied(result.boxes, 0.62) -> TerrainObservation(TerrainStatus.CENTRAL_OBSTRUCTION)
            else -> try {
                when (val assessment = adapter.assess(depth, result.boxes)) {
                    FixtureAssessment.Uncertain -> TerrainObservation(TerrainStatus.UNCERTAIN)
                    FixtureAssessment.Unavailable -> TerrainObservation(TerrainStatus.UNAVAILABLE)
                    is FixtureAssessment.Candidate -> TerrainObservation(TerrainStatus.UNCERTAIN, assessment.label)
                }
            } catch (_: Exception) {
                TerrainObservation(TerrainStatus.UNAVAILABLE)
            }
        }
        return outcome
    }

    fun missing(nowMs: Long): ClockOutcome {
        val outcome = clock.missing(nowMs)
        sync()
        return outcome
    }

    fun status(nowMs: Long): TerrainObservation {
        clock.check(nowMs)
        sync()
        return observation
    }

    private fun sync() {
        when (clock.evidence) {
            Evidence.MISSING -> observation = TerrainObservation(TerrainStatus.MISSING)
            Evidence.STALE -> observation = TerrainObservation(TerrainStatus.STALE)
            Evidence.INVALID -> observation = TerrainObservation(TerrainStatus.INVALID)
            Evidence.FRESH -> Unit
        }
    }
}
