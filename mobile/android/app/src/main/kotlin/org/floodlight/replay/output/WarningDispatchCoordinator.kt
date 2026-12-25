package org.floodlight.replay.output

import org.floodlight.replay.*
import org.floodlight.replay.perception.PerceptionWorker

/**
 * Hard-held application boundary: no production sink, model-to-notice mapping, speech or sound.
 * The package-internal fake constructor exists exclusively for deterministic JVM tests.
 * All calls are serialized here; none establishes actual audio delivery or microphone isolation.
 */
class WarningDispatchCoordinator private constructor(private val fakeSink: SimulatedSink?) {
    constructor() : this(null)

    enum class Evidence { UNAVAILABLE, UNCERTAIN }
    enum class Mic { UNKNOWN, QUIESCED_FOR_TEST, RESTART_REQUIRED }
    enum class Gate { HELD, BACKGROUND, ROUTE_UNAVAILABLE, MUTED, FOCUS_UNAVAILABLE, MIC_UNCONFIRMED, TEST_ONLY }
    data class Status(val gate: Gate, val evidence: Evidence, val mic: Mic, val softwareOutput: OutputEventKind?,
                      val audibleDeliveryKnown: Boolean = false)

    private val queue = SyntheticPipeline(transactional = true)
    private val output = fakeSink?.let { SimulatedOutput(it) }
    private var foreground = false
    private var route = false
    private var focus = false
    private var muted = true
    private var mic = Mic.UNKNOWN
    private var evidence = Evidence.UNAVAILABLE
    private var last: OutputEventKind? = null
    private var permanentlyBlocked = false

    companion object {
        internal fun forTest(sink: SimulatedSink) = WarningDispatchCoordinator(sink)
    }

    /** Result is observed only as availability; it cannot create a warning or unmute the gate. */
    @Synchronized fun observe(result: PerceptionWorker.Result<*>?) {
        observeStatus(result?.status)
    }
    @Synchronized fun observeStatus(status: PerceptionWorker.Status?) {
        evidence = if (status == PerceptionWorker.Status.READY) Evidence.UNCERTAIN else Evidence.UNAVAILABLE
    }
    @Synchronized fun foreground() { foreground = true }
    @Synchronized fun background() {
        if (!foreground) return
        foreground = false
        invalidate()
    }
    @Synchronized fun status(): Status = Status(gate(), evidence, mic, last)
    private fun gate(): Gate = when {
        fakeSink == null || permanentlyBlocked || output?.snapshot()?.route == Route.BLOCKED -> Gate.HELD
        !foreground -> Gate.BACKGROUND
        !route || output?.snapshot()?.route == Route.UNAVAILABLE -> Gate.ROUTE_UNAVAILABLE
        muted -> Gate.MUTED
        !focus -> Gate.FOCUS_UNAVAILABLE
        mic != Mic.QUIESCED_FOR_TEST -> Gate.MIC_UNCONFIRMED
        else -> Gate.TEST_ONLY
    }
    /** Test-only surrogate, not an OS route/focus/mute or microphone callback. */
    @Synchronized internal fun testEnvironment(route: Boolean, focus: Boolean, muted: Boolean, micQuiesced: Boolean) {
        check(fakeSink != null)
        val wasReady = gate() == Gate.TEST_ONLY
        this.route = route; this.focus = focus; this.muted = muted
        if (mic != Mic.RESTART_REQUIRED) mic = if (micQuiesced) Mic.QUIESCED_FOR_TEST else Mic.UNKNOWN
        if (wasReady && gate() != Gate.TEST_ONLY) invalidate()
    }
    /** A test may explicitly model a completed mic stop/restart, never a physical guarantee. */
    @Synchronized internal fun testMicQuiescedAfterRestart() { check(fakeSink != null); mic = Mic.QUIESCED_FOR_TEST }
    @Synchronized internal fun submitFixture(now: Long, notice: SyntheticNotice): SubmitResult? {
        check(fakeSink != null)
        if (gate() != Gate.TEST_ONLY) return null
        return queue.submit(SyntheticInput.Detection(queue.generation, now, notice))
    }
    @Synchronized internal fun pumpFixture(now: Long): OutputEvent? {
        check(fakeSink != null)
        if (gate() != Gate.TEST_ONLY) return null
        val event = checkNotNull(output).pump(queue.generation, now,
            { playing -> queue.reserve(now, playing) },
            { queue.commitReservation(now) },
            { rejected, uncertain -> queue.resolveReservation(rejected, uncertain) })
        last = event.kind
        if (event.kind in setOf(OutputEventKind.DISPATCH_UNCERTAIN, OutputEventKind.NO_ACK,
                OutputEventKind.CANCEL_FAILED, OutputEventKind.BLOCKED)) {
            mic = Mic.RESTART_REQUIRED
            permanentlyBlocked = true
        } else if (event.kind in setOf(OutputEventKind.EXPIRED, OutputEventKind.TIMED_OUT)) mic = Mic.RESTART_REQUIRED
        return event
    }
    @Synchronized internal fun completeFixture(token: OutputToken, now: Long, success: Boolean): OutputEvent {
        check(fakeSink != null)
        val event = checkNotNull(output).complete(token, now, success)
        last = event.kind
        if (event.kind != OutputEventKind.STALE_CALLBACK) {
            mic = Mic.RESTART_REQUIRED
            if (event.kind == OutputEventKind.CANCEL_FAILED) permanentlyBlocked = true
        }
        return event
    }
    @Synchronized internal fun invalidateFixture() { check(fakeSink != null); invalidate() }
    private fun invalidate() {
        val active = output?.snapshot()?.active != null
        val event = output?.cancel()
        if (event != null) last = event.kind
        if (active) mic = Mic.RESTART_REQUIRED
        if (event?.kind == OutputEventKind.CANCEL_FAILED) { mic = Mic.RESTART_REQUIRED; permanentlyBlocked = true }
        // Flush reservations, queued fixtures and cooldown on any lifecycle/environment loss.
        queue.restart()
        evidence = Evidence.UNAVAILABLE
    }
}
