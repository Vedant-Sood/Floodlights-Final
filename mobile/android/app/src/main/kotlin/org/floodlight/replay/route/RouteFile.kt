package org.floodlight.replay.route

import java.io.ByteArrayInputStream
import java.io.InputStream
import javax.xml.parsers.SAXParserFactory
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler

/** Reads a GPX route or track. Bounded, local and without external entities. */
object RouteFile {
    private const val MAX_BYTES = 5_000_000
    private const val MAX_POINTS = 10_000
    private const val MAX_GAP_M = 10.0

    fun read(input: InputStream): Route {
        val data = java.io.ByteArrayOutputStream()
        val block = ByteArray(8192)
        while (true) {
            val n = input.read(block)
            if (n < 0) break
            data.write(block, 0, n)
            require(data.size() <= MAX_BYTES) { "The file is too large." }
        }
        return parse(data.toByteArray())
    }

    fun parse(bytes: ByteArray): Route {
        require(bytes.isNotEmpty() && bytes.size <= MAX_BYTES && 0.toByte() !in bytes &&
            !String(bytes, Charsets.ISO_8859_1).contains("<!DOCTYPE", ignoreCase = true)) { "This is not a supported GPX file." }
        // One list for each separate piece of a route or track.
        val planned = mutableListOf(mutableListOf<Pair<Point, String?>>()); val walked = mutableListOf(mutableListOf<Pair<Point, String?>>())
        SAXParserFactory.newInstance().newSAXParser().parse(ByteArrayInputStream(bytes), object : DefaultHandler() {
            private var list: MutableList<Pair<Point, String?>>? = null
            private var point: Point? = null
            private var type: String? = null
            private val text = StringBuilder()
            private var count = 0
            override fun startElement(uri: String?, local: String?, name: String, at: Attributes) {
                text.setLength(0)
                list = when (name.substringAfter(':')) {
                    "rte" -> { planned.add(mutableListOf()); return }
                    "trkseg" -> { walked.add(mutableListOf()); return }
                    "rtept" -> planned.last(); "trkpt" -> walked.last(); else -> return
                }
                point = Point(at.getValue("lat").toDouble(), at.getValue("lon").toDouble()); type = null
            }
            override fun characters(ch: CharArray, start: Int, length: Int) { if (text.length < 100) text.append(ch, start, length) }
            override fun endElement(uri: String?, local: String?, name: String) {
                when (name.substringAfter(':')) {
                    "type" -> if (point != null) type = text.toString().trim().lowercase().takeIf { it in Guidance.ACTIONS && it != "arrive" }
                    "rtept", "trkpt" -> {
                        list?.add(checkNotNull(point) to type); point = null
                        require(++count <= MAX_POINTS) { "The route has too many points." }
                    }
                }
            }
        })
        // A route is preferred over a recorded track. Repeated positions carry no length.
        val chosen = mutableListOf<Pair<Point, String?>>()
        val pieces = (if (planned.sumOf { it.size } >= 2) planned else walked).filter { it.isNotEmpty() }
        // Nobody recorded what lies between two pieces, so a straight line there may not be walkable.
        require(pieces.zipWithNext().all { (a, b) -> Geo.distance(a.last().first, b.first().first) <= MAX_GAP_M }) { "This route has a gap. Choose one without gaps." }
        for (item in pieces.flatten())
            if (chosen.isEmpty() || Geo.distance(chosen.last().first, item.first) >= 0.5) chosen.add(item)
        require(chosen.size >= 2) { "The file has no route or track." }
        val points = chosen.map { it.first }
        val named = chosen.withIndex().filter { it.index > 0 && it.value.second != null }.associate { it.index to it.value.second!! }
        return build(points, named.ifEmpty { bends(points) })
    }

    fun build(points: List<Point>, actions: Map<Int, String>, names: Map<Int, String> = emptyMap()): Route {
        val steps = mutableListOf<Step>(); var length = 0.0
        for (i in 1 until points.size) {
            length += Geo.distance(points[i - 1], points[i])
            val action = if (i == points.lastIndex) "arrive" else actions[i] ?: continue
            steps.add(Step(action, points[i], length, names[i])); length = 0.0
        }
        return Route(points, steps)
    }

    /** Bends of at least 35 degrees once wobbles under 8 meters are smoothed away. */
    internal fun bends(points: List<Point>): Map<Int, String> {
        val keep = sortedSetOf(0, points.lastIndex)
        val work = ArrayDeque(listOf(0 to points.lastIndex))
        while (work.isNotEmpty()) {
            val (a, b) = work.removeLast()
            var worst = 8.0; var at = -1
            for (i in a + 1 until b) { val off = offset(points[i], points[a], points[b]); if (off > worst) { worst = off; at = i } }
            if (at > 0) { keep.add(at); work.add(a to at); work.add(at to b) }
        }
        return keep.toList().windowed(3).mapNotNull { (a, b, c) ->
            val turn = Geo.turn(Geo.heading(points[a], points[b]), Geo.heading(points[b], points[c]))
            if (abs(turn) < 35) null else b to if (turn < 0) "left" else "right"
        }.toMap()
    }

    private fun offset(p: Point, a: Point, b: Point): Double {
        val scale = cos(p.lat * PI / 180)
        fun x(q: Point) = ((q.lon - p.lon + 540) % 360 - 180) * 111195 * scale
        fun y(q: Point) = (q.lat - p.lat) * 111195
        val dx = x(b) - x(a); val dy = y(b) - y(a)
        val part = (-(x(a) * dx + y(a) * dy) / maxOf(dx * dx + dy * dy, 1e-9)).coerceIn(0.0, 1.0)
        return hypot(x(a) + dx * part, y(a) + dy * part)
    }
}
