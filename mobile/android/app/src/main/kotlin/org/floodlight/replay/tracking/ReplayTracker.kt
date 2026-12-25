package org.floodlight.replay.tracking

import org.floodlight.replay.vision.Box
import kotlin.math.max
import kotlin.math.min

/** Fixture category, not a verified object class or identity. */
data class Detection(val category: String, val box: Box) {
    init { require(category.isNotBlank() && category.length <= 80) }
}
enum class Association { NEW, MATCHED }
data class TrackedDetection(
    val generation: Long,
    val trackId: Long,
    val detectionIndex: Int,
    val association: Association,
    val detection: Detection,
    val filter: FilterView,
) {
    // An ID is only a temporary association and is always uncertain.
    val identityUncertain: Boolean get() = true
}
enum class FrameStatus { OBSERVED, MISSING, OLD_GENERATION, INVALID_CLOCK, INVALID_STATE, CAPACITY }
data class TrackFrame(val status: FrameStatus, val observations: List<TrackedDetection> = emptyList(), val rejected: Int = 0)

/** The desktop's box IoU, evaluated on validated normalized boxes. */
fun iou(a: Box, b: Box): Double {
    val intersection = max(0.0, min(a.right, b.right) - max(a.left, b.left)) *
        max(0.0, min(a.bottom, b.bottom) - max(a.top, b.top))
    val union = (a.right - a.left) * (a.bottom - a.top) +
        (b.right - b.left) * (b.bottom - b.top) - intersection
    return if (union > 0.0) intersection / union else 0.0
}

/** Desktop IoU also accepts an unclipped predicted rectangle; it is not a real detection. */
private fun predictedIou(a: List<Double>, b: Box): Double {
    val intersection = max(0.0, min(a[2], b.right) - max(a[0], b.left)) *
        max(0.0, min(a[3], b.bottom) - max(a[1], b.top))
    val union = (a[2] - a[0]) * (a[3] - a[1]) +
        (b.right - b.left) * (b.bottom - b.top) - intersection
    return if (union > 0.0) intersection / union else 0.0
}

/** Single-caller fixture replay only. Filter velocity is image-relative; identity is uncertain. */
class ReplayTracker(private val capacity: Int = 64) {
    init { require(capacity in 1..64) }
    private data class State(val id: Long, var detection: Detection, var seenMs: Long, val filter: FixtureKalman)
    private data class Pairing(val overlap: Double, val id: Long, val index: Int)
    private val tracks = mutableMapOf<Long, State>()
    private var nextId = 1L
    private var lastMs: Long? = null
    private var clockFailed = false
    var generation: Long = 0
        private set

    fun restart() {
        check(generation < Long.MAX_VALUE)
        generation++
        tracks.clear(); nextId = 1; lastMs = null; clockFailed = false
    }

    /** null means unavailable frame, while an empty list means observed with no detections.
     * Times are nonnegative capture milliseconds in one monotonic clock domain. */
    fun frame(frameGeneration: Long, timeMs: Long, detections: List<Detection>?): TrackFrame {
        if (frameGeneration != generation) return TrackFrame(FrameStatus.OLD_GENERATION)
        require(detections == null || detections.size <= 64)
        if (clockFailed || timeMs < 0 || (lastMs != null && timeMs <= lastMs!!)) {
            clockFailed = true; tracks.clear()
            return TrackFrame(FrameStatus.INVALID_CLOCK)
        }
        lastMs = timeMs
        tracks.entries.removeAll { timeMs - it.value.seenMs > 700 }
        if (detections == null) return TrackFrame(FrameStatus.MISSING)
        for (track in tracks.values) {
            if (!track.filter.predict(timeMs)) {
                clockFailed = true; tracks.clear(); return TrackFrame(FrameStatus.INVALID_STATE)
            }
        }
        val candidates = mutableListOf<Pairing>()
        for (track in tracks.values) {
            val predicted = track.filter.view().position
            for ((index, detection) in detections.withIndex()) {
                if (track.detection.category == detection.category) {
                    val overlap = max(iou(track.detection.box, detection.box), predictedIou(predicted, detection.box))
                    if (overlap >= 0.25) candidates.add(Pairing(overlap, track.id, index))
                }
            }
        }
        candidates.sortWith(compareByDescending<Pairing> { it.overlap }.thenBy { it.id }.thenBy { it.index })
        val usedTracks = mutableSetOf<Long>(); val usedDetections = mutableSetOf<Int>()
        val observations = mutableListOf<TrackedDetection>()
        for (candidate in candidates) {
            if (candidate.id in usedTracks || candidate.index in usedDetections) continue
            val detection = detections[candidate.index]
            val track = tracks.getValue(candidate.id)
            if (!track.filter.update(detection.box, timeMs)) {
                clockFailed = true; tracks.clear(); return TrackFrame(FrameStatus.INVALID_STATE)
            }
            track.detection = detection; track.seenMs = timeMs
            usedTracks.add(candidate.id); usedDetections.add(candidate.index)
            observations.add(TrackedDetection(generation, candidate.id, candidate.index, Association.MATCHED, detection, track.filter.view()))
        }
        var rejected = 0
        for ((index, detection) in detections.withIndex()) {
            if (index in usedDetections) continue
            if (tracks.size == capacity || nextId == Long.MAX_VALUE) { rejected++; continue }
            val id = nextId++
            val track = State(id, detection, timeMs, FixtureKalman(detection.box, timeMs))
            tracks[id] = track
            observations.add(TrackedDetection(generation, id, index, Association.NEW, detection, track.filter.view()))
        }
        return TrackFrame(if (rejected > 0) FrameStatus.CAPACITY else FrameStatus.OBSERVED,
            java.util.Collections.unmodifiableList(observations.toList()), rejected)
    }
}
