package org.floodlight.replay.parity

import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.util.Random
import org.floodlight.replay.artifact.ArtifactRegistry
import org.floodlight.replay.capture.JpegStream
import org.floodlight.replay.live.LiveLabels
import org.floodlight.replay.pace.Pace
import org.floodlight.replay.rooms.Rooms
import org.floodlight.replay.route.OsmMap
import org.floodlight.replay.route.Point
import org.floodlight.replay.route.RouteFile
import org.floodlight.replay.voice.Spoken
import org.floodlight.replay.voice.Whisper
import org.junit.Assert.*
import org.junit.Test
import org.xml.sax.SAXException

/** Random damage to files and streams from outside the app. A parser may refuse, but not crash, hang or grow without limit. */
class MalformedInputTest {
    private val osm = """<?xml version="1.0" encoding="UTF-8"?><osm version="0.6">
        <node id="1" lat="0" lon="0"/><node id="2" lat="0" lon="0.001"/><node id="3" lat="0.0005" lon="0.001"><tag k="highway" v="crossing"/></node>
        <node id="4" lat="0.001" lon="0.001"/><node id="6" lat="0.001" lon="0.0002"><tag k="name" v="Corner Library"/></node>
        <way id="1"><nd ref="1"/><nd ref="2"/><tag k="highway" v="residential"/><tag k="name" v="Main Street"/></way>
        <way id="2"><nd ref="2"/><nd ref="3"/><nd ref="4"/><tag k="highway" v="footway"/></way></osm>"""
    private val gpx = """<?xml version="1.0"?><gpx><rte><rtept lat="0" lon="0"/><rtept lat="0.001" lon="0"><type>left</type></rtept><rtept lat="0.001" lon="0.001"/></rte>
        <trk><trkseg><trkpt lat="0" lon="0"/><trkpt lat="0.001" lon="0"/></trkseg></trk></gpx>"""

    /** Changes, removes, repeats and moves bytes and whole tags. */
    private fun damage(random: Random, text: String): ByteArray {
        var data = text.toByteArray()
        repeat(1 + random.nextInt(3)) {
            if (data.size < 4) return data
            val a = random.nextInt(data.size); val b = (a + random.nextInt(40)).coerceAtMost(data.size)
            data = when (random.nextInt(6)) {
                0 -> data.copyOf().also { it[a] = random.nextInt(256).toByte() }
                1 -> data.copyOfRange(0, a) + data.copyOfRange(b, data.size)
                2 -> data.copyOfRange(0, b) + data.copyOfRange(a, data.size)
                3 -> data.copyOf(a)
                4 -> {
                    val word = listOf("NaN", "-1", "1e400", "", "9".repeat(40), "&lt;", "\u0000", "<way>", "<nd/>", "<node/>", "</way>", "<trkpt>", "<rtept/>", "\"", "id=\"1\"")[random.nextInt(15)]
                    data.copyOfRange(0, a) + word.toByteArray() + data.copyOfRange(a, data.size)
                }
                else -> {
                    val lines = String(data, Charsets.ISO_8859_1).split(Regex("(?=<)")).toMutableList()
                    java.util.Collections.swap(lines, random.nextInt(lines.size), random.nextInt(lines.size))
                    lines.joinToString("").toByteArray(Charsets.ISO_8859_1)
                }
            }
        }
        return data
    }
    private fun <T> refusedOr(input: ByteArray, read: () -> T): T? = try { read() } catch (_: IllegalArgumentException) { null
        } catch (_: SAXException) { null } catch (_: IOException) { null
        } catch (failure: Exception) { throw AssertionError("$failure for ${String(input, Charsets.ISO_8859_1)}", failure) }

