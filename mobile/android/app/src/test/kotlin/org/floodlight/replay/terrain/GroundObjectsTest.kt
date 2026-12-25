package org.floodlight.replay.terrain

import org.floodlight.replay.vision.Box
import org.junit.Assert.*
import org.junit.Test

/** Generated depth planes only. */
class GroundObjectsTest {
    private class Case(val name: String, val boxes: List<Box>, val spans: String, val plane: FloatArray)
    private val cases = checkNotNull(javaClass.getResource("/terrain/desktop-ground-objects.csv")).readText().lines()
        .filter { it.isNotBlank() && !it.startsWith("#") }.map { line ->
            val part = line.split("|")
            Case(part[0], part[1].split(";").filter { it.isNotEmpty() }.map { box ->
                val v = box.split(":").map(String::toDouble); Box(v[0], v[1], v[2], v[3])
            }, part[2], part[3].split(" ").map { (it.toDouble() / 1000).toFloat() }.toFloatArray())
        }

    @Test fun matchesDesktopOnGeneratedPlanes() {
        assertEquals(10, cases.size)
        for (case in cases) {
            val depth = (normalizeRelativeFixture(RelativeDepth(54, 96, case.plane)) as RelativeNormalization.Ready).depth
            val found = GroundObjects.find(depth, case.boxes)
            val text = found?.joinToString(";") { String.format(java.util.Locale.ROOT, "%.6f:%.6f", it.left, it.right) } ?: "none"
            assertEquals(case.name, case.spans, text)
        }
    }
    @Test fun estimatesWhereAnObjectMeetsTheFloor() {
        // An upright shape has the depth of the floor row at its foot, here row 44 of 54.
        val plane = FloatArray(54 * 96) { i -> val row = i / 96; val col = i % 96; if (row in 20..44 && col in 40..55) 44f else maxOf(row, 12).toFloat() }
        val depth = (normalizeRelativeFixture(RelativeDepth(54, 96, plane)) as RelativeNormalization.Ready).depth
        assertEquals(44.5 / 54, GroundObjects.find(depth, emptyList())!!.single().base, 0.02)
    }
    @Test fun needsThreePicturesWithoutAGap() {
        val stool = cases.first { it.name == "stool" }.plane; val empty = cases.first { it.name == "empty" }.plane
        val tracker = GroundObjectTracker()
        fun see(plane: FloatArray, t: Long) = tracker.observe(54, 96, plane, emptyList(), t)
        assertNull(see(stool, 0)); assertNull(see(stool, 400)); assertEquals(0.5, see(stool, 800)!!.center, 0.05)
        assertNull(see(empty, 1200)); assertNull(see(stool, 1600)); assertNull(see(stool, 2000))
        assertNull("a long gap starts again", see(stool, 3000))
    }
}
