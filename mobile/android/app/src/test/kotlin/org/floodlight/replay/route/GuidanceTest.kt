package org.floodlight.replay.route

import org.junit.Assert.*
import org.junit.Test

/** Made-up routes only. */
class GuidanceTest {
    @Test fun everyCueMatchesDesktop() {
        val lines = checkNotNull(javaClass.getResource("/location/desktop-guidance.csv")).readText().lines()
        var guide: Guidance? = null; var checked = 0
        for ((number, line) in lines.withIndex()) {
            val v = line.split("|")
            if (v[0] == "route") {
                val parts = v[1].split(";").map { it.split(":") }
                val actions = parts.withIndex().filter { it.value[2].isNotEmpty() }.associate { it.index to it.value[2] }
                guide = Guidance(RouteFile.build(parts.map { Point(it[0].toDouble(), it[1].toDouble()) }, actions))
            } else if (v[0] == "fix") {
                val fix = Fix(Point(v[1].toDouble(), v[2].toDouble()), v[3].toDouble(), v[4].toDoubleOrNull(), v[5].toLong())
                assertEquals("line ${number + 1}", v[7], guide!!.update(fix, v[6].toLong()).orEmpty())
                assertEquals("line ${number + 1}", v[8], guide.next)
                checked++
            }
        }
        assertTrue(checked > 200)
    }

    private fun gpx(kind: String, vararg points: String) = ("<gpx xmlns=\"http://www.topografix.com/GPX/1/1\">" + points.joinToString("") {
        val p = it.split(","); "<$kind lat=\"${p[0]}\" lon=\"${p[1]}\">${if (p.size > 2) "<type>${p[2]}</type>" else ""}</$kind>"
    } + "</gpx>").toByteArray()

    @Test fun readsNamedPointsAndFindsBends() {
        val named = RouteFile.parse(gpx("rtept", "0,0", "0.00036,0,crossing", "0.00072,0,right", "0.00072,0.00036"))
        assertEquals(listOf("crossing", "right", "arrive"), named.steps.map { it.action })
        // A wobble of about two meters is not a bend; the corner is.
        val track = RouteFile.parse(gpx("trkpt", "0,0", "0.0002,0.00002", "0.0004,0", "0.0008,0", "0.0008,0", "0.0008,-0.0006"))
        assertEquals(listOf("left", "arrive"), track.steps.map { it.action })
        assertEquals(156.0, track.totalM, 2.0)
    }

    private fun track(vararg pieces: List<String>) = ("<gpx><trk>" + pieces.joinToString("") { piece ->
        "<trkseg>" + piece.joinToString("") { val p = it.split(","); "<trkpt lat=\"${p[0]}\" lon=\"${p[1]}\"/>" } + "</trkseg>"
    } + "</trk></gpx>").toByteArray()

    @Test fun neverJoinsPiecesAcrossAGap() {
        val first = listOf("0,0", "0.0004,0")
        val failure = assertThrows(IllegalArgumentException::class.java) { RouteFile.parse(track(first, listOf("0.002,0", "0.003,0"))) }
        assertEquals("This route has a gap. Choose one without gaps.", failure.message)
        // The same place recorded twice is not a gap, and empty pieces are ignored.
        assertEquals(89.0, RouteFile.parse(track(first, emptyList(), listOf("0.00041,0", "0.0008,0"))).totalM, 1.0)
        val two = "<gpx><rte><rtept lat=\"0\" lon=\"0\"/><rtept lat=\"0.0004\" lon=\"0\"/></rte><rte><rtept lat=\"0.01\" lon=\"0\"/><rtept lat=\"0.02\" lon=\"0\"/></rte></gpx>"
        assertThrows(IllegalArgumentException::class.java) { RouteFile.parse(two.toByteArray()) }
    }

    @Test fun rejectsUnusableFiles() {
        for (bad in listOf(ByteArray(0), "hello".toByteArray(), gpx("trkpt"), gpx("trkpt", "0,0"), gpx("trkpt", "0,0", "91,0"),
            "<!DOCTYPE x><gpx/>".toByteArray(), gpx("wpt", "0,0", "1,1")))
            assertThrows(Exception::class.java) { RouteFile.parse(bad) }
    }
}
