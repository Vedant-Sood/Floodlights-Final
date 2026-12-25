package org.floodlight.replay.pace

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import org.floodlight.replay.vision.Box
import org.junit.Assert.*
import org.junit.Test

/** Made-up motion and geometry; walking accuracy needs a person. */
class PaceTest {
    @Test fun averagesBelievablePacesOnly() {
        assertEquals(0.72, Pace.length(10, 7.2)!!, 1e-9)
        assertNull(Pace.length(10, 1.0)); assertNull(Pace.length(10, 20.0)); assertNull(Pace.length(0, 5.0))
        assertEquals(7.2, Pace.meters("7,2 m")!!, 1e-9); assertEquals(7.3152, Pace.meters("24 ft")!!, 1e-9); assertNull(Pace.meters("ten"))
        assertEquals("In about 40 meters or 57 paces. Turn.", Pace.addTo("In about 40 meters. Turn.", 0.7)); assertEquals("x", Pace.addTo("x", null))
    }
    @Test fun countsRegularStepsAndIgnoresStillness() {
        val still = StepCounter(); val walk = StepCounter()
        for (i in 0 until 500) {
            val t = i * 20_000_000L
            still.add(t, 0.05f * (i % 3), 9.81f, 0f)
            // Ten steps at 1.8 a second, then standing.
            val seconds = i * 0.02
            walk.add(t, 0f, (9.81 + if (seconds in 1.0..(1 + 10 / 1.8)) 2.5 * sin(2 * PI * 1.8 * (seconds - 1)) else 0.0).toFloat(), 0f)
        }
        assertEquals(0, still.steps); assertEquals(10, walk.steps)
    }
    @Test fun floorDistanceFollowsTilt() {
        // Upright phone: the top edge points up. Leaning forward by a degrees looks down by a degrees.
        fun ranger(tilt: Double) = Ranger(0.7, 1.4) { doubleArrayOf(0.0, cos(Math.toRadians(tilt)), sin(Math.toRadians(tilt))) }
        assertNull("horizon", ranger(0.0).floorDistance(0.5, 0.5, 50.0, 65.0))
        assertEquals(1.4, ranger(45.0).floorDistance(0.5, 0.5, 50.0, 65.0)!!, 1e-6)
        assertEquals(1.4 / Math.tan(Math.toRadians(32.5)), ranger(0.0).floorDistance(0.5, 1.0, 50.0, 65.0)!!, 1e-6)
        assertNull(Ranger(0.7, 1.4) { null }.floorDistance(0.5, 1.0, 50.0, 65.0))
    }
    @Test fun wordsAreCautiousAboutRaisedAndCutOffObjects() {
        val r = Ranger(0.7, 1.4) { doubleArrayOf(0.0, 1.0, 0.0) }
        assertEquals("within 4 paces", r.words(Box(0.4, 0.3, 0.6, 1.0), true, null, 50.0, 65.0))
        assertEquals("about 4 paces", r.words(Box(0.4, 0.3, 0.6, 0.9), true, null, 50.0, 65.0))
        assertEquals("about 2 paces", r.words(Box(0.4, 0.3, 0.6, 0.9), true, 1.0..1.5, 50.0, 65.0))
        assertNull("height unknown", r.words(Box(0.4, 0.3, 0.6, 0.9), false, null, 50.0, 65.0))
    }
}
