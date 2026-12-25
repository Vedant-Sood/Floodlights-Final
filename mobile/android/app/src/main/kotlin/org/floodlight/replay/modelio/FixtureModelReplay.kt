package org.floodlight.replay.modelio

import org.floodlight.replay.*
import org.floodlight.replay.audio.*
import org.floodlight.replay.depth.DepthFixtureAdapter
import org.floodlight.replay.integration.*
import org.floodlight.replay.terrain.*
import org.floodlight.replay.tracking.Detection
import org.floodlight.replay.vision.*
import org.floodlight.replay.yamnet.*
import org.floodlight.replay.yolox.YoloXFixtureAdapter

/** Fully synthetic model-I/O coordinator. No session executes a model. */
data class FixtureVisionResult(val detector: ModelStatus, val depth: ModelStatus, val replay: VisionFixtureOutcome?)
data class FixtureAudioResult(val model: ModelStatus, val replay: AudioFixtureOutcome?)
class FixtureModelReplay(private val maxAgeMs: Long = 200, private val queueLimit: Int = 8) {
    private val replay = IntegratedReplay(TerrainFixtureAdapter { _, _ -> FixtureAssessment.Uncertain }, maxAgeMs, queueLimit)
    private val pcm = FixturePcmStream()
    private val issued = mutableMapOf<Long, FixturePcmWindow>()
    private var audioFailure: WindowStatus? = null
    val generation: Long get() = replay.generation
    fun restart(baseMs: Long = 0) { require(baseMs >= 0); replay.restart(); pcm.restart(baseMs); issued.clear(); audioFailure = null }

