package org.floodlight.replay.hazards

import org.floodlight.replay.tracking.BoxSample
import org.floodlight.replay.vision.Box
import org.junit.Assert.*
import org.junit.Test

class VisionHazardsTest {
    private fun number(text: String) = if (text == "-") null else text.toDouble()
    private fun close(message: String, expected: Double?, actual: Double?) =
        if (expected == null || actual == null) assertEquals(message, expected, actual)
        else assertEquals(message, expected, actual, 1e-6 * maxOf(1.0, kotlin.math.abs(expected)))

    @Test fun rulesAndPhrasesMatchDesktopOnGeneratedTracks() {
        val rows = javaClass.getResource("/hazards/desktop-vision-rules.csv")!!.readText().lines()
            .filter { it.isNotBlank() && !it.startsWith("#") }
        val seen = mutableSetOf<String>()
        for (row in rows) {
            val f = row.split("|")
            val history = f[5].split(";").map { sample ->
                val v = sample.split(":")
                BoxSample(v[0].toLong(), Box(v[1].toDouble(), v[2].toDouble(), v[3].toDouble(), v[4].toDouble()))
            }
            val track = ObservedTrack(f[0].toInt(), f[1], history)
            val found = VisionHazards().evaluate(f[2].toInt(), f[3].toInt(), history.last().captureMs, listOf(track), f[4] == "1")
            if (f[6] == "none") { assertTrue(row, found.isEmpty()); seen += "none"; continue }
            val hazard = found.single()
            assertEquals(row, f[6], hazard.kind.id)
            assertEquals(row, f[7], hazard.severity.name)
            close(row, number(f[8]), hazard.bearingDeg)
            close(row, number(f[9]), hazard.approximateDistanceM)
            close(row, number(f[10]), hazard.ttcS)
            assertEquals(row, f[11], hazard.detail ?: "-")
            assertEquals(row, f[12], hazard.phrase())
            assertEquals(row, f[13], hazard.dedupeKey)
            assertEquals(row, f[14].toLong(), hazard.expiresMs)
            seen += hazard.kind.id + ":" + hazard.severity
        }
        assertTrue("fixture must reach every rule outcome: $seen", seen.containsAll(listOf("none",
            "vehicle_approaching:CRITICAL", "vehicle_near:WARNING", "vehicle_near:CRITICAL", "person_collision:WARNING",
            "animal:WARNING", "animal:CRITICAL", "obstacle:WARNING", "obstacle:CRITICAL")))
    }

    @Test fun trafficSignalsAndStaleTracksNeverAlert() {
        val history = List(5) { BoxSample(it * 100L, Box(0.3, 0.3, 0.7, 0.9 + it * 0.01)) }
        val rules = VisionHazards()
        assertTrue(rules.evaluate(640, 360, 400, listOf(ObservedTrack(1, "traffic light", history)), true).isEmpty())
        assertTrue(rules.evaluate(640, 360, 500, listOf(ObservedTrack(1, "car", history)), true).isEmpty())
    }

    @Test fun launcherDiagnosticProducesTheExpectedPhrases() =
        assertEquals("Stop. Vehicle, 12 o'clock. Chair, 12 o'clock.", HazardRuleDiagnostic.run())

    @Test fun clockHoursWrap() = assertEquals(listOf(12, 1, 11, 3, 9), listOf(0.0, 15.0, -16.0, 90.0, -90.0).map(::clockHour))
}
