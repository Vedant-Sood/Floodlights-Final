package org.floodlight.replay.live

import kotlin.math.abs
import org.floodlight.replay.audio.events.FixtureAudioCategory
import org.floodlight.replay.hazards.HazardSeverity
import org.floodlight.replay.hazards.VisionHazard
import org.floodlight.replay.hazards.VisionHazardKind

/** One sound event. [bearingDeg] is null while the direction is unknown, as it always is with one microphone. */
data class SoundCue(val category: FixtureAudioCategory, val captureMs: Long, val bearingDeg: Double? = null)

/**
 * Port of floodlight/core/fusion.py and its use in app.py. A sound can only raise the severity of a
 * vehicle warning, and only when its direction agrees with the single vehicle it could belong to.
 * Missing, old or undirected sound returns the same warning unchanged. Sounds keep their own alerts.
 */
class SoundFusion(private val maxAgeMs: Long) {
    private val recent = ArrayDeque<SoundCue>()

    @Synchronized fun heard(cues: List<SoundCue>) {
        recent.addAll(cues)
        while (recent.size > 100) recent.removeFirst()
    }
    @Synchronized fun clear() = recent.clear()

    /** Like desktop, the live app does not know how many vehicles a sound could belong to, so it passes 0. */
    @Synchronized fun apply(vision: VisionHazard, nowMs: Long, plausibleTracks: Int = 0): VisionHazard {
        while (recent.isNotEmpty() && nowMs - recent.first().captureMs > minOf(NEAR_MS, maxAgeMs)) recent.removeFirst()
        return fuse(vision, recent, plausibleTracks)
    }

    companion object {
        private const val NEAR_MS = 750L
        private const val NEAR_DEG = 25.0

        fun fuse(vision: VisionHazard, cues: Iterable<SoundCue>, plausibleTracks: Int): VisionHazard {
            val vehicle = vision.kind == VisionHazardKind.VEHICLE_NEAR || vision.kind == VisionHazardKind.VEHICLE_APPROACHING
            if (!vehicle || vision.ttcS == null || plausibleTracks != 1) return vision
            val agrees = cues.any { cue ->
                (cue.category == FixtureAudioCategory.HORN || cue.category == FixtureAudioCategory.ENGINE_INTENSIFYING) &&
                    cue.bearingDeg != null && abs(cue.captureMs - vision.captureMs) <= NEAR_MS &&
                    abs((cue.bearingDeg - vision.bearingDeg + 180).mod(360.0) - 180) <= NEAR_DEG
            }
            return if (agrees) vision.copy(severity = HazardSeverity.CRITICAL) else vision
        }
    }
}
