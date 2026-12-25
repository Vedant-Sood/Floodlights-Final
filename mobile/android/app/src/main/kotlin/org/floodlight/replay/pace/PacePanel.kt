package org.floodlight.replay.pace

import android.annotation.SuppressLint
import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.view.Surface
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Locale
import kotlin.math.sqrt
import org.floodlight.replay.route.Geo
import org.floodlight.replay.route.Point
import org.floodlight.replay.tools.Buzz
import org.floodlight.replay.ui.Ui

/** Which way is up on the screen, from gravity. */
class Posture(private val context: Context) : SensorEventListener {
    private val sensors = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val history = TiltHistory()
    /** Tilt at [atMs] in the elapsed-realtime clock, or null when it is unknown. */
    fun up(atMs: Long): DoubleArray? = history.at(atMs)
    private var turn = Surface.ROTATION_0

    @Suppress("DEPRECATION")
    fun start() {
        turn = (if (Build.VERSION.SDK_INT >= 30) context.display else (context.getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay)?.rotation ?: Surface.ROTATION_0
        (sensors.getDefaultSensor(Sensor.TYPE_GRAVITY) ?: sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER))
            ?.let { sensors.registerListener(this, it, SensorManager.SENSOR_DELAY_UI) }
    }
    fun stop() { sensors.unregisterListener(this); history.clear() }
    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    override fun onSensorChanged(event: SensorEvent) {
        val x = event.values[0].toDouble(); val y = event.values[1].toDouble(); val z = event.values[2].toDouble()
        val size = sqrt(x * x + y * y + z * z)
        if (size < 5) return
        val (sx, sy) = when (turn) { Surface.ROTATION_90 -> -y to x; Surface.ROTATION_180 -> -x to -y; Surface.ROTATION_270 -> y to -x; else -> x to y }
        history.add(event.timestamp / 1_000_000, doubleArrayOf(sx / size, sy / size, z / size))
    }
}

/** Measures the average pace once and remembers only that length and how high the phone is held. */
class PacePanel(context: Context, ui: Ui, page: LinearLayout, private val handler: Handler, private val buzz: Buzz, private val host: Host) {
    interface Host {
        fun say(text: String)
        fun withLocation(action: (Boolean) -> Unit)
        fun active(on: Boolean)
        /** Leaves this page. */
        fun done()
    }
    private enum class State { IDLE, TEN, LONG }
    private val settings = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val sensors = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val location = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    private var state = State.IDLE
    private var counter = StepCounter()
    private var measured: Double? = null
    private lateinit var status: TextView
    private val ten: Button
    private val long: Button
    private val distance: EditText
    private val height: EditText

    val paceM: Double? get() = settings.getFloat(PACE, 0f).toDouble().takeIf { it in Pace.LENGTHS_M }
    val heightM: Double get() = settings.getFloat(HEIGHT, 1.3f).toDouble().takeIf { it in 0.3..2.2 } ?: 1.3
    /** True until the pace is measured or skipped. */
    val needed: Boolean get() = paceM == null && !settings.getBoolean(SKIPPED, false)

    private val motion = object : SensorEventListener {
        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        override fun onSensorChanged(event: SensorEvent) {
            if (state == State.IDLE || !counter.add(event.timestamp, event.values[0], event.values[1], event.values[2])) return
            buzz.tick()
            if (state == State.LONG) { status.text = "${counter.steps} paces so far."; return }
            status.text = "${counter.steps} of 10 paces."
            if (counter.steps >= 10) tenDone()
        }
    }
    private val first = mutableListOf<Point>(); private val last = ArrayDeque<Point>()
    private val fixes = object : LocationListener {
        override fun onLocationChanged(fix: Location) {
            if (state != State.LONG || !fix.hasAccuracy() || fix.accuracy > 10) return
            val at = Point(fix.latitude, fix.longitude)
            if (first.size < 3) { first.add(at); if (first.size == 3) { startCounting(); tell("GPS ready. Walk straight for at least 60 paces, then stop and select Finish.") }; return }
            last.addLast(at); if (last.size > 3) last.removeFirst()
        }
        @Deprecated("Deprecated in Java") override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
        override fun onProviderEnabled(provider: String) = Unit
        override fun onProviderDisabled(provider: String) = Unit
    }

