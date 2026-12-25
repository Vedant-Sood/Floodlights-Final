package org.floodlight.replay.rooms

import org.junit.Assert.*
import org.junit.Test

class RoomsTest {
    private val groups = Rooms.parse("# names\nkitchen|1,2\nhallway|3\n")
    @Test fun addsCategoriesAndNeedsAClearLead() {
        val raw = FloatArray(365).also { it[1] = 6f; it[2] = 6f; it[3] = 5f }
        val scores = Rooms.scores(raw, groups)
        assertTrue(scores.getValue("kitchen") > 0.6); assertEquals("kitchen", Rooms.best(scores))
        assertNull("too close", Rooms.best(mapOf("kitchen" to 0.4, "hallway" to 0.3))); assertNull("too weak", Rooms.best(mapOf("kitchen" to 0.2, "hallway" to 0.0)))
    }
    @Test fun turnsThePictureUpright() {
        // Top left red, top right green, bottom left blue, bottom right black.
        val bgr = byteArrayOf(0, 0, -1, 0, -1, 0, -1, 0, 0, 0, 0, 0)
        fun corner(turn: Int, x: Int, y: Int): String {
            val input = Rooms.input(turn, 2, 2, bgr); val n = Rooms.SIDE * Rooms.SIDE
            return listOf("red", "green", "blue").withIndex().firstOrNull { input[it.index * n + y * Rooms.SIDE + x] > 1 }?.value ?: "black"
        }
        val far = Rooms.SIDE - 1
        assertEquals("red", corner(0, 0, 0)); assertEquals("green", corner(0, far, 0))
        assertEquals("clockwise", "red", corner(90, far, 0)); assertEquals("blue", corner(90, 0, 0))
        assertEquals("red", corner(180, far, far)); assertEquals("red", corner(270, 0, far))
    }
}
