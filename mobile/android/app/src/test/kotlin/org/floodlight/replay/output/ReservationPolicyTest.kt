package org.floodlight.replay.output

import org.floodlight.replay.*
import org.floodlight.replay.integration.*
import org.floodlight.replay.terrain.*
import org.junit.Assert.*
import org.junit.Test

class ReservationPolicyTest {
    private class Sink : SimulatedSink {
        var ack = DispatchAck.ACCEPTED
        var throwDispatch = false
        var cancelOk = true
        var resetsOk = true
        val attempts = mutableListOf<String>()
        override fun dispatch(token: OutputToken, notice: SyntheticNotice): DispatchAck {
            attempts.add(notice.key)
            if (throwDispatch) throw IllegalStateException("unknown outcome")
            return ack
        }
        override fun cancel(token: OutputToken) = cancelOk
        override fun reset() = resetsOk
    }
    private fun harness(sink: Sink, capacity: Int = 8) = IntegratedReplay(
        TerrainFixtureAdapter { _, _ -> FixtureAssessment.Uncertain }, maxAgeMs = 100,
        queueLimit = capacity, outputSink = sink)
    private fun n(key: String, at: Long, severity: SyntheticSeverity = SyntheticSeverity.WARNING, expiry: Long = 100) =
        SyntheticNotice(key, severity, at, at, expiry)
    private fun add(h: IntegratedReplay, notice: SyntheticNotice) = h.injectSyntheticNotice(h.generation, notice.submittedMs, notice).value

