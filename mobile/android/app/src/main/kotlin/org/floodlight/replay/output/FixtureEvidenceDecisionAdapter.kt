package org.floodlight.replay.output

import org.floodlight.replay.SyntheticNotice
import org.floodlight.replay.SubmitResult
import org.floodlight.replay.perception.PerceptionWorker

/**
 * Generated-fake integration only. A candidate is NOT a hazard decision. Existing replay rules
 * have no detector-box/score/depth-to-severity policy, so a separately injected synthetic decision
 * is required. No public/production sink or live worker is enabled by this adapter.
 */
internal class FixtureEvidenceDecisionAdapter(private val coordinator: WarningDispatchCoordinator) {
    enum class Clock { TEST_SHARED_MONOTONIC, UNKNOWN, INCOMPARABLE }
    enum class State { CANDIDATE_ONLY_UNCERTAIN, SUBMITTED_FIXTURE, REJECTED, OLD_GENERATION, CANCELLED }
    enum class AudioState { UNAVAILABLE, UNCERTAIN }
    data class Token(val source: Long, val worker: Long, val decision: Long)
    data class Decision(val expectedClassId: Int, val notice: SyntheticNotice)
    data class Outcome(val state: State, val queue: SubmitResult? = null)

    private var token: Token? = null
    private var cancelled = true
    private var lastSource = -1L
    private var lastDecision = -1L
    private var lastCapture = -1L
    var audioState = AudioState.UNAVAILABLE
        private set

    /** Source, worker and decision generation are separate counters, not interchangeable. */
    @Synchronized fun start(next: Token) {
        require(next.source > lastSource && next.worker >= 0 && next.decision > lastDecision)
        coordinator.invalidateFixture() // Drop queued work without changing foreground lifecycle.
        token = next; lastSource = next.source; lastDecision = next.decision
        lastCapture = -1; audioState = AudioState.UNAVAILABLE; cancelled = false
    }
    @Synchronized fun cancel() { cancelled = true; token = null; audioState = AudioState.UNAVAILABLE; coordinator.background() }

    /** Audio remains independent: scores/temporal overlap never create or escalate a notice. */
    @Synchronized fun audio(t: Token, result: PerceptionWorker.Result<PerceptionWorker.AudioEvidence>?,
                            clock: Clock, now: Long) {
        if (cancelled || t != token) return
        audioState = if (validTime(t, result, clock, now) && result?.evidence != null)
            AudioState.UNCERTAIN else AudioState.UNAVAILABLE
    }
    private fun validTime(t: Token, result: PerceptionWorker.Result<*>?, clock: Clock, now: Long): Boolean =
        clock == Clock.TEST_SHARED_MONOTONIC && result != null && result.generation == t.worker &&
            result.status == PerceptionWorker.Status.READY && result.captureMs >= 0 &&
            result.completionMs >= result.captureMs && now >= result.completionMs &&
            now >= result.captureMs && now - result.captureMs <= 200

    private fun rejectVision(): Outcome {
        // Lost or unclassified current vision invalidates pending fixture decisions. Old-generation
        // callbacks are rejected before reaching this path and cannot clear the new generation.
        coordinator.invalidateFixture()
        return Outcome(State.REJECTED)
    }
    /** The only output path is an explicit synthetic fixture decision, never raw evidence. */
    @Synchronized fun vision(t: Token, result: PerceptionWorker.Result<PerceptionWorker.VisionEvidence>?,
                             clock: Clock, now: Long, decision: Decision?): Outcome {
        if (cancelled) return Outcome(State.CANCELLED)
        if (t != token) return Outcome(State.OLD_GENERATION)
        if (!validTime(t, result, clock, now) || result?.evidence == null ||
            result.evidence.detectorState != PerceptionWorker.EvidenceState.OBSERVED || result.captureMs <= lastCapture)
            return rejectVision()
        // A matched box remains uncertain; no score, geometry, depth or audio classifies it.
        if (decision == null) {
            rejectVision()
            return Outcome(State.CANDIDATE_ONLY_UNCERTAIN)
        }
        val n = decision.notice
        if (decision.expectedClassId !in 0..79 || result.evidence.detections.none { it.classId == decision.expectedClassId } ||
            n.key.isBlank() || n.key.length > 80 || n.captureMs != result.captureMs ||
            n.submittedMs != now || n.expiresMs <= now)
            return rejectVision()
        val submitted = coordinator.submitFixture(now,n) ?: return Outcome(State.REJECTED)
        lastCapture = result.captureMs
        return Outcome(if (submitted == SubmitResult.ACCEPTED || submitted == SubmitResult.ACCEPTED_EVICTED)
            State.SUBMITTED_FIXTURE else State.REJECTED, submitted)
    }
}
