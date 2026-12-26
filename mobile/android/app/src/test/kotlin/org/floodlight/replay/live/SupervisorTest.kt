package org.floodlight.replay.live

import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicLong
import org.floodlight.replay.live.Supervisor.Part
import org.floodlight.replay.perception.PerceptionWorker.Status
import org.floodlight.replay.yolox.YoloXFixtureAdapter.ClassSpec
import org.junit.Assert.*
import org.junit.Test

/** Breaks fake sources and fake models under an artificial clock. No camera, microphone or runtime. */
class SupervisorTest {
    private val now = AtomicLong(10_000_000_000)
    private inner class Fake(val out: (LongArray) -> ModelOutput) : LiveModel {
        @Volatile var crash = false
        @Volatile var hang: CountDownLatch? = null
        @Volatile var slowMs = 0L
        @Volatile var runs = 0
        override fun run(shape: LongArray, input: FloatArray): ModelOutput {
            runs++; hang?.await(); now.addAndGet(slowMs * 1_000_000); check(!crash); return out(shape)
        }
        override fun close() = Unit
    }
    private val eyes = Fake { ModelOutput(longArrayOf(1, 3549, 85), FloatArray(3549 * 85)) }
    private val floor = Fake { ModelOutput(longArrayOf(1, it[2], it[3]), FloatArray((it[2] * it[3]).toInt()) { i -> i.toFloat() }) }
    private val ears = Fake { ModelOutput(longArrayOf(1, 521), FloatArray(521).also { it[302] = horn }) }
    @Volatile private var horn = 0f

    /** Assist without Android: a camera and a microphone that only the supervisor switches. */
    private inner class Rig : Supervisor.Sources, AutoCloseable {
        val s = LiveSession(LiveInference(LiveModelSet(eyes, floor, ears), listOf(ClassSpec(56, "chair", 0.45f))), listOf(302 to "Vehicle horn, car horn, honking"), now::get)
        val supervisor = Supervisor(this)
        val watch = SensingWatch()
        val said = mutableListOf<String>()
        val log = mutableListOf<String>()
        val alerts = mutableListOf<String>()
        var allowed = setOf(*Part.values())
        /** What the hardware does while switched on. */
        var pictures = true; var blocks = true; var copies = false; var heard = 1600; var dark = false
        var stuck: Part? = null
        private var generation = 0L
        var camera = -1L; var microphone = -1L
        private var frames = 0L; private var seed = 0; private var turn = 0
        init { switch(Part.CAMERA, true); switch(Part.SOUND, true); log.clear() }

        var broken: Part? = null
        override fun broken(part: Part) = part == broken
        override fun mayRestart(part: Part) = part in allowed && part != broken
        override fun switch(part: Part, on: Boolean) {
            log += "${part.name.lowercase()} ${if (on) "on" else "off"}"
            when (part) {
                Part.FLOOR -> s.floorChecks(on)
                Part.CAMERA -> if (on) { camera = ++generation; s.cameraStart(camera, 70.0, 55.0) } else { camera = -1; s.cameraStop() }
                Part.SOUND -> if (on) { microphone = ++generation; s.audioStart(microphone); frames = 0 } else { microphone = -1; s.audioStop() }
            }
        }
        private fun picture() = ByteArray(BASE.size) { if (dark) 0 else BASE[it] }.also { if (!copies && !dark) it[++seed % it.size]++ }
        fun settle() {
            val until = System.nanoTime() + 5_000_000_000
            while (!s.idle(stuck)) { assertTrue("a lane did not finish", System.nanoTime() < until); Thread.sleep(0, 50_000) }
        }
        fun run(ms: Long) {
            repeat((ms / 100).toInt()) {
                turn++
                now.addAndGet(100_000_000)
                if (turn % 3 == 0 && camera >= 0 && pictures && s.wantsFrame()) s.frame(camera, now.get() - 20_000_000, 0, 160, 120, picture())
                if (microphone >= 0 && blocks) { s.audio(microphone, ShortArray(1600) { 9 }, heard, frames, frames + heard, now.get()); frames += heard }
                settle()
                s.nextAlert(null)?.let { alerts += it.text }
                if (turn % 5 == 0) tick()
            }
        }
        fun tick() {
            val shown = s.snapshot(); val ms = now.get() / 1_000_000
            watch.observe(ms, SensingWatch.sources(shown, 0, false, supervisor))?.let { said += it.text; watch.said(it, ms) }
            supervisor.observe(ms, shown, false)
        }
        override fun close() = s.close()
    }
    private companion object { val BASE = ByteArray(160 * 120 * 3) { (it * 7919 % 200 + 28).toByte() } }