    @Test(timeout = 60_000) fun damagedMapsAndRoutes() {
        val random = Random(7); var read = 0
        repeat(1500) {
            val map = damage(random, osm)
            refusedOr(map) { OsmMap.read(ByteArrayInputStream(map)) }?.let {
                read++
                it.search("main", Point(0.0, 0.0)); it.plan(Point(0.0, 0.0001), Point(0.0009, 0.001)); it.lines
            }
            val route = damage(random, gpx)
            refusedOr(route) { RouteFile.read(ByteArrayInputStream(route)) }?.let { r -> read++; assertTrue(r.points.size >= 2 && r.steps.last().action == "arrive") }
        }
        assertTrue("some damage is harmless: $read", read > 50)
    }
    /** Maps joined from two exports repeat the points on their edge. */
    @Test fun repeatedPointsKeepTheirPlace() {
        val joined = osm.replace("""<node id="4"""", """<node id="1" lat="0" lon="0"/><node id="3" lat="0.0005" lon="0.001"/><node id="4"""")
        val plain = OsmMap.read(osm.byteInputStream()); val map = OsmMap.read(joined.byteInputStream())
        assertEquals(plain.lines, map.lines)
        val from = Point(0.0, 0.0001); val to = Point(0.0009, 0.001)
        assertEquals(plain.plan(from, to)!!.steps, map.plan(from, to)!!.steps)
    }
    @Test fun declarationsAreRefusedInEveryEncoding() {
        val bad = """<?xml version="1.0" encoding="UTF-16"?><!DOCTYPE osm [<!ENTITY a "b">]>""" + osm.substringAfter("?>")
        for (set in listOf(Charsets.UTF_16, Charsets.UTF_16LE, Charsets.UTF_16BE)) {
            val data = bad.toByteArray(set)
            assertThrows("$set", Exception::class.java) { OsmMap.read(ByteArrayInputStream(data)) }
            assertThrows("$set", Exception::class.java) { RouteFile.parse(data) }
        }
    }

    /** Repeats [piece] without holding it all in memory. */
    private class Endless(start: String, private val end: String, private val times: Int, private val piece: (Int) -> String) : InputStream() {
        private var now = start.toByteArray(); private var at = 0; private var turn = 0
        override fun read(): Int {
            while (at == now.size) {
                if (turn > times) return -1
                now = (if (turn == times) end else piece(turn)).toByteArray(); at = 0; turn++
            }
            return now[at++].toInt() and 255
        }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            val first = read(); if (first < 0) return -1
            b[off] = first.toByte()
            val n = minOf(len - 1, now.size - at); System.arraycopy(now, at, b, off + 1, n); at += n
            return n + 1
        }
    }
    @Test(timeout = 60_000) fun hugeElementsAreBounded() {
        val nodes = """<osm><node id="1" lat="0" lon="0"/><node id="2" lat="0" lon="0.001"/>"""
        fun way(tags: String) = """<way><nd ref="1"/><nd ref="2"/>$tags<tag k="highway" v="path"/></way>"""
        assertThrows("links", IllegalArgumentException::class.java) {
            OsmMap.read(Endless("$nodes<way>", "</way></osm>", 1_000_000) { """<nd ref="1"/><nd ref="2"/>""" })
        }
        val tagged = OsmMap.read(Endless("$nodes<node id=\"3\" lat=\"0\" lon=\"0\">", "</node>${way("")}</osm>", 300_000) { """<tag k="$it" v="x"/>""" })
        assertEquals(1, tagged.lines.size)
        val streets = OsmMap.read(Endless(nodes, "</osm>", 150_000) { way("""<tag k="name" v="$it"/>""") })
        assertTrue("${streets.places.size}", streets.places.size <= 100_000)
        assertThrows(IllegalArgumentException::class.java) { RouteFile.read(Endless("<gpx>", "</gpx>", 600_000) { """<rtept lat="0" lon="0"/>""" }) }
    }
    /** Each step of this zigzag is a little smaller, so smoothing splits off one point at a time. */
    @Test(timeout = 60_000) fun theLongestRouteIsReadInTime() {
        val points = (0 until 9999).joinToString("") { """<rtept lat="${(9999 - it) * 1e-5 * (if (it % 2 == 0) 1 else -1)}" lon="${it * 1e-7}"/>""" }
        val started = System.nanoTime()
        assertEquals(9999, RouteFile.parse("<gpx>$points</gpx>".toByteArray()).points.size)
        val ms = (System.nanoTime() - started) / 1_000_000
        println("longest route: $ms ms")
        assertTrue("took $ms ms", ms < 10_000)
    }

    @Test(timeout = 60_000) fun damagedPictureStreams() {
        val random = Random(8)
        fun b(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }
        val picture = b(0xFF, 0xD8, 0xFF, 0xE1, 0, 6, 1, 2, 3, 4, 0xFF, 0xDA, 0, 3, 1, 9, 0xFF, 0, 7, 0xFF, 0xD1, 5, 0xFF, 0xD9)
        repeat(20_000) {
            var data = ByteArray(0)
            repeat(1 + random.nextInt(4)) { data += picture.copyOf(random.nextInt(picture.size + 1)) + ByteArray(random.nextInt(6)) { listOf(0xFF, 0xD8, 0xD9, 0xDA, 0, 65)[random.nextInt(6)].toByte() } }
            repeat(random.nextInt(3)) { if (data.isNotEmpty()) data[random.nextInt(data.size)] = random.nextInt(256).toByte() }
            val limit = 20 + random.nextInt(80)
            val stream = JpegStream(ByteArrayInputStream(data), limit); var total = 0; var refused = 0
            while (true) {
                val next = try { stream.next() ?: break } catch (_: IllegalStateException) { assertTrue(++refused <= data.size); continue }
                total += next.size
                assertTrue(next.size in 4..limit && next[0] == 0xFF.toByte() && next[1] == 0xD8.toByte() && next.last() == 0xD9.toByte())
            }
            assertTrue("no byte is used twice", total <= data.size)
        }
        // A damaged picture does not stop later whole ones.
        val stream = JpegStream(ByteArrayInputStream(picture.copyOf(13) + ByteArray(400) + picture + picture), 100)
        assertThrows(IllegalStateException::class.java) { stream.next() }
        assertArrayEquals(picture, stream.next()); assertArrayEquals(picture, stream.next()); assertNull(stream.next())
    }

    @Test(timeout = 60_000) fun damagedTables() {
        val random = Random(9)
        val registry = "# id,sha,size\ndetector,${"ab".repeat(32)},100\ndepth,${"cd".repeat(32)},200\n"
        repeat(4000) {
            for ((text, read) in listOf<Pair<String, (String) -> Any?>>(
                registry to { ArtifactRegistry.parse(it.reader()) },
                "# rooms\nkitchen|203\nliving room|215,328\nhallway|3\n" to { Rooms.best(Rooms.scores(FloatArray(365), Rooms.parse(it))) },
                "# id|label|score\n0|person|0.4\n56|chair|0.45\n" to { LiveLabels.objects(it) },
                "# index|label\n6|Shout\n302|Vehicle horn, car horn, honking\n" to { t -> LiveLabels.sounds(t).onEach { FloatArray(521)[it.first] } },
            )) { val data = damage(random, text); refusedOr(data) { read(String(data, Charsets.UTF_8)) } }
        }
        for (bad in listOf("521|Siren", "6|", "6|Sirène", "6|${"x".repeat(81)}"))
            assertThrows(bad, IllegalArgumentException::class.java) { LiveLabels.sounds(bad) }
    }
    @Test(timeout = 60_000) fun strangeWords() {
        val random = Random(10)
        repeat(2000) {
            val entries = List(5) { String(CharArray(1 + random.nextInt(4)) { (random.nextInt(400)).toChar() }) to random.nextInt(60_000) - 2000 }
            refusedOr(entries.toString().toByteArray()) { Whisper.vocabulary(entries) }
        }
        val spoken = Spoken(listOf("chair", "cup"), listOf("bathroom"))
        val words = listOf("find", "my", "take me to", "where is", "7", "7.2", "meters", "stop", "the", " ", "'", "\u0663", "\ud83d", "\u0130", "\n", "room", "living", "[unk]", "x".repeat(300))
        repeat(1000) {
            val said = (0 until random.nextInt(6)).joinToString(if (random.nextBoolean()) " " else "") { words[random.nextInt(words.size)] }
            refusedOr(said.toByteArray()) { spoken.parse(said); spoken.parseList(said); Pace.meters(said) } // Must accept any text.
        }
        assertNull("only digits that can be read as a number", Pace.meters("\u0663"))
    }
}
