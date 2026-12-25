package org.floodlight.replay.live

import java.util.Random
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

    private inner class Fake(val body: (LongArray, FloatArray) -> ModelOutput) : LiveModel {
        override fun run(shape: LongArray, input: FloatArray): ModelOutput { check(!fail.get()); return body(shape, input) }
        override fun close() { closes.incrementAndGet() }
    }
    /** One centered chair box, 200 by 260 pixels on the 416 canvas, for a 640 by 480 frame. */
    private val detector = Fake { _, _ ->
        val out = FloatArray(3549 * 85)
        val row = 3380 + 7 * 13 + 6
        out[row * 85] = 0.5f; out[row * 85 + 1] = -0.75f
        out[row * 85 + 2] = Math.log(200 / 32.0).toFloat(); out[row * 85 + 3] = Math.log(170 / 32.0).toFloat()
        out[row * 85 + 4] = 1f; out[row * 85 + 5 + 56] = 0.9f
        ModelOutput(longArrayOf(1, 3549, 85), out)
    }
    private val depth = Fake { shape, _ ->
        ModelOutput(longArrayOf(1, shape[2], shape[3]), FloatArray((shape[2] * shape[3]).toInt()) { it.toFloat() })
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
    private fun eventually(what: String, test: () -> Boolean) {
        val until = System.nanoTime() + 5_000_000_000
        while (!test()) { assertTrue(what, System.nanoTime() < until); Thread.sleep(2) }
    }
    private fun show(s: LiveSession, generation: Long, frames: Int): List<LiveAlert> {
        val alerts = mutableListOf<LiveAlert>()
        repeat(frames) {
            val capture = now.addAndGet(100_000_000)
            now.addAndGet(20_000_000)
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
    @Test fun modelsCloseOnlyAfterRunningWork() {
        val s = session(); val done = AtomicBoolean()
        s.close { done.set(true) }
        eventually("cleanup") { done.get() }
        s.frame(1, now.get(), 0, 640, 480, noise)
        assertNull(s.snapshot().vision)
    }

    private var frames = 0L
    private fun hear(s: LiveSession, generation: Long, blocks: Int, skip: Int = 0, anchored: Boolean = true): List<LiveAlert> {
        val alerts = mutableListOf<LiveAlert>()
        frames += skip
        repeat(blocks) {
            now.addAndGet(100_000_000)
            val start = frames; frames += 1600
            s.audio(generation, ShortArray(1600) { 1000 }, 1600, start, if (anchored) frames else -1, if (anchored) now.get() else -1)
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
