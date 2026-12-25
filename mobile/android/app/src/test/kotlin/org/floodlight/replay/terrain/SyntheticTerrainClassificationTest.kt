package org.floodlight.replay.terrain

import org.floodlight.replay.vision.Box
import org.junit.Assert.*
import org.junit.Test

class SyntheticTerrainClassificationTest {
    private fun plane(kind: String): FloatArray {
        val rows=60; val cols=100; val data=FloatArray(rows*cols) { 0.1f }
        fun fill(start: Int,end: Int,value: Float,left: Int=0,right: Int=cols) {
            for(y in start until end) for(x in left until right) data[y*cols+x]=value
        }
        when(kind) {
            "wall" -> fill(0,rows,.3f)
            "drop" -> fill(30,44,.75f)
            "stairs_up" -> {fill(35,42,.33f);fill(42,49,.62f);fill(49,60,.99f)}
            "stairs_down", "head_stairs" -> {
                fill(0,35,.99f);fill(35,42,.62f);fill(42,49,.33f)
                if(kind=="head_stairs") fill(0,30,.1f)
            }
            "two_edges" -> {fill(35,42,.5f);fill(42,60,.99f)}
            "irregular" -> {fill(34,37,.35f);fill(37,49,.65f);fill(49,60,.99f)}
        }
        if(kind in listOf("head","head_blob","head_stairs"))fill(7,20,.99f,39,61)
        if(kind in listOf("blob","head_blob"))fill(31,43,.99f,39,61)
        return data
    }
    private fun boxes(cover:String):List<Box> = when(cover) {
        "head" -> listOf(Box(.4,.2,.6,.3))
        "middle" -> listOf(Box(.4,.6,.6,.7))
        "both" -> listOf(Box(.4,.2,.6,.7))
        else -> emptyList()
    }
    private fun at(t:SyntheticTerrainClassification,ms:Long,kind:String,cover:String="none") =
        t.observe(0,ms,ms,60,100,plane(kind),boxes(cover))
    @Test fun independentRationalDesktopCandidateFixtures() {
        val lines=javaClass.classLoader!!.getResourceAsStream("terrain/complete-formula.csv")!!
            .bufferedReader().readLines().filter { it.isNotBlank() && !it.startsWith("#") }
        assertEquals(15,lines.size)
        for(line in lines) {
            val f=line.split(',');val replay=SyntheticTerrainClassification(1000)
            val first=at(replay,0,f[0],f[1]); assertTrue(first.uncertain)
            val expected=f[2]
            if(expected=="UNUSABLE") { assertEquals(line,SyntheticTerrainState.UNUSABLE,first.state);continue }
            if(expected=="INDETERMINATE") { assertEquals(line,SyntheticTerrainState.INDETERMINATE,first.state);assertTrue(first.candidates.isEmpty());continue }
            assertEquals(line,expected,first.candidates.joinToString("|") { it.name })
            assertEquals(line,SyntheticTerrainState.PENDING,first.state);assertTrue(first.persistent.isEmpty())
            assertTrue(at(replay,200,f[0],f[1]).persistent.isEmpty())
            val third=at(replay,400,f[0],f[1]);assertEquals(line,expected,third.persistent.joinToString("|") { it.name })
            assertEquals(line,SyntheticTerrainState.PERSISTENT,third.state)
        }
    }
    @Test fun isolatedDesktopArithmeticFixtures() {
        val lines=javaClass.classLoader!!.getResourceAsStream("terrain/desktop-isolated.csv")!!
            .bufferedReader().readLines().filter { it.isNotBlank() && !it.startsWith("#") }
        assertEquals(15,lines.size)
        for(line in lines) {
            val f=line.split(',');val replay=SyntheticTerrainClassification(1000)
            at(replay,0,f[0],f[1]);at(replay,200,f[0],f[1]);val third=at(replay,400,f[0],f[1])
            assertEquals(line,f[2],third.persistent.joinToString("|") { it.name }.ifEmpty { "-" })
        }
    }
    @Test fun candidateCompetitionAndSeparateStreaks() {
        val t=SyntheticTerrainClassification(1000)
        assertEquals(listOf(SyntheticTerrainKind.HEAD_HEIGHT,SyntheticTerrainKind.STAIRS_DOWN),at(t,0,"head_stairs").candidates)
        assertEquals(listOf(SyntheticTerrainKind.HEAD_HEIGHT,SyntheticTerrainKind.STAIRS_DOWN),at(t,200,"head_stairs").candidates)
        val changed=at(t,400,"stairs_down")
        assertEquals(listOf(SyntheticTerrainKind.STAIRS_DOWN),changed.persistent)
        val together=at(t,600,"head_stairs")
        assertEquals(listOf(SyntheticTerrainKind.STAIRS_DOWN),together.persistent)
        assertEquals(listOf(SyntheticTerrainKind.STAIRS_DOWN),at(t,800,"head_stairs").persistent)
        assertEquals(listOf(SyntheticTerrainKind.HEAD_HEIGHT,SyntheticTerrainKind.STAIRS_DOWN),at(t,1000,"head_stairs").persistent)
        assertTrue(at(t,1200,"head_blob","head").candidates.contains(SyntheticTerrainKind.OBSTACLE))
    }
    @Test fun exactGapBoundaryResetMissingAndStale() {
        val t=SyntheticTerrainClassification(1000)
        assertEquals(SyntheticTerrainState.PENDING,at(t,0,"drop").state)
        assertEquals(SyntheticTerrainState.PENDING,at(t,750,"drop").state)
        assertEquals(SyntheticTerrainState.PERSISTENT,at(t,1500,"drop").state)
        assertEquals(SyntheticTerrainState.PENDING,at(t,2251,"drop").state)
        assertEquals(SyntheticTerrainState.UNAVAILABLE,t.missing(0,2252).state)
        assertEquals(SyntheticTerrainState.PENDING,at(t,2253,"drop").state)
        assertEquals(SyntheticTerrainState.STALE,t.status(3254).state)
        assertEquals(SyntheticTerrainState.PENDING,at(t,3255,"drop").state)
        assertEquals(SyntheticTerrainOutcome.STALE,t.observe(0,3256,4257,60,100,plane("drop"),emptyList()).outcome)
        assertTrue(t.status(4257).candidates.isEmpty())
    }
    @Test fun invalidUnusableAndRestartNeverReuseEvidence() {
        val t=SyntheticTerrainClassification(1000);at(t,0,"drop");at(t,1,"drop")
        assertEquals(SyntheticTerrainState.UNUSABLE,at(t,2,"flat").state)
        assertTrue(at(t,3,"drop").persistent.isEmpty())
        val bad=plane("drop");bad[0]=Float.NaN
        assertEquals(SyntheticTerrainOutcome.UNUSABLE,t.observe(0,4,4,60,100,bad,emptyList()).outcome)
        assertEquals(SyntheticTerrainOutcome.UNUSABLE,t.observe(0,5,5,11,100,FloatArray(1100),emptyList()).outcome)
        assertEquals(SyntheticTerrainState.UNAVAILABLE,t.observe(0,6,6,60,100,null,emptyList()).state)
        assertEquals(SyntheticTerrainOutcome.INVALID_CLOCK,at(t,6,"drop").outcome)
        assertEquals(SyntheticTerrainState.INVALID,t.status(7).state)
        t.restart();assertEquals(SyntheticTerrainOutcome.OLD_GENERATION,t.observe(0,8,8,60,100,plane("drop"),emptyList()).outcome)
        assertEquals(SyntheticTerrainState.UNAVAILABLE,t.status(0).state)
        assertEquals(SyntheticTerrainState.PENDING,t.observe(1,0,0,60,100,plane("drop"),emptyList()).state)
    }
    @Test fun maximumTimestampAndBoundedBoxes() {
        val t=SyntheticTerrainClassification(1000); val time=Long.MAX_VALUE-1
        assertEquals(SyntheticTerrainState.PENDING,t.observe(0,time,time,60,100,plane("drop"),emptyList()).state)
        assertEquals(SyntheticTerrainState.PENDING,t.status(Long.MAX_VALUE).state)
        assertEquals(SyntheticTerrainOutcome.INVALID_CLOCK,t.status(Long.MAX_VALUE-1).outcome)
        t.restart()
        assertEquals(SyntheticTerrainOutcome.UNUSABLE,t.observe(1,0,0,60,100,plane("drop"),List(257){Box(.4,.2,.6,.7)}).outcome)
    }
}
