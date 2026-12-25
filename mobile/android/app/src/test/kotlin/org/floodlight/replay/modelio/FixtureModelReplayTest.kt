package org.floodlight.replay.modelio

import org.floodlight.replay.*
import org.floodlight.replay.audio.*
import org.floodlight.replay.terrain.*
import org.floodlight.replay.tracking.*
import org.floodlight.replay.vision.*
import org.floodlight.replay.yamnet.*
import org.floodlight.replay.yolox.YoloXFixtureAdapter
import org.junit.Assert.*
import org.junit.Test

class FixtureModelReplayTest {
    private val specs = listOf(YoloXFixtureAdapter.ClassSpec(2, "fixture-car", 0.4f))
    private val labels = listOf(YamNetFixtureScores.Label(302, "fixture-horn"))
    private fun pixels(w: Int, h: Int): ByteArray { val bgr = byteArrayOf(12, 45, 197.toByte()); return ByteArray(w * h * 3) { bgr[it % 3] } }
    private fun capture(g: Long = 0, seq: Long = 0, t: Long = 0) = VisionCapture(g, seq, t)
    private fun vtoken(c: VisionCapture) = FixtureToken(c.generation, c.sequence, c.captureMs, c.captureMs)
    private fun atoken(w: AudioWindow) = FixtureToken(w.generation, w.sequence, w.startMs, w.endMs)
    private fun yolo(c: VisionCapture, shape: List<Int> = listOf(1, 3549, 85), bad: Boolean = false): FixtureTensorSession {
        val values = FloatArray(3549 * 85); val i = 541 * 85
        values[i + 2] = kotlin.math.ln(5.2).toFloat(); values[i + 3] = kotlin.math.ln(2.6).toFloat()
        values[i + 4] = 0.9f; values[i + 7] = 0.9f
        if (bad) values[0] = Float.NaN
        return FixtureTensorSession(FixtureModel.YOLOX, vtoken(c), listOf(1, 3, 416, 416), shape, values)
    }
    private fun depth(c: VisionCapture, shape: List<Int> = listOf(1, 126, 224), flat: Boolean = false): FixtureTensorSession {
        val values = FloatArray(126 * 224) { if (flat) 0f else (it % 224) / 223f }
        return FixtureTensorSession(FixtureModel.DEPTH, vtoken(c), listOf(1, 3, 126, 224), shape, values)
    }
    private fun audio(w: AudioWindow, shape: List<Int> = listOf(1, 521), bad: Boolean = false): FixtureTensorSession {
        val values = FloatArray(521); values[302] = 0.7f; if (bad) values[0] = Float.NaN
        return FixtureTensorSession(FixtureModel.YAMNET, atoken(w), listOf(15360), shape, values)
    }
    private fun vision(h: FixtureModelReplay, c: VisionCapture, y: FixtureTensorSession?, d: FixtureTensorSession?, now: Long = c.captureMs) =
        h.vision(c, c.captureMs, now, 320, 180, pixels(320, 180), 224, 126, pixels(224, 126), specs, y, d)
    @Test fun generatedThreeModelPathRemainsSeparateFromSyntheticNotices() {
        val h = FixtureModelReplay(); val c = capture(); val y = yolo(c); val d = depth(c)
        val v = vision(h, c, y, d)
        assertEquals(ModelStatus.READY, v.detector); assertEquals(ModelStatus.READY, v.depth)
        assertEquals(Association.NEW, v.replay!!.tracks!!.observations.single().association)
        assertEquals(TerrainStatus.UNCERTAIN, v.replay!!.terrain!!.status); assertTrue(y.closed && d.closed)
        val batch = h.appendAudio(0, 0, 16_000, 1, FloatArray(15360), 960)
        val w = batch.windows.single(); val s = audio(w.window)
        val a = h.audio(w, 960, 960, labels, s)
        assertEquals(ModelStatus.READY, a.model); assertEquals(AudioStatus.OBSERVED, a.replay!!.evidence!!.status)
        assertEquals(Direction.UNKNOWN, a.replay!!.evidence!!.direction); assertTrue(s.closed)
        assertNull(h.selectSynthetic(960).value)
        val notice = SyntheticNotice("injected-fixture", SyntheticSeverity.WARNING, 961, 961, 1000)
        assertEquals(SubmitResult.ACCEPTED, h.injectSynthetic(961, notice).value)
        assertEquals("injected-fixture", h.selectSynthetic(961).value!!.key)
    }
    @Test fun missingInvalidAndUnsupportedDetectorAreNotEvidence() {
        val h = FixtureModelReplay(); val c = capture()
        assertEquals(ModelStatus.MISSING, vision(h, c, null, null).detector)
        h.restart(); val c1 = capture(1)
        val badShape = yolo(c1, listOf(1, 1, 85)); assertEquals(ModelStatus.UNSUPPORTED, vision(h, c1, badShape, null).detector); assertTrue(badShape.closed)
        h.restart(); val c2 = capture(2); val nonfinite = yolo(c2, bad = true)
        assertEquals(ModelStatus.INVALID, vision(h, c2, nonfinite, null).detector); assertTrue(nonfinite.closed)
        assertNull(h.selectSynthetic(0).value)
    }
    @Test fun unavailableFakeSessionStaysUnavailableAndCloses() {
        val h = FixtureModelReplay(); val c = capture()
        val session = FixtureTensorSession(FixtureModel.YOLOX, vtoken(c), listOf(1, 3, 416, 416), listOf(1), floatArrayOf(), available = false)
        assertEquals(ModelStatus.UNAVAILABLE, vision(h, c, session, null).detector)
        assertTrue(session.closed); assertNull(h.selectSynthetic(0).value)
    }
    @Test fun invalidOrUnsupportedDepthDoesNotSuppressValidDetector() {
        val h = FixtureModelReplay(); val c = capture(); val flat = vision(h, c, yolo(c), depth(c, flat = true))
        assertEquals(ModelStatus.READY, flat.detector); assertEquals(ModelStatus.INVALID, flat.depth)
        assertEquals(TerrainStatus.UNAVAILABLE, flat.replay!!.terrain!!.status)
        h.restart(); val c1 = capture(1)
        val wrong = vision(h, c1, yolo(c1), depth(c1, listOf(1, 224, 126)))
        assertEquals(ModelStatus.READY, wrong.detector); assertEquals(ModelStatus.UNSUPPORTED, wrong.depth)
        assertEquals(TerrainStatus.UNAVAILABLE, wrong.replay!!.terrain!!.status)
    }
    @Test fun unsupportedBicubicAndPinnedDepthGeometryAreExplicit() {
        val h = FixtureModelReplay(); val c = capture(); val y = yolo(c); val d = depth(c)
        val v = h.vision(c, 0, 0, 200, 100, pixels(200, 100), 224, 126, pixels(224, 126), specs, y, d)
        assertEquals(ModelStatus.READY, v.detector); assertEquals(ModelStatus.UNSUPPORTED, v.depth)
        assertEquals(TerrainStatus.UNAVAILABLE, v.replay!!.terrain!!.status); assertTrue(d.closed)
    }
    @Test fun oversizedDetectionSetIsExplicitlyRejectedBeforeTracker() {
        val h = FixtureModelReplay(); val c = capture(); val values = FloatArray(3549 * 85)
        for (index in 100 until 170) { values[index * 85 + 4] = 1f; values[index * 85 + 7] = 1f }
        val session = FixtureTensorSession(FixtureModel.YOLOX, vtoken(c), listOf(1, 3, 416, 416), listOf(1, 3549, 85), values)
        val result = vision(h, c, session, null)
        assertEquals(ModelStatus.CAPACITY, result.detector); assertNull(result.replay)
        assertTrue(session.closed); assertNull(h.selectSynthetic(0).value)
    }
    @Test fun staleMismatchedAndOldGenerationSessionsCannotProduceEvidence() {
        val h = FixtureModelReplay(200); val c = capture(); val y = yolo(c); val d = depth(c)
        val stale = vision(h, c, y, d, now = 201)
        assertEquals(ModelStatus.STALE, stale.detector); assertNull(stale.replay); assertTrue(y.closed && d.closed)
        h.restart(); val c1 = capture(1); val wrong = yolo(capture(0))
        assertEquals(ModelStatus.MISMATCH, vision(h, c1, wrong, null).detector); assertTrue(wrong.closed)
        val old = yolo(c); assertEquals(ModelStatus.OLD_GENERATION, vision(h, c, old, null, now = 999).detector)
        assertTrue(old.closed); assertEquals(ModelStatus.READY, vision(h, c1, yolo(c1), null).detector)
    }
    @Test fun audioRejectsForeignStaleInvalidAndUnsupportedResults() {
        val h = FixtureModelReplay(); val batch = h.appendAudio(0, 0, 16_000, 1, FloatArray(15360), 960)
        val window = batch.windows.single(); val foreign = FixturePcmStream().append(0, 0, 16_000, 1, FloatArray(15360)).windows.single()
        assertEquals(ModelStatus.MISMATCH, h.audio(foreign, 960, 960, labels, audio(foreign.window)).model)
        assertEquals(ModelStatus.STALE, h.audio(window, 960, 1161, labels, audio(window.window)).model)
        h.restart(); val next = h.appendAudio(1, 0, 16_000, 1, FloatArray(15360), 960).windows.single()
        assertEquals(ModelStatus.UNSUPPORTED, h.audio(next, 960, 960, labels, audio(next.window, listOf(1, 520))).model)
        h.restart(); val third = h.appendAudio(2, 0, 16_000, 1, FloatArray(15360), 960).windows.single()
        assertEquals(ModelStatus.INVALID, h.audio(third, 960, 960, labels, audio(third.window, bad = true)).model)
    }
    @Test fun missingMicAndFutureWindowFailClosedUntilRestart() {
        val h = FixtureModelReplay()
        assertEquals(WindowStatus.MISSING, h.appendAudio(0, 0, 16_000, 1, null, 0).status)
        assertEquals(AudioStatus.UNAVAILABLE, h.snapshot(0).value!!.audio.status)
        h.restart(); assertEquals(WindowStatus.DISCONTINUITY, h.appendAudio(1, 0, 16_000, 1, FloatArray(15360), 1).status)
        assertEquals(WindowStatus.DISCONTINUITY, h.appendAudio(1, 15360, 16_000, 1, FloatArray(1), 960).status)
        h.restart(); assertEquals(WindowStatus.UNSUPPORTED_RATE, h.appendAudio(2, 0, 48_000, 1, FloatArray(1), 0).status)
    }
    @Test fun issuedAudioWindowsAreBoundedAndRestartClearsThem() {
        val h = FixtureModelReplay()
        assertEquals(3, h.appendAudio(0, 0, 16_000, 1, FloatArray(30720), 1920).windows.size)
        assertEquals(4, h.appendAudio(0, 30720, 16_000, 1, FloatArray(30720), 3840).windows.size)
        assertEquals(1, h.appendAudio(0, 61440, 16_000, 1, FloatArray(7680), 4320).windows.size)
        assertEquals(WindowStatus.OVERFLOW, h.appendAudio(0, 69120, 16_000, 1, FloatArray(7680), 4800).status)
        assertEquals(WindowStatus.OVERFLOW, h.appendAudio(0, 76800, 16_000, 1, FloatArray(1), 4800).status)
        h.restart(); assertEquals(WindowStatus.READY, h.appendAudio(1, 0, 16_000, 1, FloatArray(1), 0).status)
    }
    @Test fun fakeSessionIsBoundedOneShotAndNeverExecutesModel() {
        val c = capture(); val s = FixtureTensorSession(FixtureModel.YAMNET, vtoken(c), listOf(1), listOf(1), floatArrayOf(0.5f))
        val reply = s.run(FixtureModel.YAMNET, vtoken(c), listOf(1), floatArrayOf(1f)) as TensorReply.Ready
        assertArrayEquals(floatArrayOf(0.5f), reply.values, 0f)
        assertEquals(ModelStatus.CLOSED, (s.run(FixtureModel.YAMNET, vtoken(c), listOf(1), floatArrayOf(1f)) as TensorReply.Error).status)
        s.close(); assertTrue(s.closed); assertEquals(0.5f, reply.values[0], 0f)
        assertThrows(IllegalArgumentException::class.java) { FixtureTensorSession(FixtureModel.YOLOX, vtoken(c), listOf(1), listOf(1), FloatArray(3549 * 85 + 1)) }
    }
}
