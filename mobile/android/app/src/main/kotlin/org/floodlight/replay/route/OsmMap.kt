package org.floodlight.replay.route

import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.util.PriorityQueue
import javax.xml.parsers.SAXParserFactory
import kotlin.math.max
import kotlin.math.min
import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler

/**
 * Walkable ways and named places from an OpenStreetMap export (.osm), kept in memory.
 * The map can be old or wrong. It lists some crossings, not all, and says nothing about safety.
 */
class OsmMap private constructor(
    private val lat: DoubleArray, private val lon: DoubleArray, private val crossing: BooleanArray,
    private val links: Array<List<Link>>, val places: List<Place>,
) {
    data class Place(val name: String, val at: Point)
    class Link(val from: Int, val to: Int, val meters: Double, val cost: Double, val name: String?, val crossing: Boolean)
    private class Snap(val at: Point, val link: Link, val part: Double, val away: Double)

    fun point(i: Int) = Point(lat[i], lon[i])
    val lines: List<Pair<Point, Point>> by lazy { links.flatMap { list -> list.filter { it.from < it.to }.map { point(it.from) to point(it.to) } } }

    /** Every word must match; nearest first when a position is known. */
    fun search(text: String, near: Point?): List<Place> {
        val words = text.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return emptyList()
        val hits = places.filter { place -> place.name.lowercase().let { name -> words.all { it in name } } }
        return (if (near == null) hits.sortedBy { it.name.length } else hits.sortedBy { Geo.distance(near, it.at) }).distinctBy { it.name }.take(6)
    }

    private fun snap(at: Point): Snap? {
        var best: Snap? = null
        for (list in links) for (link in list) {
            if (link.from >= link.to) continue
            val near = Geo.nearest(at, listOf(point(link.from), point(link.to)))
            if (best == null || near.error < best.away) best = Snap(near.point, link, near.part, near.error)
        }
        return best?.takeIf { it.away <= 150 }
    }

    /** Shortest comfortable walk, preferring footways to large roads. Null when none is known. */
    fun plan(from: Point, to: Point): Route? {
        val a = snap(from) ?: return null; val b = snap(to) ?: return null
        val cost = DoubleArray(lat.size) { Double.POSITIVE_INFINITY }; val back = arrayOfNulls<Link>(lat.size)
        val queue = PriorityQueue<Pair<Double, Int>>(compareBy { it.first })
        fun open(node: Int, value: Double, link: Link?) { if (value < cost[node]) { cost[node] = value; back[node] = link; queue.add(value to node) } }
        open(a.link.from, a.link.cost * a.part, null); open(a.link.to, a.link.cost * (1 - a.part), null)
        var end = -1
        var best = if (a.link === b.link) a.link.cost * kotlin.math.abs(a.part - b.part) else Double.POSITIVE_INFINITY
        while (queue.isNotEmpty()) {
            val (value, node) = queue.poll()!!
            if (value > cost[node]) continue
            if (value >= best) break
            val last = when (node) { b.link.from -> b.link.cost * b.part; b.link.to -> b.link.cost * (1 - b.part); else -> null }
            if (last != null && value + last < best) { best = value + last; end = node }
            for (link in links[node]) open(link.to, value + link.cost, link)
        }
        if (best.isInfinite()) return null
        val path = ArrayDeque<Link>()
        var first = end
        while (end >= 0) { val link = back[first] ?: break; path.addFirst(link); first = link.from }

        // Points with the way that leads to each one.
        val points = mutableListOf(from); val ways = mutableListOf<Link?>(null); val marked = mutableListOf(false)
        fun add(p: Point, way: Link?, mark: Boolean) {
            if (Geo.distance(points.last(), p) < 0.5) { marked[marked.lastIndex] = marked.last() || mark; return }
            points.add(p); ways.add(way); marked.add(mark)
        }
        add(a.at, null, false)
        if (end >= 0) {
            add(point(first), a.link, crossing[first])
            for (link in path) add(point(link.to), link, crossing[link.to])
        }
        add(b.at, b.link, false)
        if (points.size < 2) return null
        val actions = RouteFile.bends(points).toMutableMap(); val names = mutableMapOf<Int, String>()
        for (i in 1 until points.lastIndex) {
            val next = ways[i + 1]
            next?.name?.let { if (it != ways[i]?.name) names[i] = it }
            // A crossing outranks a bend at the same point.
            if (marked[i] || (next?.crossing == true && ways[i]?.crossing != true)) actions[i] = "crossing"
        }
        return RouteFile.build(points, actions, names)
    }

    companion object {
        private const val MAX_BYTES = 80_000_000L
        private const val MAX_NODES = 400_000
        private const val MAX_LINKS = 800_000
        private const val MAX_NAMES = 100_000
        private const val MAX_TAGS = 5_000
        private const val TOO_LARGE = "The map covers too large an area."
        private val WALKABLE = mapOf(
            "footway" to 1.0, "pedestrian" to 1.0, "path" to 1.1, "living_street" to 1.0, "residential" to 1.1, "service" to 1.2,
            "unclassified" to 1.3, "track" to 1.3, "tertiary" to 1.3, "road" to 1.4, "steps" to 1.6, "secondary" to 1.7,
            "primary" to 2.2, "tertiary_link" to 1.6, "secondary_link" to 2.0, "primary_link" to 2.5, "corridor" to 1.0,
        )
        private val YES = setOf("yes", "designated", "permissive", "official")
        private val NO = setOf("no", "private")

        fun read(input: InputStream): OsmMap {
            val ids = HashMap<Long, Int>(); var lat = DoubleArray(4096); var lon = DoubleArray(4096); var marks = BooleanArray(4096)
            val made = mutableListOf<Link>(); val places = mutableListOf<Place>(); val streets = HashMap<String, Place>()
            SAXParserFactory.newInstance().newSAXParser().parse(Guard(input), object : DefaultHandler() {
                private val tags = HashMap<String, String>(); private val refs = mutableListOf<Int>()
                private var node = -1; private var way = false
                override fun startElement(uri: String?, local: String?, name: String, at: Attributes) {
                    when (name) {
                        "node" -> {
                            tags.clear(); node = -1
                            val p = Point((at.getValue("lat") ?: return).toDouble(), (at.getValue("lon") ?: return).toDouble())
                            // Joined exports repeat the points on their edge, which must stay one point.
                            node = ids.getOrPut(requireNotNull(at.getValue("id")).toLong()) { ids.size }; require(node < MAX_NODES) { TOO_LARGE }
                            if (node == lat.size) { lat = lat.copyOf(node * 2); lon = lon.copyOf(node * 2); marks = marks.copyOf(node * 2) }
                            lat[node] = p.lat; lon[node] = p.lon
                        }
                        "way" -> { tags.clear(); refs.clear(); way = true }
                        "nd" -> if (way) ids[requireNotNull(at.getValue("ref")).toLong()]?.let { refs.add(it); require(made.size + refs.size <= MAX_LINKS) { TOO_LARGE } }
                        "tag" -> if (tags.size < MAX_TAGS) tags[at.getValue("k").orEmpty()] = at.getValue("v").orEmpty()
                    }
                }
                override fun endElement(uri: String?, local: String?, name: String) {
                    if (name == "node" && node >= 0) {
                        marks[node] = marks[node] || tags["highway"] == "crossing" || tags["railway"] == "crossing" || tags["railway"] == "level_crossing"
                        place(Point(lat[node], lon[node])); node = -1
                    } else if (name == "way") { way = false; if (refs.size >= 2) finishWay() }
                }
                private fun place(at: Point) {
                    val address = tags["addr:housenumber"]?.let { n -> tags["addr:street"]?.let { "$n $it" } }
                    val label = listOfNotNull(tags["name"], address).joinToString(", ")
                    if (label.isNotEmpty() && places.size < MAX_NAMES) places.add(Place(label.take(120), at))
                }
                private fun finishWay() {
                    val kind = tags["highway"]; val foot = tags["foot"]
                    if (kind == null) { place(Point(refs.map { lat[it] }.average(), refs.map { lon[it] }.average())); return }
                    val sidewalk = listOf("sidewalk", "sidewalk:both", "sidewalk:left", "sidewalk:right").mapNotNull { tags[it] }.any { it !in setOf("no", "none") }
                    val factor = WALKABLE[kind] ?: if (foot in YES || (kind == "trunk" && sidewalk)) 2.0 else return
                    if (foot in NO || (tags["access"] in NO && foot !in YES)) return
                    val weight = if (sidewalk) min(factor, 1.1) else factor
                    val street = tags["name"]?.take(80); val across = tags["footway"] == "crossing"
                    if (street != null && streets.size < MAX_NAMES) street.let { streets.getOrPut(it) { Place(it, Point(lat[refs[refs.size / 2]], lon[refs[refs.size / 2]])) } }
                    for ((a, b) in refs.zipWithNext()) {
                        val meters = Geo.distance(Point(lat[a], lon[a]), Point(lat[b], lon[b]))
                        if (a != b) made.add(Link(a, b, meters, max(meters, 0.01) * weight, street, across))
                    }
                }
            })
            require(made.isNotEmpty()) { "The map has no walkable ways." }
            val out = Array(ids.size) { mutableListOf<Link>() }
            for (l in made) { out[l.from].add(l); out[l.to].add(Link(l.to, l.from, l.meters, l.cost, l.name, l.crossing)) }
            @Suppress("UNCHECKED_CAST")
            return OsmMap(lat, lon, marks, out as Array<List<Link>>, places + streets.values)
        }
    }

    /** Stops oversized files and document type declarations, which could expand without limit. Zero bytes mean UTF-16, which would hide them. */
    private class Guard(input: InputStream) : FilterInputStream(input) {
        private var total = 0L; private var before = 0; private var last = 0
        private fun look(b: Int) {
            if (before == '<'.code && last == '!'.code && (b == 'D'.code || b == 'd'.code) || b == 0) throw IOException("unsupported XML")
            before = last; last = b
            if (++total > MAX_BYTES) throw IOException("too large")
        }
        override fun read(): Int = super.read().also { if (it >= 0) look(it) }
        override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { n -> for (i in 0 until n) look(b[off + i].toInt()) }
    }
}
