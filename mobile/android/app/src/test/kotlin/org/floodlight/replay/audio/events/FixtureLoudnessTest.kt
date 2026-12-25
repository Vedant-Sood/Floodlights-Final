package org.floodlight.replay.audio.events

import kotlin.math.log10
import org.floodlight.replay.audio.AudioWindow
import org.junit.Assert.*
import org.junit.Test

class FixtureLoudnessTest {
    private fun value(samples: FloatArray) = (syntheticPcmLoudness(samples) as FixtureLoudness.Value).dbfs
    @Test fun generatedRmsUsesDesktopFormulaAndFloor() {
        assertEquals(-120.0,value(floatArrayOf()),0.0)
        assertEquals(-120.0,value(FloatArray(10)),0.0)
        assertEquals(-120.0,value(floatArrayOf(1e-8f)),0.0)
        assertEquals(0.0,value(floatArrayOf(-1f,1f)),0.0)
        assertEquals(20*log10(.5),value(FloatArray(15360){.5f}),1e-12)
        assertEquals(20*log10(kotlin.math.sqrt(.625)),value(floatArrayOf(.5f,1f)),1e-12)
        assertTrue(value(floatArrayOf(1.1f))>0) // measurement does not change the separate PCM admission gate
    }
    @Test fun missingInvalidAndSizeLimitsAreExplicit() {
        assertSame(FixtureLoudness.Missing,syntheticPcmLoudness(null))
        assertSame(FixtureLoudness.Invalid,syntheticPcmLoudness(floatArrayOf(Float.NaN)))
        assertSame(FixtureLoudness.Invalid,syntheticPcmLoudness(floatArrayOf(Float.POSITIVE_INFINITY)))
        assertSame(FixtureLoudness.Invalid,syntheticPcmLoudness(FloatArray(15361)))
        assertTrue(value(floatArrayOf(Float.MAX_VALUE)).isFinite())
    }
    @Test fun simulatedCriticalAlarmDoesNotEscalateVisualFixture() {
        val p=SyntheticAudioPersistence(.5,5000,true)
        for(i in 0..1) {
            val end=960+i*480L
            p.submit(AudioWindow(0,i.toLong(),end-960,end),end,end,listOf(FixtureEventScore(FixtureAudioCategory.ALARM,.9)),-20.0)
        }
        val vision=SyntheticVisionFixture(500)
        val capture=org.floodlight.replay.vision.VisionCapture(0,0,1440)
        vision.capture(capture,1440)
        vision.complete(org.floodlight.replay.vision.VisionResult(capture,1440,emptyList()),"synthetic visual",1,1440)
        val combined=independentSyntheticModalities(vision,p,1440)
        assertEquals(FixtureAudioSeverity.SIMULATED_CRITICAL,combined.audio.single().severity)
        assertEquals(1,combined.visual!!.severity);assertFalse(combined.commonSourceKnown)
    }
    @Test fun indoorAlarmSeverityIsSyntheticAndCannotChangeVision() {
        fun emit(indoors:Boolean,kind:FixtureAudioCategory):FixtureAudioEvent {
            val p=SyntheticAudioPersistence(.5,5000,indoors)
            for (i in 0..1) {
                val end=960+i*480L
                val r=p.submit(AudioWindow(0,i.toLong(),end-960,end),end,end,listOf(FixtureEventScore(kind,.7)),value(floatArrayOf(.5f)))
                if(i==1) return r.snapshot.events.single()
            }
            error("no fixture")
        }
        assertEquals(FixtureAudioSeverity.SIMULATED_CRITICAL,emit(true,FixtureAudioCategory.ALARM).severity)
        assertEquals(FixtureAudioSeverity.SIMULATED_WARNING,emit(false,FixtureAudioCategory.ALARM).severity)
        assertEquals(FixtureAudioSeverity.SIMULATED_WARNING,emit(true,FixtureAudioCategory.SIREN).severity)
        assertTrue(emit(true,FixtureAudioCategory.ALARM).uncertain)
    }
}
