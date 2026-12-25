package org.floodlight.replay.hazards

import org.floodlight.replay.tracking.BoxSample
import org.floodlight.replay.vision.Box

/** Launcher check of the ported rules on invented boxes. Text only; no sensor, model or sound. */
object HazardRuleDiagnostic {
    private fun growing(startHeight: Double, step: Double) = List(5) { i ->
        val half = (startHeight + step * i) / 2
        BoxSample(i * 100L, Box(0.5 - half, 0.6 - half, 0.5 + half, 0.6 + half))
    }

    /** Returns the phrases, or null when the outcome is not the expected one. */
    @JvmStatic fun run(): String? {
        val rules = VisionHazards()
        val approaching = ObservedTrack(1, "car", growing(0.2, 0.02))
        val distantCar = ObservedTrack(2, "car", growing(0.1, 0.0))
        val signal = ObservedTrack(3, "traffic light", growing(0.2, 0.02))
        val chair = ObservedTrack(4, "chair", List(5) { BoxSample(it * 100L, Box(0.35, 0.4, 0.65, 0.9)) })
        val tracks = listOf(approaching, distantCar, signal, chair)
        val stable = rules.evaluate(640, 360, 400, tracks, true).map { it.phrase() }
        val expected = listOf("Stop. Vehicle, 12 o'clock.", "Chair, 12 o'clock.")
        val unstable = rules.evaluate(640, 360, 400, listOf(approaching), false)
        return stable.joinToString(" ").takeIf { stable == expected && unstable.none { it.ttcS != null } }
    }
}
