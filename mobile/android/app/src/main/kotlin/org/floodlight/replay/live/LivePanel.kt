package org.floodlight.replay.live

import android.app.Activity
import android.app.AlertDialog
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
import org.floodlight.replay.earcons.Earcon
import org.floodlight.replay.tools.Buzz
import org.floodlight.replay.ui.Ui
import org.floodlight.replay.ui.announce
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
        fun startSensors(sound: Boolean)
        fun stopSensors()
        /** For restarting one source; see [Supervisor.Sources]. */
        fun mayRestart(camera: Boolean): Boolean
        /** The source could not be released, which only closing the whole app fixes. */
        fun sensorBroken(camera: Boolean): Boolean
        fun switchSensor(camera: Boolean, on: Boolean)
        /** Android says that it gives the app only silence. */
        fun microphoneBlocked(): Boolean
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
    private val soundNote: TextView
    private val speak: Switch
    private val quiet: Switch
    /** True when Assist must not listen for sounds. Spoken commands still use the microphone. */
    val cameraOnly: Boolean get() = quiet.isChecked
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
    private val measured: TextView
    private var startMs = -1L
    private var lastMeasured = 0L
    private val check: Button
    private val checkStatus: TextView

    init {
        val state = ui.card(assist)
        status = ui.status(state, OFF, 26f, 0).apply { setTextColor(Ui.TEXT); setTypeface(typeface, Typeface.BOLD) }
        note = ui.text(state, "Point the back camera ahead and start.", 17f, Ui.SOFT, top = 4)
        soundNote = ui.text(state, "", 18f, bold = true, top = 8).apply { visibility = View.GONE }
        toggle = ui.button(assist, START, true, 16).apply {
            minimumHeight = ui.dp(104)
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                if (this@LivePanel.state == State.OFF) start() else stop(STOPPED)
            }
        }
        val how = ui.card(assist)
        speak = ui.switch(how, "Speak alerts")
        ui.switch(how, "Vibrate with alerts").apply { isChecked = buzz.on; setOnCheckedChangeListener { _, on -> buzz.on = on; if (on) buzz.warn() } }
        quiet = ui.switch(how, "Camera only, no sounds").apply {
            isChecked = settingsStore.getBoolean(CAMERA_ONLY, false)
            setOnCheckedChangeListener { _, on -> settingsStore.edit().putBoolean(CAMERA_ONLY, on).apply() }
        }

        alertCard = ui.card(assist)
        alertLabel = ui.text(alertCard, "Latest alert", 16f, Ui.SOFT)
        alertText = ui.text(alertCard, NO_ALERT, 28f, bold = true)

        paintToggle()
        val around = ui.card(assist)
        ui.heading(around, "Around you")
        objectsText = row(around, "Objects")
        floorText = row(around, "Floor and obstacles")
        soundsText = row(around, "Sounds")
        idleRows()

        ui.heading(settings, "Spoken alerts", top = 20)
        val speech = ui.card(settings, 12)
        ui.text(speech, "Alerts are a short tone and a phrase such as “Chair, 12 o'clock.” The words go to this phone's " +
            "own speech engine, which is a separate app. Floodlight picks only voices that say they work without the internet, but it cannot check what that app does.", 17f, Ui.SOFT)
        ui.button(speech, "Play example alert").setOnClickListener { playExample() }
        speechStatus = ui.status(speech, "Spoken alerts: off.")

        ui.heading(settings, "Technical details", top = 24)
        val technical = ui.card(settings, 12)
        results = ui.text(technical, "No live results.", 16f, Ui.SOFT)
        measured = ui.text(technical, "No measurements.", 16f, Ui.SOFT)
        check = ui.button(technical, "Run AI model check (generated picture and tone)").apply { setOnClickListener { runCheck() } }
        checkStatus = ui.status(technical, "AI model check not started.")

        speak.setOnCheckedChangeListener { _, on ->
            settingsStore.edit().putBoolean(SPEAK, on).apply()
            // A voice opened for an answer is replaced, so its status is shown.
            closeVoice()
            if (on) { if (allowed) openVoice() else handler.post { ask(null) } }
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
        quiet.isEnabled = off // Applies from the next start.
        ui.paint(toggle, true, if (off) Ui.ACCENT else Ui.DANGER, 26f, 28)
    }
    private fun say(title: String, detail: String) { status.text = title; note.text = detail }

    val isOn: Boolean get() = state != State.OFF
    fun describe(): String = "Assist: ${status.text}. ${(if (session == null) emptyList() else sensing.problems + listOfNotNull(outputs.showing)).plus(note.text).joinToString(" ")}"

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
        startMs = SystemClock.elapsedRealtime(); lastMeasured = 0
        measured.text = "No measurements."
        paintToggle()
        say("Starting", "Loading the AI models.")
        loader.execute {
            var failure: String? = null
            var opened: LiveSession? = null
            var set: LiveModelSet? = null
            try {
                // A model that never returned keeps its memory, so only one such set is allowed.
                if (LiveSession.unfreed.get() > 1) throw ModelsUnavailable("An earlier AI model is still running. Force stop Floodlight in app settings.")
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
                if (opened == null) {
                    val asked = !borrowed // A tool that turned Assist on reports the problem itself.
                    this.failure = failure ?: "Assist is not available."
                    stop("Not available", failure ?: "")
                    if (asked) { buzz.limited(); insist("Assist did not start. ${this.failure}") }
                    return@post
                }
                begin(opened, weights!!)
            }
        }
    }

    private var active: LiveModelSet? = null

    private fun begin(opened: LiveSession, weights: LiveModelSet) {
        session = opened; active = weights; state = State.ON
        sensing.reset(); nextNoticeMs = 0; playedNotice = null; outputs.reset(); voice?.refusals = 0; missed.clear(); supervisor = Supervisor(parts)
        opened.stats.startMs = startMs; opened.stats.loadedMs = SystemClock.elapsedRealtime()
        opened.lookForSmall(wantSmall)
        updateRanger()
        if (cameraGeneration >= 0) opened.cameraStart(cameraGeneration, fov.first, fov.second)
        if (audioGeneration >= 0 && !cameraOnly) opened.audioStart(audioGeneration)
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
        say(if (cameraOnly) WATCHING else RUNNING, "Experimental. It can miss hazards. Silence never means the way is clear.")
        host.startSensors(!cameraOnly)
    }

    /** Safe to call in any state. Loaded models are freed after running work returns. */
    @JvmOverloads
    fun stop(title: String = STOPPED, detail: String = "Camera and microphone are off.") {
        if (state == State.OFF) return
        run++
        state = State.OFF; borrowed = false
        posture.stop()
        capture.setSink(null)
        voice?.stop(); long = null
        measurements()?.let { put(measured, it) } // Kept on screen until the next start.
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
        outputs.reset(); showSound()
        showAlert(null)
    }

    fun cameraFov(horizontal: Double, vertical: Double) {
        fov = horizontal to vertical
        if (cameraGeneration >= 0) session?.cameraStart(cameraGeneration, horizontal, vertical)
    }
    fun cameraStarted(generation: Long) { cameraGeneration = generation; session?.cameraStart(generation, fov.first, fov.second) }
    fun audioStarted(generation: Long) { audioGeneration = generation; if (!cameraOnly) session?.audioStart(generation) }
    fun cameraStopped() { cameraGeneration = -1; session?.cameraStop() }
    fun audioStopped() { audioGeneration = -1; session?.audioStop() }

    /** Stops a spoken alert. Returns false when none was playing. */
    fun silence(): Boolean { val speaking = voice?.playing != null; waiting = null; long = null; voice?.stop(); return speaking }
    /** While the app listens for a command, only hazard warnings are spoken. */
    var listening = false

    private fun openVoice() {
        if (voice == null) voice = AlertVoice(context, handler, toneFactory, { session?.outputActive(it) },
            { if (speak.isChecked && allowed) put(speechStatus, "Spoken alerts: $it") })
            .also { it.onCut = ::cutOff; it.onStart = { alert, speech -> session?.started(alert, speech) } }
        if (speak.isChecked) speechStatus.text = if (allowed) "Spoken alerts: starting the speech engine." else "Spoken alerts: waiting for your permission."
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
        current.ranger = host.paceM()?.let { Ranger(it, host.phoneHeightM()) { at -> posture.up(at) } }
        if (current.ranger != null && phoneCamera) posture.start()
    }

    /** The user wants Assist, so it stays on after a tool that had turned it on. */
    fun turnOn() { borrowed = false; if (state == State.OFF) start() }
    fun speakAlerts(on: Boolean) { speak.isChecked = on }

    private val allowed: Boolean get() = settingsStore.getBoolean(SPEECH_OK, false)
    private var question: AlertDialog? = null
    /** Dismissed without an answer; asked again the next time the app opens. */
    private var putOff = false
    /**
     * Asks once before any words from the camera, microphone or route go to the phone's speech
     * engine. Only this fixed question is spoken before the answer, for people who cannot see it.
     */
    private fun ask(then: String?) {
        if (question != null || (context as? Activity)?.let { it.isFinishing || it.isDestroyed } == true) return
        val dialog = AlertDialog.Builder(context).setTitle("Let Floodlight speak?").setMessage(QUESTION)
            .setPositiveButton("Allow") { _, _ -> answered(true, then) }
            .setNegativeButton("Do not allow") { _, _ -> answered(false, null) }
            .setOnCancelListener { question = null; putOff = true; speak.isChecked = false; closeVoice() }.create()
        question = dialog
        dialog.show()
        if (!screenReader()) { openVoice(); voice?.play(LiveAlert(QUESTION, AlertSeverity.INFO, AlertVoice.ANSWER + "ask", 0, Long.MAX_VALUE)) }
    }
    private fun answered(yes: Boolean, then: String?) {
        question = null
        settingsStore.edit().putBoolean(SPEECH_OK, yes).apply()
        // A fresh voice reports its status again.
        closeVoice()
        if (!yes) { speak.isChecked = false; return }
        openVoice()
        then?.let { tell(it) }
    }
    private fun screenReader() = (context.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager).isTouchExplorationEnabled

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
    @JvmOverloads fun tell(text: String, forMs: Long = 8000, topic: String = "") {
        last = text; lastTopic = topic
        if (listening || screenReader()) return
        if (!allowed) { if (!settingsStore.contains(SPEECH_OK) && !putOff) ask(text); return }
        if (voice == null) openVoice()
        // Without the microphone there is nothing to miss, so no gaps are needed.
        val gaps = session != null && audioGeneration >= 0 && !cameraOnly
        if (gaps && text.length > LongAnswer.PART) { long = LongAnswer(text.take(3500), LongAnswer.LISTEN_MS); return }
        send(text.take(3500), forMs, topic)
    }
    /** Like [tell], but also for a screen reader, and kept until a spoken command has ended. */
    private fun insist(text: String) {
        tell(text, 30_000)
        if (screenReader()) { status.announce(text); return }
        if (!listening || !allowed) return
        if (voice == null) openVoice()
        val now = SystemClock.elapsedRealtime()
        waiting = LiveAlert(text, AlertSeverity.INFO, "${AlertVoice.ANSWER}:${++answers}", now, now + 30_000)
    }
    private fun send(text: String, forMs: Long, topic: String) {
        val now = SystemClock.elapsedRealtime()
        val cue = LiveAlert(text, AlertSeverity.INFO, "${AlertVoice.ANSWER}$topic:${++answers}", now, now + forMs)
        session?.announce(cue) ?: run { waiting = cue }
    }
    /** Drops answers about [topic] that are waiting or being spoken. */
    fun cancel(topic: String) {
        val prefix = "${AlertVoice.ANSWER}$topic:"
        session?.cancel(prefix)
        if (waiting?.key?.startsWith(prefix) == true) waiting = null
        if (voice?.key?.startsWith(prefix) == true) voice?.stop()
        if (lastTopic == topic) { last = "Nothing to repeat."; lastTopic = "" }
    }
    private var long: LongAnswer? = null
    private var lastTopic = ""
    private var last = "Nothing to repeat."
    fun again() { silence(); if (screenReader()) status.announce(last) else tell(last) }
    private var answers = 0L
    private var waiting: LiveAlert? = null

    /** When each alert that was not heard last vibrated. */
    private val missed = mutableMapOf<String, Long>()

    /** Called several times a second while the screen is visible. */
    fun tick() {
        waiting?.let { cue ->
            val output = voice
            if (output == null || cue.expiresMs < SystemClock.elapsedRealtime()) waiting = null
            else if (output.playing == null && !listening) { waiting = null; output.play(cue) }
        }
        val current = session ?: return
        long?.next(SystemClock.elapsedRealtime(), voice?.key != null)?.let { send(it, 30_000, LONG) }
        val before = voice?.key
        val alert = current.nextAlert(voice?.playing)
        if (alert != null) {
            val answer = alert.key.startsWith(AlertVoice.ANSWER)
            if (!answer) {
                showAlert(alert)
                // A repeat only because the last one was not played does not vibrate again so soon.
                val id = "${alert.key} ${alert.severity}"; val at = SystemClock.elapsedRealtime()
                if (at - (missed[id] ?: -alert.severity.cooldownMs) >= alert.severity.cooldownMs) {
                    missed.remove(id); if (alert.severity == AlertSeverity.CRITICAL) buzz.stop() else buzz.warn()
                }
                val output = voice
                if (speak.isChecked && allowed && output != null) {
                    if (before?.startsWith("${AlertVoice.ANSWER}$LONG:") == true) long?.interrupted()
                    if (before == SENSING) cutNotice()
                    if (output.play(alert)) missed.remove(id)
                    // A screen reader has been given the words, so once per cooldown is enough.
                    else if (!(outputs.silent && screenReader())) { current.missed(alert); missed.putIfAbsent(id, at) }
                }
            } else if (!listening && voice?.play(alert) == false) long = null
        }
        val now = SystemClock.elapsedRealtime()
        if (now - lastRender < 500) return
        lastRender = now
        val heat = if (Build.VERSION.SDK_INT >= 29)
            (context.getSystemService(Context.POWER_SERVICE) as PowerManager).currentThermalStatus else 0
        current.depthEnabled = heat < 3 // THERMAL_STATUS_SEVERE
        if (heat >= 4) {
            stop("Stopped", "The phone is too hot. Let it cool down.")
            buzz.limited(); insist("Assist stopped because the phone is too hot. Hazards are no longer checked.")
            return
        }
        current.microphoneBlocked = host.microphoneBlocked()
        val shown = current.snapshot()
        put(results, render(shown, heat))
        renderRows(shown, heat)
        checkOutput(now)
        checkSensing(shown, heat, now)
        if (now - lastMeasured >= 2000) { lastMeasured = now; measurements()?.let { put(measured, it) } }
        current.watchFrozen = phoneCamera
        supervisor.observe(now, shown, cameraOnly || listening)
    }
    /** Numbers for this run, or null when Assist is not on. */
    fun measurements(): String? = session?.stats?.summary(SystemClock.elapsedRealtime())

    /** Lets a cut-off warning be offered again while it is fresh, without vibrating again. */
    private fun cutOff(alert: LiveAlert) {
        if (alert.key.startsWith("${AlertVoice.ANSWER}$LONG:")) { long?.interrupted(); return }
        if (alert.key == SENSING) { cutNotice(); return }
        session?.missed(alert)
        if (alert.severity != AlertSeverity.INFO) missed["${alert.key} ${alert.severity}"] = SystemClock.elapsedRealtime()
    }

    private val outputs = OutputWatch()
    /** Tells the user when spoken warnings cannot be heard, by vibration because sound does not work then. */
    private fun checkOutput(now: Long) {
        val output = voice
        val spoken = speak.isChecked && allowed && output != null
        val notice = outputs.observe(now, OutputWatch.Output(spoken, output?.muted == true, output?.speaks,
            output?.refusals ?: 0, output?.inCall == true, buzz.works))
        showSound()
        if (notice == null || listening || buzz.busy || (notice.aloud && (voice?.key != null || waiting != null))) return
        // A tool that turned Assist on has its own words to say.
        if (!spoken && borrowed) return
        val reader = screenReader()
        val heard = if (spoken) notice.aloud && output!!.play(LiveAlert(notice.text, AlertSeverity.INFO, SOUND, now, now + 10_000,
                earcon = if (notice.fixed) Earcon.ACK else Earcon.DEGRADED))
            else if (allowed && !reader) { if (voice == null) openVoice(); send(notice.text, 8000, SOUND); true } else false
        if (notice.fixed && !heard) { outputs.failed(now); return }
        lastSoundNotice = notice.text
        if (!notice.fixed) buzz.unheard(notice.force)
        if (reader && !(heard && output?.speaks == true)) status.announce(notice.text)
        outputs.said(notice, now)
    }
    private fun showSound() {
        put(soundNote, outputs.showing.orEmpty())
        soundNote.visibility = if (outputs.showing == null) View.GONE else View.VISIBLE
    }
    /** The latest message about whether warnings can be heard; for tests. */
    var lastSoundNotice: String? = null
        private set

    private val parts = object : Supervisor.Sources {
        override fun mayRestart(part: Supervisor.Part) = part == Supervisor.Part.FLOOR || host.mayRestart(part == Supervisor.Part.CAMERA)
        override fun switch(part: Supervisor.Part, on: Boolean) {
            if (part == Supervisor.Part.FLOOR) session?.floorChecks(on) else host.switchSensor(part == Supervisor.Part.CAMERA, on)
        }
        override fun broken(part: Supervisor.Part) = part != Supervisor.Part.FLOOR && host.sensorBroken(part == Supervisor.Part.CAMERA)
    }
    private var supervisor = Supervisor(parts)

    private val sensing = SensingWatch()
    private var nextNoticeMs = 0L
    private var playedNotice: SensingWatch.Notice? = null
    /** A hazard warning or another app ended the notice, so it is said again soon. */
    private fun cutNotice() {
        playedNotice?.let(sensing::unsaid); playedNotice = null
        nextNoticeMs = SystemClock.elapsedRealtime() + 3000
    }

    /** Says when the camera, floor checks or microphone stop being useful. Hazard warnings go first. */
    private fun checkSensing(s: LiveSnapshot, heat: Int, now: Long) {
        val notice = sensing.observe(now, SensingWatch.sources(s, heat, cameraOnly, supervisor)) ?: return
        if (listening || buzz.busy || voice?.key != null || waiting != null || now < nextNoticeMs) return
        lastNotice = notice.text
        if (notice.limited) buzz.limited()
        val output = voice
        val speaking = speak.isChecked && allowed && output != null
        val played = speaking && output!!.play(LiveAlert(notice.text, AlertSeverity.INFO, SENSING, now, now + 10_000,
            earcon = if (notice.limited) Earcon.DEGRADED else Earcon.ACK))
        // A tone without words, or no sound at all, leaves the words to a screen reader.
        if (screenReader() && !(played && output!!.speaks == true)) status.announce(notice.text)
        // Muted or busy output is tried again later.
        else if (speaking && !played) { nextNoticeMs = now + 15_000; return }
        sensing.said(notice, now)
        playedNotice = notice.takeIf { played }
    }
    /** The latest message about limited or recovered sensing; for tests. */
    var lastNotice: String? = null
        private set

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
            cameraOnly -> "Sounds: off, camera only."
            s.audio == null -> "Sounds: waiting for the microphone."
            s.audio == Status.BUSY -> "Sounds: paused during the app's own sound."
            s.audio != Status.READY -> "Sounds: unavailable (${s.audio.name.lowercase(Locale.ROOT)})."
            s.sounds.isEmpty() -> "Sounds: no listed warning sound recognized."
            else -> "Sounds: " + s.sounds.joinToString("; ") + "."
        }
        lines += String.format(Locale.US,
            "Timing: objects %.1f per second, %d ms work, %d ms old; depth %d ms work, %d ms old; sound %d ms work, %d ms old, %d restarts, level %d dB. Camera steady: %s. Heat level %d.",
            s.visionFps, s.visionMs, s.visionAgeMs, s.depthMs, s.depthAgeMs, s.audioMs, s.audioAgeMs, s.audioRestarts, s.soundDb,
            if (s.cameraStable) "yes" else "no", heat)
        return lines.joinToString("\n")
    }

    /** Unchanged or hidden text is left alone, so a screen reader is not disturbed. */
    private fun put(view: TextView, value: String) { if (view.text.toString() != value) view.text = value }

    /** Alerts have no spoken words now, so a screen reader should give them. */
    private val wordless: Boolean get() = !speak.isChecked || !allowed || outputs.silent || voice?.speaks == false

    private fun showAlert(alert: LiveAlert?) {
        val color = when (alert?.severity) {
            null -> Ui.SURFACE
            AlertSeverity.CRITICAL -> Ui.DANGER
            else -> Ui.ACCENT
        }
        alertCard.background = ui.shape(color)
        alertLabel.setTextColor(if (alert == null) Ui.SOFT else Ui.INK)
        alertText.setTextColor(if (alert == null) Ui.TEXT else Ui.INK)
        // Without speech, let a screen reader announce alerts instead.
        alertText.accessibilityLiveRegion =
            if (wordless) View.ACCESSIBILITY_LIVE_REGION_ASSERTIVE else View.ACCESSIBILITY_LIVE_REGION_NONE
        alertText.text = alert?.text ?: NO_ALERT
        // A live region on another page is not read.
        if (alert != null && wordless && !alertText.isShown) alertText.announce(alert.text)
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
        put(soundsText, if (cameraOnly) "Off, camera only" else if (s.blocked) "The microphone is turned off or in use" else if (s.silent) "Nothing heard at all for a minute" else line(s.audio, s.sounds, "No warning sounds recognized"))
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

    fun destroy() { question?.dismiss(); question = null; stop(); closeVoice(); loader.shutdown() }

    private companion object {
        const val START = "Start"
        const val STOP = "Stop"
        const val OFF = "Off"
        const val WATCHING = "Watching, not listening"
        const val RUNNING = "Watching and listening"
        const val STOPPED = "Stopped"
        const val NO_ALERT = "No alerts yet"
        const val SPEAK = "speak-alerts"
        const val CAMERA_ONLY = "camera-only"
        const val SPEECH_OK = "speech-ok"
        const val LONG = "long"
        const val SENSING = "sensing"
        const val SOUND = "sound"
        const val QUESTION = "To speak, Floodlight sends words to this phone's speech app, which is made by another company. " +
            "They include text it reads from pages and signs, and what it heard you say. Floodlight has no internet access, but it cannot check what the speech app does. " +
            "Choose Allow or Do not allow. You can change this later with the Speak alerts switch."
        private val ROAD = setOf("traffic light", "car", "bus", "truck", "train", "motorcycle")
        val PERCENT = Regex(" [0-9]+ percent")
    }
}

object LiveLabels {
    /** Rows of id|label|minimum score. */
    fun objects(text: String): List<ClassSpec> = rows(text, 3).map { ClassSpec(it[0].toInt(), it[1], it[2].toFloat()) }
    /** Rows of index|label. A label that sound grouping does not accept would silence every sound alert. */
    fun sounds(text: String): List<Pair<Int, String>> = rows(text, 2).map { it[0].toInt() to it[1] }.onEach { (index, label) ->
        require(index in 0 until 521 && label.length in 1..80 && label.all { it.code in 32..126 }) { "unexpected sound label" }
    }
    private fun rows(text: String, columns: Int) = text.lines().filter { it.isNotBlank() && !it.startsWith("#") }
        .map { it.trim().split('|') }.onEach { require(it.size >= columns) { "unexpected row" } }
}
