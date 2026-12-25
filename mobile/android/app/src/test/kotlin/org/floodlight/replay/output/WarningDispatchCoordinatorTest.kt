package org.floodlight.replay.output

import org.floodlight.replay.*
import org.floodlight.replay.perception.PerceptionWorker
import org.junit.Assert.*
import org.junit.Test

class WarningDispatchCoordinatorTest {
    private class Fake : SimulatedSink {
        var ack = DispatchAck.ACCEPTED
        var cancelOk = true
        var calls = 0
        var cancels = 0
        override fun dispatch(token: OutputToken, notice: SyntheticNotice): DispatchAck { calls++; return ack }
        override fun cancel(token: OutputToken): Boolean { cancels++; return cancelOk }
        override fun reset() = true
    }
    private fun n(key: String, severity: SyntheticSeverity, now: Long) = SyntheticNotice(key,severity,now,now,now+1000)
    private fun ready(fake: Fake): WarningDispatchCoordinator = WarningDispatchCoordinator.forTest(fake).also {
        it.foreground(); it.testEnvironment(route=true,focus=true,muted=false,micQuiesced=true)
    }
    @Test fun productionGateRemainsHeldAcrossLifecycleAndEvidence() {
        val c=WarningDispatchCoordinator()
        c.foreground(); c.observeStatus(PerceptionWorker.Status.READY)
        assertEquals(WarningDispatchCoordinator.Gate.HELD,c.status().gate)
        assertEquals(WarningDispatchCoordinator.Evidence.UNCERTAIN,c.status().evidence)
        assertFalse(c.status().audibleDeliveryKnown)
        c.observeStatus(PerceptionWorker.Status.STALE)
        assertEquals(WarningDispatchCoordinator.Evidence.UNAVAILABLE,c.status().evidence)
        c.background(); c.foreground(); assertEquals(WarningDispatchCoordinator.Gate.HELD,c.status().gate)
    }
    @Test fun dispatchIsOnlySoftwareAcceptanceAndRequiresMicClearance() {
        val fake=Fake(); val c=ready(fake)
        assertEquals(SubmitResult.ACCEPTED,c.submitFixture(10,n("a",SyntheticSeverity.WARNING,10)))
        val event=c.pumpFixture(10)!!; assertEquals(OutputEventKind.DISPATCHED,event.kind)
        assertFalse(c.status().audibleDeliveryKnown)
        assertEquals(OutputEventKind.COMPLETED,c.completeFixture(event.token!!,11,true).kind)
        assertEquals(WarningDispatchCoordinator.Mic.RESTART_REQUIRED,c.status().mic)
        assertEquals(WarningDispatchCoordinator.Gate.MIC_UNCONFIRMED,c.status().gate)
        assertNull(c.submitFixture(12,n("b",SyntheticSeverity.CRITICAL,12)))
        c.testMicQuiescedAfterRestart(); assertEquals(WarningDispatchCoordinator.Gate.TEST_ONLY,c.status().gate)
    }
    @Test fun backgroundRouteMuteAndFocusLossCancelAndDiscard() {
        for (mode in 0..3) {
            val fake=Fake(); val c=ready(fake)
            c.submitFixture(1,n("a",SyntheticSeverity.WARNING,1)); val token=c.pumpFixture(1)!!.token!!
            when(mode) {
                0 -> c.background()
                1 -> c.testEnvironment(false,true,false,true)
                2 -> c.testEnvironment(true,true,true,true)
                else -> c.testEnvironment(true,false,false,true)
            }
            assertEquals(1,fake.cancels)
            assertEquals(WarningDispatchCoordinator.Mic.RESTART_REQUIRED,c.status().mic)
            assertEquals(OutputEventKind.STALE_CALLBACK,c.completeFixture(token,2,true).kind)
            assertNotEquals(WarningDispatchCoordinator.Gate.TEST_ONLY,c.status().gate)
        }
    }
    @Test fun ambiguousOrUncancellableOutputPermanentlyHoldsFakeController() {
        for (ack in listOf(DispatchAck.UNCERTAIN,DispatchAck.NO_ACK)) {
            val fake=Fake().apply { this.ack=ack }; val c=ready(fake)
            c.submitFixture(1,n("a",SyntheticSeverity.WARNING,1)); c.pumpFixture(1)
            assertEquals(WarningDispatchCoordinator.Gate.HELD,c.status().gate)
            c.testMicQuiescedAfterRestart(); c.foreground()
            assertEquals(WarningDispatchCoordinator.Gate.HELD,c.status().gate); assertEquals(1,fake.calls)
        }
        val fake=Fake().apply { cancelOk=false }; val c=ready(fake)
        c.submitFixture(1,n("a",SyntheticSeverity.WARNING,1)); c.pumpFixture(1); c.background()
        assertEquals(WarningDispatchCoordinator.Gate.HELD,c.status().gate)
        assertEquals(WarningDispatchCoordinator.Mic.RESTART_REQUIRED,c.status().mic)
    }
    @Test fun definiteDispatchRejectionDoesNotReportAvailableOrAudible() {
        val fake=Fake().apply { ack=DispatchAck.REJECTED }; val c=ready(fake)
        c.submitFixture(1,n("a",SyntheticSeverity.WARNING,1))
        assertEquals(OutputEventKind.DISPATCH_FAILED,c.pumpFixture(1)!!.kind)
        assertEquals(WarningDispatchCoordinator.Gate.ROUTE_UNAVAILABLE,c.status().gate)
        assertFalse(c.status().audibleDeliveryKnown)
        assertNull(c.pumpFixture(2)); assertEquals(1,fake.calls)
    }
    @Test fun urgentFixturePreemptsAndExpiryRequiresMicRestart() {
        val fake=Fake(); val c=ready(fake)
        c.submitFixture(1,n("low",SyntheticSeverity.INFO,1)); c.pumpFixture(1)
        c.submitFixture(2,n("high",SyntheticSeverity.CRITICAL,2))
        assertEquals(OutputEventKind.PREEMPTED,c.pumpFixture(2)!!.kind); assertEquals(1,fake.cancels)
        assertEquals(OutputEventKind.EXPIRED,c.pumpFixture(1002)!!.kind)
        assertEquals(WarningDispatchCoordinator.Mic.RESTART_REQUIRED,c.status().mic)
    }
}
