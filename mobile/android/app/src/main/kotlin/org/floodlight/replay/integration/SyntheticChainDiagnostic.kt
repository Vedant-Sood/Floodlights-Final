package org.floodlight.replay.integration

import org.floodlight.replay.audio.Direction
import org.floodlight.replay.audio.events.*
import org.floodlight.replay.modelio.*
import org.floodlight.replay.vision.ClockOutcome
import org.floodlight.replay.yamnet.FixturePcmWindow
import org.floodlight.replay.yamnet.YamNetFixtureScores

/** Explicit generated-input check only. No sensor, model runtime, audio output or real alert. */
object SyntheticChainDiagnostic {
    @JvmStatic fun run(): Boolean {
        val chain = SyntheticAudioChain()
        var now = 0L
        try {
            val labels = listOf(YamNetFixtureScores.Label(7, "synthetic siren"))
            fun session(window: FixturePcmWindow): FixtureTensorSession {
                val w=window.window;val data=FloatArray(521);data[7]=0.9f
                return FixtureTensorSession(FixtureModel.YAMNET,FixtureToken(w.generation,w.sequence,w.startMs,w.endMs),
                    listOf(15360),listOf(1,521),data)
            }
            for (i in 0 until 15) {
                check(!Thread.currentThread().isInterrupted)
                now=(i+1)*100L
                val block=chain.append(0,i*4800L,48000,FloatArray(4800) { 0.05f },FixtureAnchor(now,now,now),now)
                check(block.status == ChainStatus.READY)
                for (window in block.windows) {
                    val fake=session(window)
                    check(chain.complete(window,now,now,labels,fake).status == ChainStatus.READY && fake.closed)
                }
                if (i==9) check(chain.visual(0,0,FixtureAnchor(now,now,now),now,"synthetic visual",1) == ClockOutcome.ACCEPTED)
            }
            val snapshot=chain.snapshot(now)
            check(snapshot.audio.single().category == FixtureAudioCategory.SIREN)
            check(snapshot.audio.single().direction == Direction.UNKNOWN && !snapshot.commonSourceKnown)
            check(snapshot.visual?.severity == 1)
            check(chain.loss(0,now).status == ChainStatus.AUDIO_UNAVAILABLE)
            check(chain.snapshot(now).audioStatus == PersistenceStatus.UNAVAILABLE)
            chain.restart();now=100
            val step=FloatArray(4800) { if (it<2400) -1f else 1f }
            check(chain.append(1,0,48000,step,FixtureAnchor(now,now,now),now).status == ChainStatus.OUTPUT_RANGE)
            check(chain.snapshot(now).audioStatus == PersistenceStatus.UNAVAILABLE)
            return true
        } finally { chain.cancel(now) }
    }
}
