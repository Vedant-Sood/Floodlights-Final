package org.floodlight.replay.hazards

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.tan
import org.floodlight.replay.tracking.BoxSample
import org.floodlight.replay.vision.Bearing
import org.floodlight.replay.vision.Box
import org.floodlight.replay.vision.Calibration
import org.floodlight.replay.vision.bearing

/**
 * Port of the desktop vision hazard rules and their phrasing, for the uncalibrated camera only.
 *
 * Pure logic with no caller in the capture path: it opens no sensor, runs no model and reaches no
 * output. Size-derived ranges are provisional and are never put into a phrase. An empty result
 * means that no rule matched, never that a path is clear.
 */
enum class HazardSeverity(val lifetimeMs: Long) { WARNING(3000), CRITICAL(1500) }

enum class VisionHazardKind(val id: String, val label: String) {
    VEHICLE_APPROACHING("vehicle_approaching", "Vehicle"),
    VEHICLE_NEAR("vehicle_near", "Vehicle nearby"),
    PERSON_COLLISION("person_collision", "Person ahead"),
    ANIMAL("animal", "Animal"),
    OBSTACLE("obstacle", "Obstacle"),
}

data class VisionRules(
    val hfovDeg: Double = 70.0,
    val corridorNear: Double = 0.5,
    val corridorFar: Double = 0.2,
    val ttcCriticalS: Double = 3.0,
    val ttcWarningS: Double = 6.0,
) {
    init {
        require(hfovDeg.isFinite() && hfovDeg > 0 && hfovDeg < 180)
        require(corridorNear > 0 && corridorNear <= 1 && corridorFar > 0 && corridorFar <= 1)
        require(ttcCriticalS > 0 && ttcWarningS >= ttcCriticalS && ttcWarningS.isFinite())
    }
}

/** One confirmed track. The newest history entry is the current detection. */
class ObservedTrack(val id: Int, val label: String, history: List<BoxSample>) {
    val history: List<BoxSample> = history.toList()
    init { require(label.isNotBlank() && this.history.isNotEmpty() && this.history.size <= 64) }
}

data class VisionHazard(
    val kind: VisionHazardKind,
    val severity: HazardSeverity,
    val bearingDeg: Double,
    val approximateDistanceM: Double?,
    val ttcS: Double?,
    val trackId: Int,
    val captureMs: Long,
    val detail: String?,
) {
    val dedupeKey: String get() = "${kind.id}:$trackId"
    val expiresMs: Long get() = captureMs + severity.lifetimeMs

    /** The desktop clock-direction phrase. Distances stay out because no calibration exists here. */
    fun phrase(): String {
        val label = detail?.let(VisionHazards.NAMES::get) ?: kind.label
        val text = "$label, ${clockHour(bearingDeg)} o'clock."
        return if (severity == HazardSeverity.CRITICAL) "Stop. $text" else text
    }
}

fun clockHour(bearingDeg: Double): Int =
    Math.floorMod(floor((bearingDeg + 15) / 30).toInt(), 12).let { if (it == 0) 12 else it }

class VisionHazards(private val rules: VisionRules = VisionRules()) {
    /** Results are in track order. [cameraStable] must be false whenever stability is unknown. */
    fun evaluate(
        width: Int, height: Int, captureMs: Long, tracks: List<ObservedTrack>, cameraStable: Boolean,
    ): List<VisionHazard> {
        require(width > 0 && height > 0)
        return tracks.mapNotNull { evaluate(width, height, captureMs, it, cameraStable) }
    }

    /** Distances at which the box would match the object's usual size, or null. */
    fun sizeRange(box: Box, label: String, width: Int, height: Int) =
        sizeRange(box, label, width, height, width / (2 * tan(Math.toRadians(rules.hfovDeg / 2))))

    private fun evaluate(
        width: Int, height: Int, captureMs: Long, track: ObservedTrack, stable: Boolean,
    ): VisionHazard? {
        // Traffic signals never become alerts or crossing advice.
        if (track.label == "traffic light" || track.history.last().captureMs != captureMs) return null
        val box = track.history.last().box
        val center = (box.left + box.right) / 2
        val focal = width / (2 * tan(Math.toRadians(rules.hfovDeg / 2)))
        val direction = Math.toDegrees(atan2(center * width - width / 2.0, focal))
        val range = sizeRange(box, track.label, width, height, focal)
        val low = range?.start
        val ttc = closingCourse(track.history, stable)
        val corridor = inCorridor(center, box.bottom)
        val vehicle = track.label in VEHICLES
        var distance = range?.let { (it.start + it.endInclusive) / 2 }
        var reportedTtc = ttc
        var kind = VisionHazardKind.OBSTACLE
        var severity = HazardSeverity.WARNING
        if (vehicle && ttc != null && abs(direction) <= 45 && ttc < rules.ttcCriticalS) {
            kind = VisionHazardKind.VEHICLE_APPROACHING; severity = HazardSeverity.CRITICAL
        } else if (vehicle && ((low != null && low < 4) || (corridor && ttc != null && ttc < rules.ttcWarningS))) {
            kind = VisionHazardKind.VEHICLE_NEAR
            if (corridor && low != null && low < 1.2) severity = HazardSeverity.CRITICAL
        } else if (track.label == "person" && corridor && ttc != null && ttc < 2.5) {
            kind = VisionHazardKind.PERSON_COLLISION
        } else if (track.label != "person" && corridor &&
            (if (low != null) low < 3 else box.bottom > 0.87 && box.bottom - box.top > 0.15)) {
            if (track.label in ANIMALS) kind = VisionHazardKind.ANIMAL
            if (low != null && low < 1.2) severity = HazardSeverity.CRITICAL
        } else if (track.label in DETAILED && stable && persistentObstruction(track.history)) {
            // A seated or partly visible person may not match a standing height range.
            distance = null; reportedTtc = null
        } else return null
        val detail = track.label.takeIf { kind == VisionHazardKind.OBSTACLE && it in DETAILED }
        return VisionHazard(kind, severity, direction, distance, reportedTtc, track.id, captureMs, detail)
    }

