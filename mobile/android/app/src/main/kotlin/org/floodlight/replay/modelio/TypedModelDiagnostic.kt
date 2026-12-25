package org.floodlight.replay.modelio

import org.floodlight.replay.*
import org.floodlight.replay.audio.*
import org.floodlight.replay.terrain.TerrainStatus
import org.floodlight.replay.tracking.Association
import org.floodlight.replay.vision.VisionCapture
import org.floodlight.replay.yamnet.*
import org.floodlight.replay.yolox.YoloXFixtureAdapter

/** Generated inputs and fake sessions only; never opens a sensor, model or output. */
object TypedModelDiagnostic {
    @JvmStatic fun run(): Boolean {
        val h = FixtureModelReplay()
        val capture = VisionCapture(0, 0, 0)
        val token = FixtureToken(0, 0, 0, 0)
        val bgr = byteArrayOf(12, 45, 197.toByte())
        val image = ByteArray(320 * 180 * 3) { bgr[it % 3] }
        val resized = ByteArray(224 * 126 * 3) { bgr[it % 3] }
        val detectorTensor = FloatArray(3549 * 85)
        val row = 541 * 85
        detectorTensor[row + 2] = kotlin.math.ln(5.2).toFloat()
        detectorTensor[row + 3] = kotlin.math.ln(2.6).toFloat()
        detectorTensor[row + 4] = 0.9f; detectorTensor[row + 7] = 0.9f
        val depthTensor = FloatArray(126 * 224) { (it % 224) / 223f }
        val detector = FixtureTensorSession(FixtureModel.YOLOX, token, listOf(1, 3, 416, 416), listOf(1, 3549, 85), detectorTensor)
        val depth = FixtureTensorSession(FixtureModel.DEPTH, token, listOf(1, 3, 126, 224), listOf(1, 126, 224), depthTensor)
        val vision = h.vision(capture, 0, 0, 320, 180, image, 224, 126, resized,
            listOf(YoloXFixtureAdapter.ClassSpec(2, "generated-fixture", 0.4f)), detector, depth)
        check(vision.detector == ModelStatus.READY && vision.depth == ModelStatus.READY)
        check(vision.replay?.tracks?.observations?.singleOrNull()?.association == Association.NEW)
        check(vision.replay?.terrain?.status == TerrainStatus.UNCERTAIN && detector.closed && depth.closed)
        val batch = h.appendAudio(0, 0, 16_000, 1, FloatArray(15_360), 960)
        check(batch.status == WindowStatus.READY)
        val window = batch.windows.single()
        val audioTensor = FloatArray(521); audioTensor[302] = 0.7f
        val audio = FixtureTensorSession(FixtureModel.YAMNET,
            FixtureToken(0, window.window.sequence, window.window.startMs, window.window.endMs),
            listOf(15_360), listOf(1, 521), audioTensor)
        val sound = h.audio(window, 960, 960, listOf(YamNetFixtureScores.Label(302, "generated-fixture")), audio)
        check(sound.model == ModelStatus.READY && sound.replay?.evidence?.status == AudioStatus.OBSERVED)
        check(sound.replay?.evidence?.direction == Direction.UNKNOWN && audio.closed)
        check(h.selectSynthetic(960).value == null)
        val notice = SyntheticNotice("injected-fixture", SyntheticSeverity.WARNING, 961, 961, 1000)
        check(h.injectSynthetic(961, notice).value == SubmitResult.ACCEPTED)
        check(h.selectSynthetic(961).value?.key == "injected-fixture")
        h.restart()
        val unavailable = FixtureTensorSession(FixtureModel.YOLOX, FixtureToken(1, 0, 0, 0),
            listOf(1, 3, 416, 416), listOf(1), FloatArray(0), available = false)
        val absent = h.vision(VisionCapture(1, 0, 0), 0, 0, 320, 180, image, 224, 126, resized,
            listOf(YoloXFixtureAdapter.ClassSpec(2, "generated-fixture", 0.4f)), unavailable, null)
        check(absent.detector == ModelStatus.UNAVAILABLE && unavailable.closed)
        check(h.selectSynthetic(0).value == null)
        return true
    }
}
