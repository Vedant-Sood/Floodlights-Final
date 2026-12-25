package org.floodlight.replay.route

import android.Manifest
import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.SystemClock
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import java.util.concurrent.Executors
import kotlin.math.roundToInt
import org.floodlight.replay.ui.Ui

/** Follows a route file chosen by the user. Nothing about the route or position is stored or sent. */
class RoutePanel(private val context: Context, ui: Ui, page: LinearLayout, private val handler: Handler, private val host: Host) {
    interface Host {
        fun chooseFile()
        fun askForLocation()
        fun say(text: String)
        fun active(on: Boolean)
    }
    private val loader = Executors.newSingleThreadExecutor()
    private val manager = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    private var route: Route? = null
    private var guide: Guidance? = null
    private var practice: List<Fix>? = null
    private var practiceAt = 0
    private var startedMs = 0L
    private var lastFixMs = -1L
    private var lost = false
    private val cue: TextView
    private val position: TextView
    private val file: TextView
    private val toggle: Button
    private val pick: Button
    private val rehearse: Button
    val isOn get() = guide != null

    private val listener = object : LocationListener {
        override fun onLocationChanged(location: Location) = moved(location)
        // Required on Android 10 and older, where these have no default.
        @Deprecated("Deprecated in Java") override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
        override fun onProviderEnabled(provider: String) = Unit
        override fun onProviderDisabled(provider: String) = Unit
    }

    init {
        ui.heading(page, "Route", 32f)
        ui.text(page, "Follow a saved walking route", 17f, Ui.SOFT)
        val now = ui.card(page)
        ui.text(now, "Next", 16f, Ui.SOFT)
        cue = ui.status(now, IDLE, 26f, 0).apply { setTextColor(Ui.TEXT); setTypeface(typeface, Typeface.BOLD) }
        position = ui.text(now, "Location is off.", 17f, Ui.SOFT, top = 8)
        toggle = ui.button(page, START, true, 16).apply { setOnClickListener { if (isOn) stop("Guidance stopped.") else begin() } }
        val choose = ui.card(page)
        ui.heading(choose, "Your route")
        file = ui.status(choose, "No route chosen.", 17f, 4)
        pick = ui.button(choose, "Choose a route file").apply {
            setOnClickListener {
                try { host.chooseFile() } catch (_: ActivityNotFoundException) { file.text = "This phone has no file picker." }
            }
        }
        rehearse = ui.button(choose, "Practice with a made-up route").apply { setOnClickListener { rehearse() } }
        ui.text(page, "Uses GPX files, which many walking and map apps can export. ${Guidance.CAUTION} " +
            "Most files do not mark crossings, so Floodlight may not mention them. GPS can be many meters wrong. " +
            "The route and your position stay on this phone and are forgotten when you close the app.", 16f, Ui.SOFT, top = 20)
        paint()
    }

    fun chosen(uri: Uri) {
        file.text = "Reading the route."
        loader.execute {
            var message: String
            var read: Route? = null
            try {
                read = checkNotNull(context.contentResolver.openInputStream(uri)).use { RouteFile.read(it) }
                val bends = read.steps.count { it.action != "arrive" }
                message = "Route ready: about ${distance(read.totalM)}, $bends marked ${if (bends == 1) "point" else "points"}."
            } catch (failure: IllegalArgumentException) {
                message = failure.message?.takeIf { it.endsWith(".") } ?: "This is not a supported GPX file."
            } catch (_: Exception) { message = "This is not a supported GPX file."
            } catch (_: OutOfMemoryError) { message = "The file is too large." }
            handler.post { if (!isOn) { route = read; file.text = message; paint() } }
        }
    }

    private fun begin() {
        if (route == null) { cue.text = "Choose a route file first."; return }
        if (context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            host.askForLocation(); return
        }
        follow()
    }

    /** After the permission question. */
    fun permission(granted: Boolean) { if (granted) follow() else cue.text = "Guidance needs precise location. Permission was not given." }

