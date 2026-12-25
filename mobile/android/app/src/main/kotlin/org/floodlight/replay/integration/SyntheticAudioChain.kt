package org.floodlight.replay.integration

import org.floodlight.replay.audio.AudioStatus
import org.floodlight.replay.audio.events.*
import org.floodlight.replay.audio.resample.*
import org.floodlight.replay.clock.*
import org.floodlight.replay.modelio.*
import org.floodlight.replay.vision.*
import org.floodlight.replay.yamnet.*

/** Generated fixture only: no actual clock, capture, model, alert, speech or output. */
enum class ChainStatus { READY, OLD_GENERATION, CANCELLED, AUDIO_UNAVAILABLE, CLOCK_UNAVAILABLE, OUTPUT_RANGE, WINDOW_FAILURE, MODEL_FAILURE, STALE }
data class ChainBlock(val status: ChainStatus, val windows: List<FixturePcmWindow> = emptyList(), val detail: String = "")
data class ChainModel(val status: ChainStatus, val model: ModelStatus?, val audio: PersistenceStatus)

/** Supplied synthetic anchor. A nonzero bracket is never collapsed into an exact timestamp. */
data class FixtureAnchor(val sourceMs: Long, val targetBeforeMs: Long, val targetAfterMs: Long)

/** Single-caller, fixed-epoch synthetic replay. Clock mappings and nominal PCM time must agree. */
class SyntheticAudioChain(private val maxAgeMs: Long = 2000) {
    init { require(maxAgeMs in 1..60_000) }
    private val audioClock = FixtureClockMap(SourceDomain.BOOT, maxAgeMs, maxAgeMs, 5000, 0, 10)
    private val visionClock = FixtureClockMap(SourceDomain.MONOTONIC, maxAgeMs, maxAgeMs, 5000, 0, 10)
    private val resampler = FixtureMonoResampler()
    private val models = FixtureModelReplay(maxAgeMs)
    private val persistence = SyntheticAudioPersistence(0.5, maxAgeMs)
    private val vision = SyntheticVisionFixture(maxAgeMs)
    var generation = 0L
        private set
    private var failed: ChainStatus? = null
    private var cancelled = false

