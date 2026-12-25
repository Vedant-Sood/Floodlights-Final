package org.floodlight.replay.depth

import org.floodlight.replay.terrain.*
import org.floodlight.replay.vision.*

/** Fixture bridge only. Invalid/flat output reaches terrain as unavailable, never as zero-depth evidence. */
data class DepthReplayOutcome(val clock: ClockOutcome, val depth: DepthFixtureAdapter.Decoded?, val terrain: TerrainObservation?)
class DepthFixtureReplay(maxAgeMs: Long, adapter: TerrainFixtureAdapter) {
    private val terrain = TerrainReplay(maxAgeMs, adapter)
    val generation: Long get() = terrain.generation
    fun restart() = terrain.restart()
    fun missing(sourceGeneration: Long, now: Long): ClockOutcome =
        if (sourceGeneration != generation) ClockOutcome.OLD_GENERATION else terrain.missing(now)

    fun submit(capture: VisionCapture, resultMs: Long, now: Long, boxes: List<Box>,
               prepared: DepthFixtureAdapter.Prepared, batch: Int, rows: Int, columns: Int,
               output: FloatArray): DepthReplayOutcome {
        if (capture.generation != generation) return DepthReplayOutcome(ClockOutcome.OLD_GENERATION, null, null)
        require(boxes.size <= 256)
        val started = terrain.capture(capture, now)
        if (started != ClockOutcome.ACCEPTED) return DepthReplayOutcome(started, null,
            if (started == ClockOutcome.OLD_GENERATION) null else terrain.status(now))
        val depth = DepthFixtureAdapter.decode(prepared, batch, rows, columns, output)
        val normalized = (depth as? DepthFixtureAdapter.Decoded.Relative)?.normalized
        val finished = terrain.complete(VisionResult(capture, resultMs, boxes), normalized, now)
        return DepthReplayOutcome(finished, if (finished == ClockOutcome.ACCEPTED) depth else null, terrain.status(now))
    }
}
