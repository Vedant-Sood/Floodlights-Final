package org.floodlight.replay.audio.events

import org.floodlight.replay.audio.AudioWindow
import org.floodlight.replay.audio.Direction
import org.floodlight.replay.live.LiveSession
import org.floodlight.replay.vision.ClockOutcome
import org.floodlight.replay.vision.VisionCapture
import org.floodlight.replay.vision.VisionResult
import org.junit.Assert.*
import org.junit.Test

class SyntheticAudioEventsTest {
    private fun window(seq: Long, end: Long, generation: Long = 0) = AudioWindow(generation,seq,end-960,end)
    private fun score(kind: FixtureAudioCategory, value: Double) = FixtureEventScore(kind,value)
    private fun submit(p: SyntheticAudioPersistence, seq: Long, end: Long, vararg scores: FixtureEventScore) =
        p.submit(window(seq,end),end,end,scores.toList())
    @Test fun documentedDesktopTemporalFormulaFixtures() {
        val lines=javaClass.classLoader!!.getResourceAsStream("audio-events/desktop-rule-subset.csv")!!
            .bufferedReader().readLines().filter { it.isNotBlank() && !it.startsWith("#") }
        assertEquals(13,lines.size); var group=""; var p=SyntheticAudioPersistence(.5,5000)
        for (line in lines) {
            val f=line.split(','); if (f[0]!=group) {group=f[0];p=SyntheticAudioPersistence(.5,5000)}
            val scores=if(f[3]=="-") emptyList() else f[3].split('|').map { val x=it.split(':'); score(FixtureAudioCategory.valueOf(x[0]),x[1].toDouble()) }
            val end=f[2].toLong(); val r=p.submit(window(f[1].toLong(),end),end,end,scores)
            assertEquals(line,PersistenceOutcome.ACCEPTED,r.outcome)
            val actual=r.snapshot.events.joinToString("|") { "${it.category}:${it.score}" }.ifEmpty { "-" }
            assertEquals(line,f[4],actual)
            assertTrue(r.snapshot.events.all { it.direction == Direction.UNKNOWN && it.uncertain })
        }
    }
    @Test fun currentWindowRequiredAndTwoOfThreeOnly() {
        val p=SyntheticAudioPersistence(.5,1000); val siren=FixtureAudioCategory.SIREN
        assertTrue(submit(p,0,960,score(siren,.7)).snapshot.events.isEmpty())
        assertEquals(1,submit(p,1,1440,score(siren,.6)).snapshot.events.size)
        assertTrue(submit(p,2,1920).snapshot.events.isEmpty())
        val back=submit(p,3,2400,score(siren,.55)).snapshot.events.single()
        assertEquals(.6,back.score,0.0); assertEquals(2400L,back.endMs)
        assertTrue(submit(p,4,2880,score(siren,0.0)).snapshot.events.isEmpty())
    }
    @Test fun liveRulesUseTheirOwnWindowsAndThresholds() {
        fun run(kind: FixtureAudioCategory, vararg values: Double, db: (Int) -> Double = { -40.0 }): List<Boolean> {
            val p=SyntheticAudioPersistence(.35,1000,rules=LiveSession.SOUND_RULES,kept=12)
            return values.mapIndexed { i, v -> val end=960+240L*i
                p.submit(window(i.toLong(),end),end,end,listOf(score(kind,v)),db(i)).snapshot.events.isNotEmpty() }
        }
        val horn=FixtureAudioCategory.HORN; val siren=FixtureAudioCategory.SIREN; val alarm=FixtureAudioCategory.ALARM
        assertEquals(listOf(false,false,true),run(horn,.25,.1,.25)); assertEquals(listOf(true),run(horn,.8))
        assertEquals("too far apart",listOf(false,false,false,false),run(horn,.3,.1,.1,.3))
        assertEquals(listOf(false,false,false,true),run(siren,.4,.1,.4,.4)); assertEquals(listOf(true),run(siren,.8))
        assertEquals("one strong alarm is not enough",listOf(false,false,true),run(alarm,.9,.9,.9))
        val engine=FixtureAudioCategory.ENGINE_INTENSIFYING; val steady=DoubleArray(10) { .6 }
        assertFalse(run(engine,*steady).any { it })
        assertEquals("louder than about two seconds ago",8,run(engine,*steady) { -40.0+it }.indexOf(true))
        assertThrows(IllegalArgumentException::class.java) { SyntheticAudioPersistence(.35,1000,rules=LiveSession.SOUND_RULES,kept=3) }
    }
    @Test fun hornThresholdAndNoSyntheticSeverity() {
        val p=SyntheticAudioPersistence(.5,1000); val horn=FixtureAudioCategory.HORN
        assertTrue(submit(p,0,960,score(horn,.79)).snapshot.events.isEmpty())
        val event=submit(p,1,1440,score(horn,.8)).snapshot.events.single()
        assertEquals(Direction.UNKNOWN,event.direction); assertTrue(event.uncertain)
        val other=SyntheticAudioPersistence(.5,1000)
        assertEquals(1,submit(other,0,960,score(horn,.8)).snapshot.events.size)
        assertThrows(IllegalArgumentException::class.java) { score(horn,Double.NaN) }
        assertThrows(IllegalArgumentException::class.java) { score(horn,1.01) }
    }
    @Test fun lostStaleAndGapClearHistory() {
        val p=SyntheticAudioPersistence(.5,500); val siren=FixtureAudioCategory.SIREN
        submit(p,0,960,score(siren,.6)); assertEquals(PersistenceStatus.UNAVAILABLE,p.resetEvidence(0,960,true).snapshot.status)
        assertTrue(submit(p,1,1440,score(siren,.7)).snapshot.events.isEmpty())
        assertEquals(PersistenceStatus.OBSERVED,p.status(1940).snapshot.status)
        assertEquals(PersistenceStatus.STALE,p.status(1941).snapshot.status)
        assertTrue(submit(p,2,2400,score(siren,.7)).snapshot.events.isEmpty())
        assertEquals(PersistenceStatus.MISSING,p.resetEvidence(0,2400,false).snapshot.status)
        assertTrue(submit(p,3,2880,score(siren,.7)).snapshot.events.isEmpty())
        assertTrue(submit(p,4,3881,score(siren,.7)).snapshot.events.isEmpty())
    }
    @Test fun clockGenerationMissingAndInvalidScoresFailClosed() {
        val p=SyntheticAudioPersistence(.5,500); val horn=FixtureAudioCategory.HORN
        assertEquals(PersistenceOutcome.STALE,p.submit(window(0,960),960,1461,listOf(score(horn,.9))).outcome)
        assertTrue(submit(p,1,1920,score(horn,.9)).snapshot.events.isNotEmpty())
        assertEquals(PersistenceOutcome.INVALID_INPUT,submit(p,2,2400,score(horn,.5),score(horn,.6)).outcome)
        assertTrue(p.status(2400).snapshot.events.isEmpty())
        assertEquals(PersistenceOutcome.INVALID_CLOCK,p.submit(window(3,2400),2400,2400,emptyList()).outcome)
        assertEquals(PersistenceStatus.INVALID,p.status(2401).snapshot.status)
        p.restart(); assertEquals(PersistenceOutcome.OLD_GENERATION,p.submit(window(9,5000),5000,5000,emptyList()).outcome)
        assertEquals(PersistenceStatus.MISSING,p.status(0).snapshot.status)
        assertEquals(PersistenceOutcome.ACCEPTED,p.submit(window(0,960,1),960,960,listOf(score(horn,.8))).outcome)
    }
    @Test fun staleLateAndFutureInputsCannotRenewEvidence() {
        val p=SyntheticAudioPersistence(.5,1000); val horn=FixtureAudioCategory.HORN
        submit(p,0,960,score(horn,.8))
        assertEquals(PersistenceOutcome.INVALID_CLOCK,p.submit(window(1,1440),1500,1499,listOf(score(horn,.9))).outcome)
        assertTrue(p.status(1500).snapshot.events.isEmpty())
        p.restart(); val fresh=p.submit(window(0,960,1),960,960,listOf(score(horn,.8)))
        assertEquals(1,fresh.snapshot.events.size)
        assertEquals(PersistenceStatus.STALE,p.status(1961).snapshot.status)
        assertTrue(p.status(1961).snapshot.events.isEmpty())
    }
    @Test fun fusionKeepsIndependentFreshnessAndNeverEscalates() {
        val p=SyntheticAudioPersistence(.5,1000); val horn=FixtureAudioCategory.HORN
        submit(p,0,960,score(horn,.9)); val vision=SyntheticVisionFixture(500)
        val capture=VisionCapture(0,0,960); assertEquals(ClockOutcome.ACCEPTED,vision.capture(capture,960))
        assertEquals(ClockOutcome.ACCEPTED,vision.complete(VisionResult(capture,960,emptyList()),"fixture vehicle",2,960))
        val both=independentSyntheticModalities(vision,p,960)
        assertEquals(VisualFixtureStatus.FRESH,both.visualStatus); assertEquals(2,both.visual!!.severity)
        assertEquals(1,both.audio.size); assertFalse(both.commonSourceKnown); assertEquals(Direction.UNKNOWN,both.audio.single().direction)
        p.resetEvidence(0,961,true)
        val audioLost=independentSyntheticModalities(vision,p,961)
        assertEquals(2,audioLost.visual!!.severity); assertEquals(PersistenceStatus.UNAVAILABLE,audioLost.audioStatus); assertTrue(audioLost.audio.isEmpty())
        val stale=independentSyntheticModalities(vision,p,1461)
        assertNull(stale.visual); assertEquals(VisualFixtureStatus.STALE,stale.visualStatus)
        vision.restart()
        assertEquals(ClockOutcome.OLD_GENERATION,vision.complete(VisionResult(capture,960,emptyList()),"old",1,1462))
        assertEquals(VisualFixtureStatus.UNAVAILABLE,independentSyntheticModalities(vision,p,1462).visualStatus)
        val future=VisionCapture(1,0,2000)
        assertEquals(ClockOutcome.OUT_OF_ORDER,vision.capture(future,1462))
        assertEquals(VisualFixtureStatus.INVALID,independentSyntheticModalities(vision,p,1462).visualStatus)
    }
    @Test fun visualAndAudioExpireOrRestartIndependently() {
        val p=SyntheticAudioPersistence(.5,1000); val vision=SyntheticVisionFixture(500)
        submit(p,0,960,score(FixtureAudioCategory.HORN,.8))
        val c=VisionCapture(0,0,1600); vision.capture(c,1600)
        vision.complete(VisionResult(c,1600,emptyList()),"fixture",1,1600)
        val oldAudio=independentSyntheticModalities(vision,p,2001)
        assertEquals(VisualFixtureStatus.FRESH,oldAudio.visualStatus); assertEquals(1,oldAudio.visual!!.severity)
        assertEquals(PersistenceStatus.STALE,oldAudio.audioStatus); assertTrue(oldAudio.audio.isEmpty())
        p.restart(); val audio=p.submit(window(0,960,1),960,960,listOf(score(FixtureAudioCategory.HORN,.8)))
        assertEquals(PersistenceStatus.OBSERVED,audio.snapshot.status)
        vision.restart()
        val oldVision=independentSyntheticModalities(vision,p,960)
        assertEquals(VisualFixtureStatus.UNAVAILABLE,oldVision.visualStatus); assertNull(oldVision.visual)
        assertEquals(1,oldVision.audio.size); assertFalse(oldVision.commonSourceKnown)
        assertEquals(ClockOutcome.OLD_GENERATION,vision.missing(0,960))
    }
    @Test fun lateClassifierResultOrderingIsRejected() {
        val p=SyntheticAudioPersistence(.5,1000)
        assertEquals(PersistenceOutcome.ACCEPTED,p.submit(window(0,960),1000,1000,emptyList()).outcome)
        assertEquals(PersistenceOutcome.INVALID_CLOCK,p.submit(window(1,970),970,1000,emptyList()).outcome)
        assertEquals(PersistenceStatus.INVALID,p.status(1001).snapshot.status)
    }
    @Test fun maximumClockAndUnsupportedEvidenceAreBounded() {
        val p=SyntheticAudioPersistence(.5,100); val end=Long.MAX_VALUE
        val w=AudioWindow(0,0,end-960,end)
        assertEquals(PersistenceStatus.OBSERVED,p.submit(w,end,end,listOf(score(FixtureAudioCategory.HORN,.8))).snapshot.status)
        assertEquals(PersistenceStatus.OBSERVED,p.status(end).snapshot.status)
        assertEquals(PersistenceStatus.INVALID,p.status(end-1).snapshot.status)
    }
}
