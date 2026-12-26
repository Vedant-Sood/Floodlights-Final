package org.floodlight.replay.live

import java.util.Random
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import org.floodlight.replay.perception.PerceptionWorker.Status
import org.floodlight.replay.vision.Box
import org.floodlight.replay.yolox.YoloXFixtureAdapter.ClassSpec
import org.junit.Assert.*
import org.junit.Test

/** Fake models and an artificial clock; no camera, microphone or runtime. */
class LiveSessionTest {
    private val now = AtomicLong(10_000_000_000)
    private val closes = AtomicLong()
    private val fail = AtomicBoolean()
    @Volatile private var hornScore = 0f
    @Volatile private var chairScore = 0.9f
    @Volatile private var stool = false
    @Volatile private var stall: CountDownLatch? = null
    private val depthRuns = AtomicLong()
    private val waiting = AtomicLong()

    private inner class Fake(val body: (LongArray, FloatArray) -> ModelOutput) : LiveModel {
        override fun run(shape: LongArray, input: FloatArray): ModelOutput { check(!fail.get()); return body(shape, input) }
        override fun close() { closes.incrementAndGet() }
    }
    /** One centered chair box, 200 by 260 pixels on the 416 canvas, for a 640 by 480 frame. */
    private val detector = Fake { _, _ ->
        stall?.let { waiting.incrementAndGet(); it.await() }
        val out = FloatArray(3549 * 85)
        val row = 3380 + 7 * 13 + 6
        out[row * 85] = 0.5f; out[row * 85 + 1] = -0.75f
        out[row * 85 + 2] = Math.log(200 / 32.0).toFloat(); out[row * 85 + 3] = Math.log(170 / 32.0).toFloat()
        out[row * 85 + 4] = 1f; out[row * 85 + 5 + 56] = chairScore
        ModelOutput(longArrayOf(1, 3549, 85), out)
    }
    private val depth = Fake { shape, _ ->
        val rows = shape[2].toInt(); val columns = shape[3].toInt()
        // With a stool: a level floor and one upright shape in the middle, inside the chair's box.
        val plane = FloatArray(rows * columns) { i ->
            val row = i / columns * 54 / rows; val column = i % columns * 96 / columns
            if (!stool) i.toFloat() else if (row in 20..44 && column in 40..55) 44f else maxOf(row, 12).toFloat()
        }
        depthRuns.incrementAndGet()
        ModelOutput(longArrayOf(1, shape[2], shape[3]), plane)
    }
    private val audio = Fake { _, _ -> ModelOutput(longArrayOf(1, 521), FloatArray(521).also { it[302] = hornScore }) }
    private val inference = LiveInference(LiveModelSet(detector, depth, audio), listOf(ClassSpec(56, "chair", 0.45f)))
    private fun session() = LiveSession(inference, listOf(302 to "Vehicle horn, car horn, honking"), now::get)

    private val noise = ByteArray(640 * 480 * 3).also { data ->
        val random = Random(3)
        for (y in 0 until 480 step 8) for (x in 0 until 640 step 8) {
            val v = random.nextInt(200) + 28
            for (j in 0 until 8) for (i in 0 until 8) for (c in 0..2) data[((y + j) * 640 + x + i) * 3 + c] = v.toByte()
        }
    }
    private companion object { val STUCK_MS = 300L }
    private fun eventually(what: String, test: () -> Boolean) {
        val until = System.nanoTime() + 5_000_000_000
        while (!test()) { assertTrue(what, System.nanoTime() < until); Thread.sleep(2) }
    }
    private fun show(s: LiveSession, generation: Long, frames: Int): List<LiveAlert> {
        val alerts = mutableListOf<LiveAlert>()
        repeat(frames) {
            val capture = now.addAndGet(100_000_000)
            now.addAndGet(20_000_000)
            // Like a real camera, no two pictures are exact copies.
            noise[0] = (noise[0] + 1).toByte()
            s.frame(generation, capture, 0, 640, 480, noise)
            eventually("frame processed") { s.idle() && s.snapshot().visionAgeMs == 20L }
            s.nextAlert(null)?.let(alerts::add)
        }
        return alerts
    }

