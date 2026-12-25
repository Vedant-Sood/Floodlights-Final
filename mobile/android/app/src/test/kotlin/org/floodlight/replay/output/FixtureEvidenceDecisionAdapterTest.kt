package org.floodlight.replay.output

import org.floodlight.replay.*
import org.floodlight.replay.perception.FakeWorkerEvidence
import org.junit.Assert.*
import org.junit.Test

class FixtureEvidenceDecisionAdapterTest {
    private class FakeSink : SimulatedSink {
        var calls=0
        override fun dispatch(token: OutputToken, notice: SyntheticNotice): DispatchAck { calls++; return DispatchAck.ACCEPTED }
        override fun cancel(token: OutputToken) = true
        override fun reset() = true
    }
    private data class Fixture(val adapter: FixtureEvidenceDecisionAdapter, val coordinator: WarningDispatchCoordinator,
                               val sink: FakeSink, val token: FixtureEvidenceDecisionAdapter.Token)
    private fun setup(): Fixture {
        val sink=FakeSink(); val c=WarningDispatchCoordinator.forTest(sink)
        c.foreground(); c.testEnvironment(true,true,false,true)
        val adapter=FixtureEvidenceDecisionAdapter(c); val t=FixtureEvidenceDecisionAdapter.Token(1,0,1)
        adapter.start(t); return Fixture(adapter,c,sink,t)
    }
    private fun decision(id:Int,key:String,at:Long) = FixtureEvidenceDecisionAdapter.Decision(id,
        SyntheticNotice(key,SyntheticSeverity.WARNING,at,at,at+500))
    @Test fun explicitChairAndPersonFixturesRequireASeparateDecisionAndReservation() {
        for ((id,key) in listOf(56 to "chair",0 to "person")) {
            val f=setup(); val evidence=FakeWorkerEvidence.vision(100,id,true)
            assertEquals(FixtureEvidenceDecisionAdapter.State.CANDIDATE_ONLY_UNCERTAIN,
                f.adapter.vision(f.token,evidence,FixtureEvidenceDecisionAdapter.Clock.TEST_SHARED_MONOTONIC,100,null).state)
            assertEquals(OutputEventKind.IDLE,f.coordinator.pumpFixture(100)!!.kind); assertEquals(0,f.sink.calls)
            val outcome=f.adapter.vision(f.token,evidence,FixtureEvidenceDecisionAdapter.Clock.TEST_SHARED_MONOTONIC,100,decision(id,key,100))
            assertEquals(FixtureEvidenceDecisionAdapter.State.SUBMITTED_FIXTURE,outcome.state)
            assertEquals(SubmitResult.ACCEPTED,outcome.queue); assertEquals(0,f.sink.calls)
            assertEquals(OutputEventKind.DISPATCHED,f.coordinator.pumpFixture(100)!!.kind)
            assertEquals(1,f.sink.calls); assertFalse(f.coordinator.status().audibleDeliveryKnown)
        }
    }
    @Test fun unavailableStaleUnknownAndIncomparableDoNotReachOutput() {
        val f=setup(); val good=FakeWorkerEvidence.vision(100,56,true)
        assertEquals(FixtureEvidenceDecisionAdapter.State.REJECTED,f.adapter.vision(f.token,good,FixtureEvidenceDecisionAdapter.Clock.UNKNOWN,100,decision(56,"chair",100)).state)
        assertEquals(FixtureEvidenceDecisionAdapter.State.REJECTED,f.adapter.vision(f.token,good,FixtureEvidenceDecisionAdapter.Clock.INCOMPARABLE,100,decision(56,"chair",100)).state)
        assertEquals(FixtureEvidenceDecisionAdapter.State.REJECTED,f.adapter.vision(f.token,good,FixtureEvidenceDecisionAdapter.Clock.TEST_SHARED_MONOTONIC,301,decision(56,"chair",100)).state)
        val unavailable=FakeWorkerEvidence.vision(100,56,false)
        assertEquals(FixtureEvidenceDecisionAdapter.State.REJECTED,f.adapter.vision(f.token,unavailable,FixtureEvidenceDecisionAdapter.Clock.TEST_SHARED_MONOTONIC,100,decision(56,"chair",100)).state)
        assertEquals(0,f.sink.calls)
    }
    @Test fun independentMissingAudioDoesNotUpgradeOrSuppressExplicitVisionFixture() {
        val f=setup(); val visual=FakeWorkerEvidence.vision(100,0,true)
        f.adapter.audio(f.token,FakeWorkerEvidence.unavailableAudio(100),FixtureEvidenceDecisionAdapter.Clock.TEST_SHARED_MONOTONIC,100)
        assertEquals(FixtureEvidenceDecisionAdapter.AudioState.UNAVAILABLE,f.adapter.audioState)
        val outcome=f.adapter.vision(f.token,visual,FixtureEvidenceDecisionAdapter.Clock.TEST_SHARED_MONOTONIC,100,decision(0,"person",100))
        assertEquals(SubmitResult.ACCEPTED,outcome.queue)
        assertEquals(OutputEventKind.DISPATCHED,f.coordinator.pumpFixture(100)!!.kind)
    }
    @Test fun audioEvidenceExpiresIndependentlyAndCannotDispatch() {
        val f=setup(); val audio=FakeWorkerEvidence.readyAudio()
        f.adapter.audio(f.token,audio,FixtureEvidenceDecisionAdapter.Clock.TEST_SHARED_MONOTONIC,1000)
        assertEquals(FixtureEvidenceDecisionAdapter.AudioState.UNCERTAIN,f.adapter.audioState)
        assertEquals(OutputEventKind.IDLE,f.coordinator.pumpFixture(1000)!!.kind)
        f.adapter.audio(f.token,audio,FixtureEvidenceDecisionAdapter.Clock.TEST_SHARED_MONOTONIC,1201)
        assertEquals(FixtureEvidenceDecisionAdapter.AudioState.UNAVAILABLE,f.adapter.audioState)
        assertEquals(0,f.sink.calls)
    }
    @Test fun mismatchLossAndCancellationFlushPendingFixtureWithoutLateDispatch() {
        val f=setup(); val evidence=FakeWorkerEvidence.vision(100,56,true)
        assertEquals(FixtureEvidenceDecisionAdapter.State.REJECTED,f.adapter.vision(f.token,evidence,FixtureEvidenceDecisionAdapter.Clock.TEST_SHARED_MONOTONIC,100,decision(0,"person",100)).state)
        f.adapter.vision(f.token,evidence,FixtureEvidenceDecisionAdapter.Clock.TEST_SHARED_MONOTONIC,100,decision(56,"chair",100))
        f.adapter.vision(f.token,null,FixtureEvidenceDecisionAdapter.Clock.UNKNOWN,101,null)
        assertEquals(OutputEventKind.IDLE,f.coordinator.pumpFixture(101)!!.kind)
        f.adapter.cancel()
        assertEquals(FixtureEvidenceDecisionAdapter.State.CANCELLED,f.adapter.vision(f.token,evidence,FixtureEvidenceDecisionAdapter.Clock.TEST_SHARED_MONOTONIC,100,decision(56,"chair",100)).state)
        val next=FixtureEvidenceDecisionAdapter.Token(2,0,2); f.adapter.start(next)
        assertEquals(FixtureEvidenceDecisionAdapter.State.OLD_GENERATION,f.adapter.vision(f.token,evidence,FixtureEvidenceDecisionAdapter.Clock.TEST_SHARED_MONOTONIC,100,decision(56,"chair",100)).state)
        assertEquals(0,f.sink.calls)
    }
}
