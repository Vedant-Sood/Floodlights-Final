package org.floodlight.replay.route

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.graphics.Typeface
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.SystemClock
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import java.util.concurrent.Executors
import kotlin.math.roundToInt
import org.floodlight.replay.pace.Pace
import org.floodlight.replay.ui.Ui
import org.floodlight.replay.ui.announce

/** Plans and follows a walking route on the phone. The map, route and position are never stored or sent. */
class RoutePanel(private val context: Context, private val ui: Ui, page: LinearLayout, private val handler: Handler, private val host: Host) {
    interface Host {
        fun chooseFile()
        /** Runs the action if precise location is allowed, asking first when needed. */
        fun withLocation(action: (Boolean) -> Unit)
        fun say(text: String)
        /** Drops route directions that are waiting or being spoken. */
        fun hush()
        fun buzz()
        fun active(on: Boolean)
        fun paceM(): Double?
    }
    private val worker = Executors.newSingleThreadExecutor()
    private val manager = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    private var on = false
    private var run = 0
    private var map: OsmMap? = null
    private var destination: OsmMap.Place? = null
    private var route: Route? = null
    private var guide: Guidance? = null
    private var deviation: Deviation? = null
    private var practice: List<Fix>? = null
    private var practiceAt = 0
    private var planning = false
    private var plannedMs = 0L
    private var startedMs = 0L
    private var lastFixMs = -1L
    private var lost = false
    private val cue: TextView
    private val position: TextView
    private val plot: RouteMapView
    private val file: TextView
    private val found: LinearLayout
    private val toggle: Button
    private val locked: List<View>
    val isOn get() = on

    private val listener = object : LocationListener {
        override fun onLocationChanged(location: Location) = moved(location)
        // Required on Android 10 and older, where these have no default.
        @Deprecated("Deprecated in Java") override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
        override fun onProviderEnabled(provider: String) = Unit
        override fun onProviderDisabled(provider: String) = Unit
    }

    init {
        ui.heading(page, "Route", 32f)
        ui.text(page, "Plan a walk and follow it", 17f, Ui.SOFT)
        val now = ui.card(page)
        ui.text(now, "Next", 16f, Ui.SOFT)
        cue = ui.status(now, IDLE, 26f, 0).apply { setTextColor(Ui.TEXT); setTypeface(typeface, Typeface.BOLD) }
        position = ui.text(now, "Location is off.", 17f, Ui.SOFT, top = 8)
        toggle = ui.button(page, START, true, 16).apply { setOnClickListener { if (on) stop("Guidance stopped.") else begin() } }
        plot = RouteMapView(context, ui)
        page.addView(plot, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, ui.dp(240)).apply { topMargin = ui.dp(16) })