    @Test fun rejectedCanRetryOnceAfterExplicitRecoveryWithoutFalseCooldown() {
        val sink = Sink(); sink.ack = DispatchAck.REJECTED; val h = harness(sink)
        assertEquals(SubmitResult.ACCEPTED, add(h, n("x", 1)))
        assertEquals(OutputEventKind.DISPATCH_FAILED, h.driveOutput(0, 1).value!!.kind)
        assertEquals(Route.UNAVAILABLE, h.outputSnapshot()!!.route)
        assertEquals(SubmitResult.DUPLICATE, add(h, n("x", 2)))
        sink.ack = DispatchAck.ACCEPTED
        assertEquals(OutputEventKind.ROUTE_READY, h.outputRoute(0, 2, true).value!!.kind)
        val accepted = h.driveOutput(0, 2).value!!
        assertEquals(OutputEventKind.DISPATCHED, accepted.kind); assertEquals(listOf("x", "x"), sink.attempts)
        h.completeOutput(accepted.token!!, 2, true)
        assertEquals(SubmitResult.ACCEPTED, add(h, n("x", 3)))
        assertEquals(OutputEventKind.IDLE, h.driveOutput(0, 3).value!!.kind)
        assertEquals(2, sink.attempts.size)
    }
    @Test fun rejectionRetriesAreBoundedAndDuplicateQuarantined() {
        val sink = Sink(); sink.ack = DispatchAck.REJECTED; val h = harness(sink)
        add(h, n("x", 1)); assertEquals(OutputEventKind.DISPATCH_FAILED, h.driveOutput(0, 1).value!!.kind)
        h.outputRoute(0, 2, true)
        assertEquals(OutputEventKind.RETRY_EXHAUSTED, h.driveOutput(0, 2).value!!.kind)
        assertEquals(SubmitResult.DUPLICATE, add(h, n("x", 3)))
        h.outputRoute(0, 3, true)
        assertEquals(OutputEventKind.IDLE, h.driveOutput(0, 3).value!!.kind)
        assertEquals(listOf("x", "x"), sink.attempts)
        sink.ack = DispatchAck.ACCEPTED
        add(h, n("other", 4)); assertEquals("other", h.driveOutput(0, 4).value!!.key)
    }
    @Test fun noAcknowledgmentIsQuarantinedAndNeverImplicitlyRetried() {
        val sink = Sink(); sink.ack = DispatchAck.NO_ACK; val h = harness(sink, 1)
        add(h, n("x", 1, expiry = 5))
        val unacknowledged = h.driveOutput(0, 1).value!!
        assertEquals(OutputEventKind.NO_ACK, unacknowledged.kind)
        assertEquals(Route.BLOCKED, h.outputSnapshot()!!.route)
        assertEquals(SubmitResult.DUPLICATE, add(h, n("x", 2)))
        assertEquals(SubmitResult.CAPACITY, add(h, n("urgent", 3, SyntheticSeverity.CRITICAL)))
        assertEquals(OutputEventKind.BLOCKED, h.outputRoute(0, 3, true).value!!.kind)
        assertEquals(OutputEventKind.STALE_CALLBACK, h.completeOutput(unacknowledged.token!!, 3, true).value!!.kind)
        assertEquals(OutputEventKind.BLOCKED, h.driveOutput(0, 3).value!!.kind)
        assertEquals(1, sink.attempts.size)
        assertEquals(SubmitResult.ACCEPTED, add(h, n("x", 5, expiry = 10)))
        assertEquals(OutputEventKind.BLOCKED, h.driveOutput(0, 5).value!!.kind)
        assertEquals(1, sink.attempts.size)
    }
    @Test fun thrownAndExplicitAmbiguousOutcomesBlockWithoutRetry() {
        for (throws in listOf(false, true)) {
            val sink = Sink(); sink.ack = DispatchAck.UNCERTAIN; sink.throwDispatch = throws
            val h = harness(sink); add(h, n("x", 1))
            assertEquals(OutputEventKind.DISPATCH_UNCERTAIN, h.driveOutput(0, 1).value!!.kind)
            assertEquals(Route.BLOCKED, h.outputSnapshot()!!.route)
            assertEquals(SubmitResult.DUPLICATE, add(h, n("x", 2)))
            assertEquals(OutputEventKind.BLOCKED, h.driveOutput(0, 2).value!!.kind)
            assertEquals(1, sink.attempts.size)
            h.restart(); assertEquals(OutputEventKind.IDLE, h.driveOutput(1, 0).value!!.kind)
        }
    }
    @Test fun rejectedReservationDoesNotCommitCooldownAndReleaseDoesNotConsume() {
        val queue = SyntheticPipeline(maxAgeMs = 100, queueLimit = 2, transactional = true)
        assertEquals(SubmitResult.ACCEPTED, queue.submit(SyntheticInput.Detection(0, 1, n("x", 1))))
        assertEquals("x", queue.reserve(1, null)!!.key)
        assertEquals(SyntheticPipeline.ReservationOutcome.RELEASED, queue.resolveReservation(false))
        assertEquals("x", queue.reserve(2, null)!!.key)
        assertEquals(SyntheticPipeline.ReservationOutcome.RELEASED, queue.resolveReservation(true))
        assertEquals("x", queue.reserve(2, null)!!.key)
        assertTrue(queue.commitReservation(2))
        assertEquals(SubmitResult.ACCEPTED, queue.submit(SyntheticInput.Detection(0, 3, n("x", 3))))
        assertNull(queue.reserve(3, null))
    }
    @Test fun urgentPreemptionCancelFailureDoesNotDispatchReservedNotice() {
        val sink = Sink(); val h = harness(sink)
        add(h, n("low", 1, SyntheticSeverity.INFO)); h.driveOutput(0, 1)
        sink.cancelOk = false; add(h, n("high", 2, SyntheticSeverity.CRITICAL))
        assertEquals(OutputEventKind.CANCEL_FAILED, h.driveOutput(0, 2).value!!.kind)
        assertEquals(listOf("low"), sink.attempts)
        assertEquals(SubmitResult.DUPLICATE, add(h, n("high", 3, SyntheticSeverity.CRITICAL)))
        assertEquals(OutputEventKind.BLOCKED, h.driveOutput(0, 3).value!!.kind)
    }
    @Test fun expiredRejectedReservationCannotRetry() {
        val sink = Sink(); sink.ack = DispatchAck.REJECTED; val h = harness(sink)
        add(h, n("x", 1, expiry = 3)); h.driveOutput(0, 1)
        h.outputRoute(0, 3, true); sink.ack = DispatchAck.ACCEPTED
        assertEquals(OutputEventKind.IDLE, h.driveOutput(0, 3).value!!.kind)
        assertEquals(listOf("x"), sink.attempts)
    }
    @Test fun urgentNoticeCanEvictLowerRejectedEntry() {
        val sink = Sink(); sink.ack = DispatchAck.REJECTED; val h = harness(sink, 1)
        add(h, n("low", 1, SyntheticSeverity.INFO)); h.driveOutput(0, 1)
        assertEquals(SubmitResult.ACCEPTED_EVICTED, add(h, n("urgent", 2, SyntheticSeverity.CRITICAL)))
        sink.ack = DispatchAck.ACCEPTED; h.outputRoute(0, 2, true)
        assertEquals("urgent", h.driveOutput(0, 2).value!!.key)
        assertEquals(listOf("low", "urgent"), sink.attempts)
    }
}