    @SuppressLint("MissingPermission")
    private fun follow() {
        val chosen = route ?: return
        if (isOn) return
        try {
            check(manager.isProviderEnabled(LocationManager.GPS_PROVIDER))
            manager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, listener, handler.looper)
        } catch (_: Exception) { cue.text = "GPS is off or missing. Turn on location in the phone's settings."; return }
        open(chosen, null)
    }

    private fun rehearse() {
        if (isOn) return
        // Synthetic points on the equator, the same as examples/practice.json and practice.gpx.
        val points = listOf(Point(0.0, 0.0), Point(0.00036, 0.0), Point(0.00072, 0.0), Point(0.00072, 0.00036))
        val walk = listOf(0.0 to 0.0, 0.0002 to 0.0, 0.00044 to 0.0, 0.00072 to 0.0001, 0.00072 to 0.00035)
        open(RouteFile.build(points, mapOf(1 to "crossing", 2 to "right")),
            walk.mapIndexed { i, (lat, lon) -> Fix(Point(lat, lon), 5.0, null, 5000L * i) })
    }

    private fun open(chosen: Route, fixes: List<Fix>?) {
        guide = Guidance(chosen); practice = fixes; practiceAt = 0
        startedMs = SystemClock.elapsedRealtime(); lastFixMs = -1; lost = false
        host.active(true)
        position.text = if (fixes == null) "Waiting for GPS." else "Practice only. Made-up route and positions."
        tell(if (fixes == null) Guidance.CAUTION else "Practice only. ${Guidance.CAUTION}")
        paint()
    }

    @JvmOverloads fun stop(message: String = IDLE) {
        if (!isOn) return
        manager.removeUpdates(listener)
        guide = null; practice = null
        host.active(false)
        cue.text = message; position.text = "Location is off."
        paint()
    }

    fun destroy() { stop(); loader.shutdown() }
    fun describe(): String = if (isOn) "Route: ${guide?.next}" else "No active route."

    private fun moved(location: Location) {
        val time = location.elapsedRealtimeNanos / 1_000_000
        val at = try { Point(location.latitude, location.longitude) } catch (_: IllegalArgumentException) { return }
        val accuracy = if (location.hasAccuracy()) location.accuracy.toDouble() else 1000.0
        // Below walking speed the reported direction is mostly noise.
        val heading = location.bearing.toDouble().takeIf { location.hasBearing() && location.hasSpeed() && location.speed >= 0.5f }
        position.text = "Position within about ${accuracy.roundToInt()} meters."
        accept(Fix(at, accuracy, heading, time))
    }

    private fun accept(fix: Fix) {
        val current = guide ?: return
        lastFixMs = maxOf(lastFixMs, fix.tMs); lost = false
        val message = current.update(fix, SystemClock.elapsedRealtime())
        if (message != null) tell(message) else if (current.next != cue.text.toString()) quietly(current.next)
        if (current.arrived) stop(current.next)
    }

    /** Called several times a second while the screen is visible. */
    fun tick() {
        if (!isOn) return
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

    private fun tell(text: String) { cue.text = text; host.say(text) }

    /** Distances count down on screen without a screen reader reading each one. */
    private fun quietly(text: String) {
        val mode = cue.accessibilityLiveRegion
        cue.accessibilityLiveRegion = android.view.View.ACCESSIBILITY_LIVE_REGION_NONE
        cue.text = text
        cue.accessibilityLiveRegion = mode
    }

    private fun paint() {
        toggle.text = if (isOn) STOP else START
        ui().paint(toggle, true, if (isOn) Ui.DANGER else Ui.ACCENT, 22f, 24)
        pick.isEnabled = !isOn; rehearse.isEnabled = !isOn
    }
    private fun ui() = Ui(context)
    private fun distance(m: Double) = if (m < 1000) "${(m / 10).roundToInt() * 10} meters" else String.format(java.util.Locale.US, "%.1f kilometers", m / 1000)

    companion object {
        const val START = "Start guidance"
        const val STOP = "Stop guidance"
        const val IDLE = "Guidance is off."
    }
}
