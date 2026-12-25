package org.floodlight.replay.audio.events

import org.floodlight.replay.audio.AudioWindow
import org.floodlight.replay.audio.Direction
import org.junit.Assert.*
import org.junit.Test

class AudioGroupingEngineTest {
    private fun w(seq: Long, end: Long, generation: Long = 0) = AudioWindow(generation,seq,end-960,end)
    private val engine = FixtureEventScore(FixtureAudioCategory.ENGINE_INTENSIFYING,.7)
    private fun add(p: SyntheticAudioPersistence, seq: Long, end: Long, db: Double?, scores: List<FixtureEventScore> = listOf(engine)) =
        p.submit(w(seq,end),end,end,scores,db)
    @Test fun desktopAsciiGroupingPatternsPrecedenceAndMaxima() {
        val lines=javaClass.classLoader!!.getResourceAsStream("audio-events/desktop-grouping.tsv")!!
            .bufferedReader().readLines().filter { it.isNotBlank() && !it.startsWith("#") }
        assertEquals(25,lines.size)
        for (line in lines) {
            val f=line.split('\t')
            val input=f[0].split('|').map { part -> val s=part.split(':',limit=2); FixtureLabelScore(s[1],s[0].toDouble()) }
            val grouped=groupSyntheticLabels(input) as FixtureGrouping.Ready
            val actual=grouped.scores.joinToString("|") { "${it.category}:${it.score}" }.ifEmpty { "-" }
            assertEquals(line,f[1],actual)
        }
    }
    @Test fun independentDesktopEngineFormulaFixtures() {
        val lines=javaClass.classLoader!!.getResourceAsStream("audio-events/desktop-engine-formula.csv")!!
            .bufferedReader().readLines().filter { it.isNotBlank() && !it.startsWith("#") }
        assertEquals(45,lines.size); var group=""; var p=SyntheticAudioPersistence(.5,5000)
        for(line in lines) {
            val f=line.split(','); if(f[0]!=group) { group=f[0];p=SyntheticAudioPersistence(.5,5000) }
            val end=f[2].toLong();val scores=listOf(FixtureEventScore(FixtureAudioCategory.ENGINE_INTENSIFYING,f[3].toDouble()))
            val r=p.submit(w(f[1].toLong(),end),end,end,scores,f[4].toDouble())
            assertEquals(line,PersistenceOutcome.ACCEPTED,r.outcome)
            assertEquals(line,f[5].toBoolean(),r.snapshot.events.any { it.category==FixtureAudioCategory.ENGINE_INTENSIFYING })
        }
    }
    @Test fun labelInputMissingInvalidUnsupportedAndBounded() {
        assertSame(FixtureGrouping.Missing,groupSyntheticLabels(null))
        assertEquals(emptyList<FixtureEventScore>(),(groupSyntheticLabels(emptyList()) as FixtureGrouping.Ready).scores)
        assertSame(FixtureGrouping.Invalid,groupSyntheticLabels(listOf(FixtureLabelScore("engine",Double.NaN))))
        assertSame(FixtureGrouping.Invalid,groupSyntheticLabels(listOf(FixtureLabelScore("engine",-0.1))))
        assertSame(FixtureGrouping.Invalid,groupSyntheticLabels(listOf(FixtureLabelScore("",.5))))
        assertSame(FixtureGrouping.Invalid,groupSyntheticLabels(listOf(FixtureLabelScore("a".repeat(81),.5))))
        assertSame(FixtureGrouping.Invalid,groupSyntheticLabels(List(522) { FixtureLabelScore("engine",.5) }))
        assertSame(FixtureGrouping.UnsupportedText,groupSyntheticLabels(listOf(FixtureLabelScore("ENGİNE",.6))))
        assertSame(FixtureGrouping.UnsupportedText,groupSyntheticLabels(listOf(FixtureLabelScore("engine\n",.6))))
        assertEquals(1,(groupSyntheticLabels(List(521) { FixtureLabelScore("engine",.5) }) as FixtureGrouping.Ready).scores.size)
    }
    @Test fun engineRequiresTwoRecentHitsAndStrictSixDbAtLeast1900Ms() {
        fun run(lastDb:Double): PersistenceResult {
            val p=SyntheticAudioPersistence(.5,5000)
            for ((i,t) in listOf(960L,1460L,1960L,2460L).withIndex()) assertTrue(add(p,i.toLong(),t,-40.0).snapshot.events.isEmpty())
            return add(p,4,2860,lastDb)
        }
        assertTrue(run(-34.0).snapshot.events.isEmpty())
        val event=run(-33.999).snapshot.events.single()
        assertEquals(FixtureAudioCategory.ENGINE_INTENSIFYING,event.category)
        assertEquals(Direction.UNKNOWN,event.direction); assertTrue(event.uncertain)
        val early=SyntheticAudioPersistence(.5,5000)
        for ((i,t) in listOf(960L,1460L,1960L,2459L,2859L).withIndex()) assertTrue(add(early,i.toLong(),t,if(i==4) -20.0 else -40.0).snapshot.events.isEmpty())
    }
    @Test fun engineUsesMostRecentEligibleLevelNotOldest() {
        val p=SyntheticAudioPersistence(.5,5000)
        val times=listOf(960L,1460L,1960L,2460L,2960L,3460L)
        val levels=listOf(-60.0,-40.0,-40.0,-40.0,-40.0,-34.0)
        var r: PersistenceResult?=null
        for (i in times.indices) r=add(p,i.toLong(),times[i],levels[i])
        assertTrue(r!!.snapshot.events.none { it.category==FixtureAudioCategory.ENGINE_INTENSIFYING })
    }
    @Test fun missingSummaryCannotBridgeHistoryOrSuppressIndependentHorn() {
        val p=SyntheticAudioPersistence(.5,5000)
        val times=listOf(960L,1440L,1920L,2400L,2880L)
        for(i in times.indices) {
            val scores=if(i==4) listOf(engine,FixtureEventScore(FixtureAudioCategory.HORN,.9)) else listOf(engine)
            val r=add(p,i.toLong(),times[i],if(i==1)null else if(i==0)-40.0 else -30.0,scores)
            if(i==1) assertEquals(LoudnessStatus.MISSING,r.snapshot.loudnessStatus)
            if(i==4) {
                assertEquals(LoudnessStatus.AVAILABLE,r.snapshot.loudnessStatus)
                assertTrue(r.snapshot.events.none { it.category==FixtureAudioCategory.ENGINE_INTENSIFYING })
                assertEquals(listOf(FixtureAudioCategory.HORN),r.snapshot.events.map { it.category })
            }
        }
        assertTrue(add(p,5,3360,-30.0).snapshot.events.isEmpty())
        assertEquals(FixtureAudioCategory.ENGINE_INTENSIFYING,add(p,6,3840,-23.9).snapshot.events.single().category)
    }
    @Test fun gapAndEightWindowBoundPreventOldBaselineReuse() {
        val gap=SyntheticAudioPersistence(.5,5000)
        add(gap,0,960,-40.0); add(gap,1,1961,-40.0)
        assertTrue(add(gap,2,2960,-20.0).snapshot.events.isEmpty())
        val bounded=SyntheticAudioPersistence(.5,5000)
        for(i in 0..15) assertTrue(add(bounded,i.toLong(),960+i*200L,if(i==0) -100.0 else 0.0).snapshot.events.isEmpty())
    }
    @Test fun labeledSubmissionInvalidMissingAndRestartAreExplicit() {
        val p=SyntheticAudioPersistence(.5,5000)
        val horn=listOf(FixtureLabelScore("vehicle horn",.9))
        assertEquals(1,p.submitLabels(w(0,960),960,960,horn,-30.0).snapshot.events.size)
        assertEquals(PersistenceStatus.UNAVAILABLE,p.submitLabels(w(1,1440),1440,1440,null).snapshot.status)
        assertTrue(p.status(1440).snapshot.events.isEmpty())
        assertEquals(PersistenceOutcome.INVALID_INPUT,p.submitLabels(w(2,1920),1920,1920,listOf(FixtureLabelScore("é",.9))).outcome)
        assertEquals(PersistenceStatus.INVALID,p.status(1920).snapshot.status)
        assertEquals(PersistenceOutcome.INVALID_INPUT,p.submitLabels(w(3,2400),2400,2400,horn,Double.POSITIVE_INFINITY).outcome)
        p.restart(); assertEquals(PersistenceOutcome.OLD_GENERATION,p.submitLabels(w(4,2880),2880,2880,horn,-30.0).outcome)
        assertEquals(PersistenceStatus.MISSING,p.status(0).snapshot.status)
    }
    @Test fun invalidLabelWindowCannotBypassClockOrBridgeHistory() {
        val p=SyntheticAudioPersistence(.5,5000)
        assertEquals(1,p.submitLabels(w(0,960),960,960,listOf(FixtureLabelScore("honk",.9)),-40.0).snapshot.events.size)
        val bad=p.submitLabels(w(1,1440),1439,1440,listOf(FixtureLabelScore("é",.9)),-40.0)
        assertEquals(PersistenceOutcome.INVALID_CLOCK,bad.outcome)
        assertEquals(PersistenceStatus.INVALID,bad.snapshot.status)
        assertTrue(bad.snapshot.events.isEmpty())
        assertEquals(PersistenceStatus.INVALID,p.status(1441).snapshot.status)
    }
    @Test fun syntheticScoresDoNotEscalateVisualEvidence() {
        val p=SyntheticAudioPersistence(.5,5000)
        for((i,t) in listOf(960L,1460L,1960L,2460L,2860L).withIndex()) add(p,i.toLong(),t,if(i==4) -30.0 else -40.0)
        val vision=SyntheticVisionFixture(500)
        val c=org.floodlight.replay.vision.VisionCapture(0,0,2860);vision.capture(c,2860)
        vision.complete(org.floodlight.replay.vision.VisionResult(c,2860,emptyList()),"fixture",1,2860)
        val combined=independentSyntheticModalities(vision,p,2860)
        assertEquals(1,combined.visual!!.severity);assertFalse(combined.commonSourceKnown)
        assertEquals(Direction.UNKNOWN,combined.audio.single().direction)
    }
}
