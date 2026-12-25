package org.floodlight.replay.live

import android.content.Context
import android.graphics.BitmapFactory
import android.os.Build
import android.os.Handler
import android.os.PowerManager
import android.os.SystemClock
import android.graphics.Typeface
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.accessibility.AccessibilityManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import java.io.FileNotFoundException
import java.util.Locale
import java.util.concurrent.Executors
import org.floodlight.replay.artifact.ArtifactRegistry
import org.floodlight.replay.artifact.OfflineArtifactSource
import org.floodlight.replay.capture.LiveCapturePipeline
import org.floodlight.replay.pace.Posture
import org.floodlight.replay.pace.Ranger
import org.floodlight.replay.perception.PerceptionWorker.Status
import org.floodlight.replay.tools.Buzz
import org.floodlight.replay.ui.Ui
import org.floodlight.replay.yolox.YoloXFixtureAdapter.ClassSpec

/** The experimental live AI section of the screen. Main thread only, except the capture sink. */
class LivePanel(
    private val context: Context,
    private val ui: Ui,
    assist: LinearLayout,
    settings: LinearLayout,
    private val capture: LiveCapturePipeline,
    private val handler: Handler,
    private val host: Host,
    tones: AlertVoice.ToneFactory,
    private val buzz: Buzz,
) {
    interface Host {
        /** Starts permitted sensors or asks for permission; the panel only consumes their data. */
        fun startSensors()
        fun stopSensors()
        fun keepScreenOn(on: Boolean)
        fun paceM(): Double?
        fun phoneHeightM(): Double
    }
    private enum class State { OFF, LOADING, ON }
    private val loader = Executors.newSingleThreadExecutor { Thread(it, "floodlight-model-loader") }
    private var state = State.OFF
    private var run = 0L
    private var session: LiveSession? = null
    private var voice: AlertVoice? = null
    private val posture = Posture(context)
    /** False for an external camera, whose tilt the phone cannot know. */
    var phoneCamera = true
    private var borrowed = false
    private var wantSmall = false
    private var failure: String? = null
    private val toneFactory = tones
    private var cameraGeneration = -1L
    private var audioGeneration = -1L
    private var fov = Double.NaN to Double.NaN
    private var lastRender = 0L

    private val settingsStore = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val toggle: Button
    private val speak: Switch
    private val status: TextView
    private val note: TextView
    private val speechStatus: TextView
    private val alertCard: LinearLayout
    private val alertLabel: TextView
    private val alertText: TextView
    private val objectsText: TextView
    private val floorText: TextView
    private val soundsText: TextView
    private val results: TextView
    private val check: Button
    private val checkStatus: TextView

    init {
        val state = ui.card(assist)
        status = ui.status(state, OFF, 26f, 0).apply { setTextColor(Ui.TEXT); setTypeface(typeface, Typeface.BOLD) }
        note = ui.text(state, "Point the back camera ahead and start.", 17f, Ui.SOFT, top = 4)
        toggle = ui.button(assist, START, true, 16).apply {
            minimumHeight = ui.dp(104)
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                if (this@LivePanel.state == State.OFF) start() else stop(STOPPED)
            }
        }
        paintToggle()
        val how = ui.card(assist)
        speak = ui.switch(how, "Speak alerts")
        ui.switch(how, "Vibrate with alerts").apply { isChecked = buzz.on; setOnCheckedChangeListener { _, on -> buzz.on = on; if (on) buzz.warn() } }

        alertCard = ui.card(assist)
        alertLabel = ui.text(alertCard, "Latest alert", 16f, Ui.SOFT)
        alertText = ui.text(alertCard, NO_ALERT, 28f, bold = true)

        val around = ui.card(assist)
        ui.heading(around, "Around you")
        objectsText = row(around, "Objects")
        floorText = row(around, "Floor and obstacles")
        soundsText = row(around, "Sounds")
        idleRows()

        ui.heading(settings, "Spoken alerts", top = 20)
        val speech = ui.card(settings, 12)
        ui.text(speech, "Alerts are a short tone and a phrase such as “Chair, 12 o'clock.” The words go to this phone's " +
            "own speech engine, which is a separate app. Only voices that work without the internet are used.", 17f, Ui.SOFT)
        ui.button(speech, "Play example alert").setOnClickListener { playExample() }
        speechStatus = ui.status(speech, "Spoken alerts: off.")

        ui.heading(settings, "Technical details", top = 24)
        val technical = ui.card(settings, 12)
        results = ui.text(technical, "No live results.", 16f, Ui.SOFT)
        check = ui.button(technical, "Run AI model check (generated picture and tone)").apply { setOnClickListener { runCheck() } }
        checkStatus = ui.status(technical, "AI model check not started.")

        speak.setOnCheckedChangeListener { _, on ->
            settingsStore.edit().putBoolean(SPEAK, on).apply()
            // A voice opened for an answer is replaced, so its status is shown.
            closeVoice()
            if (on) openVoice()
        }
        speak.isChecked = settingsStore.getBoolean(SPEAK, false)
    }

    private fun row(parent: LinearLayout, name: String): TextView {
        ui.text(parent, name, 16f, Ui.SOFT, top = 12)
        return ui.text(parent, "", 20f, bold = true)
    }
    private fun idleRows() { for (view in listOf(objectsText, floorText, soundsText)) view.text = "Not running" }
    private fun paintToggle() {
        val off = state == State.OFF
        toggle.text = if (off) START else STOP
        ui.paint(toggle, true, if (off) Ui.ACCENT else Ui.DANGER, 26f, 28)
    }
    private fun say(title: String, detail: String) { status.text = title; note.text = detail }

    val isOn: Boolean get() = state != State.OFF
    fun describe(): String = "Assist: ${status.text}. ${note.text}"

    private fun load(): LiveInference {
        val registry = context.assets.open("core-artifacts.csv").bufferedReader().use(ArtifactRegistry::parse)
        val source = OfflineArtifactSource { identity ->
            try { context.assets.open("models/${identity.id}.onnx") } catch (_: FileNotFoundException) { null }
        }
        models = OrtModels.load(registry, source)
        return LiveInference(models!!, labels("coco-labels.csv"), labels("findable-labels.csv"))
    }
    private fun labels(name: String) = LiveLabels.objects(context.assets.open(name).bufferedReader().use { it.readText() })
    /** Loader thread only. */
    private var models: LiveModelSet? = null

    private fun start() {
        val mine = ++run
        state = State.LOADING; failure = null
        paintToggle()
        say("Starting", "Loading the AI models.")
        loader.execute {
            var failure: String? = null
            var opened: LiveSession? = null
            var set: LiveModelSet? = null
            try {
                val inference = load()
                set = models
                val sounds = LiveLabels.sounds(context.assets.open("yamnet-labels.txt").bufferedReader().use { it.readText() })
                opened = LiveSession(inference, sounds, SystemClock::elapsedRealtimeNanos)
            } catch (missing: ModelsUnavailable) { failure = missing.message
            } catch (_: Exception) { failure = "The models could not start."
            } catch (_: LinkageError) { failure = "The model runtime is not supported on this phone."
            } catch (_: OutOfMemoryError) { failure = "Not enough memory for the models." }
            models = null
            val weights = set
            handler.post {
                if (mine != run || state != State.LOADING) { opened?.close { weights?.close() } ?: weights?.close(); return@post }
                if (opened == null) { this.failure = failure ?: "Assist is not available."; stop("Not available", failure ?: ""); return@post }
                begin(opened, weights!!)
            }
        }
    }

    private var active: LiveModelSet? = null

    private fun begin(opened: LiveSession, weights: LiveModelSet) {
        session = opened; active = weights; state = State.ON
        opened.lookForSmall(wantSmall)
        updateRanger()
        if (cameraGeneration >= 0) opened.cameraStart(cameraGeneration, fov.first, fov.second)
        if (audioGeneration >= 0) opened.audioStart(audioGeneration)
        capture.setSink(object : LiveCapturePipeline.Sink {
            override fun wantsFrame() = opened.wantsFrame()
            override fun camera(generation: Long, captureNs: Long, rotation: Int, width: Int, height: Int, bgr: ByteArray) {
                peek?.invoke(rotation, width, height, bgr)
                opened.frame(generation, captureNs, rotation, width, height, bgr)
            }
            override fun audio(generation: Long, samples: ShortArray, count: Int, startFrame: Long, anchorFrame: Long, anchorNs: Long) =
                opened.audio(generation, samples, count, startFrame, anchorFrame, anchorNs)
        })
        capture.setEnabled(true)
        host.keepScreenOn(true)
        say(RUNNING, "Experimental. It can miss hazards. Silence never means the way is clear.")
        host.startSensors()
    }

    /** Safe to call in any state. Loaded models are freed after running work returns. */
    @JvmOverloads
    fun stop(title: String = STOPPED, detail: String = "Camera and microphone are off.") {
        if (state == State.OFF) return
        run++
        state = State.OFF; borrowed = false
        posture.stop()
        capture.setSink(null)
        voice?.stop()
        session?.let { ended -> val weights = active; ended.close { weights?.close() } }
        // A spoken command may have started the microphone before the models loaded.
        host.stopSensors()
        if (session != null) capture.setEnabled(false)
        session = null; active = null
        host.keepScreenOn(false)
        paintToggle()
        say(title, detail)
        results.text = "No live results."
        idleRows()
        showAlert(null)
    }

    fun cameraFov(horizontal: Double, vertical: Double) {
        fov = horizontal to vertical
        if (cameraGeneration >= 0) session?.cameraStart(cameraGeneration, horizontal, vertical)
    }
    fun cameraStarted(generation: Long) { cameraGeneration = generation; session?.cameraStart(generation, fov.first, fov.second) }
    fun audioStarted(generation: Long) { audioGeneration = generation; session?.audioStart(generation) }
    fun cameraStopped() { cameraGeneration = -1; session?.cameraStop() }
    fun audioStopped() { audioGeneration = -1; session?.audioStop() }

    /** Stops a spoken alert. Returns false when none was playing. */
    fun silence(): Boolean { val speaking = voice?.playing != null; waiting = null; voice?.stop(); return speaking }
    /** While the app listens for a command, only hazard warnings are spoken. */
    var listening = false

    private fun openVoice() {
        if (voice == null) voice = AlertVoice(context, handler, toneFactory, { session?.outputActive(it) },
            { if (speak.isChecked) speechStatus.text = "Spoken alerts: $it" })
        if (speak.isChecked) speechStatus.text = "Spoken alerts: starting the speech engine."
    }
    private fun closeVoice() { voice?.close(); voice = null; speechStatus.text = "Spoken alerts: off." }

    private fun playExample() {
        val output = voice
        if (output == null || !speak.isChecked) { speechStatus.text = "Spoken alerts: off. Turn on Speak alerts first."; return }
        output.play(LiveAlert("Example only. Chair, 12 o'clock.", AlertSeverity.WARNING, "example", 0, Long.MAX_VALUE))
    }

    /** Called after the pace or phone height may have changed. */
    fun updateRanger() {
        val current = session ?: return
        current.ranger = host.paceM()?.let { Ranger(it, host.phoneHeightM()) { posture.up } }
        if (current.ranger != null && phoneCamera) posture.start()
    }

    fun turnOn() { if (state == State.OFF) start() }
    fun speakAlerts(on: Boolean) { speak.isChecked = on }
    /** Copies pictures for a tool. Camera thread; the bytes may be used only during the call. */
    @Volatile var peek: ((turn: Int, width: Int, height: Int, bgr: ByteArray) -> Unit)? = null

    /** Turns Assist on for a tool, and off again if only the tool wanted it. */
    fun borrow(on: Boolean) {
        wantSmall = on; session?.lookForSmall(on)
        if (on) { if (state == State.OFF) { start(); borrowed = true } } else if (borrowed) stop()
    }
    /** Why a tool cannot get results, or null while it still may. */
    fun problem(): String? = if (state == State.OFF) failure ?: "The camera stopped." else null
    fun readyForMs(): Long = session?.readyForMs() ?: 0
    fun scene(): String? = session?.scene()
    fun locate(label: String): String? = session?.locate(label)
    fun findable(): List<String> = try { (labels("coco-labels.csv") + labels("findable-labels.csv")).map { it.label }.filter { it !in ROAD }.sorted() } catch (_: java.io.IOException) { emptyList() }

    /** Speaks an answer the user asked for. Hazard warnings go first. A running screen reader reads the page itself. */
    @JvmOverloads fun tell(text: String, forMs: Long = 8000) {
        last = text
        if (listening) return
        val reader = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
        if (reader.isTouchExplorationEnabled) return
        if (voice == null) openVoice()
        val now = SystemClock.elapsedRealtime()
        val cue = LiveAlert(text.take(3500), AlertSeverity.INFO, AlertVoice.ANSWER + ++answers, now, now + forMs)
        session?.announce(cue) ?: run { waiting = cue }
    }
    private var last = "Nothing to repeat."
    fun again() { silence(); tell(last) }
    private var answers = 0L
    private var waiting: LiveAlert? = null

    /** Called several times a second while the screen is visible. */
    fun tick() {
        waiting?.let { cue ->
            val output = voice
            if (output == null || cue.expiresMs < SystemClock.elapsedRealtime()) waiting = null
            else if (output.playing == null) { waiting = null; output.play(cue) }
        }
        val current = session ?: return
        val alert = current.nextAlert(voice?.playing)
        if (alert != null) {
            val answer = alert.key.startsWith(AlertVoice.ANSWER)
            if (!answer) { showAlert(alert); if (alert.severity == AlertSeverity.CRITICAL) buzz.stop() else buzz.warn() }
            if (if (answer) !listening else speak.isChecked) voice?.play(alert)
        }
        val now = SystemClock.elapsedRealtime()
        if (now - lastRender < 500) return
        lastRender = now
        val heat = if (Build.VERSION.SDK_INT >= 29)
            (context.getSystemService(Context.POWER_SERVICE) as PowerManager).currentThermalStatus else 0
        current.depthEnabled = heat < 3 // THERMAL_STATUS_SEVERE
        if (heat >= 4) { stop("Stopped", "The phone is too hot. Let it cool down."); return }
        val shown = current.snapshot()
        put(results, render(shown, heat))
        renderRows(shown, heat)
    }

    private fun render(s: LiveSnapshot, heat: Int): String {
        val lines = mutableListOf<String>()
        lines += when {
            s.vision == null -> "Objects: waiting for the camera."
            s.vision != Status.READY -> "Objects: unavailable (${s.vision.name.lowercase(Locale.ROOT)})."
            s.objects.isEmpty() -> "Objects: none recognized. This does not mean the way is clear."
            else -> "Objects: " + s.objects.joinToString("; ") + "."
        }
        s.issue?.let { lines += it.text }
        lines += when {
            heat >= 3 -> "Depth: paused because the phone is hot."
            s.depth == null -> "Depth: waiting for the camera."
            s.depth != Status.READY -> "Depth: unavailable (${s.depth.name.lowercase(Locale.ROOT)})."
            s.terrain.isEmpty() -> "Depth: no pattern recognized. This does not mean the ground is level."
            else -> "Depth: " + s.terrain.joinToString("; ") + "."
        }
        lines += when {
            s.audio == null -> "Sounds: waiting for the microphone."
            s.audio == Status.BUSY -> "Sounds: paused during the app's own sound."
            s.audio != Status.READY -> "Sounds: unavailable (${s.audio.name.lowercase(Locale.ROOT)})."
            s.sounds.isEmpty() -> "Sounds: no listed warning sound recognized."
            else -> "Sounds: " + s.sounds.joinToString("; ") + "."
        }
        lines += String.format(Locale.US,
            "Timing: objects %.1f per second, %d ms work, %d ms old; depth %d ms work, %d ms old; sound %d ms work, %d ms old, %d restarts. Camera steady: %s. Heat level %d.",
            s.visionFps, s.visionMs, s.visionAgeMs, s.depthMs, s.depthAgeMs, s.audioMs, s.audioAgeMs, s.audioRestarts,
            if (s.cameraStable) "yes" else "no", heat)
        return lines.joinToString("\n")
    }

    /** Unchanged or hidden text is left alone, so a screen reader is not disturbed. */
    private fun put(view: TextView, value: String) { if (view.text.toString() != value) view.text = value }

    private fun showAlert(alert: LiveAlert?) {
        val color = when (alert?.severity) {
            null -> Ui.SURFACE
            AlertSeverity.CRITICAL -> Ui.DANGER
            else -> Ui.ACCENT
        }
        alertCard.background = ui.shape(color)
        alertLabel.setTextColor(if (alert == null) Ui.SOFT else Ui.INK)
        alertText.setTextColor(if (alert == null) Ui.TEXT else Ui.INK)
        alertText.text = alert?.text ?: NO_ALERT
        // With speech off, let a screen reader announce alerts instead.
        alertText.accessibilityLiveRegion =
            if (!speak.isChecked) View.ACCESSIBILITY_LIVE_REGION_ASSERTIVE else View.ACCESSIBILITY_LIVE_REGION_NONE
    }

    private fun renderRows(s: LiveSnapshot, heat: Int) {
        fun line(status: Status?, items: List<String>, empty: String) = when {
            status == null -> "Waiting"
            status == Status.BUSY -> "Paused while the app speaks"
            status != Status.READY -> "Not available"
            items.isEmpty() -> empty
            else -> items.joinToString("\n")
        }
        put(objectsText, s.issue?.text ?: line(s.vision, s.objects.map { it.replace(PERCENT, "") }, "Nothing recognized"))
        put(floorText, if (heat >= 3) "Paused; the phone is hot" else line(s.depth, s.terrain, "Nothing recognized"))
        put(soundsText, line(s.audio, s.sounds, "No warning sounds recognized"))
    }

    private fun runCheck() {
        if (state != State.OFF) { checkStatus.text = "Stop Assist before the model check."; return }
        check.isEnabled = false; toggle.isEnabled = false
        checkStatus.text = "Running the AI model check."
        loader.execute {
            val message = try {
                val inference = load()
                try {
                    val picture = context.assets.open("live-check.png").use(BitmapFactory::decodeStream)
                    val pixels = IntArray(picture.width * picture.height)
                    picture.getPixels(pixels, 0, picture.width, 0, 0, picture.width, picture.height)
                    LiveModelCheck.run(inference, picture.width, picture.height, pixels,
                        context.assets.open("live-check.csv").bufferedReader().use { it.readText() })
                } finally { models?.close() }
            } catch (missing: ModelsUnavailable) { "AI model check unavailable. ${missing.message}"
            } catch (_: Exception) { "AI model check failed. The models could not run."
            } catch (_: LinkageError) { "AI model check unavailable. The model runtime is not supported on this phone." }
            models = null
            handler.post { checkStatus.text = message; check.isEnabled = true; toggle.isEnabled = true }
        }
    }

    fun destroy() { stop(); closeVoice(); loader.shutdown() }

    private companion object {
        const val START = "Start"
        const val STOP = "Stop"
        const val OFF = "Off"
        const val RUNNING = "Watching and listening"
        const val STOPPED = "Stopped"
        const val NO_ALERT = "No alerts yet"
        const val SPEAK = "speak-alerts"
        private val ROAD = setOf("traffic light", "car", "bus", "truck", "train", "motorcycle")
        val PERCENT = Regex(" [0-9]+ percent")
    }
}

object LiveLabels {
    /** Rows of id|label|minimum score. */
    fun objects(text: String): List<ClassSpec> = rows(text).map { ClassSpec(it[0].toInt(), it[1], it[2].toFloat()) }
    /** Rows of index|label. */
    fun sounds(text: String): List<Pair<Int, String>> = rows(text).map { it[0].toInt() to it[1] }
    private fun rows(text: String) = text.lines().filter { it.isNotBlank() && !it.startsWith("#") }.map { it.trim().split('|') }
}