    private fun inCorridor(x: Double, y: Double): Boolean {
        val depth = (y - 0.48) / 0.52
        val width = rules.corridorFar + (rules.corridorNear - rules.corridorFar) * depth
        return depth in 0.0..1.0 && abs(x - 0.5) <= width / 2
    }

    /** Plausible range from typical object heights; unavailable for boxes cut off by the frame. */
    private fun sizeRange(box: Box, label: String, width: Int, height: Int, focal: Double): ClosedFloatingPointRange<Double>? {
        val sizes = HEIGHTS_M[label] ?: return null
        val h = (box.bottom - box.top) * height
        val w = (box.right - box.left) * width
        val full = box.left * width > 2 && (1 - box.right) * width > 2 &&
            box.top * height > 2 && (1 - box.bottom) * height > 2
        if (!full || h <= 2 || w / h <= 0.08 || w / h >= 5) return null
        return focal * sizes.first / h..focal * sizes.second / h
    }

    /** Apparent time to contact, only for persistent tracks likely to enter the corridor. */
    private fun closingCourse(history: List<BoxSample>, stable: Boolean): Double? {
        if (!stable || history.size < 4) return null
        val recent = history.takeLast(5)
        val elapsed = (recent.last().captureMs - recent.first().captureMs) / 1000.0
        if (elapsed < 0.18 || recent.zipWithNext().any { (a, b) -> b.captureMs - a.captureMs > 350 }) return null
        val ttc = collisionTime(recent) ?: return null
        val start = recent.first().box
        val end = recent.last().box
        if ((end.right - end.left) / (start.right - start.left) < 1.05) return null
        val ratios = recent.map { (it.box.right - it.box.left) / max(it.box.bottom - it.box.top, 1e-4) }
        if (ratios.max() > 1.45 * ratios.min()) return null
        val x0 = (start.left + start.right) / 2
        val x1 = (end.left + end.right) / 2
        if (abs(degrees(x1) - degrees(x0)) > 12) return null
        val projected = x1 + (x1 - x0) / elapsed * min(ttc, 1.3)
        return ttc.takeIf { inCorridor(projected, max(end.bottom, 0.57)) }
    }

    private fun degrees(x: Double): Double =
        (bearing(x, Calibration.ApproximateHorizontalFov(rules.hfovDeg), false) as Bearing.Approximate).degrees

    private fun collisionTime(samples: List<BoxSample>): Double? {
        val times = samples.map { (it.captureMs - samples.last().captureMs) / 1000.0 }
        val heights = samples.map { it.box.bottom - it.box.top }
        if (times.last() <= times.first() || heights.last() <= heights.first() * 1.03) return null
        val meanTime = times.average()
        val meanHeight = heights.average()
        val slope = times.indices.sumOf { (times[it] - meanTime) * (heights[it] - meanHeight) } /
            times.sumOf { (it - meanTime) * (it - meanTime) }
        return if (slope > 0) heights.last() / slope else null
    }

    private fun persistentObstruction(history: List<BoxSample>): Boolean {
        if (history.size < 4 || history.last().captureMs - history.first().captureMs < 300) return false
        if (history.zipWithNext().any { (a, b) -> b.captureMs - a.captureMs !in 1..350 }) return false
        return history.all { (_, box) ->
            box.left <= 0.5 && box.right >= 0.5 && box.right - box.left >= 0.18 && box.bottom >= 0.72 &&
                box.bottom - box.top >= 0.23 && inCorridor((box.left + box.right) / 2, box.bottom)
        }
    }

    companion object {
        /** Things whose base is normally on the floor. */
        val ON_FLOOR = setOf("person", "chair", "bench", "couch", "bed", "dining table", "toilet", "refrigerator", "suitcase",
            "fire hydrant", "parking meter", "bicycle", "car", "motorcycle", "bus", "truck", "dog", "horse", "cow")
        /** Spoken names; mirrors the obstacle_ messages on desktop. */
        val NAMES = mapOf(
            "person" to "Person",
            "chair" to "Chair",
            "bench" to "Bench",
            "couch" to "Sofa",
            "bed" to "Bed",
            "dining table" to "Table",
            "toilet" to "Toilet",
            "sink" to "Sink",
            "refrigerator" to "Fridge",
            "suitcase" to "Suitcase",
            "backpack" to "Bag",
            "handbag" to "Bag",
            "potted plant" to "Plant",
            "fire hydrant" to "Hydrant",
            "parking meter" to "Post",
        )
        private val VEHICLES = setOf("bicycle", "car", "motorcycle", "bus", "truck", "train")
        private val ANIMALS = setOf("cat", "dog", "horse", "cow")
        private val DETAILED = NAMES.keys
        /** Mirrors floodlight/core/data/object_sizes.yaml; the parity fixture checks it. */
        private val HEIGHTS_M = mapOf(
            "person" to (1.1 to 2.0), "car" to (1.2 to 2.0), "motorcycle" to (0.8 to 1.6),
            "bicycle" to (0.75 to 1.5), "bus" to (2.6 to 4.3), "truck" to (2.0 to 4.3),
            "train" to (2.8 to 4.5), "dog" to (0.2 to 0.9), "horse" to (1.2 to 1.9),
            "cow" to (1.1 to 1.8), "bench" to (0.45 to 1.2), "chair" to (0.5 to 1.2),
            "fire hydrant" to (0.4 to 0.9), "parking meter" to (0.8 to 1.5),
        )
    }
}
