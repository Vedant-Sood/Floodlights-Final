package org.floodlight.replay.earcons

import org.junit.Assert.*
import org.junit.Test

class EarconsTest {
    @Test fun samplesMatchTheDesktopSynthesizer() {
        val rows = javaClass.getResource("/earcons/desktop-earcons.csv")!!.readText().lines()
            .filter { it.isNotBlank() && !it.startsWith("#") }.map { it.split(",") }
        assertEquals(Earcon.entries.map { it.name.lowercase() }.toSet(), rows.map { it[0] }.toSet())
        for ((name, group) in rows.groupBy { it[0] }) {
            val actual = Earcon.valueOf(name.uppercase()).synthesize()
            for (row in group) {
                assertEquals(name, row[1].toInt(), actual.size)
                assertEquals("$name[${row[2]}]", row[3].toDouble(), actual[row[2].toInt()], 1e-7)
            }
        }
    }
    @Test fun tonesAreShortQuietAndStartAndEndAtRest() {
        for (earcon in Earcon.entries) {
            val pcm = earcon.pcm16()
            assertTrue(earcon.name, pcm.size <= Earcon.RATE / 2)
            assertTrue(earcon.name, pcm.all { it in -13107..13107 } && pcm.any { it > 10000 })
            assertEquals(earcon.name, 0, pcm.first().toInt())
            assertTrue(earcon.name, kotlin.math.abs(pcm.last().toInt()) < 200)
        }
    }
}