    @Test fun steadyChairInTheWayBecomesOneCooledDownAlert() {
        session().use { s ->
            s.cameraStart(1, 70.0, 55.0)
            val alerts = show(s, 1, 8)
            assertEquals(listOf("Stop. Chair, 12 o'clock."), alerts.map { it.text })
            val shown = s.snapshot()
            assertEquals(Status.READY, shown.vision)
            assertEquals(listOf("chair 90 percent, ahead"), shown.objects)
            assertTrue(shown.cameraStable)
            now.addAndGet(5_000_000_000)
            assertEquals("old results are not shown as current", Status.STALE, s.snapshot().vision)
            assertTrue(s.snapshot().objects.isEmpty())
            assertNull(s.nextAlert(null))
        }
    }
    @Test fun unknownOrFutureCaptureTimeIsUnavailable() {
        session().use { s ->
            s.cameraStart(1, 70.0, 55.0)
            for (stamp in longArrayOf(-1, now.get() + 1)) {
                s.frame(1, stamp, 0, 640, 480, noise)
                assertEquals(Status.UNAVAILABLE, s.snapshot().vision)
                assertEquals(Status.UNAVAILABLE, s.snapshot().depth)
            }
        }
    }
    @Test fun stoppedAndOldSourcesPublishNothing() {
        session().use { s ->
            s.cameraStart(1, 70.0, 55.0); show(s, 1, 2)
            s.cameraStop()
            s.frame(1, now.get(), 0, 640, 480, noise)
            assertNull(s.snapshot().vision); assertNull(s.nextAlert(null))
            s.cameraStart(2, 70.0, 55.0)
            s.frame(1, now.get(), 0, 640, 480, noise)
            Thread.sleep(50)
            assertNull(s.snapshot().vision)
        }
    }
    @Test fun modelFailureIsReportedAndANewStartRecovers() {
        session().use { s ->
            s.cameraStart(1, 70.0, 55.0)
            fail.set(true)
            s.frame(1, now.get() - 1, 0, 640, 480, noise)
            eventually("failure shown") { s.snapshot().vision == Status.FAILED }
            fail.set(false)
            s.cameraStart(2, 70.0, 55.0)
            eventually("idle") { s.idle() }
            show(s, 2, 2)
            assertEquals(Status.READY, s.snapshot().vision)
        }
    }
    /** Depth keeps running while the detector is stuck, so its last boxes grow old. */
    private fun depthOnly(s: LiveSession, frames: Int): List<LiveAlert> {
        val alerts = mutableListOf<LiveAlert>()
        repeat(frames) {
            val before = depthRuns.get()
            val capture = now.addAndGet(300_000_000)
            now.addAndGet(20_000_000)
            s.frame(1, capture, 0, 640, 480, noise)
            eventually("depth ran") { depthRuns.get() > before }
            Thread.sleep(40)
            s.nextAlert(null)?.let(alerts::add)
        }
        return alerts
    }
    @Test fun floorWarningsNeedAFreshObjectResult() {
        stool = true; chairScore = 0f
        session().use { s ->
            s.cameraStart(1, 70.0, 55.0)
            assertEquals("the scene can warn", listOf("Obstacle, 12 o'clock."), show(s, 1, 16).map { it.text }.distinct())
        }
        chairScore = 0.9f
        val stuck = CountDownLatch(1)
        session().use { s ->
            s.cameraStart(1, 70.0, 55.0)
            assertFalse(show(s, 1, 8).any { it.key == "obstacle:floor" })
            stall = stuck
            try {
                val alerts = depthOnly(s, 8)
                assertTrue("warned from old boxes: $alerts", alerts.none { it.key == "obstacle:floor" })
                assertTrue(s.snapshot().terrain.isEmpty())
            } finally { stall = null; stuck.countDown() }
        }
    }
    @Test fun speedIsNotShownForOldResults() {
        session().use { s ->
            s.cameraStart(1, 70.0, 55.0); show(s, 1, 5)
            assertTrue(s.snapshot().visionFps > 1)
            now.addAndGet(3_000_000_000)
            assertEquals(0.0, s.snapshot().visionFps, 0.0)
        }
    }
    @Test fun modelsCloseOnlyAfterRunningWork() {
        val s = session(); val done = AtomicBoolean()
        s.close { done.set(true) }
        eventually("cleanup") { done.get() }
        s.frame(1, now.get(), 0, 640, 480, noise)
        assertNull(s.snapshot().vision)
    }
    @Test fun aStuckModelIsNotFreedWhileItRuns() {
        val stuck = CountDownLatch(1); stall = stuck
        val s = session(); val done = AtomicBoolean()
        s.cameraStart(1, 70.0, 55.0); s.frame(1, now.get() - 1, 0, 640, 480, noise)
        // Closing earlier would skip the model instead of catching it in the middle.
        eventually("model running") { waiting.get() == 1L }
        s.close { done.set(true) }
        Thread.sleep(STUCK_MS)
        assertFalse(done.get())
        stall = null; stuck.countDown()
        eventually("freed afterwards") { done.get() }
    }

