package org.floodlight.replay.live

import org.floodlight.replay.audio.events.FixtureAudioCategory
import org.floodlight.replay.audio.events.FixtureAudioCategory.HORN
import org.floodlight.replay.hazards.HazardSeverity
import org.floodlight.replay.hazards.VisionHazard
import org.floodlight.replay.hazards.VisionHazardKind
import org.junit.Assert.*
import org.junit.Test

/** Generated hazards only. */
class SoundFusionTest {
    @Test fun matchesDesktopOnGeneratedHazards() {
        val rows = checkNotNull(javaClass.getResource("/parity/desktop-fusion.csv")).readText().lines()
            .filter { it.isNotBlank() && !it.startsWith("#") }
        val outcomes = mutableMapOf<String, Int>()
        for (row in rows) {
            val f = row.split("|")
            val vision = VisionHazard(VisionHazardKind.entries.single { it.id == f[0] }, HazardSeverity.valueOf(f[1]),
                f[2].toDouble(), null, f[3].toDoubleOrNull(), 7, 5000, null)
            val cues = f[5].split(";").filter { it.isNotEmpty() }.map { cue ->
                val (kind, bearing, after) = cue.split(":")
                SoundCue(FixtureAudioCategory.valueOf(kind.uppercase()), 5000 + after.toLong(), bearing.toDoubleOrNull())
            }
            val out = SoundFusion.fuse(vision, cues, f[4].toInt())
            assertEquals(row, f[6], out.severity.name)
            assertEquals("only the severity may change", vision, out.copy(severity = vision.severity))
            assertTrue("never lowered", out.severity >= vision.severity)
            // The same warning without sound, or with sound of unknown direction, stays as it was.
            assertEquals(vision, SoundFusion.fuse(vision, emptyList(), 1))
            assertEquals(vision, SoundFusion.fuse(vision, cues.map { it.copy(bearingDeg = null) }, 1))
            outcomes.merge("${f[1]} ${f[6]} ${f[7]}", 1, Int::plus)
        }
        assertEquals("every outcome is covered: $outcomes",
            setOf("WARNING WARNING vision", "WARNING CRITICAL fused", "CRITICAL CRITICAL vision", "CRITICAL CRITICAL fused"), outcomes.keys)
    }

    private val car = VisionHazard(VisionHazardKind.VEHICLE_NEAR, HazardSeverity.WARNING, 5.0, null, 4.0, 1, 5000, null)
    @Test fun oldOrMissingSoundChangesNothing() {
        val fusion = SoundFusion(600)
        assertSame(car, fusion.apply(car, 5100, 1))
        fusion.heard(listOf(SoundCue(HORN, 4600, 5.0)))
        assertEquals(HazardSeverity.CRITICAL, fusion.apply(car, 5200, 1).severity)
        assertSame("the live app does not know which vehicle it is", car, fusion.apply(car, 5200))
        assertSame("too old", car, fusion.apply(car, 5201, 1))
        fusion.heard(listOf(SoundCue(HORN, 5000, 5.0))); fusion.clear()
        assertSame(car, fusion.apply(car, 5100, 1))
        fusion.heard(List(500) { SoundCue(HORN, 5000) } + SoundCue(HORN, 5000, 5.0))
        assertEquals(HazardSeverity.CRITICAL, fusion.apply(car, 5100, 1).severity)
    }
}
