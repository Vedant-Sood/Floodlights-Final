package org.floodlight.replay.live

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import java.util.Locale
import org.floodlight.replay.earcons.Earcon

/**
 * Plays an alert tone, then speaks the short phrase if an installed on-device English voice exists.
 * The phone's speech engine is a separate app that receives those words. A finished call does not
 * prove that anything was heard. Main thread only.
 */
class AlertVoice(
    context: Context,
    private val handler: Handler,
    private val tone: ToneFactory,
    private val onActive: (Boolean) -> Unit,
    private val onStatus: (String) -> Unit,
) {
    interface Tone { fun start(): Boolean; fun stop(); fun release() }
    fun interface ToneFactory { fun create(earcon: Earcon): Tone }

    private val app = context.applicationContext
    private val manager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
    private var focus: AudioFocusRequest? = null
    private var engine: TextToSpeech? = null
    private var voiceReady = false
    private var current: Tone? = null
    private var token = 0L
    private var closed = false
    private var settled = false
    private var held: LiveAlert? = null
    private var alert: LiveAlert? = null
    private var routes: Routes? = null
    private val listener = AudioManager.OnAudioFocusChangeListener { change -> if (OutputWatch.loses(change)) cut() }
    /** Headphones were removed, so the rest would come from another output. */
    private val noisy = object : BroadcastReceiver() { override fun onReceive(context: Context?, intent: Intent?) = cut() }
    private val devices = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) { if (routes?.added(sinks(added)) == true) cut() }
        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) { if (routes?.removed(sinks(removed)) == true) cut() }
    }
    /** Called with an alert that another app or a change of output cut off. It may be too old to repeat. */
    var onCut: ((LiveAlert) -> Unit)? = null
    /** Times in a row that another app or a call kept the sound. */
    var refusals = 0
    private var failures = 0
    val muted: Boolean get() = manager.getStreamVolume(AudioManager.STREAM_MUSIC) == 0 || manager.isStreamMute(AudioManager.STREAM_MUSIC)
    val inCall: Boolean get() = manager.mode == AudioManager.MODE_IN_CALL
    /** Whether phrases can be spoken, or null while the engine starts. */
    val speaks: Boolean? get() = if (!settled) null else voiceReady && failures < 2
    /** Told when a tone or speech was started, for timing only. */
    var onStart: ((alert: LiveAlert, speech: Boolean) -> Unit)? = null
    /** Severity now playing, or null. */
    var playing: AlertSeverity? = null
        private set
    /** Key now playing or waiting for the speech engine, or null. */
    var key: String? = null
        private set

    init {
        engine = TextToSpeech(context.applicationContext) { status -> handler.post { ready(status) } }
    }

    private fun ready(status: Int) {
        val speech = engine
        if (closed || speech == null) return
        val voice: Voice? = if (status != TextToSpeech.SUCCESS) null else try {
            speech.voices?.filter {
                it.locale.language == Locale.ENGLISH.language && !it.isNetworkConnectionRequired &&
                    TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features
            }?.maxWithOrNull(compareBy<Voice> { it.locale == Locale.getDefault() }.thenBy { it.quality }.thenBy { it.name })
        } catch (_: RuntimeException) { null }
        voiceReady = voice != null && speech.setVoice(voice) == TextToSpeech.SUCCESS
        if (voiceReady) {
            speech.setAudioAttributes(attributes)
            speech.setSpeechRate(1.15f)
            speech.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) = Unit
                override fun onDone(id: String?) { handler.post {
                    if (id == token.toString()) { failures = 0; onStatus("last alert finished; hearing it is not verified.") }
                    finish(id)
                } }
                @Deprecated("Deprecated in Java") override fun onError(id: String?) { handler.post { if (id == token.toString()) failures++; finish(id) } }
                override fun onStop(id: String?, interrupted: Boolean) { handler.post { finish(id) } }
            })
        }
        settled = true
        onStatus(if (voiceReady) "ready, using this phone's on-device voice."
            else "unavailable; no installed on-device English voice. Alert tones only.")
        held?.let { held = null; play(it) }
    }

    /** Returns false when nothing was played, such as with the volume muted. */
    fun play(alert: LiveAlert): Boolean {
        if (closed) return false
        stop()
        // Answers the user asked for wait for the engine and need no tone.
        val quiet = alert.key.startsWith(ANSWER)
        if (quiet && !settled) { held = alert; key = alert.key; return true }
        if (muted) { onStatus("media volume is muted. Alert not played."); return false }
        if (!takeFocus()) { focus = null; refusals++; onStatus("audio is in use by another app. Alert not played."); return false }
        refusals = 0
        val mine = ++token
        playing = alert.severity; key = alert.key; this.alert = alert
        onActive(true)
        val sound = if (quiet) null else try { tone.create(alert.earcon) } catch (_: RuntimeException) { null }
        current = sound
        val started = try { sound?.start() == true } catch (_: RuntimeException) { false }
        if (started) onStart?.invoke(alert, false)
        if (!started && !quiet) onStatus("alert tones unavailable. Check the audio output.")
        watchRoute()
        val pause = if (started) alert.earcon.pcm16().size * 1000L / Earcon.RATE + 60 else 0
        handler.postDelayed({
            if (mine != token) return@postDelayed
            // The tone takes time; what it announces may be over by now.
            if (!quiet && SystemClock.elapsedRealtime() >= alert.expiresMs) { onStatus("alert was too old to speak after its tone."); stop() }
            else speak(alert, mine)
        }, pause)
        // A silent engine must not block later alerts.
        handler.postDelayed({ if (mine == token) { failures++; stop() } }, pause + 5000 + 90L * alert.text.length)
        return true
    }

    private fun speak(alert: LiveAlert, mine: Long) {
        val speech = engine
        if (!voiceReady || speech == null) { handler.postDelayed({ finish(mine.toString()) }, 200); return }
        if (speech.speak(alert.text, TextToSpeech.QUEUE_FLUSH, Bundle(), mine.toString()) != TextToSpeech.SUCCESS) {
            failures++; onStatus("speech output unavailable. Alert tones only."); finish(mine.toString())
        } else onStart?.invoke(alert, true)
    }

    private fun finish(id: String?) { if (id == token.toString()) stop() }

    private fun cut() { val lost = alert ?: return; stop(); onCut?.invoke(lost) }

    private fun sinks(found: Array<out AudioDeviceInfo>) = found.filter { it.isSink }.map { it.id }
    /** Listens only while something plays; [stop] ends it. */
    private fun watchRoute() {
        try {
            routes = Routes(sinks(manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)))
            app.registerReceiver(noisy, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
            manager.registerAudioDeviceCallback(devices, handler)
        } catch (_: RuntimeException) { }
    }
    private fun leaveRoute() {
        routes = null
        try { app.unregisterReceiver(noisy) } catch (_: RuntimeException) { }
        try { manager.unregisterAudioDeviceCallback(devices) } catch (_: RuntimeException) { }
    }

    fun stop() {
        held = null; key = null; alert = null
        if (playing == null) return
        leaveRoute()
        token++; playing = null
        try { engine?.stop() } catch (_: RuntimeException) { }
        current?.let { try { it.stop() } catch (_: RuntimeException) { }; try { it.release() } catch (_: RuntimeException) { } }
        current = null
        if (Build.VERSION.SDK_INT >= 26) focus?.let { manager.abandonAudioFocusRequest(it) }
        else @Suppress("DEPRECATION") manager.abandonAudioFocus(listener)
        focus = null
        onActive(false)
    }

    companion object { const val ANSWER = "answer:" }

    private fun takeFocus(): Boolean = AudioManager.AUDIOFOCUS_REQUEST_GRANTED == if (Build.VERSION.SDK_INT >= 26) {
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(attributes).setOnAudioFocusChangeListener(listener, handler).build()
        focus = request
        manager.requestAudioFocus(request)
    } else @Suppress("DEPRECATION") manager.requestAudioFocus(listener, AudioManager.STREAM_MUSIC,
        AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)

    fun close() {
        stop(); closed = true
        try { engine?.shutdown() } catch (_: RuntimeException) { }
        engine = null
    }
}
