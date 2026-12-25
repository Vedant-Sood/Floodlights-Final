package org.floodlight.replay.integration

import org.floodlight.replay.*
import org.floodlight.replay.artifact.*
import org.floodlight.replay.audio.*
import org.floodlight.replay.output.*
import org.floodlight.replay.terrain.*
import org.floodlight.replay.tracking.*
import org.floodlight.replay.vision.*

/** Outcome for harness admission; component-specific outcomes are preserved as value. */
enum class HarnessStatus { OK, OLD_GENERATION, CANCELLED, INVALID_CLOCK }
data class HarnessResult<T>(val status: HarnessStatus, val value: T? = null)
data class VisionFixtureOutcome(val clock: ClockOutcome, val terrain: TerrainObservation?, val tracks: TrackFrame?)
data class AudioFixtureOutcome(val clock: AudioOutcome, val evidence: AudioObservation?)
data class FixtureSnapshot(val terrain: TerrainObservation, val audio: AudioObservation, val capacityDegraded: Boolean)

/**
 * Single-caller deterministic harness for generated fixtures only. All nowMs values share one
 * nonnegative monotonic clock. Synchronous cancellation cannot interrupt a blocking delegate.
 * A session is a diagnostic fixture only; its bytes never become detections or alerts.
 */
class IntegratedReplay(
    private val terrainAdapter: TerrainFixtureAdapter,
    private val maxAgeMs: Long = 200,
    queueLimit: Int = 8,
    historyLimit: Int = 16,
    trackerCapacity: Int = 64,
    private var fixtureSession: ManagedFixtureSession? = null,
    outputSink: SimulatedSink? = null,
    outputTimeoutMs: Long = 5000,
) {
    private val terrain = TerrainReplay(maxAgeMs, terrainAdapter)
    private val tracker = ReplayTracker(trackerCapacity)
    private val audio = AudioEvidenceReplay(maxAgeMs)
    private val simulated = SyntheticPipeline(maxAgeMs, queueLimit, historyLimit, transactional = outputSink != null)
    private val output = outputSink?.let { SimulatedOutput(it, outputTimeoutMs) }
    var generation = 0L
        private set
    private var lastNow: Long? = null
    private var cancelled = false
    private var clockFailed = false
    private var busy = false

    private inline fun <T> guarded(block: () -> T): T {
        check(!busy) { "reentrant harness call" }
        busy = true
        try { return block() } finally { busy = false }
    }
    private fun gate(eventGeneration: Long, now: Long): HarnessStatus {
        if (eventGeneration != generation) return HarnessStatus.OLD_GENERATION
        if (cancelled) return HarnessStatus.CANCELLED
        if (clockFailed) return HarnessStatus.INVALID_CLOCK
        if (now < 0 || (lastNow != null && now < lastNow!!)) {
            clockFailed = true
            output?.cancel()
            fixtureSession?.close()
            return HarnessStatus.INVALID_CLOCK
        }
        lastNow = now
        return HarnessStatus.OK
    }

    fun fixtureCall(eventGeneration: Long, now: Long, packet: FixturePacket): HarnessResult<FixtureCall> = guarded {
        val admission = gate(eventGeneration, now)
        if (admission != HarnessStatus.OK) return@guarded HarnessResult(admission)
        val call = fixtureSession?.evaluate(packet) ?: FixtureCall.Closed
        HarnessResult(HarnessStatus.OK, call)
    }

    /** Explicit fixture detections only; no session bytes are interpreted as detections. */
    fun vision(capture: VisionCapture, resultMs: Long, now: Long, detections: List<Detection>,
               depth: RelativeDepth?): HarnessResult<VisionFixtureOutcome> = guarded {
        val admission = gate(capture.generation, now)
        if (admission != HarnessStatus.OK) return@guarded HarnessResult(admission)
        require(detections.size <= 64)
        val started = terrain.capture(capture, now)
        if (started != ClockOutcome.ACCEPTED) return@guarded HarnessResult(HarnessStatus.OK,
            VisionFixtureOutcome(started, terrain.status(now), null))
        val result = VisionResult(capture, resultMs, detections.map { it.box })
        val finished = terrain.complete(result, depth, now)
        val tracked = if (finished == ClockOutcome.ACCEPTED) tracker.frame(generation, capture.captureMs, detections) else null
        HarnessResult(HarnessStatus.OK, VisionFixtureOutcome(finished, terrain.status(now), tracked))
    }

    /** Missing vision does not manufacture a tracker capture timestamp. */
    fun missingVision(eventGeneration: Long, now: Long): HarnessResult<ClockOutcome> = guarded {
        val admission = gate(eventGeneration, now)
        if (admission != HarnessStatus.OK) return@guarded HarnessResult(admission)
        HarnessResult(HarnessStatus.OK, terrain.missing(now))
    }

    fun audio(window: AudioWindow, resultMs: Long, now: Long, scores: List<AudioScore>): HarnessResult<AudioFixtureOutcome> = guarded {
        val admission = gate(window.generation, now)
        if (admission != HarnessStatus.OK) return@guarded HarnessResult(admission)
        // Validate before opening a window so malformed fixture input cannot leave partial state.
        require(scores.size <= 64 && scores.map { it.label }.toSet().size == scores.size)
        val started = audio.window(window, now)
        if (started != AudioOutcome.ACCEPTED) return@guarded HarnessResult(HarnessStatus.OK,
            AudioFixtureOutcome(started, audio.status(now)))
        val finished = audio.result(window, resultMs, now, scores)
        HarnessResult(HarnessStatus.OK, AudioFixtureOutcome(finished, audio.status(now)))
    }

    fun missingAudio(eventGeneration: Long, now: Long, unavailable: Boolean): HarnessResult<AudioOutcome> = guarded {
        val admission = gate(eventGeneration, now)
        if (admission != HarnessStatus.OK) return@guarded HarnessResult(admission)
        HarnessResult(HarnessStatus.OK, if (unavailable) audio.unavailable(generation, now) else audio.missing(generation, now))
    }

    /** Only this explicitly injected test notice reaches simulated arbitration. */
    fun injectSyntheticNotice(eventGeneration: Long, now: Long, notice: SyntheticNotice): HarnessResult<SubmitResult> = guarded {
        val admission = gate(eventGeneration, now)
        if (admission != HarnessStatus.OK) return@guarded HarnessResult(admission)
        require(notice.captureMs >= 0)
        HarnessResult(HarnessStatus.OK, simulated.submit(SyntheticInput.Detection(generation, now, notice)))
    }

    /** Returns a fixture selection, never dispatches sound, speech, vibration or real alerts. */
    fun selectSynthetic(eventGeneration: Long, now: Long, playing: SyntheticSeverity? = null): HarnessResult<SyntheticNotice> = guarded {
        val admission = gate(eventGeneration, now)
        if (admission != HarnessStatus.OK) return@guarded HarnessResult(admission)
        check(output == null) { "output owns simulated selection" }
        HarnessResult(HarnessStatus.OK, simulated.pop(now, playing))
    }

    /** Drive only a fake sink; dispatch is not evidence of delivery. */
    fun driveOutput(eventGeneration: Long, now: Long): HarnessResult<OutputEvent> = guarded {
        val admission = gate(eventGeneration, now)
        if (admission != HarnessStatus.OK) return@guarded HarnessResult(admission)
        val sink = checkNotNull(output) { "no simulated sink" }
        HarnessResult(HarnessStatus.OK, sink.pump(generation, now,
            { playing -> simulated.reserve(now, playing) },
            { simulated.commitReservation(now) },
            { rejected, uncertain -> simulated.resolveReservation(rejected, uncertain) }))
    }

    fun completeOutput(token: OutputToken, now: Long, success: Boolean): HarnessResult<OutputEvent> = guarded {
        val admission = gate(token.generation, now)
        if (admission != HarnessStatus.OK) return@guarded HarnessResult(admission)
        HarnessResult(HarnessStatus.OK, checkNotNull(output).complete(token, now, success))
    }

    fun outputRoute(eventGeneration: Long, now: Long, available: Boolean): HarnessResult<OutputEvent> = guarded {
        val admission = gate(eventGeneration, now)
        if (admission != HarnessStatus.OK) return@guarded HarnessResult(admission)
        HarnessResult(HarnessStatus.OK, checkNotNull(output).routeAvailable(available))
    }

    fun outputSnapshot(): OutputSnapshot? = guarded { output?.snapshot() }

    fun snapshot(eventGeneration: Long, now: Long): HarnessResult<FixtureSnapshot> = guarded {
        val admission = gate(eventGeneration, now)
        if (admission != HarnessStatus.OK) return@guarded HarnessResult(admission)
        HarnessResult(HarnessStatus.OK, FixtureSnapshot(terrain.status(now), audio.status(now), simulated.capacityDegraded))
    }

    fun cancel(): FixtureSessionState? = guarded {
        if (!cancelled) { cancelled = true; output?.cancel(); fixtureSession?.close() }
        fixtureSession?.state
    }

    fun sessionState(): FixtureSessionState? = guarded { fixtureSession?.state }

    /** Caller supplies a fresh exclusively owned fake session, or null. */
    fun restart(replacement: ManagedFixtureSession? = null): FixtureSessionState? = guarded {
        check(generation < Long.MAX_VALUE)
        require(replacement == null || replacement !== fixtureSession)
        require(replacement == null || replacement.state == FixtureSessionState.ACTIVE)
        output?.restart()
        fixtureSession?.close()
        val priorState = fixtureSession?.state
        terrain.restart(); tracker.restart(); audio.restart(); simulated.restart()
        generation++; lastNow = null; cancelled = false; clockFailed = false
        fixtureSession = replacement
        priorState
    }
}
