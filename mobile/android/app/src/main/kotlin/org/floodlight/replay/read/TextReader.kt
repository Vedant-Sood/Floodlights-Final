package org.floodlight.replay.read

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import org.floodlight.replay.capture.Pixels
import org.floodlight.replay.live.LiveModel

/** Finds and reads printed English text with PP-OCRv5 mobile. It can misread; nothing is stored. */
class TextReader(private val finder: LiveModel, private val reader: LiveModel, private val characters: List<String>) {
    data class P(val x: Double, val y: Double)
    /** A tilted rectangle: center, full width along [angle], and full height. */
    data class Area(val center: P, val width: Double, val height: Double, val angle: Double)
    class Piece(val text: String, val score: Double, val center: P, val height: Double, val angle: Double)

    fun read(image: Pixels): String {
        val scale = LONG / max(image.width, image.height)
        val w = max(1, (image.width * scale / 32).roundToInt()) * 32; val h = max(1, (image.height * scale / 32).roundToInt()) * 32
        val input = FloatArray(3 * w * h)
        for (y in 0 until h) for (x in 0 until w)
            sample(image, (x + 0.5) * image.width / w - 0.5, (y + 0.5) * image.height / h - 0.5) { c, value ->
                input[(c * h + y) * w + x] = ((value / 255 - MEAN[c]) / SPREAD[c]).toFloat()
            }
        val map = finder.run(longArrayOf(1, 3, h.toLong(), w.toLong()), input)
        check(map.data.size == w * h) { "unexpected text map" }
        val pieces = areas(map.data, w, h).map { it.toImage(image.width.toDouble() / w, image.height.toDouble() / h) }.mapNotNull { recognize(image, it) }
        return arrange(pieces)
    }

    private fun Area.toImage(sx: Double, sy: Double): Area {
        val ux = cos(angle) * sx; val uy = sin(angle) * sy
        return Area(P(center.x * sx, center.y * sy), width * hypot(ux, uy), height * hypot(sin(angle) * sx, cos(angle) * sy), atan2(uy, ux))
    }

    private fun recognize(image: Pixels, area: Area): Piece? {
        // Tall areas are usually sideways text; upside-down text scores badly the right way up.
        val tall = area.height >= 1.5 * area.width
        val first = if (tall) recognize(image, area, Math.PI / 2) else recognize(image, area, 0.0)
        val best = if (first.score >= 0.85) first
            else maxOf(first, recognize(image, area, if (tall) -Math.PI / 2 else Math.PI), compareBy { it.score })
        return best.takeIf { it.score >= 0.6 && it.text.isNotBlank() }
    }

    private fun recognize(image: Pixels, area: Area, turn: Double): Piece {
        val side = abs(cos(turn)) < 0.5
        val w = if (side) area.height else area.width; val h = if (side) area.width else area.height
        val angle = area.angle + turn
        val width = (HEIGHT * w / h).roundToInt().coerceIn(16, 1600); val padded = max(320, width)
        val input = FloatArray(3 * HEIGHT * padded)
        val ax = cos(angle); val ay = sin(angle)
        for (y in 0 until HEIGHT) for (x in 0 until width) {
            val along = ((x + 0.5) / width - 0.5) * w; val down = ((y + 0.5) / HEIGHT - 0.5) * h
            sample(image, area.center.x + along * ax - down * ay - 0.5, area.center.y + along * ay + down * ax - 0.5) { c, value ->
                input[(c * HEIGHT + y) * padded + x] = (value / 127.5 - 1).toFloat()
            }
        }
        val result = reader.run(longArrayOf(1, 3, HEIGHT.toLong(), padded.toLong()), input)
        val classes = characters.size + 2 // nothing, the listed characters, then a space
        check(result.shape.size == 3 && result.shape[2] == classes.toLong()) { "unexpected text output" }
        val text = StringBuilder(); var last = 0; var sum = 0.0; var n = 0
        for (step in 0 until result.data.size / classes) {
            var best = 0
            for (c in 1 until classes) if (result.data[step * classes + c] > result.data[step * classes + best]) best = c
            if (best != 0 && best != last) {
                text.append(if (best <= characters.size) characters[best - 1] else " ")
                sum += result.data[step * classes + best]; n++
            }
            last = best
        }
        return Piece(text.toString().trim(), if (n == 0) 0.0 else sum / n, area.center, h, angle)
    }

    /** Blue, green, red, as the models were trained. */
    private inline fun sample(image: Pixels, x: Double, y: Double, put: (Int, Double) -> Unit) {
        val cx = x.coerceIn(0.0, image.width - 1.0); val cy = y.coerceIn(0.0, image.height - 1.0)
        val x0 = cx.toInt(); val y0 = cy.toInt(); val x1 = min(x0 + 1, image.width - 1); val y1 = min(y0 + 1, image.height - 1)
        val fx = cx - x0; val fy = cy - y0
        val a = image.argb[y0 * image.width + x0]; val b = image.argb[y0 * image.width + x1]
        val c = image.argb[y1 * image.width + x0]; val d = image.argb[y1 * image.width + x1]
        for (k in 0..2) {
            val s = 8 * k
            put(k, ((a shr s and 255) * (1 - fx) + (b shr s and 255) * fx) * (1 - fy) + ((c shr s and 255) * (1 - fx) + (d shr s and 255) * fx) * fy)
        }
    }

