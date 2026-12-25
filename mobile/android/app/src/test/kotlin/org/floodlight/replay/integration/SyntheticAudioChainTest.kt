package org.floodlight.replay.integration

import kotlin.math.PI
import kotlin.math.sin
import org.floodlight.replay.audio.Direction
import org.floodlight.replay.audio.events.*
import org.floodlight.replay.modelio.*
import org.floodlight.replay.vision.ClockOutcome
import org.floodlight.replay.yamnet.*
import org.junit.Assert.*
import org.junit.Test

class SyntheticAudioChainTest {
    private val labels = listOf(YamNetFixtureScores.Label(7,"synthetic siren"))
    private fun tone(block:Int) = FloatArray(4800) { i -> (0.1*sin(2*PI*1000*(block*4800+i)/48000)).toFloat() }
    private fun anchor(now:Long)=FixtureAnchor(now,now,now)
    private fun session(window:FixturePcmWindow, available:Boolean=true):FixtureTensorSession {
        val w=window.window;val data=FloatArray(521);data[7]=.9f
        return FixtureTensorSession(FixtureModel.YAMNET,FixtureToken(w.generation,w.sequence,w.startMs,w.endMs),
            listOf(15360),listOf(1,521),data,available)
    }
    private fun untilFirst(chain:SyntheticAudioChain):FixturePcmWindow {
        var result:FixturePcmWindow?=null
        for(i in 0 until 10) {
            val end=(i+1)*100L
            val r=chain.append(0,i*4800L,48000,tone(i),anchor(end),end)
            assertEquals(ChainStatus.READY,r.status)
            if(r.windows.isNotEmpty()) result=r.windows.single()
        }
        return result!!
    }
    @Test fun resamplingFakeModelAndIndependentVisionComposeWithoutEscalation() {
        val chain=SyntheticAudioChain();val first=untilFirst(chain)
        assertEquals(0L,first.window.startMs);assertEquals(960L,first.window.endMs)
        assertEquals(ClockOutcome.ACCEPTED,chain.visual(0,0,anchor(1000),1000,"generated visual",2))
        val a=session(first);assertEquals(ChainStatus.READY,chain.complete(first,1000,1000,labels,a).status);assertTrue(a.closed)
        assertTrue(chain.snapshot(1000).audio.isEmpty())
        var second:FixturePcmWindow?=null
        for(i in 10 until 15) {
            val end=(i+1)*100L;val r=chain.append(0,i*4800L,48000,tone(i),anchor(end),end)
            assertEquals(ChainStatus.READY,r.status);if(r.windows.isNotEmpty())second=r.windows.single()
        }
        assertEquals(480L,second!!.window.startMs);assertEquals(1440L,second.window.endMs)
        val b=session(second);assertEquals(ChainStatus.READY,chain.complete(second,1500,1500,labels,b).status);assertTrue(b.closed)
        val snap=chain.snapshot(1500)
        assertEquals(PersistenceStatus.OBSERVED,snap.audioStatus);assertEquals(FixtureAudioCategory.SIREN,snap.audio.single().category)
        assertEquals(Direction.UNKNOWN,snap.audio.single().direction);assertTrue(snap.audio.single().uncertain)
        assertEquals(VisualFixtureStatus.FRESH,snap.visualStatus);assertEquals(2,snap.visual!!.severity);assertFalse(snap.commonSourceKnown)
        assertEquals(ClockOutcome.ACCEPTED,chain.visualLoss(0,1500))
        val afterLoss=chain.snapshot(1500);assertEquals(VisualFixtureStatus.UNAVAILABLE,afterLoss.visualStatus)
        assertEquals(FixtureAudioCategory.SIREN,afterLoss.audio.single().category)
    }
    @Test fun overshootRejectsWindowStreamAndInvalidatesIssuedFixture() {
        val chain=SyntheticAudioChain();val w=untilFirst(chain)
        assertEquals(ClockOutcome.ACCEPTED,chain.visual(0,0,anchor(1000),1000,"visual",1))
        val step=FloatArray(4800) { if(it<2400)-1f else 1f }
        assertEquals(ChainStatus.OUTPUT_RANGE,chain.append(0,48000,48000,step,anchor(1100),1100).status)
        val s=session(w);assertEquals(ChainStatus.OUTPUT_RANGE,chain.complete(w,1100,1100,labels,s).status);assertTrue(s.closed)
        val snapshot=chain.snapshot(1100);assertEquals(PersistenceStatus.UNAVAILABLE,snapshot.audioStatus)
        assertEquals(1,snapshot.visual!!.severity);assertTrue(snapshot.audio.isEmpty());assertFalse(snapshot.commonSourceKnown)
    }
    @Test fun staleResultClosesSessionAndDoesNotEraseFreshVisual() {
        val chain=SyntheticAudioChain(200);val w=untilFirst(chain)
        assertEquals(ClockOutcome.ACCEPTED,chain.visual(0,0,anchor(1000),1000,"visual",2))
        val s=session(w);val r=chain.complete(w,1161,1161,labels,s)
        assertEquals(ChainStatus.STALE,r.status);assertEquals(ModelStatus.STALE,r.model);assertTrue(s.closed)
        val snap=chain.snapshot(1161);assertEquals(PersistenceStatus.UNAVAILABLE,snap.audioStatus);assertEquals(2,snap.visual!!.severity)
    }
    @Test fun lossRestartOldGenerationAndSessionClosure() {
        val chain=SyntheticAudioChain();val w=untilFirst(chain)
        assertEquals(ChainStatus.AUDIO_UNAVAILABLE,chain.loss(0,1000).status)
        val s=session(w);assertEquals(ChainStatus.AUDIO_UNAVAILABLE,chain.complete(w,1000,1000,labels,s).status);assertTrue(s.closed)
        chain.restart();assertEquals(1L,chain.generation)
        assertEquals(ChainStatus.OLD_GENERATION,chain.append(0,0,48000,tone(0),anchor(100),100).status)
        val old=session(w);assertEquals(ChainStatus.OLD_GENERATION,chain.complete(w,100,100,labels,old).status);assertTrue(old.closed)
        assertEquals(ChainStatus.READY,chain.append(1,0,48000,tone(0),anchor(100),100).status)
        assertEquals(PersistenceStatus.MISSING,chain.snapshot(100).audioStatus)
    }
    @Test fun intervalClockAndDiscontinuityFailClosedUntilRestart() {
        val chain=SyntheticAudioChain()
        assertEquals(ChainStatus.CLOCK_UNAVAILABLE,chain.append(0,0,48000,tone(0),FixtureAnchor(100,99,100),100).status)
        assertEquals(ChainStatus.CLOCK_UNAVAILABLE,chain.append(0,4800,48000,tone(1),anchor(200),200).status)
        chain.restart();assertEquals(ChainStatus.READY,chain.append(1,0,48000,tone(0),anchor(100),100).status)
        assertEquals(ChainStatus.AUDIO_UNAVAILABLE,chain.append(1,4801,48000,tone(1),anchor(200),200).status)
        assertEquals(PersistenceStatus.UNAVAILABLE,chain.snapshot(200).audioStatus)
    }
    @Test fun missingFakeModelAndCancellationDoNotLeakOutput() {
        val chain=SyntheticAudioChain();val w=untilFirst(chain);val unavailable=session(w,false)
        val result=chain.complete(w,1000,1000,labels,unavailable)
        assertEquals(ChainStatus.MODEL_FAILURE,result.status);assertEquals(ModelStatus.UNAVAILABLE,result.model);assertTrue(unavailable.closed)
        assertEquals(PersistenceStatus.UNAVAILABLE,chain.snapshot(1000).audioStatus)
        chain.cancel(1000);val late=session(w)
        assertEquals(ChainStatus.CANCELLED,chain.complete(w,1000,1000,labels,late).status);assertTrue(late.closed)
        assertEquals(ChainStatus.CANCELLED,chain.append(0,48000,48000,tone(10),anchor(1100),1100).status)
        chain.restart();assertEquals(PersistenceStatus.MISSING,chain.snapshot(0).audioStatus)
    }
    @Test fun mismatchedOrMissingFakeSessionIsClosedAndCannotPublish() {
        val chain=SyntheticAudioChain();val w=untilFirst(chain)
        val data=FloatArray(521);data[7]=.9f
        val wrong=FixtureTensorSession(FixtureModel.YAMNET,FixtureToken(0,99,0,960),listOf(15360),listOf(1,521),data)
        val mismatch=chain.complete(w,1000,1000,labels,wrong)
        assertEquals(ChainStatus.MODEL_FAILURE,mismatch.status);assertEquals(ModelStatus.MISMATCH,mismatch.model);assertTrue(wrong.closed)
        assertEquals(PersistenceStatus.UNAVAILABLE,chain.snapshot(1000).audioStatus)
        chain.restart();var next:FixturePcmWindow?=null
        for(i in 0 until 10) {
            val end=(i+1)*100L;val r=chain.append(1,i*4800L,48000,tone(i),anchor(end),end)
            if(r.windows.isNotEmpty())next=r.windows.single()
        }
        val missing=chain.complete(next!!,1000,1000,labels,null)
        assertEquals(ModelStatus.MISSING,missing.model);assertEquals(ChainStatus.MODEL_FAILURE,missing.status)
        assertTrue(chain.snapshot(1000).audio.isEmpty())
    }
    @Test fun invalidSourceSamplesRemainUnavailable() {
        val chain=SyntheticAudioChain();val bad=FloatArray(4800);bad[5]=Float.NaN
        assertEquals(ChainStatus.AUDIO_UNAVAILABLE,chain.append(0,0,48000,bad,anchor(100),100).status)
        assertEquals(PersistenceStatus.UNAVAILABLE,chain.snapshot(100).audioStatus)
        assertEquals(ChainStatus.AUDIO_UNAVAILABLE,chain.append(0,0,48000,FloatArray(4800),anchor(200),200).status)
    }
    @Test fun visualClockUncertaintyDoesNotAffectAudio() {
        val chain=SyntheticAudioChain();val w=untilFirst(chain)
        assertEquals(ClockOutcome.STALE,chain.visual(0,0,FixtureAnchor(1000,999,1000),1000,"visual",2))
        val s=session(w);assertEquals(ChainStatus.READY,chain.complete(w,1000,1000,labels,s).status)
        val snap=chain.snapshot(1000);assertEquals(VisualFixtureStatus.UNAVAILABLE,snap.visualStatus)
        assertEquals(PersistenceStatus.OBSERVED,snap.audioStatus);assertFalse(snap.commonSourceKnown)
    }
}
