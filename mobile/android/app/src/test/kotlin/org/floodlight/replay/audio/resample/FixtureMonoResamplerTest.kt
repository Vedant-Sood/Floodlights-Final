package org.floodlight.replay.audio.resample

import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.sqrt
import org.floodlight.replay.audio.Direction
import org.floodlight.replay.yamnet.FixturePcmStream
import org.floodlight.replay.yamnet.WindowStatus
import org.junit.Assert.*
import org.junit.Test

class FixtureMonoResamplerTest {
    private fun samples(rate: Int, block: Int, kind: String, hz: Int = 1000) = FloatArray(rate / 10) { i ->
        if (kind == "impulse") { if (block == 0 && (i == 0 || i == rate / 10 - 1)) 1f else 0f }
        else (0.5 * sin(2 * PI * hz * (block * (rate / 10) + i) / rate)).toFloat()
    }
    @Test fun generatedImpulseAndSineFormulaFixtures() {
        val lines = javaClass.classLoader!!.getResourceAsStream("resample/mono-formula.csv")!!
            .bufferedReader().readLines().filter { it.isNotBlank() && !it.startsWith("#") }
        assertEquals(88, lines.size)
        val outputs = mutableMapOf<Triple<Int, String, Int>, FloatArray>()
        for (rate in listOf(44100, 48000)) for (kind in listOf("impulse", "sine")) {
            val converter = FixtureMonoResampler(23)
            for (block in 0..1) {
                val result = converter.append(0, block.toLong() * (rate / 10), rate, 1, samples(rate, block, kind))
                assertEquals(ResampleStatus.READY, result.status); val out = result.block!!
                assertEquals(block * 1600L, out.outputStartSample); assertEquals(23 + block * 100L, out.startMs)
                assertEquals(out.startMs + 100, out.endMs); assertEquals(Direction.UNKNOWN, out.direction)
                val copy = out.copySamples(); assertEquals(1600, copy.size); outputs[Triple(rate,kind,block)] = copy
                copy[0] = 999f; assertNotEquals(999f, out.copySamples()[0])
                outputs[Triple(rate,kind,block)] = out.copySamples()
            }
        }
        for (line in lines) {
            val f=line.split(','); val key=Triple(f[0].toInt(),f[1],f[2].toInt())
            assertEquals(line, f[4].toFloat(), outputs.getValue(key)[f[3].toInt()], 2e-7f)
        }
    }
    @Test fun filterAttenuatesOutOfBandSyntheticTone() {
        for (rate in listOf(44100, 48000)) {
            fun rms(hz: Int): Double {
                val converter = FixtureMonoResampler()
                converter.append(0,0,rate,1,samples(rate,0,"sine",hz))
                val out=converter.append(0,(rate/10).toLong(),rate,1,samples(rate,1,"sine",hz)).block!!.copySamples()
                return sqrt(out.sumOf { it.toDouble() * it } / out.size)
            }
            val pass = rms(1000); val stop = rms(12000)
            assertTrue("rate=$rate pass=$pass", pass > 0.34)
            assertTrue("rate=$rate pass=$pass stop=$stop", stop / pass < 0.05)
        }
    }
    @Test fun directSixteenKAndHistoryReset() {
        val converter = FixtureMonoResampler(); val block = samples(16000,0,"sine")
        val output = converter.append(0,0,16000,1,block).block!!.copySamples()
        assertArrayEquals(block, output, 0f)
        converter.restart(); assertEquals(ResampleStatus.OLD_GENERATION, converter.append(0,0,16000,1,block).status)
        assertArrayEquals(block, converter.append(1,0,16000,1,block).block!!.copySamples(), 0f)
        val other = FixtureMonoResampler(); val first = samples(48000,0,"impulse")
        other.append(0,0,48000,1,first)
        val tail = other.append(0,4800,48000,1,FloatArray(4800)).block!!.copySamples()
        assertTrue(tail.take(100).any { it != 0f })
        other.restart(); val cleared = other.append(1,0,48000,1,FloatArray(4800)).block!!.copySamples()
        assertTrue(cleared.all { it == 0f })
    }
    @Test fun lossInvalidInputAndFormatChangesLatchUntilRestart() {
        val converter = FixtureMonoResampler()
        assertEquals(ResampleStatus.UNSUPPORTED_RATE, converter.append(0,0,32000,1,FloatArray(3200)).status)
        assertEquals(ResampleStatus.UNSUPPORTED_RATE, converter.append(0,0,48000,1,FloatArray(4800)).status)
        converter.restart(); assertEquals(ResampleStatus.UNSUPPORTED_CHANNELS, converter.append(1,0,48000,2,FloatArray(4800)).status)
        converter.restart(); assertEquals(ResampleStatus.INVALID, converter.append(2,0,48000,1,FloatArray(4799)).status)
        converter.restart(); val bad=FloatArray(4410); bad[12]=Float.NaN
        assertEquals(ResampleStatus.INVALID, converter.append(3,0,44100,1,bad).status)
        converter.restart(); val outside=FloatArray(4410); outside[0]=1.01f
        assertEquals(ResampleStatus.INVALID, converter.append(4,0,44100,1,outside).status)
        converter.restart(); val infinite=FloatArray(4410); infinite[0]=Float.POSITIVE_INFINITY
        assertEquals(ResampleStatus.INVALID, converter.append(5,0,44100,1,infinite).status)
        converter.restart(); assertEquals(ResampleStatus.MISSING, converter.append(6,0,44100,1,null).status)
        converter.restart(); assertEquals(ResampleStatus.DISCONTINUITY, converter.append(7,1,44100,1,FloatArray(4410)).status)
        converter.restart(); converter.append(8,0,44100,1,FloatArray(4410))
        assertEquals(ResampleStatus.DISCONTINUITY, converter.append(8,4410,48000,1,FloatArray(4800)).status)
        converter.restart(); assertEquals(ResampleStatus.DISCONTINUITY, converter.discontinuity(9).status)
        assertEquals(ResampleStatus.DISCONTINUITY, converter.append(9,0,48000,1,FloatArray(4800)).status)
    }
    @Test fun overshootIsNotSilentlyClippedForWindowFixture() {
        val converter = FixtureMonoResampler()
        val step = FloatArray(4800) { if (it < 2400) -1f else 1f }
        val output = converter.append(0, 0, 48000, 1, step).block!!.copySamples()
        assertTrue(output.any { it < -1f || it > 1f })
        val windows = FixturePcmStream()
        assertEquals(WindowStatus.INVALID, windows.append(0, 0, 16000, 1, output).status)
    }
    @Test fun timestampOverflowAndYamnetWindowOverlap() {
        val overflow = FixtureMonoResampler(Long.MAX_VALUE - 99)
        assertEquals(ResampleStatus.OVERFLOW, overflow.append(0,0,16000,1,FloatArray(1600)).status)
        val converter = FixtureMonoResampler(1000); val windows = FixturePcmStream(1000)
        val times = mutableListOf<Pair<Long,Long>>()
        val buffers = mutableListOf<FloatArray>()
        for (i in 0 until 15) {
            val converted=converter.append(0,i*4800L,48000,1,samples(48000,i,"sine"))
            assertEquals(ResampleStatus.READY,converted.status); val b=converted.block!!
            val batch=windows.append(0,b.outputStartSample,16000,1,b.copySamples())
            assertEquals(WindowStatus.READY,batch.status)
            times.addAll(batch.windows.map { it.window.startMs to it.window.endMs })
            buffers.addAll(batch.windows.map { it.copySamples() })
        }
        assertEquals(listOf(1000L to 1960L,1480L to 2440L),times)
        assertArrayEquals(buffers[0].copyOfRange(7680, 15360), buffers[1].copyOfRange(0, 7680), 0f)
        converter.discontinuity(0); windows.restart(2500); converter.restart(2500)
        assertEquals(ResampleStatus.OLD_GENERATION,converter.append(0,0,48000,1,FloatArray(4800)).status)
        assertEquals(ResampleStatus.READY,converter.append(1,0,48000,1,FloatArray(4800)).status)
    }
}
