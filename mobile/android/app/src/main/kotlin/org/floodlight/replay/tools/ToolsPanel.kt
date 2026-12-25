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
import java.io.FileNotFoundException
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicBoolean
import org.floodlight.replay.artifact.ArtifactRegistry
import org.floodlight.replay.artifact.OfflineArtifactSource
import org.floodlight.replay.capture.Pixels
import org.floodlight.replay.live.LiveModel
import org.floodlight.replay.live.LivePanel
import org.floodlight.replay.live.ModelsUnavailable
import org.floodlight.replay.live.OrtModels
import org.floodlight.replay.read.Reading
import org.floodlight.replay.rooms.Rooms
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
    private var rooms: Rooms? = null
    private var room: String? = null
    private var roomMs = 0L
    private var roomOnly = false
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
        ui.button(page, "Say that again").setOnClickListener { live.again() }
        ui.button(page, "Stop speaking").setOnClickListener { live.silence() }
        ui.text(page, "Answers can be wrong or incomplete. Do not use them for medicine labels, money, road signs or anything where a mistake could hurt you. " +
            "Reading works for printed English. Hold the page or sign about 30 centimeters away in good light.", 16f, Ui.SOFT, top = 20)
    }

    private fun begin(name: String, message: String): Int { stop(""); live.silence(); title.text = name; answer.text = message; return ++token }
    private fun reply(text: String) { answer.text = text; live.tell(text) }

    fun read() {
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

    @JvmOverloads fun describe(only: Boolean = false) {
        begin(if (only) "Room" else "Around you", "Looking around.")
        live.tell("Looking around.")
        describing = SystemClock.elapsedRealtime(); roomOnly = only
        watchRooms()
        live.borrow(true)
    }

    private fun choose() {
        val names = roomNames() + live.findable()
        AlertDialog.Builder(context).setTitle("Find what?").setItems(names.map { it.replaceFirstChar(Char::uppercase) }.toTypedArray()) { _, which ->
            find(names[which])
        }.setNegativeButton("Cancel", null).show()
    }

    fun find(name: String) {
        begin("Finding: $name", "Turn slowly with the phone in front of you.")
        target = name; lastCue = ""; cueMs = SystemClock.elapsedRealtime(); seenMs = cueMs
        find.text = STOP_FIND; host.active(true); live.borrow(true)
        if (name in roomNames()) watchRooms()
        live.tell("Finding: $name. ${answer.text}")
    }

    private val groups by lazy { try { context.assets.open("rooms.csv").bufferedReader().use { Rooms.parse(it.readText()) } } catch (_: java.io.IOException) { emptyMap() } }
    fun roomNames(): List<String> = groups.keys.toList()

    /** Keeps [room] current until the tool stops. Without the model, only recognized things name a room. */
    private fun watchRooms() {
        val mine = token
        room = null; roomMs = 0
        val busy = AtomicBoolean(true)
        worker.execute {
            val opened = try { Rooms(openRooms(context), groups) } catch (_: Exception) { null } catch (_: LinkageError) { null } catch (_: OutOfMemoryError) { null }
            handler.post { if (mine == token && opened != null) { rooms = opened; busy.set(false) } else opened?.let { worker.execute { it.close() } } }
        }
        live.peek = { turn, width, height, bgr ->
            if (busy.compareAndSet(false, true)) {
                val input = Rooms.input(turn, width, height, bgr); val model = rooms
                try { worker.execute {
                    val guess = try { model?.look(input) } catch (_: Exception) { null }
                    busy.set(false)
                    handler.post { if (mine == token) { room = guess; roomMs = SystemClock.elapsedRealtime() } }
                } } catch (_: RejectedExecutionException) { }
            }
        }
    }
    /** The room suggested by the picture, or by a thing such as a toilet or bed. */
    private fun roomNow(): String? =
        Rooms.SIGNS.entries.firstOrNull { (name, things) -> name != "dining room" && things.any { live.locate(it) != null } }?.key
            ?: room?.takeIf { SystemClock.elapsedRealtime() - roomMs < 3000 }

    private fun locateRoom(name: String): String? {
        Rooms.SIGNS[name]?.forEach { thing -> live.locate(thing)?.let { return "$it That suggests a $name." } }
        val now = roomNow() ?: return null
        return if (now == name) "This looks like ${withArticle(name)}." else null
    }
    private fun withArticle(name: String) = when { name == "stairs" -> "stairs. Be careful"; name[0] in "aeiou" -> "an $name"; else -> "a $name" }

    fun color() {
        val mine = begin("Color in the middle", "Taking a picture.")
        live.tell("Hold still.")
        host.picture { picture ->
            if (mine != token) return@picture
            reply(if (picture == null) NO_PICTURE else Colors.middle(Pixels.of(picture)).replaceFirstChar(Char::uppercase) + ". Lighting can change this.")
            picture?.recycle()
        }
    }

    fun light() {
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
            val waiting = roomMs == 0L && now - describing < 6000
            val place = roomNow()?.let { "This looks like ${withArticle(it)}." }
            val scene = if (now - describing > 1200 && live.readyForMs() > 1200 && !waiting) live.scene()?.let { seen ->
                if (roomOnly) place ?: "I cannot tell what kind of room this is. Turn slowly and ask again." else listOfNotNull(place, seen).joinToString(" ")
            } else null
            if (problem != null || scene != null || now - describing > 15_000) {
                stop(); reply(scene ?: problem ?: "The camera gave no picture.")
            }
        }
        val wanted = target ?: return
        live.problem()?.let { stop(it); live.tell(it); return }
        val isRoom = wanted in groups
        val cue = if (isRoom) locateRoom(wanted) else live.locate(wanted)
        if (cue != null) {
            seenMs = now
            if (now - cueMs < 1500 || (cue == lastCue && now - cueMs < 4000)) return
            lastCue = cue; cueMs = now; answer.text = cue
            if ("straight ahead" in cue) buzz.tick()
            live.tell(cue, 1500)
        } else if (now - seenMs > 6000 && now - cueMs > 9000) { cueMs = now; lastCue = ""; answer.text = if (isRoom) roomNow()?.let { "Not yet. This looks like ${withArticle(it)}." } ?: "Not seen yet. Keep turning slowly." else "Not seen yet. Keep turning slowly."; live.tell(answer.text.toString()) }
    }

    fun stop(message: String = "") {
        token++
        live.peek = null; room = null
        rooms?.let { ended -> rooms = null; worker.execute { ended.close() } }
        if (target != null || describing > 0) live.borrow(false)
        target = null; describing = 0; find.text = FIND
        host.active(false)
        if (message.isNotEmpty()) answer.text = message
    }
    fun destroy() { stop(); worker.shutdown() }

    companion object {
        /** Slow; not for the main thread. */
        @JvmStatic fun openRooms(context: Context): LiveModel {
            val registry = context.assets.open("rooms-artifacts.csv").bufferedReader().use(ArtifactRegistry::parse)
            return OrtModels.open(registry, OfflineArtifactSource { identity ->
                try { context.assets.open("models/${identity.id}.onnx") } catch (_: FileNotFoundException) { null }
            }, "rooms", 1)
        }
        const val FIND = "Find an object or room"
        const val STOP_FIND = "Stop finding"
        const val NO_PICTURE = "The camera gave no picture. Check the camera permission and try again."
        const val UNAVAILABLE = "Reading is not available in this build."
    }
}