        val plan = ui.card(page)
        ui.heading(plan, "Where to?")
        file = ui.status(plan, "First choose a map file of your area, or a finished route.", 17f, 4)
        val choose = ui.button(plan, "Choose a map or route file").apply {
            setOnClickListener {
                try { host.chooseFile() } catch (_: ActivityNotFoundException) { file.text = "This phone has no file picker." }
            }
        }
        val entry = ui.entry(plan, "Place or street name")
        val search = ui.button(plan, "Search the map").apply { setOnClickListener { search(entry.text.toString()) } }
        entry.imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        entry.setOnEditorActionListener { _, action, _ -> (action == EditorInfo.IME_ACTION_SEARCH).also { if (it) search(entry.text.toString()) } }
        found = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }.also { plan.addView(it, ui.box()) }
        val rehearse = ui.button(page, "Practice with a made-up route", top = 16).apply { setOnClickListener { rehearse() } }
        locked = listOf(choose, search, rehearse)
        ui.text(page, "To get a map, open openstreetmap.org in a browser, choose Export, pick a small area and save the file. " +
            "GPX routes from other walking apps also work. Map data is by OpenStreetMap contributors.", 16f, Ui.SOFT, top = 20)
        ui.text(page, "${Guidance.CAUTION} Maps can be wrong and list only some crossings. GPS can be many meters off. Floodlight never " +
            "knows whether a road is safe to cross. The map, route and your position stay on this phone and are forgotten when you close the app.", 16f, Ui.SOFT, top = 12)
        paint()
    }

    fun chosen(uri: Uri) {
        if (on) return
        val mine = ++run
        file.text = "Reading the file."
        worker.execute {
            var read: Any? = null
            val message = try {
                val head = checkNotNull(context.contentResolver.openInputStream(uri)).use { input -> ByteArray(2000).let { String(it, 0, maxOf(0, input.read(it)), Charsets.UTF_8) } }
                checkNotNull(context.contentResolver.openInputStream(uri)).use {
                    if (Regex("<osm[\\s>]").containsMatchIn(head)) OsmMap.read(it).also { m -> read = m }.let { m -> "Map ready with ${m.places.size} named places. Type where you want to go." }
                    else RouteFile.read(it).also { r -> read = r }.let(::ready)
                }
            } catch (failure: IllegalArgumentException) { failure.message?.takeIf { it.endsWith(".") } ?: UNSUPPORTED
            } catch (_: Exception) { UNSUPPORTED
            } catch (_: OutOfMemoryError) { "The file is too large." }
            handler.post {
                if (mine != run || on) return@post
                file.text = message
                (read as? OsmMap)?.let { map = it; destination = null; route = null; plot.show(null, null) }
                (read as? Route)?.let { route = it; destination = null; plot.show(it, null) }
                found.removeAllViews()
            }
        }
    }
    private fun ready(r: Route): String { val n = r.steps.size - 1; return "Route ready: about ${distance(r.totalM)}, $n marked ${if (n == 1) "point" else "points"}." }

    private fun search(text: String) {
        found.removeAllViews()
        val source = map ?: run { file.text = "Choose a map file first."; return }
        val hits = source.search(text, null)
        file.text = when (hits.size) { 0 -> "Nothing by that name on this map."; 1 -> "1 place found. Choose it below."; else -> "${hits.size} places found. Choose one below." }
        for (place in hits) ui.button(found, place.name).setOnClickListener { choose(place) }
    }

    /** Chooses the best match for a spoken place. Walking still needs a separate start. */
    fun goTo(name: String): String {
        if (on) return "Stop guidance first."
        val source = map ?: return "First choose a map file on the Route page. You may need help with that step."
        val hits = source.search(name, null)
        val place = hits.firstOrNull() ?: return "I found nothing called $name on this map."
        choose(place)
        return "Going to ${place.name}." + (if (hits.size > 1) " ${hits.size - 1} other places match." else "") + " Say start guidance when you are ready."
    }
    private fun choose(place: OsmMap.Place) {
        destination = place; route = null; plot.show(null, null); found.removeAllViews()
        file.text = "Going to ${place.name}. Select Start guidance."
    }

    fun begin() {
        if (on) return
        if (route == null && destination == null) { cue.text = "Choose where to go first."; host.say(cue.text.toString()); return }
        host.withLocation { allowed -> if (allowed) follow() else cue.text = "Guidance needs precise location. Permission was not given." }
    }

    @SuppressLint("MissingPermission")
    private fun follow() {
        if (on) return
        try {
            check(manager.isProviderEnabled(LocationManager.GPS_PROVIDER))
            manager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, listener, handler.looper)
        } catch (_: Exception) { cue.text = "GPS is off or missing. Turn on location in the phone's settings."; return }
        open(if (destination == null) route else null, null)
    }

    private fun rehearse() {
        if (on) return
        // Synthetic points on the equator, as in examples/practice.json, with a detour to show an off-route notice.
        val points = listOf(Point(0.0, 0.0), Point(0.00036, 0.0), Point(0.00072, 0.0), Point(0.00072, 0.00036))
        val walk = listOf(0.0 to 0.0, 0.0002 to 0.0, 0.00044 to 0.0, 0.0006 to -0.00016, 0.00066 to -0.00018, 0.00072 to 0.0001, 0.00072 to 0.00035)
        open(RouteFile.build(points, mapOf(1 to "crossing", 2 to "right")),
            walk.mapIndexed { i, (lat, lon) -> Fix(Point(lat, lon), 5.0, null, 5000L * i) })
    }

    private fun open(chosen: Route?, fixes: List<Fix>?) {
        on = true; run++; planning = false; plannedMs = 0
        practice = fixes; practiceAt = 0; startedMs = SystemClock.elapsedRealtime(); lastFixMs = -1; lost = false
        host.active(true)
        chosen?.let { guideAlong(it, if (fixes == null) map else null) }
        position.text = if (fixes == null) "Waiting for GPS." else "Practice only. Made-up route and positions."
        tell(if (fixes == null) Guidance.CAUTION else "Practice only. ${Guidance.CAUTION}")
        paint()
    }
    private fun guideAlong(r: Route, roads: OsmMap?) { guide = Guidance(r); deviation = Deviation(r); plot.show(r, roads) }

    @JvmOverloads fun stop(message: String = IDLE) {
        if (!on) return
        manager.removeUpdates(listener)
        on = false; run++; guide = null; deviation = null; practice = null; planning = false
        host.active(false); host.hush()
        cue.text = message; position.text = "Location is off."
        paint()
    }
    fun destroy() { stop(); worker.shutdown() }
    fun describe(): String = if (on) "Route: ${guide?.next ?: cue.text}" else "No active route."

    private fun moved(location: Location) {
        if (!on) return
        val at = try { Point(location.latitude, location.longitude) } catch (_: IllegalArgumentException) { return }
        val accuracy = if (location.hasAccuracy()) location.accuracy.toDouble() else 1000.0
        // Below walking speed the reported direction is mostly noise.
        val heading = location.bearing.toDouble().takeIf { location.hasBearing() && location.hasSpeed() && location.speed >= 0.5f }
        position.text = "Position within about ${accuracy.roundToInt()} meters."
        val fix = Fix(at, accuracy, heading, location.elapsedRealtimeNanos / 1_000_000)
        if (guide == null) { lastFixMs = maxOf(lastFixMs, fix.tMs); lost = false; if (accuracy <= 20) plan(at, false) else show("Waiting for a better GPS position.") }
        else accept(fix)
    }

    private fun plan(from: Point, again: Boolean) {
        val target = destination ?: return; val source = map ?: return
        val now = SystemClock.elapsedRealtime()
        if (planning || (plannedMs > 0 && now - plannedMs < 20_000)) return
        planning = true; plannedMs = now
        val mine = run
        worker.execute {
            val planned = try { source.plan(from, target.at) } catch (_: Exception) { null }
            handler.post {
                planning = false
                if (mine != run || !on) return@post
                if (planned == null) { if (!again) { stop("No walking route to ${target.name} is known from here."); host.say(cue.text.toString()) }; return@post }
                route = planned; guideAlong(planned, source)
                tell((if (again) "New route planned: about " else "Route to ${target.name}: about ") + "${distance(planned.totalM)}. ${Guidance.CAUTION}")
            }
        }
    }

    private fun accept(fix: Fix) {
        val current = guide ?: return
        lastFixMs = maxOf(lastFixMs, fix.tMs); lost = false
        plot.move(fix.at, fix.headingDeg)
        val now = SystemClock.elapsedRealtime()
        val drift = deviation?.update(fix, now)
        val message = current.update(fix, now)
        when {
            drift != null -> { tell(drift); if (deviation?.away == true) host.buzz() }
            deviation?.away == true && !current.arrived -> Unit // Keep the off-route notice on screen.
            message != null -> tell(message)
            else -> show(current.next)
        }
        if (message == "Off route. Guidance paused." && destination != null) plan(fix.at, true)
        // Stopping drops older directions, so the last one is said afterwards.
        if (current.arrived) { stop(cue.text.toString()); host.say(cue.text.toString()) }
    }

    /** Called several times a second while the screen is visible. */
    fun tick() {
        if (!on) return
        val now = SystemClock.elapsedRealtime()
        practice?.let { fixes ->
            // The spoken caution goes first.
            val due = fixes.getOrNull(practiceAt)
            if (due != null && now - startedMs >= due.tMs + 3000) { practiceAt++; accept(due.copy(tMs = now)) }
            return
        }
        if (!lost && now - maxOf(lastFixMs, startedMs) > (if (lastFixMs < 0) 30_000 else 5000)) {
            lost = true
            position.text = "No recent GPS position."
            tell("Location lost. Guidance paused.")
        }
    }

    private fun tell(text: String) { val full = Pace.addTo(text, host.paceM()); cue.text = full; host.say(full); if (!cue.isShown) cue.announce(full) }

    /** Distances count down on screen without a screen reader reading each one. */
    private fun show(text: String) {
        val full = Pace.addTo(text, host.paceM())
        if (full == cue.text.toString()) return
        val mode = cue.accessibilityLiveRegion
        cue.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_NONE
        cue.text = full
        cue.accessibilityLiveRegion = mode
    }

    private fun paint() {
        toggle.text = if (on) STOP else START
        ui.paint(toggle, true, if (on) Ui.DANGER else Ui.ACCENT, 22f, 24)
        locked.forEach { it.isEnabled = !on }
    }
    private fun distance(m: Double) = if (m < 1000) "${(m / 10).roundToInt() * 10} meters" else String.format(java.util.Locale.US, "%.1f kilometers", m / 1000)

    companion object {
        const val START = "Start guidance"
        const val STOP = "Stop guidance"
        const val IDLE = "Guidance is off."
        private const val UNSUPPORTED = "This is not a supported map or GPX file."
    }
}
