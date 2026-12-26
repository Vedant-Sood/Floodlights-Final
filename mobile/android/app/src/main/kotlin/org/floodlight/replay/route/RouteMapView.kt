package org.floodlight.replay.route

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.View
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import org.floodlight.replay.ui.Ui

/** Draws the route, the walked line and the position, north up. The same facts are given as text. */
class RouteMapView(context: Context, private val ui: Ui) : View(context) {
    private var route: Route? = null
    private var roads: List<Pair<Point, Point>> = emptyList()
    private val walked = ArrayDeque<Point>()
    private var headingDeg: Double? = null
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)

    init { background = ui.shape(Ui.SURFACE); visibility = GONE; isFocusable = true; importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES }

    fun show(value: Route?, map: OsmMap?) {
        route = value; walked.clear(); headingDeg = null
        roads = if (value == null || map == null) emptyList() else {
            val s = value.points.minOf { it.lat } - 0.002; val n = value.points.maxOf { it.lat } + 0.002
            val w = value.points.minOf { it.lon } - 0.003; val e = value.points.maxOf { it.lon } + 0.003
            map.lines.filter { (a, _) -> a.lat in s..n && a.lon in w..e }.take(20_000)
        }
        visibility = if (value == null) GONE else VISIBLE
        contentDescription = if (value == null) null
            else describeRoute(value)
        invalidate()
    }
    fun move(at: Point, heading: Double?) {
        walked.addLast(at); if (walked.size > 2000) walked.removeFirst()
        headingDeg = heading; invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val shown = route ?: return
        val all = shown.points + listOfNotNull(walked.lastOrNull())
        val s = all.minOf { it.lat }; val n = all.maxOf { it.lat }; val w = all.minOf { it.lon }; val e = all.maxOf { it.lon }
        val squeeze = cos(Math.toRadians((s + n) / 2)); val edge = ui.dp(28)
        val scale = min((width - 2 * edge) / max((e - w) * squeeze, 0.0002), (height - 2 * edge) / max(n - s, 0.0002))
        fun x(p: Point) = (width / 2 + (p.lon - (w + e) / 2) * squeeze * scale).toFloat()
        fun y(p: Point) = (height / 2 - (p.lat - (s + n) / 2) * scale).toFloat()
        fun trace(points: List<Point>, color: Int, size: Int) {
            line.color = color; line.strokeWidth = ui.dp(size).toFloat()
            canvas.drawPath(Path().apply { points.forEachIndexed { i, p -> if (i == 0) moveTo(x(p), y(p)) else lineTo(x(p), y(p)) } }, line)
        }
        line.color = Ui.RAISED; line.strokeWidth = ui.dp(2).toFloat()
        for ((a, b) in roads) canvas.drawLine(x(a), y(a), x(b), y(b), line)
        trace(shown.points, Ui.ACCENT, 7)
        for (step in shown.steps) if (step.crossing) { fill.color = Ui.DANGER; canvas.drawCircle(x(step.end), y(step.end), ui.dp(8).toFloat(), fill) }
        fill.color = Ui.GOOD; canvas.drawCircle(x(shown.points.last()), y(shown.points.last()), ui.dp(11).toFloat(), fill)
        if (walked.isEmpty()) return
        trace(walked.toList(), Ui.TEXT, 3)
        val me = walked.last(); val r = ui.dp(10).toFloat()
        fill.color = Ui.TEXT; canvas.drawCircle(x(me), y(me), r, fill)
        headingDeg?.let {
            canvas.save(); canvas.rotate(it.toFloat(), x(me), y(me))
            canvas.drawPath(Path().apply { moveTo(x(me), y(me) - 2.2f * r); lineTo(x(me) - r, y(me) - 0.5f * r); lineTo(x(me) + r, y(me) - 0.5f * r); close() }, fill)
            canvas.restore()
        }
    }
}

/** The map in words. The directions themselves are read from the Next card. */
fun describeRoute(route: Route): String {
    val points = route.steps.size - 1
    val crossings = route.steps.count { it.crossing }
    return "Route map, north up. About ${route.totalM.toInt()} meters with $points marked ${if (points == 1) "point" else "points"}" +
        (if (crossings > 0) ", $crossings of them possible ${if (crossings == 1) "crossing" else "crossings"}" else "") +
        ". Directions are given in words under Next."
}
