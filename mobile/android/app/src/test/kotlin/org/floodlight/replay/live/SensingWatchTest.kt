package org.floodlight.replay.live

import org.floodlight.replay.live.SensingWatch.Companion.HOLD
import org.floodlight.replay.perception.PerceptionWorker.Status
import org.junit.Assert.*
import org.junit.Test

class SensingWatchTest {
    private val watch = SensingWatch()
    private var now = 1000L
    /** Runs for [ms] in half-second steps and returns what was said. */
    private fun run(ms: Long, problem: (Int) -> String?): List<String> {
        val out = mutableListOf<String>()
        repeat((ms / 500).toInt()) { i ->
            now += 500
            watch.observe(now, listOf(SensingWatch.Source(problem(i), "back")))?.let { out += it.text; watch.said(it, now) }
        }
        return out
    }

    @Test fun lastingProblemsAreSaidRepeatedAndClosed() {
        assertEquals(emptyList<String>(), run(10_000) { null })
        assertEquals("a short one is ignored", emptyList<String>(), run(3000) { "dark" })
        run(5000) { null }
        assertEquals(listOf("dark"), run(30_000) { "dark" })
        assertEquals("a reminder", listOf("dark"), run(40_000) { "dark" })
        assertEquals("not back at once", emptyList<String>(), run(3000) { null })
        assertEquals(listOf("back"), run(30_000) { null })
    }
    @Test fun aProblemThatComesAndGoesIsStillReported() {
        assertEquals("bad two thirds of the time", listOf("dark"), run(30_000) { if (it % 3 == 0) null else "dark" })
        assertEquals("good a third of the time is not back", emptyList<String>(), run(20_000) { if (it % 3 == 0) null else "dark" })
    }
    @Test fun nothingIsDecidedWhileHeld() {
        run(6000) { "dark" }
        assertEquals(emptyList<String>(), run(30_000) { HOLD })
        assertEquals(listOf("back"), run(6000) { null })
    }
    @Test fun anUnplayedNoticeIsOfferedAgain() {
        repeat(10) { now += 500; watch.observe(now, listOf(SensingWatch.Source("dark", "back"))) }
        assertNotNull(watch.observe(now, listOf(SensingWatch.Source("dark", "back"))))
        watch.reset()
        assertNull("a new start forgets", watch.observe(now + 500, listOf(SensingWatch.Source("dark", "back"))))
    }

    @Test fun aNoticeThatWasCutOffIsSaidAgain() {
        fun next(problem: String?): SensingWatch.Notice? { now += 500; return watch.observe(now, listOf(SensingWatch.Source(problem, "back"))) }
        repeat(8) { next("dark") }
        val first = next("dark")!!; watch.said(first, now)
        assertNull(next("dark")); watch.unsaid(first)
        val again = next("dark")!!; watch.said(again, now); assertNull(next("dark"))
        repeat(7) { next(null) }
        val back = next(null)!!; assertEquals("back", back.text); watch.said(back, now)
        watch.unsaid(back); assertEquals("back", next(null)?.text)
    }
    @Test fun remindersAreShortUnlessSomethingIsNew() {
        fun hear(ms: Long, problem: String?, last: Boolean = false): List<String> {
            val out = mutableListOf<String>()
            repeat((ms / 500).toInt()) { now += 500; watch.observe(now, listOf(SensingWatch.Source(problem, "back", last, "still")))?.let { out += it.text; watch.said(it, now) } }
            return out
        }
        assertEquals(listOf("dark", "still", "still"), hear(130_000, "dark"))
        assertEquals("another problem is named in full", listOf("blurry", "still"), hear(118_000, "blurry"))
        assertEquals("advice is repeated in full", listOf("gave up", "gave up"), hear(70_000, "gave up", last = true))
        assertEquals(listOf("back"), hear(10_000, null)); assertEquals(listOf("dark"), hear(10_000, "dark"))
    }
    @Test fun theLastWordIsNotHeldBackUntilTheReminder() {
        fun next(last: Boolean): String? { now += 500; return watch.observe(now, listOf(SensingWatch.Source(if (last) "gave up" else "dark", "back", last)))?.also { watch.said(it, now) }?.text }
        repeat(9) { next(false) }
        assertEquals(listOf("dark"), watch.problems)
        assertEquals("gave up", next(true))
        repeat(20) { assertNull("said once, then only as a reminder", next(true)) }
    }

    private fun shot(vision: Status? = Status.READY, issue: FrameIssue? = null, depth: Status? = Status.READY,
                     audio: Status? = Status.READY, silent: Boolean = false) =
        LiveSnapshot(vision, 0, emptyList(), 0, 0.0, issue, true, depth, 0, 0, emptyList(), audio, 0, 0, emptyList(), 0, silent)
    private fun problems(s: LiveSnapshot, heat: Int = 0, only: Boolean = false) = SensingWatch.sources(s, heat, only).map { it.problem }

    @Test fun eachKindOfTroubleHasOneMessage() {
        assertEquals(listOf(null, null, null), problems(shot()))
        assertEquals(listOf(FrameIssue.DARK.text, HOLD, null), problems(shot(issue = FrameIssue.DARK)))
        for (bad in listOf(null, Status.STALE, Status.FAILED, Status.UNAVAILABLE)) {
            assertTrue(problems(shot(vision = bad))[0]!!.startsWith("The camera is not"))
            assertEquals("the camera explains it", HOLD, problems(shot(vision = bad))[1])
            assertTrue(problems(shot(depth = bad))[1]!!.startsWith("Floor checks are not"))
            assertTrue(problems(shot(audio = bad))[2]!!.startsWith("The microphone is not"))
            assertNull("sounds are off on purpose", problems(shot(audio = bad), only = true)[2])
        }
        assertTrue(problems(shot(), heat = 3)[1]!!.startsWith("The phone is hot"))
        assertEquals("the app's own sound", HOLD, problems(shot(audio = Status.BUSY))[2])
        assertTrue(problems(shot(silent = true))[2]!!.startsWith("The microphone has picked up nothing"))
        assertTrue(problems(shot(silent = true).copy(blocked = true))[2]!!.startsWith("The microphone is turned off"))
    }
}