    private fun map(clock: FixtureClockMap, domain: SourceDomain, anchor: FixtureAnchor, nowMs: Long): Mapping {
        val status = clock.observe(generation, domain, anchor.sourceMs, anchor.targetBeforeMs, anchor.targetAfterMs, nowMs)
        return if (status != MappingStatus.MAPPED) Mapping(status) else clock.map(generation, domain, anchor.sourceMs, nowMs)
    }
    private fun fail(status: ChainStatus, nowMs: Long): ChainBlock {
        failed = status
        // Null input invalidates outstanding issued windows and resets fixture audio evidence.
        models.appendAudio(generation, 0, 16_000, 1, null, nowMs)
        persistence.resetEvidence(generation, nowMs, true)
        return ChainBlock(status)
    }
    fun append(sourceGeneration: Long, startSample: Long, rate: Int, samples: FloatArray?,
               anchor: FixtureAnchor, nowMs: Long): ChainBlock {
        if (sourceGeneration != generation) return ChainBlock(ChainStatus.OLD_GENERATION)
        if (cancelled) return ChainBlock(ChainStatus.CANCELLED)
        failed?.let { return ChainBlock(it) }
        val converted = resampler.append(sourceGeneration, startSample, rate, 1, samples)
        if (converted.status != ResampleStatus.READY) return fail(ChainStatus.AUDIO_UNAVAILABLE, nowMs)
        val block = converted.block!!
        val mapped = map(audioClock, SourceDomain.BOOT, anchor, nowMs)
        val exact = mapped.exactFixtureMs()
        if (exact == null || exact != block.endMs) return fail(ChainStatus.CLOCK_UNAVAILABLE, nowMs)
        val samples16 = block.copySamples()
        val batch = models.appendAudio(generation, block.outputStartSample, 16_000, 1, samples16, nowMs)
        if (batch.status != WindowStatus.READY) {
            val status = if (samples16.any { !it.isFinite() || it < -1f || it > 1f }) ChainStatus.OUTPUT_RANGE else ChainStatus.WINDOW_FAILURE
            return fail(status, nowMs)
        }
        return ChainBlock(ChainStatus.READY, batch.windows)
    }
    fun complete(window: FixturePcmWindow, resultMs: Long, nowMs: Long, labels: List<YamNetFixtureScores.Label>,
                 session: FixtureTensorSession?, loudnessDb: Double? = null): ChainModel {
        if (window.window.generation != generation) { session?.close(); return ChainModel(ChainStatus.OLD_GENERATION, null, PersistenceStatus.UNAVAILABLE) }
        if (cancelled) { session?.close(); return ChainModel(ChainStatus.CANCELLED, null, PersistenceStatus.UNAVAILABLE) }
        if (failed != null) { session?.close(); return ChainModel(failed!!, null, PersistenceStatus.UNAVAILABLE) }
        val result = models.audio(window, resultMs, nowMs, labels, session)
        if (result.model != ModelStatus.READY) {
            persistence.resetEvidence(generation, nowMs, true)
            return ChainModel(if (result.model == ModelStatus.STALE) ChainStatus.STALE else ChainStatus.MODEL_FAILURE,
                result.model, PersistenceStatus.UNAVAILABLE)
        }
        val evidence = result.replay?.evidence
        if (evidence == null || evidence.status != AudioStatus.OBSERVED) {
            persistence.resetEvidence(generation, nowMs, true)
            return ChainModel(ChainStatus.MODEL_FAILURE, ModelStatus.INVALID, PersistenceStatus.UNAVAILABLE)
        }
        val scores = evidence.scores.map { FixtureLabelScore(it.label, it.value) }
        val level = if (loudnessDb != null) FixtureLoudness.Value(loudnessDb) else syntheticPcmLoudness(window.copySamples())
        if (level !is FixtureLoudness.Value) {
            persistence.resetEvidence(generation, nowMs, true)
            return ChainModel(ChainStatus.MODEL_FAILURE, ModelStatus.INVALID, PersistenceStatus.UNAVAILABLE)
        }
        val grouped = persistence.submitLabels(window.window, resultMs, nowMs, scores, level.dbfs)
        return ChainModel(if (grouped.outcome == PersistenceOutcome.ACCEPTED) ChainStatus.READY else ChainStatus.MODEL_FAILURE,
            result.model, grouped.snapshot.status)
    }
    /** Explicit synthetic visual metadata; no visual hazard is derived from a model or audio. */
    fun visual(sourceGeneration: Long, sequence: Long, anchor: FixtureAnchor, nowMs: Long,
               label: String, severity: Int): ClockOutcome {
        if (sourceGeneration != generation) return ClockOutcome.OLD_GENERATION
        if (cancelled) return ClockOutcome.NO_MATCH
        val mapped = map(visionClock, SourceDomain.MONOTONIC, anchor, nowMs).exactFixtureMs()
        if (mapped == null) { vision.missing(generation, nowMs); return ClockOutcome.STALE }
        val capture = VisionCapture(generation, sequence, mapped)
        val accepted = vision.capture(capture, nowMs)
        if (accepted != ClockOutcome.ACCEPTED) return accepted
        return vision.complete(VisionResult(capture, nowMs, emptyList()), label, severity, nowMs)
    }
    fun visualLoss(sourceGeneration: Long, nowMs: Long): ClockOutcome {
        if (sourceGeneration != generation) return ClockOutcome.OLD_GENERATION
        if (cancelled) return ClockOutcome.NO_MATCH
        visionClock.missing(generation, SourceDomain.MONOTONIC, nowMs)
        return vision.missing(generation, nowMs)
    }
    fun snapshot(nowMs: Long): IndependentSyntheticModalities = independentSyntheticModalities(vision, persistence, nowMs)
    fun loss(sourceGeneration: Long, nowMs: Long): ChainBlock {
        if (sourceGeneration != generation) return ChainBlock(ChainStatus.OLD_GENERATION)
        if (cancelled) return ChainBlock(ChainStatus.CANCELLED)
        resampler.discontinuity(generation); audioClock.missing(generation, SourceDomain.BOOT, nowMs)
        return fail(ChainStatus.AUDIO_UNAVAILABLE, nowMs)
    }
    fun cancel(nowMs: Long) {
        if (!cancelled) {
            cancelled = true; models.appendAudio(generation, 0, 16_000, 1, null, nowMs)
            persistence.resetEvidence(generation, nowMs, true); vision.missing(generation, nowMs)
        }
    }
    fun restart() {
        check(generation < Long.MAX_VALUE)
        audioClock.restart(); visionClock.restart(); resampler.restart(); models.restart(); persistence.restart(); vision.restart()
        generation++; failed = null; cancelled = false
    }
}