    companion object {
        private const val LONG = 960.0
        private const val HEIGHT = 48
        private val MEAN = doubleArrayOf(0.485, 0.456, 0.406)
        private val SPREAD = doubleArrayOf(0.229, 0.224, 0.225)

        /** Joined regions above 0.3 with an average of at least 0.6, widened as in the published settings. */
        fun areas(map: FloatArray, w: Int, h: Int): List<Area> {
            val seen = BooleanArray(w * h); val found = mutableListOf<Area>(); val stack = IntArray(w * h)
            for (start in map.indices) {
                if (seen[start] || map[start] <= 0.3f) continue
                var top = 0; stack[top++] = start; seen[start] = true
                var sum = 0.0; var n = 0
                val left = HashMap<Int, Int>(); val right = HashMap<Int, Int>()
                while (top > 0) {
                    val at = stack[--top]; val x = at % w; val y = at / w
                    sum += map[at]; n++
                    left[y] = min(left[y] ?: x, x); right[y] = max(right[y] ?: x, x)
                    for (dy in -1..1) for (dx in -1..1) {
                        val nx = x + dx; val ny = y + dy
                        if (nx !in 0 until w || ny !in 0 until h) continue
                        val next = ny * w + nx
                        if (!seen[next] && map[next] > 0.3f) { seen[next] = true; stack[top++] = next }
                    }
                }
                if (n < 16 || sum / n < 0.6 || found.size >= 200) continue
                val edge = left.map { (y, x) -> P(x.toDouble(), y.toDouble()) } + right.map { (y, x) -> P(x + 1.0, y.toDouble()) } +
                    left.map { (y, x) -> P(x.toDouble(), y + 1.0) } + right.map { (y, x) -> P(x + 1.0, y + 1.0) }
                val tight = smallest(edge)
                val grow = 2 * tight.width * tight.height * 1.5 / (2 * (tight.width + tight.height))
                found.add(tight.copy(width = tight.width + grow, height = tight.height + grow))
            }
            return found
        }

        /** Smallest rectangle around the points, with its width within 45 degrees of level. */
        fun smallest(points: List<P>): Area {
            val hull = hull(points)
            var best: Area? = null
            for (i in hull.indices) {
                val a = hull[i]; val b = hull[(i + 1) % hull.size]
                val angle = atan2(b.y - a.y, b.x - a.x); val ux = cos(angle); val uy = sin(angle)
                val u = hull.map { it.x * ux + it.y * uy }; val v = hull.map { -it.x * uy + it.y * ux }
                val w = u.max() - u.min(); val h = v.max() - v.min()
                if (best != null && w * h >= best.width * best.height) continue
                val cu = (u.max() + u.min()) / 2; val cv = (v.max() + v.min()) / 2
                best = Area(P(cu * ux - cv * uy, cu * uy + cv * ux), w, h, angle)
            }
            var area = checkNotNull(best); var angle = area.angle
            while (angle > Math.PI / 4) { angle -= Math.PI / 2; area = Area(area.center, area.height, area.width, angle) }
            while (angle <= -Math.PI / 4) { angle += Math.PI / 2; area = Area(area.center, area.height, area.width, angle) }
            return area
        }
        private fun hull(points: List<P>): List<P> {
            val sorted = points.distinct().sortedWith(compareBy({ it.x }, { it.y }))
            fun half(list: List<P>): List<P> {
                val out = mutableListOf<P>()
                for (p in list) {
                    while (out.size >= 2 && (out[out.size - 1].x - out[out.size - 2].x) * (p.y - out[out.size - 2].y) -
                        (out[out.size - 1].y - out[out.size - 2].y) * (p.x - out[out.size - 2].x) <= 0) out.removeAt(out.size - 1)
                    out.add(p)
                }
                return out.dropLast(1)
            }
            return half(sorted) + half(sorted.reversed())
        }

        /** Orders pieces into lines along the direction in which most of the text runs. */
        fun arrange(pieces: List<Piece>): String {
            if (pieces.isEmpty()) return ""
            val angle = atan2(pieces.sumOf { sin(it.angle) * it.text.length }, pieces.sumOf { cos(it.angle) * it.text.length })
            fun along(p: Piece) = p.center.x * cos(angle) + p.center.y * sin(angle)
            fun down(p: Piece) = -p.center.x * sin(angle) + p.center.y * cos(angle)
            val lines = mutableListOf<MutableList<Piece>>()
            for (piece in pieces.sortedBy(::down)) {
                val line = lines.lastOrNull()
                if (line != null && abs(down(piece) - line.map(::down).average()) < 0.5 * min(piece.height, line.minOf { it.height })) line.add(piece)
                else lines.add(mutableListOf(piece))
            }
            return lines.joinToString("\n") { line -> line.sortedBy(::along).joinToString(" ") { it.text } }
        }
    }
}
