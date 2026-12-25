package org.floodlight.replay.read

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import org.floodlight.replay.capture.Pixels
import org.floodlight.replay.live.LiveModel
import org.floodlight.replay.live.ModelOutput
import org.floodlight.replay.read.TextReader.P
import org.floodlight.replay.tools.Colors
import org.junit.Assert.*
import org.junit.Test

/** Geometry and decoding with fake models; the phone test uses the real ones. */
class TextReaderTest {
    @Test fun findsTiltedAreas() {
        val map = FloatArray(200 * 100); val a = Math.toRadians(10.0)
        for (y in 0 until 100) for (x in 0 until 200) {
            val u = (x - 100) * cos(a) + (y - 50) * sin(a); val v = -(x - 100) * sin(a) + (y - 50) * cos(a)
            if (abs(u) <= 60 && abs(v) <= 8) map[y * 200 + x] = 0.9f
        }
        map[5] = 0.9f
        val area = TextReader.areas(map, 200, 100).single()
        assertEquals(10.0, Math.toDegrees(area.angle), 1.0)
        assertEquals(100.0, area.center.x, 1.5); assertEquals(50.0, area.center.y, 1.5)
        assertTrue(area.width in 130.0..150.0 && area.height in 34.0..44.0)
    }
    @Test fun ordersLinesInReadingDirection() {
        fun piece(text: String, x: Double, y: Double, angle: Double = 0.0) = TextReader.Piece(text, 1.0, P(x, y), 20.0, angle)
        assertEquals("one two\nthree", TextReader.arrange(listOf(piece("three", 50.0, 90.0), piece("two", 200.0, 42.0), piece("one", 50.0, 40.0))))
        // Sideways text runs down the picture, and its next line is to the left.
        val side = Math.PI / 2
        assertEquals("one\ntwo", TextReader.arrange(listOf(piece("two", 40.0, 50.0, side), piece("one", 90.0, 50.0, side))))
        assertEquals("", TextReader.arrange(emptyList()))
    }
    @Test fun decodesRepeatsBlanksAndSpaces() {
        val finder = object : LiveModel {
            override fun run(shape: LongArray, input: FloatArray) = ModelOutput(longArrayOf(1, 1, shape[2], shape[3]), FloatArray((shape[2] * shape[3]).toInt()).also {
                for (y in 300 until 340) for (x in 200 until 500) it[y * shape[3].toInt() + x] = 1f
            })
            override fun close() = Unit
        }
        val reader = object : LiveModel {
            override fun run(shape: LongArray, input: FloatArray): ModelOutput {
                val steps = intArrayOf(1, 1, 0, 1, 3, 2)
                return ModelOutput(longArrayOf(1, 6, 4), FloatArray(24).also { for ((i, c) in steps.withIndex()) it[i * 4 + c] = 0.95f })
            }
            override fun close() = Unit
        }
        assertEquals("AA B", TextReader(finder, reader, listOf("A", "B")).read(Pixels(960, 960, IntArray(960 * 960))))
    }
    @Test fun namesColors() {
        assertEquals(listOf("red", "dark blue", "white", "black", "brown", "yellow", "light green"),
            listOf(Colors.name(210, 30, 30), Colors.name(20, 30, 90), Colors.name(240, 240, 238), Colors.name(20, 20, 20),
                Colors.name(120, 75, 40), Colors.name(240, 220, 40), Colors.name(170, 230, 170)))
    }
}