    @Volatile private var level: Short = 1000
    @Test fun onlyLastingSilenceIsReported() {
        session().use { s ->
            s.audioStart(5); hear(s, 5, 20)
            assertFalse(s.snapshot().silent)
            level = 0; hear(s, 5, 500)
            assertFalse("a quiet room can give exact zeros", s.snapshot().silent)
            hear(s, 5, 150); assertTrue(s.snapshot().silent)
            level = 1; hear(s, 5, 20)
            assertFalse("very quiet is not silent", s.snapshot().silent)
            assertFalse(s.snapshot().blocked); s.microphoneBlocked = true; assertTrue(s.snapshot().blocked)
            s.audioStop(); assertFalse(s.snapshot().blocked)
        }
    }

    private var frames = 0L
    private fun hear(s: LiveSession, generation: Long, blocks: Int, skip: Int = 0, anchored: Boolean = true): List<LiveAlert> {
        val alerts = mutableListOf<LiveAlert>()
        frames += skip
        repeat(blocks) {
            now.addAndGet(100_000_000)
            val start = frames; frames += 1600
            s.audio(generation, ShortArray(1600) { level }, 1600, start, if (anchored) frames else -1, if (anchored) now.get() else -1)
            eventually("block processed") { s.idle() }
            s.nextAlert(null)?.let(alerts::add)
        }
        return alerts
    }
    @Test fun repeatedHornAlertsWithoutDirectionAndSilenceDoesNot() {
        session().use { s ->
            s.audioStart(5)
            assertTrue(hear(s, 5, 20).isEmpty())
            eventually("windows") { s.snapshot().audio == Status.READY }
            hornScore = 0.6f
            assertEquals(listOf("Horn."), hear(s, 5, 20).map { it.text }.distinct())
            assertEquals(0, s.snapshot().audioRestarts)
        }
    }
    /** Pictures and sound together, 100 ms apart. Alerts are collected only when [pop] is set. */
    private fun both(s: LiveSession, steps: Int, pop: Boolean = true): List<LiveAlert> {
        val alerts = mutableListOf<LiveAlert>()
        repeat(steps) {
            now.addAndGet(100_000_000)
            val start = frames; frames += 1600
            s.audio(5, ShortArray(1600) { level }, 1600, start, frames, now.get())
            noise[0] = (noise[0] + 1).toByte()
            s.frame(1, now.get(), 0, 640, 480, noise)
            eventually("step processed") { s.idle() && s.snapshot().visionAgeMs == 0L }
            if (pop) s.nextAlert(null)?.let(alerts::add)
        }
        return alerts
    }
    private fun List<LiveAlert>.seen() = filter { it.key != "horn:unknown" }.map { Triple(it.text, it.severity, it.key) }
    @Test fun soundNeverChangesCameraAlerts() {
        val alone = session().use { s -> s.cameraStart(1, 70.0, 55.0); both(s, 40) }
        hornScore = 0.9f
        val heard = session().use { s -> s.cameraStart(1, 70.0, 55.0); s.audioStart(5); both(s, 40) }
        assertTrue(alone.isNotEmpty()); assertTrue(heard.any { it.key == "horn:unknown" })
        assertEquals(alone.seen(), heard.seen())
    }
    @Test fun losingOneSenseKeepsTheWarningsOfTheOther() {
        hornScore = 0.9f
        for (lostSound in listOf(true, false)) session().use { s ->
            s.cameraStart(1, 70.0, 55.0); s.audioStart(5)
            both(s, 25, pop = false)
            if (lostSound) s.audioStop() else s.cameraStop()
            val kept = generateSequence { s.nextAlert(null) }.map { it.key }.toList()
            assertEquals("sound lost: $lostSound, kept $kept", !lostSound, "horn:unknown" in kept)
            assertEquals("sound lost: $lostSound, kept $kept", lostSound, kept.any { it != "horn:unknown" })
        }
    }
    @Test fun aHornIsHeardInTheGapBetweenTwoParts() {
        session().use { s ->
            s.audioStart(5); hornScore = 0.9f
            s.outputActive(true)
            assertTrue(hear(s, 5, 40).isEmpty())
            s.outputActive(false)
            val alerts = hear(s, 5, (LongAnswer.LISTEN_MS / 100).toInt())
            assertEquals(listOf("Horn."), alerts.map { it.text }.distinct())
        }
    }
    @Test fun longAnswersPauseAndResume() {
        val text = (1..30).joinToString(" ") { "This is sentence number $it." } + " " + "x".repeat(300)
        val parts = LongAnswer.split(text)
        assertTrue(parts.all { it.length <= LongAnswer.PART })
        assertEquals("no text is lost", text.filter { it != ' ' }, parts.joinToString("").filter { it != ' ' })
        val answer = LongAnswer("One. ".repeat(60), 2500)
        val first = answer.next(0, false)
        assertNotNull("the first part starts at once", first)
        assertNull(answer.next(100, true)); assertNull(answer.next(5000, false)); assertNull(answer.next(7400, false))
        assertNotNull(answer.next(7500, false))
        val again = LongAnswer("Two words. ".repeat(40), 2500)
        val cut = again.next(0, false); again.interrupted()
        assertEquals("a cut-off part is repeated", cut, again.next(3000, false))
    }
    @Test fun anUnplayedAlertIsTriedAgainSoon() {
        val a = AlertArbiter()
        a.submit(alert("w", AlertSeverity.WARNING), 0)
        val lost = a.pop(0, null)!!; a.missed(lost, 0)
        a.submit(alert("w", AlertSeverity.WARNING), 500); assertNull("not many times a second", a.pop(500, null))
        a.submit(alert("w", AlertSeverity.WARNING), 1000); assertNotNull(a.pop(1000, null))
        a.submit(alert("w", AlertSeverity.WARNING), 2100); assertNull("a played one keeps its cooldown", a.pop(2100, null))
        a.submit(alert("answer:route:1", AlertSeverity.INFO), 3000); a.submit(alert("answer::2", AlertSeverity.INFO), 3001)
        a.cancel("answer:route:")
        assertEquals("answer::2", a.pop(3002, null)!!.key); assertNull(a.pop(3003, null))
    }
    @Test fun ownSoundLostSamplesAndMissingClockAreNotEvidence() {
        session().use { s ->
            s.audioStart(5); hornScore = 0.9f
            hear(s, 5, 3, anchored = false)
            assertEquals(Status.UNAVAILABLE, s.snapshot().audio)
            s.outputActive(true)
            assertTrue(hear(s, 5, 20).isEmpty())
            assertEquals(Status.BUSY, s.snapshot().audio)
            hear(s, 5, 2, skip = 800)
            eventually("gap restarts the stream") { s.snapshot().audioRestarts == 1 }
        }
    }

