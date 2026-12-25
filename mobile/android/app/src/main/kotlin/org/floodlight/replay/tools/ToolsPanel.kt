package org.floodlight.replay.tools

import android.app.AlertDialog
import android.content.Context
import android.graphics.Bitmap
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.SystemClock
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import java.util.concurrent.Executors
import org.floodlight.replay.capture.Pixels
import org.floodlight.replay.live.LivePanel
import org.floodlight.replay.live.ModelsUnavailable
import org.floodlight.replay.read.Reading
import org.floodlight.replay.ui.Ui

/** One-shot helpers: read, describe, find, color and light. Pictures stay in memory. */
class ToolsPanel(private val context: Context, private val ui: Ui, page: LinearLayout, private val handler: Handler,
                 private val live: LivePanel, private val buzz: Buzz, private val host: Host) {
    interface Host {
        /** Takes one picture, asking for the camera first when needed. */
        fun picture(done: (Bitmap?) -> Unit)
        fun active(on: Boolean)
    }
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "floodlight-reader") }
    private val title: TextView
    private val answer: TextView
    private val find: Button
    private val sensors = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private var token = 0
    private var target: String? = null
    private var describing = 0L
    private var lastCue = ""
    private var cueMs = 0L
    private var seenMs = 0L

    init {
        ui.heading(page, "Tools", 32f)
        ui.text(page, "Ask about what the phone sees", 17f, Ui.SOFT)
        val card = ui.card(page)
        title = ui.text(card, "Answer", 16f, Ui.SOFT)
        answer = ui.status(card, "Choose a tool below.", 24f, 4).apply { setTextColor(Ui.TEXT); setTextIsSelectable(false) }
        ui.button(page, "Read text", true, 16).setOnClickListener { read() }
        ui.button(page, "Describe what is around me").setOnClickListener { describe() }
        find = ui.button(page, FIND).apply { setOnClickListener { if (target != null) stop("Stopped looking.") else choose() } }
        ui.button(page, "What color is this?").setOnClickListener { color() }
        ui.button(page, "How bright is it here?").setOnClickListener { light() }
        ui.button(page, "Say that again").setOnClickListener { live.silence(); live.tell(answer.text.toString()) }
        ui.button(page, "Stop speaking").setOnClickListener { live.silence() }
        ui.text(page, "Answers can be wrong or incomplete. Do not use them for medicine labels, money, road signs or anything where a mistake could hurt you. " +
            "Reading works for printed English. Hold the page or sign about 30 centimeters away in good light.", 16f, Ui.SOFT, top = 20)
    }

    private fun begin(name: String, message: String): Int { stop(""); live.silence(); title.text = name; answer.text = message; return ++token }
    private fun reply(text: String) { answer.text = text; live.tell(text) }

    private fun read() {
        val mine = begin("Read text", "Hold still. Taking a picture.")
        host.active(true); live.tell("Hold still.")
        host.picture { picture ->
            if (mine != token) return@picture
            if (picture == null) { host.active(false); reply(NO_PICTURE); return@picture }
            answer.text = "Reading."; buzz.tick(); live.tell("Reading.")
            worker.execute {
                val text = try { Reading.recognize(context, Pixels.of(picture)).ifEmpty { "No text found. Move a little closer or further away and try again." }
                } catch (missing: ModelsUnavailable) { missing.message ?: UNAVAILABLE
                } catch (_: Exception) { UNAVAILABLE } catch (_: LinkageError) { UNAVAILABLE } catch (_: OutOfMemoryError) { "Not enough memory to read this." }
                picture.recycle()
                handler.post { if (mine == token) { host.active(false); reply(text) } }
            }
        }
    }

    private fun describe() {
        begin("Around you", "Looking around.")
        live.tell("Looking around.")
        describing = SystemClock.elapsedRealtime()
        live.borrow(true)
    }

    private fun choose() {
        val names = live.findable()
        AlertDialog.Builder(context).setTitle("Find what?").setItems(names.map { it.replaceFirstChar(Char::uppercase) }.toTypedArray()) { _, which ->
            begin("Finding: ${names[which]}", "Turn slowly with the phone in front of you.")
            target = names[which]; lastCue = ""; cueMs = SystemClock.elapsedRealtime(); seenMs = cueMs
            find.text = STOP_FIND; host.active(true); live.borrow(true)
            live.tell(answer.text.toString())
        }.setNegativeButton("Cancel", null).show()
    }

    private fun color() {
        val mine = begin("Color in the middle", "Taking a picture.")
        live.tell("Hold still.")
        host.picture { picture ->
            if (mine != token) return@picture
            reply(if (picture == null) NO_PICTURE else Colors.middle(Pixels.of(picture)).replaceFirstChar(Char::uppercase) + ". Lighting can change this.")
            picture?.recycle()
        }
    }

    private fun light() {
        val mine = begin("Light", "Checking the light.")
        val sensor = sensors.getDefaultSensor(Sensor.TYPE_LIGHT) ?: run { reply("This phone has no light sensor."); return }
        val listener = object : SensorEventListener {
            override fun onAccuracyChanged(s: Sensor?, accuracy: Int) = Unit
            override fun onSensorChanged(event: SensorEvent) {
                sensors.unregisterListener(this)
                if (mine == token) reply("${Colors.light(event.values[0])} in front of the screen.")
            }
        }
        sensors.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_UI)
        handler.postDelayed({ sensors.unregisterListener(listener); if (mine == token && answer.text == "Checking the light.") reply("The light sensor did not answer.") }, 3000)
    }

    /** Called several times a second while the screen is visible. */
    fun tick() {
        val now = SystemClock.elapsedRealtime()
        if (describing > 0) {
            val problem = live.problem()
            // A second of pictures gives steadier results than the first one.
            val scene = if (live.readyForMs() > 1200) live.scene() else null
            if (problem != null || scene != null || now - describing > 15_000) {
                describing = 0; live.borrow(false); reply(scene ?: problem ?: "The camera gave no picture.")
            }
        }
        val wanted = target ?: return
        live.problem()?.let { stop(it); live.tell(it); return }
        val cue = live.locate(wanted)
        if (cue != null) {
            seenMs = now
            if (now - cueMs < 1500 || (cue == lastCue && now - cueMs < 4000)) return
            lastCue = cue; cueMs = now; answer.text = cue
            if ("straight ahead" in cue) buzz.tick()
            live.tell(cue, 1500)
        } else if (now - seenMs > 6000 && now - cueMs > 9000) { cueMs = now; lastCue = ""; answer.text = "Not seen yet. Keep turning slowly."; live.tell(answer.text.toString()) }
    }

    fun stop(message: String = "") {
        token++
        if (target != null || describing > 0) live.borrow(false)
        target = null; describing = 0; find.text = FIND
        host.active(false)
        if (message.isNotEmpty()) answer.text = message
    }
    fun destroy() { stop(); worker.shutdown() }

    private companion object {
        const val FIND = "Find an object"
        const val STOP_FIND = "Stop finding"
        const val NO_PICTURE = "The camera gave no picture. Check the camera permission and try again."
        const val UNAVAILABLE = "Reading is not available in this build."
    }
}
