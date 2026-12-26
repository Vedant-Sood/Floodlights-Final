package org.floodlight.replay.live

import org.junit.Assert.*
import org.junit.Test

class StatsTest {
    @Test fun percentilesUseNearestRank() {
        val r = Recorder()
        assertEquals(-1L, r.percentile(50)); assertEquals("none yet", r.text())
        for (x in 100 downTo 1) r.add(x.toLong())
        assertEquals(50L, r.percentile(50)); assertEquals(95L, r.percentile(95))
        assertEquals(100L, r.max()); assertEquals(100, r.count())
        val one = Recorder().apply { add(7) }
        assertEquals(7L, one.percentile(50)); assertEquals(7L, one.percentile(95))
    }
    @Test fun valuesOutsideTheBinsStayBounded() {
        val r = Recorder()
        r.add(-5); assertEquals(0L, r.percentile(50))
        r.add(Recorder.LIMIT.toLong()); assertEquals(Recorder.LIMIT.toLong(), r.percentile(95))
        r.add(Long.MAX_VALUE); r.add(50_000)
        assertEquals(Long.MAX_VALUE, r.max()); assertEquals("above the bins only the maximum is known", Long.MAX_VALUE, r.percentile(95))
        assertEquals(4, r.count())
    }
    @Test fun resetEmptiesEverything() {
        val s = Stats()
        s.startMs = 100; s.loadedMs = 150; s.objectResult(200); s.objectWork.add(5); s.offered.set(3); s.soundRejected.set(1)
        assertTrue(s.summary(300).contains("Start to first object result: 100 ms."))
        s.reset()
        assertEquals(Stats().summary(300), s.summary(300))
    }
    @Test fun concurrentAddsAreNotLost() {
        val s = Stats()
        val threads = (0 until 4).map { Thread { for (i in 0 until 5000) { s.objectWork.add(i % 100L); s.offered.incrementAndGet() } } }
        threads.forEach { it.start() }
        repeat(100) { s.summary(1) }
        threads.forEach { it.join() }
        assertEquals(20_000, s.objectWork.count()); assertEquals(20_000L, s.offered.get())
        assertEquals(49L, s.objectWork.percentile(50))
    }
    @Test fun rejectedShareIsReported() {
        val s = Stats()
        s.depthAccepted.set(3); s.depthRejected.set(1)
        assertTrue(s.summary(0).contains("depth 1 of 4 (25.0%)"))
    }
}
