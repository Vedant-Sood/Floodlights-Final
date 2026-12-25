package org.floodlight.replay.audio.resample

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.zip.GZIPInputStream
import kotlin.math.abs
import org.junit.Assert.*
import org.junit.Test

/** Measures equality and errors, not an accuracy acceptance test or a derived tolerance. */
class DesktopMonoReferenceAuditTest {
    private fun digest(samples: FloatArray): String {
        val b = ByteBuffer.allocate(samples.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        samples.forEach { b.putFloat(it) }
        return MessageDigest.getInstance("SHA-256").digest(b.array()).joinToString("") { "%02x".format(it.toInt() and 255) }
    }
    @Test fun compareEverySuppliedSampleAcrossBothBlocks() {
        val stream = javaClass.classLoader!!.getResourceAsStream("resample-desktop/cases.bin.gz")!!
        val bytes = GZIPInputStream(stream).use { it.readBytes() }
        val b=ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val header=ByteArray(4); b.get(header); assertEquals("FMR1",String(header,Charsets.US_ASCII)); assertEquals(12,b.int)
        val kinds=listOf("impulse","tone_1k","tone_12k","boundary_impulse")
        var totalExact=0; var total=0; var hashesEqual=0
        for (caseIndex in 0 until 12) {
            val rate=b.int; val kind=kinds[b.int]; val resampler=FixtureMonoResampler()
            for (block in 0..1) {
                val input=FloatArray(rate/10) { b.float }; val expected=FloatArray(1600) { b.float }
                val result=resampler.append(0,block.toLong()*(rate/10),rate,1,input)
                assertEquals(ResampleStatus.READY,result.status); val value=result.block!!
                assertEquals(block*1600L,value.outputStartSample); assertEquals(block*100L,value.startMs); assertEquals((block+1)*100L,value.endMs)
                val actual=value.copySamples(); assertEquals(1600,actual.size)
                var exact=0; var maxAbs=0.0; var maxRelative=0.0; var zeroRef=0; var zeroMax=0.0; var above=0; var expectedAbove=0
                for (i in actual.indices) {
                    assertTrue(actual[i].isFinite() && expected[i].isFinite())
                    if (actual[i].toRawBits()==expected[i].toRawBits()) exact++
                    val diff=abs(actual[i].toDouble()-expected[i].toDouble()); maxAbs=maxOf(maxAbs,diff)
                    if (expected[i]==0f) { zeroRef++; zeroMax=maxOf(zeroMax,diff) }
                    else maxRelative=maxOf(maxRelative,diff/abs(expected[i].toDouble()))
                    if (actual[i] < -1f || actual[i] > 1f) above++
                    if (expected[i] < -1f || expected[i] > 1f) expectedAbove++
                }
                val e=digest(expected); val a=digest(actual); if (a==e) hashesEqual++
                total+=actual.size; totalExact+=exact
                println("CASE rate=$rate kind=$kind block=$block samples=${actual.size} exact=$exact hash_equal=${a==e} actual_sha256=$a expected_sha256=$e max_abs=$maxAbs max_relative_nonzero=$maxRelative zero_ref=$zeroRef zero_ref_max_abs=$zeroMax outside_unit_range=$above expected_outside_unit_range=$expectedAbove")
                for (i in listOf(0,1,31,32,33,1598,1599)) println("  index=$i actual=${actual[i]} expected=${expected[i]} delta=${actual[i].toDouble()-expected[i].toDouble()}")
            }
        }
        assertFalse(b.hasRemaining()); println("TOTAL samples=$total bit_equal=$totalExact hash_equal_blocks=$hashesEqual/24")
    }
    @Test fun shortAndUnsupportedInputsAreExplicitlyStricter() {
        for (rate in listOf(16000,44100,48000)) for (n in listOf(0,1,rate/10-1)) {
            val r=FixtureMonoResampler().append(0,0,rate,1,FloatArray(n))
            assertEquals(ResampleStatus.INVALID,r.status)
            println("SHORT rate=$rate length=$n android=${r.status} desktop=${if (rate==16000) "pass-through-$n" else "ValueError"}")
        }
        val r=FixtureMonoResampler().append(0,0,32000,1,FloatArray(3200))
        assertEquals(ResampleStatus.UNSUPPORTED_RATE,r.status)
        println("UNSUPPORTED rate=32000 android=${r.status}; desktop wider behavior not measured by supplied vectors")
    }
}
