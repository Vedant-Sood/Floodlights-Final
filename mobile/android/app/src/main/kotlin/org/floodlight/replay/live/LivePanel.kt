package org.floodlight.replay.live

import android.content.Context
import android.graphics.BitmapFactory
import android.os.Build
import android.os.Handler
import android.os.PowerManager
import android.os.SystemClock
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.TextView
import java.io.FileNotFoundException
import java.util.Locale
import java.util.concurrent.Executors
import org.floodlight.replay.artifact.ArtifactRegistry
import org.floodlight.replay.artifact.OfflineArtifactSource
import org.floodlight.replay.capture.LiveCapturePipeline
import org.floodlight.replay.perception.PerceptionWorker.Status
import org.floodlight.replay.yolox.YoloXFixtureAdapter.ClassSpec

/** The experimental live AI section of the screen. Main thread only, except the capture sink. */
class LivePanel(
    private val context: Context,
    layout: LinearLayout,
    private val capture: LiveCapturePipeline,
    private val handler: Handler,
    private val host: Host,
    tones: AlertVoice.ToneFactory,
) {
    interface Host {
        /** Starts permitted sensors or asks for permission; the panel only consumes their data. */
        fun startSensors()
        fun stopSensors()
        fun keepScreenOn(on: Boolean)
    }
    private enum class State { OFF, LOADING, ON }
    private val loader = Executors.newSingleThreadExecutor { Thread(it, "floodlight-model-loader") }
    private var state = State.OFF
    private var run = 0L
    private var session: LiveSession? = null
    private var voice: AlertVoice? = null
    private val toneFactory = tones
    private var cameraGeneration = -1L
    private var audioGeneration = -1L
    private var fov = Double.NaN to Double.NaN
    private var lastRender = 0L

    private val toggle: Button
    private val speak: CheckBox
    private val status: TextView
    private val speechStatus: TextView
    private val alertText: TextView
    private val results: TextView
    private val check: Button
    private val checkStatus: TextView

    init {
        text(layout, 20f, "Live AI (experimental)").also { if (Build.VERSION.SDK_INT >= 28) it.isAccessibilityHeading = true }
        text(layout, 16f, "Runs object, depth and sound recognition on this phone. Nothing is saved or sent. " +
            "It misses hazards and makes mistakes. Silence never means the way is clear. Use only while stationary and supervised.")
        toggle = Button(context).apply { text = START; setOnClickListener { if (state == State.OFF) start() else stop(STOPPED) } }
        layout.addView(toggle)
        speak = CheckBox(context).apply {
            text = "Play alert tones and speak alerts"
            textSize = 16f
            minimumHeight = (48 * resources.displayMetrics.density).toInt()
            setOnCheckedChangeListener { _, on -> if (on) openVoice() else closeVoice() }
        }
        layout.addView(speak)
        text(layout, 14f, "Spoken alerts are short phrases such as “Chair, 12 o'clock.” They go to the speech engine " +
            "installed on this phone, which is a separate app.")
        val example = Button(context).apply { text = "Play example alert"; setOnClickListener { playExample() } }
        layout.addView(example)
        speechStatus = live(layout, "Spoken alerts: off.")
        status = live(layout, "Live AI: off.")
        alertText = text(layout, 20f, "Last alert: none.")
        results = text(layout, 16f, "No live results.")
        check = Button(context).apply { text = "Run AI model check (generated picture and tone)"; setOnClickListener { runCheck() } }
        layout.addView(check)
        checkStatus = live(layout, "AI model check not started.")
    }

    private fun text(layout: LinearLayout, size: Float, value: String) =
        TextView(context).apply { textSize = size; text = value }.also(layout::addView)
    private fun live(layout: LinearLayout, value: String) =
        text(layout, 18f, value).apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }

    val isOn: Boolean get() = state != State.OFF
    fun describe(): String = status.text.toString()

    private fun load(): LiveInference {
        val registry = context.assets.open("core-artifacts.csv").bufferedReader().use(ArtifactRegistry::parse)
        val source = OfflineArtifactSource { identity ->
            try { context.assets.open("models/${identity.id}.onnx") } catch (_: FileNotFoundException) { null }
        }
        models = OrtModels.load(registry, source)
        return LiveInference(models!!, LiveLabels.objects(context.assets.open("coco-labels.csv").bufferedReader().use { it.readText() }))
    }
    /** Loader thread only. */
    private var models: LiveModelSet? = null

    private fun start() {
        val mine = ++run
        state = State.LOADING
        toggle.text = STOP
        status.text = "Live AI: loading models."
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
                if (opened == null) { stop("Live AI: unavailable. $failure"); return@post }
                begin(opened, weights!!)
            }
        }
    }

    private var active: LiveModelSet? = null

    private fun begin(opened: LiveSession, weights: LiveModelSet) {
        session = opened; active = weights; state = State.ON
        if (cameraGeneration >= 0) opened.cameraStart(cameraGeneration, fov.first, fov.second)
        if (audioGeneration >= 0) opened.audioStart(audioGeneration)
        capture.setSink(object : LiveCapturePipeline.Sink {
            override fun camera(generation: Long, captureNs: Long, rotation: Int, width: Int, height: Int, bgr: ByteArray) =
                opened.frame(generation, captureNs, rotation, width, height, bgr)
            override fun audio(generation: Long, samples: ShortArray, count: Int, startFrame: Long, anchorFrame: Long, anchorNs: Long) =
                opened.audio(generation, samples, count, startFrame, anchorFrame, anchorNs)
        })
        capture.setEnabled(true)
        host.keepScreenOn(true)
        status.text = "Live AI: running. Experimental; it can miss hazards."
        host.startSensors()
    }

    /** Safe to call in any state. Loaded models are freed after running work returns. */
    @JvmOverloads
    fun stop(message: String = STOPPED) {
        if (state == State.OFF) return
        run++
        state = State.OFF
        capture.setSink(null)
        voice?.stop()
        session?.let { ended -> val weights = active; ended.close { weights?.close() } }
        if (session != null) { host.stopSensors(); capture.setEnabled(false) }
        session = null; active = null
        host.keepScreenOn(false)
        toggle.text = START
        status.text = message
        results.text = "No live results."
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
    fun silence(): Boolean { val speaking = voice?.playing != null; voice?.stop(); return speaking }

    private fun openVoice() {
        if (voice == null) voice = AlertVoice(context, handler, toneFactory, { session?.outputActive(it) },
            { speechStatus.text = "Spoken alerts: $it" })
        speechStatus.text = "Spoken alerts: starting the speech engine."
    }
    private fun closeVoice() { voice?.close(); voice = null; speechStatus.text = "Spoken alerts: off." }

    private fun playExample() {
        val output = voice
        if (output == null) { speechStatus.text = "Spoken alerts: off. Select the box above first."; return }
        output.play(LiveAlert("Example only. Chair, 12 o'clock.", AlertSeverity.WARNING, "example", 0, Long.MAX_VALUE))
    }

    /** Called several times a second while the screen is visible. */
    fun tick() {
        val current = session ?: return
        val alert = current.nextAlert(voice?.playing)
        if (alert != null) {
            alertText.text = "Last alert: ${alert.text}"
            voice?.play(alert)
        }
        val now = SystemClock.elapsedRealtime()
        if (now - lastRender < 500) return
        lastRender = now
        val heat = if (Build.VERSION.SDK_INT >= 29)
            (context.getSystemService(Context.POWER_SERVICE) as PowerManager).currentThermalStatus else 0
        current.depthEnabled = heat < 3 // THERMAL_STATUS_SEVERE
        if (heat >= 4) { stop("Live AI: stopped because the phone is too hot."); return }
        results.text = render(current.snapshot(), heat)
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

    private fun runCheck() {
        if (state != State.OFF) { checkStatus.text = "Stop live AI before the model check."; return }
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
        const val START = "Start live AI"
        const val STOP = "Stop live AI"
        const val STOPPED = "Live AI: stopped."
    }
}

object LiveLabels {
    /** Rows of id|label|minimum score. */
    fun objects(text: String): List<ClassSpec> = rows(text).map { ClassSpec(it[0].toInt(), it[1], it[2].toFloat()) }
    /** Rows of index|label. */
    fun sounds(text: String): List<Pair<Int, String>> = rows(text).map { it[0].toInt() to it[1] }
    private fun rows(text: String) = text.lines().filter { it.isNotBlank() && !it.startsWith("#") }.map { it.trim().split('|') }
}