    @Test fun framesAndAlertsAreCountedAndTimed() {
        session().use { s ->
            s.cameraStart(1, 70.0, 55.0)
            val alert = show(s, 1, 8).single()
            val stats = s.stats
            assertEquals(8L, stats.offered.get()); assertEquals(8L, stats.processed.get())
            assertEquals(0L, stats.skipped.get()); assertEquals(0L, stats.objectsRejected.get())
            assertEquals(8, stats.objectWork.count()); assertEquals(20L, stats.objectAge.percentile(95))
            assertTrue(stats.depthWork.count() > 0); assertEquals(stats.depthWork.count(), stats.depthAge.count())
            assertEquals(1, stats.alertChosen.count()); assertEquals(20L, stats.alertChosen.max())
            now.addAndGet(5_000_000)
            s.started(alert, false); s.started(alert, true)
            assertEquals(now.get() / 1_000_000 - alert.captureMs, stats.toneCall.max()); assertEquals(1, stats.speechCall.count())
            s.announce(LiveAlert("Answer.", AlertSeverity.INFO, AlertVoice.ANSWER + ":1", now.get() / 1_000_000, Long.MAX_VALUE))
            val answer = s.nextAlert(null)!!
            s.started(answer, false); s.started(LiveAlert("Example.", AlertSeverity.WARNING, "example", 0, Long.MAX_VALUE), false)
            assertEquals("only hazard alerts are timed", 1, stats.alertChosen.count()); assertEquals(1, stats.toneCall.count())
        }
    }
    @Test fun busyStaleAndFailedFramesAreCounted() {
        session().use { s ->
            s.depthEnabled = false
            assertTrue(s.wantsFrame())
            s.cameraStart(1, 70.0, 55.0)
            s.frame(1, -1, 0, 640, 480, noise)
            val stuck = CountDownLatch(1); stall = stuck
            s.frame(1, now.get() - 1, 0, 640, 480, noise)
            eventually("model running") { waiting.get() == 1L }
            assertFalse(s.wantsFrame())
            s.frame(1, now.get() - 1, 0, 640, 480, noise)
            now.addAndGet(2_000_000_000)
            stall = null; stuck.countDown()
            eventually("idle") { s.idle() }
            val stats = s.stats
            assertEquals("stale", 2L, stats.objectsRejected.get())
            fail.set(true)
            s.frame(1, now.get() - 1, 0, 640, 480, noise)
            eventually("idle") { s.idle() }
            assertEquals("failed", 3L, stats.objectsRejected.get())
            assertEquals(2L, stats.skipped.get()); assertEquals(0L, stats.processed.get())
            assertEquals(stats.offered.get(), stats.processed.get() + stats.skipped.get() + stats.objectsRejected.get())
        }
    }
    @Test fun soundWindowsAreCountedAndANewSessionStartsEmpty() {
        session().use { s ->
            s.audioStart(5); hear(s, 5, 20)
            assertTrue(s.stats.soundAccepted.get() > 0)
            assertEquals(s.stats.soundAccepted.get().toInt(), s.stats.soundWork.count())
            assertEquals(s.stats.soundWork.count(), s.stats.soundAge.count())
        }
        session().use { s -> assertEquals(0, s.stats.soundWork.count()) }
    }