    @Test fun healthySensingIsLeftAlone() = Rig().use { r ->
        r.run(20_000)
        assertEquals(emptyList<String>(), r.log); assertEquals(emptyList<String>(), r.said)
        assertEquals(listOf(Status.READY, Status.READY, Status.READY), r.s.snapshot().let { listOf(it.vision, it.depth, it.audio) })
    }
    @Test fun aStalledCameraComesBackWithoutTouchingTheMicrophone() = Rig().use { r ->
        r.run(5000); val mic = r.microphone; val restarts = r.s.snapshot().audioRestarts
        r.pictures = false; r.run(5000)
        assertEquals("said before anything is switched", "The camera is not giving results. Hazards ahead will be missed.", r.said.single())
        assertEquals(listOf("camera off"), r.log.take(1))
        assertEquals(Status.READY, r.s.snapshot().audio)
        r.pictures = true; r.run(8000)
        assertEquals(listOf("camera off", "camera on"), r.log)
        assertEquals(Status.READY, r.s.snapshot().vision)
        assertEquals("The camera is working again. It can still miss hazards.", r.said.last())
        assertEquals(mic, r.microphone); assertEquals(restarts, r.s.snapshot().audioRestarts)
    }
    @Test fun aStalledMicrophoneComesBackWithoutTouchingTheCamera() = Rig().use { r ->
        r.run(5000); val camera = r.camera
        r.blocks = false; r.run(4000)
        repeat(60) { r.run(100); assertEquals(Status.READY, r.s.snapshot().vision); r.blocks = r.microphone != 2L }
        assertEquals(listOf("sound off", "sound on"), r.log)
        assertEquals(Status.READY, r.s.snapshot().audio); assertEquals(camera, r.camera)
    }
    @Test fun aDeadCameraIsGivenUpAndTheUserIsTold() = Rig().use { r ->
        r.run(5000); r.pictures = false; r.run(70_000)
        assertEquals(List(3) { listOf("camera off", "camera on") }.flatten() + "camera off", r.log)
        assertTrue(r.supervisor.gaveUp(Part.CAMERA)); assertEquals("it stays off", -1L, r.camera)
        assertTrue(r.said.toString(), r.said.any { it.endsWith("Restarting did not help. Stop Assist and start it again.") })
        r.pictures = true; r.run(70_000)
        assertEquals(7, r.log.size)
        assertTrue("the user is reminded", r.said.size >= 3)
        assertEquals(Status.READY, r.s.snapshot().audio)
        horn = 0.6f; r.run(3000); assertTrue(r.alerts.contains("Horn."))
    }
    @Test fun zeroByteReadsAreNotFreshSound() = Rig().use { r ->
        r.run(5000); r.heard = 0; r.run(6000)
        assertEquals(listOf("sound off", "sound on"), r.log)
        r.heard = 1600; r.run(3000); assertEquals(Status.READY, r.s.snapshot().audio)
    }
    @Test fun aFrozenCameraIsNoticedAndRestarted() = Rig().use { r ->
        r.run(5000); r.copies = true; r.run(3500)
        assertNotEquals(Status.READY, r.s.snapshot().vision); assertNull(r.s.scene())
        r.run(4500); assertEquals("camera off", r.log.first())
        r.run(1500); assertNotEquals("the same old picture after a restart", Status.READY, r.s.snapshot().vision)
        r.copies = false; r.run(5000); assertEquals(Status.READY, r.s.snapshot().vision)
        assertEquals(listOf("camera off", "camera on"), r.log)
    }
    @Test fun aStillSceneOrAnotherCameraIsNotFrozen() = Rig().use { r ->
        r.run(30_000); assertEquals(emptyList<String>(), r.log)
        r.s.watchFrozen = false; r.copies = true; r.run(10_000)
        assertEquals(Status.READY, r.s.snapshot().vision)
    }
    @Test fun aCoveredCameraIsReportedButNotRestarted() = Rig().use { r ->
        r.run(3000); r.dark = true; r.run(20_000)
        assertEquals(listOf(FrameIssue.DARK.text), r.said); assertEquals(emptyList<String>(), r.log)
    }
    @Test fun aCrashedDetectorIsStartedAgain() = Rig().use { r ->
        r.run(3000); eyes.crash = true; r.run(1000); eyes.crash = false
        r.run(2000); assertNotEquals("the worker stays off after an error", Status.READY, r.s.snapshot().vision)
        r.run(6000); assertEquals(Status.READY, r.s.snapshot().vision); assertEquals(Status.READY, r.s.snapshot().audio)
    }
    @Test fun aCrashingFloorModelLeavesTheCameraRunning() = Rig().use { r ->
        r.run(3000); val camera = r.camera; floor.crash = true; r.run(60_000)
        assertEquals(List(3) { listOf("floor off", "floor on") }.flatten() + "floor off", r.log)
        assertEquals(camera, r.camera); assertEquals(Status.READY, r.s.snapshot().vision); assertEquals(Status.FAILED, r.s.snapshot().depth)
        assertTrue(r.said.last(), r.said.last().startsWith("Floor checks are not working.") && r.said.last().endsWith("start it again."))
        val runs = floor.runs; floor.crash = false; r.run(5000); assertEquals("it stays off", runs, floor.runs)
    }
    @Test fun aFloorModelThatRecoversIsUsedAgain() = Rig().use { r ->
        r.run(3000); floor.crash = true; r.run(3000); floor.crash = false; r.run(5000)
        assertEquals(listOf("floor off", "floor on"), r.log); assertEquals(Status.READY, r.s.snapshot().depth)
    }
    @Test fun aCrashingSoundModelIsBounded() = Rig().use { r ->
        r.run(3000); ears.crash = true; r.run(60_000)
        assertEquals(7, r.log.size); assertTrue(r.supervisor.gaveUp(Part.SOUND)); assertEquals(Status.READY, r.s.snapshot().vision)
        val runs = ears.runs; r.run(5000); assertEquals(runs, ears.runs)
    }
    @Test fun aCameraThatCannotBeReleasedIsNotTriedForever() = Rig().use { r ->
        r.run(3000); r.pictures = false
        repeat(80) { if (r.log.isEmpty()) r.run(100) }
        assertEquals(listOf("camera off"), r.log)
        r.broken = Part.CAMERA; r.run(3000)
        assertEquals("no restart", listOf("camera off"), r.log)
        assertTrue(r.said.toString(), r.said.last().contains("Force stop") && !r.said.last().contains("Trying"))
        assertEquals(Status.READY, r.s.snapshot().audio)
    }
    /** The other slow test waits for the model before each look; here every look finds it busy. */
    @Test fun aSlowModelThatIsAlwaysBusyIsCalledSlow() = Rig().use { r ->
        r.run(3000); val gate = CountDownLatch(1); eyes.hang = gate; r.stuck = Part.CAMERA
        r.run(8000)
        assertEquals("The phone is too slow to check the camera in time. Hazards ahead will be missed.", r.said.single())
        assertEquals(emptyList<String>(), r.log)
        eyes.hang = null; gate.countDown()
    }
    @Test fun aSlowModelIsReportedButNotRestarted() = Rig().use { r ->
        r.run(3000); eyes.slowMs = 900; r.run(10_000)
        assertFalse(r.log.toString(), r.log.any { it.startsWith("camera") })
        assertEquals("The phone is too slow to check the camera in time. Hazards ahead will be missed.", r.said.first())
        eyes.slowMs = 0; r.run(6000); assertEquals(Status.READY, r.s.snapshot().vision)
    }
    @Test fun aHungModelIsLeftAloneWhileTheRestGoesOn() {
        for (part in Part.values()) Rig().use { r ->
            val model = listOf(eyes, floor, ears)[part.ordinal]; val latch = CountDownLatch(1)
            r.run(3000); r.stuck = part; model.hang = latch
            try {
                r.run(16_000)
                val shown = r.s.snapshot()
                assertEquals(emptyList<String>(), r.log)
                assertTrue("$part: ${r.said}", r.said.last().contains("stopped responding") && r.said.last().endsWith("Stop Assist and start it again."))
                if (part != Part.CAMERA) assertEquals(Status.READY, shown.vision)
                if (part == Part.CAMERA) assertTrue("no floor warnings without objects", shown.terrain.isEmpty()) else if (part == Part.SOUND) assertEquals(Status.READY, shown.depth)
                if (part != Part.SOUND) assertEquals(Status.READY, shown.audio)
            } finally { model.hang = null; latch.countDown() }
            r.stuck = null; r.settle(); r.run(3000)
            assertEquals("a late return is dropped and work goes on", listOf(Status.READY, Status.READY, Status.READY),
                r.s.snapshot().let { listOf(it.vision, it.depth, it.audio) })
        }
    }
    @Test fun stoppingWorksWhileAModelHangs() {
        eventually("earlier tests ended") { LiveSession.unfreed.get() == 0 }
        val latch = CountDownLatch(1); val freed = CountDownLatch(1)
        val r = Rig(); r.run(1000); r.stuck = Part.CAMERA; eyes.hang = latch; r.run(1000)
        r.s.close { freed.countDown() }
        assertNull(r.s.snapshot().vision); assertEquals(1, LiveSession.unfreed.get()); assertEquals(1L, freed.count)
        eyes.hang = null; latch.countDown(); freed.await()
        assertNull(r.s.snapshot().vision)
        eventually("counted down") { LiveSession.unfreed.get() == 0 }
    }
    @Test fun nothingRestartsWhenItIsNotAllowed() = Rig().use { r ->
        r.run(3000); r.allowed = setOf(Part.CAMERA, Part.FLOOR); r.blocks = false; r.run(60_000)
        assertEquals("revoked or not released", emptyList<String>(), r.log)
        assertTrue(r.said.first().startsWith("The microphone is not giving results."))
    }
    @Test fun aRevokedPermissionEndsAPendingRestart() = Rig().use { r ->
        r.run(3000); r.blocks = false
        while (r.log.isEmpty()) r.run(500)
        r.allowed = emptySet(); r.run(30_000); assertEquals(listOf("sound off"), r.log)
    }
    @Test fun aLateFailureDoesNotMarkAStoppedSource() = Rig().use { r ->
        r.pictures = false; r.run(2000); val latch = CountDownLatch(1); ears.hang = latch; r.stuck = Part.SOUND; r.run(1000)
        r.s.audioStop(); ears.crash = true; ears.hang = null; latch.countDown(); r.stuck = null; r.settle()
        assertNull(r.s.snapshot().audio)
    }
    @Test fun resultsFromBeforeAFloorRestartAreDropped() = Rig().use { r ->
        r.blocks = false; r.run(1000); val latch = CountDownLatch(1); floor.hang = latch; r.stuck = Part.FLOOR; r.run(300)
        r.s.floorChecks(false); r.s.floorChecks(true); floor.hang = null; latch.countDown(); r.stuck = null; r.settle()
        assertNull(r.s.snapshot().depth)
    }
    @Test fun aMicrophoneThatDiesDuringTheAppsOwnSoundIsNoticed() = Rig().use { r ->
        r.s.outputActive(true); r.run(3000); assertEquals(Status.BUSY, r.s.snapshot().audio)
        r.blocks = false; r.s.outputActive(false); r.run(2000)
        assertEquals(Status.STALE, r.s.snapshot().audio)
    }
    @Test fun restartingOneSourceKeepsTheOthersWarnings() = Rig().use { r ->
        val keys = listOf("obstacle:12", "horn:unknown", "answer::1")
        fun waiting(stop: () -> Unit): List<String> {
            keys.forEach { r.s.announce(LiveAlert(it, AlertSeverity.INFO, it, 0, Long.MAX_VALUE)) }
            stop()
            return generateSequence { r.s.nextAlert(null)?.key }.toList()
        }
        assertEquals(listOf("obstacle:12", "answer::1"), waiting { r.s.audioStop() })
        now.addAndGet(60_000_000_000)
        assertEquals(listOf("horn:unknown", "answer::1"), waiting { r.s.cameraStop() })
    }