    init {
        ui.heading(page, "Your pace", 32f)
        ui.text(page, "Floodlight can say how many paces away something is. First it needs the average length of your pace. One pace is one step.", 17f, Ui.SOFT)
        val now = ui.card(page)
        status = ui.status(now, "", 22f, 0).apply { setTextColor(Ui.TEXT) }

        val count = ui.card(page)
        ui.heading(count, "1. Walk 10 paces")
        ui.text(count, "In a clear, flat place with someone beside you, mark where you start. Hold the phone and walk normally. It ticks on each pace and tells you to stop at ten.", 17f, Ui.SOFT, top = 4)
        ten = ui.button(count, TEN, true).apply { setOnClickListener { if (state == State.TEN) stop("Stopped.") else startTen() } }
        ui.heading(count, "2. Enter the distance", top = 20)
        ui.text(count, "Measure from the start to where you stopped, with a tape measure. Meters or feet both work, such as 7.2 m or 24 ft.", 17f, Ui.SOFT, top = 4)
        distance = ui.entry(count, "Distance for 10 paces")
        height = ui.entry(count, "Height of the phone above the floor when you use it").apply { setText(String.format(Locale.US, "%.2f m", heightM)) }
        ui.button(count, "Save my pace", true).setOnClickListener { save() }

        val outside = ui.card(page)
        ui.heading(outside, "Or measure outdoors")
        ui.text(outside, "Without a tape measure, GPS can measure a longer straight walk of at least 60 paces in an open area. GPS is too rough for only 10 paces.", 17f, Ui.SOFT, top = 4)
        long = ui.button(outside, LONG).apply { setOnClickListener { if (state == State.LONG) finishLong() else host.withLocation { if (it) startLong() else tell("Precise location was not allowed.") } } }

        ui.button(page, "Skip or go back", top = 20).setOnClickListener {
            stop(""); settings.edit().putBoolean(SKIPPED, true).apply(); render(); host.done()
        }
        ui.text(page, "Distances are estimates. They assume a flat floor and can be wrong by several paces, so never rely on them to walk. Only your pace length and phone height are saved, on this phone.", 16f, Ui.SOFT, top = 16)
        render()
    }

    private fun render() {
        status.text = paceM?.let { String.format(Locale.US, "Your pace is about %.0f centimeters.", it * 100) } ?: "Your pace is not measured yet."
        paint()
    }
    private fun paint() { ten.text = if (state == State.TEN) "Stop counting" else TEN; long.text = if (state == State.LONG) "Finish" else LONG }
    private fun tell(text: String) { status.text = text; host.say(text) }

    private fun startCounting(): Boolean {
        counter = StepCounter()
        val sensor = sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: return false
        return sensors.registerListener(motion, sensor, SensorManager.SENSOR_DELAY_GAME)
    }
    fun startTen() {
        stop("")
        state = State.TEN; measured = null; host.active(true); paint()
        tell("Walk ten normal paces.")
        // Lifting the phone after the tap is not a step.
        handler.postDelayed({ if (state == State.TEN && !startCounting()) tell("This phone cannot count paces. Count ten yourself, then enter the distance.") }, 1200)
    }
    private fun tenDone() { stop(""); buzz.warn(); tell("Ten paces. Stop. Now measure the distance and enter it, or say it, such as 7 meters.") }

    @SuppressLint("MissingPermission")
    private fun startLong() {
        stop("")
        try {
            check(location.isProviderEnabled(LocationManager.GPS_PROVIDER))
            location.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, fixes, handler.looper)
        } catch (_: Exception) { tell("GPS is off or missing."); return }
        state = State.LONG; first.clear(); last.clear(); host.active(true); paint()
        tell("Stand still. Waiting for a good GPS position.")
    }
    private fun finishLong() {
        val steps = counter.steps; val start = first.toList(); val end = last.toList()
        stop("")
        val meters = if (start.size < 3 || end.size < 3) 0.0 else Geo.distance(middle(start), middle(end))
        val length = Pace.length(steps, meters)
        if (steps < 60 || meters < 30 || length == null) { tell("That was not enough for a good measurement. Try a longer straight walk."); return }
        store(length)
    }
    private fun middle(p: List<Point>) = Point(p.map { it.lat }.average(), p.map { it.lon }.average())

    fun setDistance(text: String) { distance.setText(text); save() }
    private fun save() {
        val meters = Pace.meters(distance.text.toString()); val high = Pace.meters(height.text.toString())
        if (high == null || high !in 0.3..2.2) { tell("Enter the phone height, such as 1.3 m."); return }
        settings.edit().putFloat(HEIGHT, high.toFloat()).apply()
        val length = meters?.let { Pace.length(10, it) }
        if (length == null) { tell("Enter the distance for 10 paces, between 2.5 and 13 meters."); return }
        store(length)
    }
    private fun store(length: Double) {
        settings.edit().putFloat(PACE, length.toFloat()).apply(); render(); host.say(status.text.toString() + " Saved.")
    }

    fun stop(message: String = "Stopped because you left the app.") {
        if (state == State.IDLE) return
        state = State.IDLE
        sensors.unregisterListener(motion); location.removeUpdates(fixes)
        host.active(false); paint()
        if (message.isNotEmpty()) status.text = message
    }

    companion object {
        const val PACE = "pace-m"; const val HEIGHT = "phone-height-m"; const val SKIPPED = "pace-skipped"
        private const val TEN = "Start 10 paces"
        private const val LONG = "Start a long walk"
    }
}