    private fun alert(key: String, severity: AlertSeverity, expires: Long = 9000, distance: Double? = null) =
        LiveAlert(key, severity, key, 0, expires, distance)
    @Test fun arbiterOrdersExpiresCoolsDownAndPreempts() {
        val a = AlertArbiter()
        a.submit(alert("w", AlertSeverity.WARNING), 0); a.submit(alert("c", AlertSeverity.CRITICAL), 1)
        assertEquals("c", a.pop(2, null)!!.key)
        assertNull("a warning never interrupts a warning", a.pop(2, AlertSeverity.WARNING))
        assertEquals("w", a.pop(3, null)!!.key)
        a.submit(alert("w", AlertSeverity.WARNING), 100); assertNull(a.pop(100, null))
        a.submit(alert("w", AlertSeverity.CRITICAL), 200)
        assertEquals("escalation ignores the cooldown and interrupts", "w", a.pop(200, AlertSeverity.WARNING)!!.key)
        a.submit(alert("old", AlertSeverity.CRITICAL, expires = 300), 200); assertNull(a.pop(300, null))
        a.submit(alert("near", AlertSeverity.WARNING, distance = 4.0), 300); assertNotNull(a.pop(300, null))
        a.submit(alert("near", AlertSeverity.WARNING, distance = 1.9), 400); assertNotNull("much nearer", a.pop(400, null))
        a.submit(alert("near", AlertSeverity.WARNING, expires = 99999), 5400); assertNotNull(a.pop(5400, null))
    }

    private fun shifted(dx: Int): GrayThumb {
        val out = ByteArray(noise.size)
        for (y in 0 until 480) for (x in 0 until 640) System.arraycopy(noise, (y * 640 + (x + dx).coerceIn(0, 639)) * 3, out, (y * 640 + x) * 3, 3)
        return GrayThumb.of(640, 480, out)
    }
    @Test fun stabilityRejectsTurnsGapsAndPlainViews() {
        val s = CameraStability()
        assertFalse("first frame", s.stable(shifted(0), emptyList(), 0))
        assertTrue(s.stable(shifted(4), emptyList(), 100))
        assertFalse("large shift", s.stable(shifted(28), emptyList(), 200))
        assertFalse("long gap", s.stable(shifted(28), emptyList(), 700))
        assertFalse("everything is an object", s.stable(shifted(28), listOf(Box(0.0, 0.0, 1.0, 1.0)), 800) &&
            s.stable(shifted(28), emptyList(), 900))
        val plain = GrayThumb.of(640, 480, ByteArray(noise.size) { 120 })
        s.reset(); s.stable(plain, emptyList(), 0); assertFalse(s.stable(plain, emptyList(), 100))
    }
    @Test fun darkAndBlankFramesAreReported() {
        assertEquals(FrameIssue.DARK, frameIssue(GrayThumb.of(640, 480, ByteArray(noise.size) { 5 })))
        assertEquals(FrameIssue.BLUR, frameIssue(GrayThumb.of(640, 480, ByteArray(noise.size) { 120 })))
        assertNull(frameIssue(shifted(0)))
    }
}