    private fun Recovery.run(from: Long, ms: Long, fault: Fault?): List<Recovery.Step> =
        (0 until ms step 500).mapNotNull { observe(from + it, fault, true) }
    @Test fun clockJumpsDoNotRestartAnything() {
        val r = Recovery()
        assertTrue(r.run(0, 5000, null).isEmpty())
        for (at in listOf(9_000_000L, 5L, 90_000_000L)) assertNull(r.observe(at, Fault.DOWN, true))
    }
    @Test fun sensingSurvivesClockJumps() {
        for (jumpMs in listOf(-5000L, 3_600_000L)) Rig().use { r ->
            r.run(3000); now.addAndGet(jumpMs * 1_000_000); r.run(15_000)
            assertEquals("$jumpMs", listOf(Status.READY, Status.READY, Status.READY), r.s.snapshot().let { listOf(it.vision, it.depth, it.audio) })
            assertTrue("$jumpMs: ${r.log}", r.log.size <= 2)
        }
    }
    @Test fun attemptsComeBackOnlyAfterLastingFreshResults() {
        val r = Recovery(); var at = 0L
        fun step(ms: Long, fault: Fault?) = r.run(at, ms, fault).also { at += ms }.size
        step(5000, null)
        repeat(3) { assertEquals(2, step(9000 + Recovery.DELAYS[it] - 4000, Fault.DOWN)); step(10_000, null) }
        assertEquals("ten good seconds are not enough", 1, step(20_000, Fault.DOWN)); assertTrue(r.gaveUp)
        step(Recovery.HEALTHY_MS + 1000, null); assertFalse(r.gaveUp)
        assertEquals(2, step(6000, Fault.DOWN))
    }
    @Test fun repeatedStartAndStopLeavesNoThreads() {
        fun lanes() = Thread.getAllStackTraces().keys.count { it.name.startsWith("floodlight-") && it.isAlive }
        eventually("earlier tests ended") { lanes() == 0 && LiveSession.unfreed.get() == 0 }
        repeat(20) { Rig().use { r -> r.run(300) } }
        eventually("threads ended") { lanes() == 0 && LiveSession.unfreed.get() == 0 }
    }
    private fun eventually(what: String, test: () -> Boolean) {
        val until = System.nanoTime() + 10_000_000_000
        while (!test()) { assertTrue(what, System.nanoTime() < until); Thread.sleep(5) }
    }
}
