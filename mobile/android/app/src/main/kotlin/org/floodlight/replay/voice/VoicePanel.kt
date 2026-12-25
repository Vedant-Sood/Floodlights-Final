package org.floodlight.replay.voice

import android.content.Context
import android.os.Handler
import android.os.SystemClock
import android.view.View
import android.view.accessibility.AccessibilityManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import java.io.FileNotFoundException
import java.util.concurrent.Executors
import org.floodlight.replay.artifact.ArtifactRegistry
import org.floodlight.replay.artifact.OfflineArtifactSource
import org.floodlight.replay.live.LivePanel
import org.floodlight.replay.live.ModelsUnavailable
import org.floodlight.replay.live.OrtModels
import org.floodlight.replay.pace.PacePanel
import org.floodlight.replay.route.RoutePanel
import org.floodlight.replay.tools.Buzz
import org.floodlight.replay.tools.ToolsPanel
import org.floodlight.replay.ui.Ui
import org.json.JSONObject

/** Listens for one command after a press, on every page. Sound and words stay on the phone and are not kept. */
class VoicePanel(private val context: Context, private val ui: Ui, dock: LinearLayout, private val handler: Handler, private val buzz: Buzz,
                 private val live: LivePanel, private val tools: ToolsPanel, private val route: RoutePanel, private val pace: PacePanel, private val host: Host) {
    interface Host {
        /** Starts the microphone, asking first when needed. Calls back false when it cannot. */
        fun microphone(ready: (Boolean) -> Unit)
        /** The microphone is no longer needed for a command. */
        fun done()
        fun show(page: String)
    }
    private enum class State { IDLE, LISTENING, THINKING }
    private val settings = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "floodlight-voice") }
    private val button: Button
    private val said: TextView
    @Volatile private var state = State.IDLE
    @Volatile private var fromMs = 0L
    private val utterance = Utterance()
    private var ended = false
    private var token = 0
    private val spoken by lazy { Spoken(live.findable(), tools.roomNames()) }

    init {
        said = ui.text(dock, "", 17f, Ui.SOFT).apply { visibility = View.GONE; accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE; setPadding(ui.dp(8), ui.dp(4), ui.dp(8), 0) }
        button = ui.button(dock, SPEAK, top = 4).apply { minimumHeight = ui.dp(68); setOnClickListener { press() } }
    }

    /** Button, held volume key or headset button. A second press ends the command early. */
    fun press() {
        when (state) { State.THINKING -> Unit; State.LISTENING -> finish(); State.IDLE -> begin() }
    }

    private fun begin() {
        val mine = ++token
        live.silence(); live.listening = true
        state = State.LISTENING; fromMs = Long.MAX_VALUE
        synchronized(utterance) { utterance.clear(); ended = false }
        paint()
        host.microphone { ready ->
            if (mine != token || state != State.LISTENING) return@microphone
            if (!ready) { end(); reply("I cannot listen. Check the microphone permission."); return@microphone }
            buzz.tick(true)
            // The tick itself makes a little noise.
            fromMs = SystemClock.elapsedRealtime() + 150
            handler.postDelayed({ if (mine == token && state == State.LISTENING) finish() }, 9000)
        }
    }

    /** Microphone thread. */
    fun samples(sound: ShortArray, count: Int) {
        if (state != State.LISTENING || SystemClock.elapsedRealtime() < fromMs) return
        val now = synchronized(utterance) { if (ended) return; utterance.add(sound, count).also { ended = it == Utterance.State.DONE || it == Utterance.State.SILENT } }
        if (now == Utterance.State.DONE) handler.post { if (state == State.LISTENING) finish() }
        else if (now == Utterance.State.SILENT) handler.post { if (state == State.LISTENING) { end(); reply(NOTHING) } }
    }

    private fun finish() {
        val mine = token
        val pcm = synchronized(utterance) { ended = true; utterance.pcm().also { utterance.clear() } }
        live.listening = false
        state = State.THINKING; paint(); buzz.tick(true)
        worker.execute {
            var problem: String? = null
            val words = try { transcribe(context, pcm)
            } catch (missing: ModelsUnavailable) { problem = missing.message; ""
            } catch (_: Exception) { problem = "Spoken commands are not available in this build."; ""
            } catch (_: LinkageError) { problem = "Spoken commands do not work on this phone."; ""
            } catch (_: OutOfMemoryError) { problem = "Not enough memory to listen."; "" }
            pcm.fill(0f)
            handler.post { if (mine == token) { val trouble = problem; if (trouble != null) reply(trouble) else heard(words); end() } }
        }
    }
    private fun end() { token++; state = State.IDLE; live.listening = false; synchronized(utterance) { utterance.clear() }; paint(); host.done() }
    fun stop() { if (state != State.IDLE) end(); said.visibility = View.GONE }
    fun destroy() { stop(); worker.shutdown() }

    /** Runs a command from its words. */
    fun heard(words: String) {
        if (words.isBlank()) { reply(NOTHING); return }
        val command = spoken.parse(words)
        note("Heard: $words")
        if (command.action != Action.UNKNOWN) settings.edit().putBoolean(KNOWN, true).apply()
        when (command.action) {
            Action.READ -> { host.show(TOOLS); tools.read() }
            Action.DESCRIBE -> { host.show(TOOLS); tools.describe() }
            Action.ROOM -> { host.show(TOOLS); tools.describe(true) }
            Action.FIND -> { host.show(TOOLS); tools.find(command.text) }
            Action.CANNOT_FIND -> reply("I cannot look for ${command.text} yet. I can look for rooms, furniture and common things such as a cup, a phone or a bag.")
            Action.COLOR -> { host.show(TOOLS); tools.color() }
            Action.LIGHT -> { host.show(TOOLS); tools.light() }
            Action.AGAIN -> live.again()
            Action.STOP -> {
                live.silence(); tools.stop("Stopped."); pace.stop("Stopped.")
                reply("Stopped." + (if (live.isOn) " Assist is still on." else "") + if (route.isOn) " Route guidance is still on." else "")
            }
            Action.HELP -> reply(Spoken.HELP)
            Action.STATUS -> reply(live.describe() + " " + route.describe())
            Action.START_ASSIST -> { host.show(ASSIST); if (live.isOn) reply("Assist is already on.") else { live.turnOn(); reply("Starting assist. It can miss hazards.") } }
            Action.STOP_ASSIST -> { host.show(ASSIST); live.stop(); reply("Assist is off.") }
            Action.SPEECH_ON -> { live.speakAlerts(true); reply("Spoken alerts are on.") }
            Action.SPEECH_OFF -> { live.speakAlerts(false); reply("Spoken alerts are off.") }
            Action.GO_TO -> { host.show(ROUTE); reply(route.goTo(command.text)) }
            Action.START_GUIDANCE -> { host.show(ROUTE); route.begin() }
            Action.STOP_GUIDANCE -> { host.show(ROUTE); route.stop("Guidance stopped."); reply("Guidance is off.") }
            Action.NEXT -> reply(route.describe())
            Action.PACE -> { host.show(PACE); reply("Stand in a clear, flat place with someone beside you, then say: start ten paces.") }
            Action.TEN_PACES -> { host.show(PACE); pace.startTen() }
            Action.DISTANCE -> { host.show(PACE); pace.setDistance(command.text) }
            Action.OPEN -> { host.show(command.text); reply("${command.text} page.") }
            Action.UNKNOWN -> reply("I heard: ${words.trim().trimEnd('.')}. Say help to hear what you can say.")
        }
    }

    private fun note(text: String) { said.text = text; said.visibility = View.VISIBLE }
    private fun reply(text: String) { note(text); live.tell(text) }
    private fun paint() {
        button.text = when (state) { State.IDLE -> SPEAK; State.LISTENING -> "Listening"; State.THINKING -> "Working it out" }
        ui.paint(button, false, if (state == State.LISTENING) Ui.GOOD else Ui.RAISED, 20f, 18)
    }

    /** Explains the hidden shortcut until a command has worked once. */
    fun welcome() {
        if (settings.getBoolean(KNOWN, false)) return
        live.tell("Welcome to Floodlight. To give a command, hold the volume up button, or touch the wide button just above the tabs. Then say help.")
        val reader = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
        if (reader.isTouchExplorationEnabled) note("To give a command, hold the volume up button. Then say help.")
    }

    companion object {
        const val KNOWN = "voice-known"
        const val SPEAK = "Speak a command"
        private const val NOTHING = "I did not hear a command."
        private const val ASSIST = "Assist"; private const val TOOLS = "Tools"; private const val ROUTE = "Route"; private const val PACE = "Your pace"

        /** Slow; not for the main thread. The models are open only during this call. */
        @JvmStatic fun transcribe(context: Context, pcm: FloatArray): String {
            val registry = context.assets.open("voice-artifacts.csv").bufferedReader().use(ArtifactRegistry::parse)
            val source = OfflineArtifactSource { identity ->
                try { context.assets.open("models/${identity.id}." + if (identity.id == "voice-vocab") "json" else "onnx") } catch (_: FileNotFoundException) { null }
            }
            val list = JSONObject(OrtModels.bytes(registry, source, "voice-vocab").toString(Charsets.UTF_8))
            val vocabulary = Whisper.vocabulary(list.keys().asSequence().map { it to list.getInt(it) }.asIterable())
            OrtModels.Speech(registry, source).use { model -> return model.decode(Whisper.logMel(pcm)) { next -> Whisper.words(vocabulary, next) } }
        }
    }
}