    private fun stale(capture: Long, result: Long, now: Long): ModelStatus? = when {
        capture < 0 || now < 0 || result < capture || result > now -> ModelStatus.INVALID
        now - capture > maxAgeMs -> ModelStatus.STALE
        else -> null
    }
    private fun token(capture: VisionCapture) = FixtureToken(capture.generation, capture.sequence, capture.captureMs, capture.captureMs)
    private fun token(window: AudioWindow) = FixtureToken(window.generation, window.sequence, window.startMs, window.endMs)
    private fun missingVision(generation: Long, now: Long, status: ModelStatus, depth: ModelStatus): FixtureVisionResult {
        val result = replay.missingVision(generation, now)
        val final = if (result.status == HarnessStatus.INVALID_CLOCK) ModelStatus.CLOCK_ERROR else status
        return FixtureVisionResult(final, depth, null)
    }
    fun vision(capture: VisionCapture, resultMs: Long, now: Long, width: Int, height: Int, bgr: ByteArray,
               depthWidth: Int, depthHeight: Int, depthBgr: ByteArray?, classes: List<YoloXFixtureAdapter.ClassSpec>,
               detectorSession: FixtureTensorSession?, depthSession: FixtureTensorSession?): FixtureVisionResult {
        try {
            if (capture.generation != generation) return FixtureVisionResult(ModelStatus.OLD_GENERATION, ModelStatus.OLD_GENERATION, null)
            if (replay.snapshot(generation, now).status != HarnessStatus.OK) return FixtureVisionResult(ModelStatus.CLOCK_ERROR, ModelStatus.CLOCK_ERROR, null)
            stale(capture.captureMs, resultMs, now)?.let { return missingVision(generation, now, it, it) }
            val detector = detectorSession ?: return missingVision(generation, now, ModelStatus.MISSING, ModelStatus.MISSING)
            val prepared = try { YoloXFixtureAdapter.prepare(width, height, bgr) } catch (_: IllegalArgumentException) {
                return missingVision(generation, now, ModelStatus.INVALID, ModelStatus.MISSING)
            }
            val dr = detector.run(FixtureModel.YOLOX, token(capture), listOf(1, 3, 416, 416), prepared.copyNchw())
            if (dr is TensorReply.Error) return missingVision(generation, now, dr.status, ModelStatus.MISSING)
            dr as TensorReply.Ready
            if (dr.shape != listOf(1, 3549, 85)) return missingVision(generation, now, ModelStatus.UNSUPPORTED, ModelStatus.MISSING)
            val boxes = try { YoloXFixtureAdapter.decode(dr.values, prepared, classes).map {
                Detection(it.label, Box(it.left, it.top, it.right, it.bottom))
            } } catch (_: IllegalArgumentException) { return missingVision(generation, now, ModelStatus.INVALID, ModelStatus.MISSING) }
            if (boxes.size > 64) return missingVision(generation, now, ModelStatus.CAPACITY, ModelStatus.MISSING)
            var depthStatus = ModelStatus.MISSING
            var depth: RelativeDepth? = null
            if (depthSession != null && depthBgr != null) {
                val prep = DepthFixtureAdapter.prepareResized(width, height, depthWidth, depthHeight, depthBgr)
                if (prep !is DepthFixtureAdapter.Preparation.Ready) depthStatus = if (prep == DepthFixtureAdapter.Preparation.UnsupportedResize) ModelStatus.UNSUPPORTED else ModelStatus.INVALID
                else if (prep.input.size != DepthFixtureAdapter.Size(224, 126)) depthStatus = ModelStatus.UNSUPPORTED
                else {
                    val rr = depthSession.run(FixtureModel.DEPTH, token(capture), listOf(1, 3, 126, 224), prep.input.copyNchw())
                    if (rr is TensorReply.Error) depthStatus = rr.status
                    else {
                        rr as TensorReply.Ready
                        if (rr.shape != listOf(1, 126, 224)) depthStatus = ModelStatus.UNSUPPORTED
                        else when (val decoded = DepthFixtureAdapter.decode(prep.input, 1, 126, 224, rr.values)) {
                            is DepthFixtureAdapter.Decoded.Relative -> { depth = decoded.normalized; depthStatus = ModelStatus.READY }
                            DepthFixtureAdapter.Decoded.Flat, DepthFixtureAdapter.Decoded.InvalidValues -> depthStatus = ModelStatus.INVALID
                            DepthFixtureAdapter.Decoded.UnsupportedShape -> depthStatus = ModelStatus.UNSUPPORTED
                        }
                    }
                }
            }
            val outcome = replay.vision(capture, resultMs, now, boxes, depth)
            val status = when (outcome.status) {
                HarnessStatus.OK -> if (outcome.value?.clock == ClockOutcome.ACCEPTED) ModelStatus.READY else ModelStatus.INVALID
                HarnessStatus.OLD_GENERATION -> ModelStatus.OLD_GENERATION
                else -> ModelStatus.CLOCK_ERROR
            }
            return FixtureVisionResult(status, depthStatus, outcome.value)
        } finally { detectorSession?.close(); depthSession?.close() }
    }
    fun appendAudio(generation: Long, startSample: Long, rate: Int, channels: Int, samples: FloatArray?, now: Long): WindowBatch {
        val gate = replay.snapshot(generation, now)
        if (gate.status == HarnessStatus.OLD_GENERATION) return WindowBatch(WindowStatus.OLD_GENERATION)
        if (gate.status != HarnessStatus.OK) return WindowBatch(WindowStatus.DISCONTINUITY)
        audioFailure?.let { return WindowBatch(it) }
        val batch = pcm.append(generation, startSample, rate, channels, samples)
        if (batch.status != WindowStatus.READY && batch.status != WindowStatus.OLD_GENERATION) {
            issued.clear(); replay.missingAudio(generation, now, true)
        } else if (batch.status == WindowStatus.READY) {
            if (batch.windows.any { it.window.endMs > now }) {
                issued.clear(); audioFailure = WindowStatus.DISCONTINUITY; replay.missingAudio(generation, now, true)
                return WindowBatch(WindowStatus.DISCONTINUITY)
            }
            if (issued.size + batch.windows.size > 8) {
                issued.clear(); audioFailure = WindowStatus.OVERFLOW; replay.missingAudio(generation, now, true)
                return WindowBatch(WindowStatus.OVERFLOW)
            }
            batch.windows.forEach { issued[it.window.sequence] = it }
        }
        return batch
    }
    fun audio(window: FixturePcmWindow, resultMs: Long, now: Long, labels: List<YamNetFixtureScores.Label>,
              session: FixtureTensorSession?): FixtureAudioResult {
        try {
            val w = window.window
            if (w.generation != generation) return FixtureAudioResult(ModelStatus.OLD_GENERATION, null)
            if (replay.snapshot(generation, now).status != HarnessStatus.OK) return FixtureAudioResult(ModelStatus.CLOCK_ERROR, null)
            if (issued[w.sequence] !== window) { replay.missingAudio(generation, now, true); return FixtureAudioResult(ModelStatus.MISMATCH, null) }
            issued.remove(w.sequence)
            stale(w.endMs, resultMs, now)?.let {
                replay.missingAudio(generation, now, true)
                return FixtureAudioResult(it, null)
            }
            if (session == null) { replay.missingAudio(generation, now, true); return FixtureAudioResult(ModelStatus.MISSING, null) }
            val rr = session.run(FixtureModel.YAMNET, token(w), listOf(15360), window.copySamples())
            if (rr is TensorReply.Error) { replay.missingAudio(generation, now, true); return FixtureAudioResult(rr.status, null) }
            rr as TensorReply.Ready
            if (rr.shape.size != 2 || rr.shape[1] != 521) {
                replay.missingAudio(generation, now, true); return FixtureAudioResult(ModelStatus.UNSUPPORTED, null)
            }
            val decoded = try { YamNetFixtureScores.decode(rr.shape[0], rr.shape[1], rr.values, labels) }
                catch (_: IllegalArgumentException) { YamNetFixtureScores.Result.InvalidValues }
            if (decoded !is YamNetFixtureScores.Result.Ready) {
                replay.missingAudio(generation, now, true)
                return FixtureAudioResult(if (decoded == YamNetFixtureScores.Result.UnsupportedShape) ModelStatus.UNSUPPORTED else ModelStatus.INVALID, null)
            }
            val outcome = replay.audio(w, resultMs, now, decoded.scores)
            val status = when (outcome.status) {
                HarnessStatus.OK -> if (outcome.value?.clock == AudioOutcome.ACCEPTED) ModelStatus.READY else ModelStatus.INVALID
                HarnessStatus.OLD_GENERATION -> ModelStatus.OLD_GENERATION
                else -> ModelStatus.CLOCK_ERROR
            }
            return FixtureAudioResult(status, outcome.value)
        } finally { session?.close() }
    }
    fun injectSynthetic(now: Long, notice: SyntheticNotice) = replay.injectSyntheticNotice(generation, now, notice)
    fun selectSynthetic(now: Long) = replay.selectSynthetic(generation, now)
    fun snapshot(now: Long) = replay.snapshot(generation, now)
}
