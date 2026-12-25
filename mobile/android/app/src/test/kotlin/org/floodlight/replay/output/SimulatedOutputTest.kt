package org.floodlight.replay.output

import org.floodlight.replay.*
import org.floodlight.replay.audio.AudioScore
import org.floodlight.replay.audio.AudioWindow
import org.floodlight.replay.integration.*
import org.floodlight.replay.terrain.*
import org.junit.Assert.*
import org.junit.Test

class SimulatedOutputTest {
    private class Sink : SimulatedSink {
        val dispatched = mutableListOf<Pair<OutputToken, String>>()
        val cancelled = mutableListOf<OutputToken>()
        var dispatchOk = true; var cancelOk = true; var resetOk = true; var resets = 0
        override fun dispatch(token: OutputToken, notice: SyntheticNotice): DispatchAck { dispatched.add(token to notice.key); return if (dispatchOk) DispatchAck.ACCEPTED else DispatchAck.UNCERTAIN }
        override fun cancel(token: OutputToken): Boolean { cancelled.add(token); return cancelOk }
        override fun reset(): Boolean { resets++; return resetOk }
    }
    private fun harness(sink: Sink, timeout: Long = 5000) = IntegratedReplay(
        TerrainFixtureAdapter { _, _ -> FixtureAssessment.Uncertain }, maxAgeMs = 60_000,
        outputSink = sink, outputTimeoutMs = timeout)
    private fun notice(key: String, severity: SyntheticSeverity, t: Long, expires: Long = 10_000, interrupt: Boolean = true) =
        SyntheticNotice(key, severity, t, t, expires, interrupt)
    private fun add(h: IntegratedReplay, n: SyntheticNotice) = h.injectSyntheticNotice(h.generation, n.submittedMs, n)
    @Test fun dispatchCompletionAndLateCallbackAreExplicit() {
        val sink = Sink(); val h = harness(sink); add(h, notice("a", SyntheticSeverity.INFO, 1))
        val started = h.driveOutput(0, 1).value!!
        assertEquals(OutputEventKind.DISPATCHED, started.kind); assertEquals("a", started.key)
        assertEquals(OutputEventKind.PLAYING, h.driveOutput(0, 2).value!!.kind)
        assertEquals(OutputEventKind.COMPLETED, h.completeOutput(started.token!!, 3, true).value!!.kind)
        assertEquals(OutputEventKind.STALE_CALLBACK, h.completeOutput(started.token!!, 4, true).value!!.kind)
        assertEquals(1, sink.dispatched.size); assertTrue(sink.cancelled.isEmpty())
    }
    @Test fun higherPriorityPreemptsLowerAndSamePriorityWaits() {
        val sink = Sink(); val h = harness(sink)
        add(h, notice("a", SyntheticSeverity.INFO, 1)); val low = h.driveOutput(0, 1).value!!
        add(h, notice("b", SyntheticSeverity.INFO, 2))
        assertEquals(OutputEventKind.PLAYING, h.driveOutput(0, 2).value!!.kind)
        add(h, notice("c", SyntheticSeverity.CRITICAL, 3))
        val urgent = h.driveOutput(0, 3).value!!
        assertEquals(OutputEventKind.PREEMPTED, urgent.kind); assertEquals("c", urgent.key)
        assertEquals(listOf(low.token), sink.cancelled)
        assertEquals(OutputEventKind.STALE_CALLBACK, h.completeOutput(low.token!!, 4, true).value!!.kind)
        h.completeOutput(urgent.token!!, 4, true)
        assertEquals("b", h.driveOutput(0, 4).value!!.key)
    }
    @Test fun nonInterruptingHigherPriorityWaitsBehindWarning() {
        val sink = Sink(); val h = harness(sink)
        add(h, notice("a", SyntheticSeverity.WARNING, 1)); val current = h.driveOutput(0, 1).value!!
        add(h, notice("b", SyntheticSeverity.CRITICAL, 2, interrupt = false))
        assertEquals(OutputEventKind.PLAYING, h.driveOutput(0, 2).value!!.kind)
        h.completeOutput(current.token!!, 2, true)
        assertEquals("b", h.driveOutput(0, 2).value!!.key)
    }
    @Test fun routeLossRecoveryAndQueuedExpiry() {
        val sink = Sink(); val h = harness(sink)
        assertEquals(OutputEventKind.ROUTE_UNAVAILABLE, h.outputRoute(0, 0, false).value!!.kind)
        add(h, notice("expired", SyntheticSeverity.INFO, 1, expires = 3))
        assertEquals(OutputEventKind.ROUTE_UNAVAILABLE, h.driveOutput(0, 2).value!!.kind)
        h.outputRoute(0, 3, true)
        assertEquals(OutputEventKind.IDLE, h.driveOutput(0, 3).value!!.kind); assertTrue(sink.dispatched.isEmpty())
        add(h, notice("valid", SyntheticSeverity.INFO, 4))
        val active = h.driveOutput(0, 4).value!!
        assertEquals(OutputEventKind.ROUTE_UNAVAILABLE, h.outputRoute(0, 5, false).value!!.kind)
        assertEquals(listOf(active.token), sink.cancelled)
        assertEquals(OutputEventKind.ROUTE_READY, h.outputRoute(0, 6, true).value!!.kind)
    }
    @Test fun timeoutAndNoticeExpiryCancelOnlyWhenPolled() {
        val sink = Sink(); val h = harness(sink, 5)
        add(h, notice("timeout", SyntheticSeverity.INFO, 1))
        h.driveOutput(0, 1)
        assertEquals(OutputEventKind.PLAYING, h.driveOutput(0, 5).value!!.kind)
        assertEquals(OutputEventKind.TIMED_OUT, h.driveOutput(0, 6).value!!.kind)
        add(h, notice("expires", SyntheticSeverity.WARNING, 7, expires = 9)); h.driveOutput(0, 7)
        assertEquals(OutputEventKind.EXPIRED, h.driveOutput(0, 9).value!!.kind)
        assertEquals(2, sink.cancelled.size)
    }
    @Test fun failedCancelBlocksEvenAfterRouteRecoveryAndConsumesCandidate() {
        val sink = Sink(); val h = harness(sink)
        add(h, notice("low", SyntheticSeverity.INFO, 1)); h.driveOutput(0, 1)
        sink.cancelOk = false; add(h, notice("urgent", SyntheticSeverity.CRITICAL, 2))
        assertEquals(OutputEventKind.CANCEL_FAILED, h.driveOutput(0, 2).value!!.kind)
        assertEquals(Route.BLOCKED, h.outputSnapshot()!!.route)
        assertEquals(OutputEventKind.BLOCKED, h.outputRoute(0, 3, true).value!!.kind)
        assertEquals(listOf("low"), sink.dispatched.map { it.second })
        h.restart(); assertEquals(Route.READY, h.outputSnapshot()!!.route)
        assertEquals(OutputEventKind.IDLE, h.driveOutput(1, 0).value!!.kind)
    }
    @Test fun dispatchFailureResetFailureAndRecoveryAreExplicit() {
        val sink = Sink(); val h = harness(sink); sink.dispatchOk = false
        add(h, notice("a", SyntheticSeverity.WARNING, 1))
        assertEquals(OutputEventKind.DISPATCH_UNCERTAIN, h.driveOutput(0, 1).value!!.kind)
        assertEquals(Route.BLOCKED, h.outputSnapshot()!!.route)
        sink.resetOk = false; h.restart(); assertEquals(OutputEventKind.RESET_FAILED, h.outputSnapshot()!!.last.kind)
        assertEquals(OutputEventKind.BLOCKED, h.driveOutput(1, 0).value!!.kind)
        sink.resetOk = true; sink.dispatchOk = true; h.restart()
        add(h, notice("b", SyntheticSeverity.INFO, 1))
        assertEquals(OutputEventKind.DISPATCHED, h.driveOutput(2, 1).value!!.kind)
    }
    @Test fun failureCancellationRestartAndOldCallbacks() {
        val sink = Sink(); val h = harness(sink)
        add(h, notice("a", SyntheticSeverity.INFO, 1)); val a = h.driveOutput(0, 1).value!!
        assertEquals(OutputEventKind.FAILED, h.completeOutput(a.token!!, 2, false).value!!.kind)
        assertEquals(Route.UNAVAILABLE, h.outputSnapshot()!!.route)
        h.outputRoute(0, 2, true); add(h, notice("b", SyntheticSeverity.WARNING, 3))
        val b = h.driveOutput(0, 3).value!!; h.cancel()
        assertEquals(OutputEventKind.CANCELLED, h.outputSnapshot()!!.last.kind)
        assertEquals(HarnessStatus.CANCELLED, h.driveOutput(0, 4).status)
        h.restart(); assertEquals(HarnessStatus.OLD_GENERATION, h.completeOutput(b.token!!, 999, true).status)
        assertEquals(OutputEventKind.IDLE, h.driveOutput(1, 0).value!!.kind)
        assertEquals(1, sink.resets)
    }
    @Test fun audioEvidenceNeverDispatchesAndDirectSelectionIsClosed() {
        val sink = Sink(); val h = harness(sink)
        h.audio(AudioWindow(0, 0, 0, 10), 10, 10, listOf(AudioScore("x", 1.0)))
        assertEquals(OutputEventKind.IDLE, h.driveOutput(0, 10).value!!.kind)
        assertTrue(sink.dispatched.isEmpty())
        assertThrows(IllegalStateException::class.java) { h.selectSynthetic(0, 10) }
    }
    @Test fun clockRegressionCancelsActiveUntilRestart() {
        val sink = Sink(); val h = harness(sink)
        add(h, notice("active", SyntheticSeverity.WARNING, 5))
        val active = h.driveOutput(0, 5).value!!
        assertEquals(HarnessStatus.INVALID_CLOCK, h.driveOutput(0, 4).status)
        assertEquals(listOf(active.token), sink.cancelled)
        assertEquals(HarnessStatus.INVALID_CLOCK, h.driveOutput(0, 6).status)
        h.restart()
        assertEquals(HarnessStatus.OLD_GENERATION, h.completeOutput(active.token!!, 999, true).status)
        assertEquals(OutputEventKind.IDLE, h.driveOutput(1, 0).value!!.kind)
    }
}
