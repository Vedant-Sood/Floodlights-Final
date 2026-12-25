package org.floodlight.replay.live

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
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

    private val manager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
    private var focus: AudioFocusRequest? = null
    private var engine: TextToSpeech? = null
    private var voiceReady = false
    private var current: Tone? = null
    private var token = 0L
    private var closed = false
    private val listener = AudioManager.OnAudioFocusChangeListener { change -> if (change < 0) stop() }
    /** Severity now playing, or null. */
    var playing: AlertSeverity? = null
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
                    if (id == token.toString()) onStatus("last alert finished; hearing it is not verified.")
                    finish(id)
                } }
                @Deprecated("Deprecated in Java") override fun onError(id: String?) { handler.post { finish(id) } }
                override fun onStop(id: String?, interrupted: Boolean) { handler.post { finish(id) } }
            })
        }
        onStatus(if (voiceReady) "ready, using this phone's on-device voice."
            else "unavailable; no installed on-device English voice. Alert tones only.")
    }

    fun play(alert: LiveAlert) {
        if (closed) return
        stop()
        if (manager.getStreamVolume(AudioManager.STREAM_MUSIC) == 0 || manager.isStreamMute(AudioManager.STREAM_MUSIC)) {
            onStatus("media volume is muted. Alert not played."); return
        }
        if (!takeFocus()) { onStatus("audio is in use by another app. Alert not played."); return }
        val mine = ++token
        playing = alert.severity
        onActive(true)
        val sound = try { tone.create(alert.earcon) } catch (_: RuntimeException) { null }
        current = sound
        val started = try { sound?.start() == true } catch (_: RuntimeException) { false }
        if (!started) onStatus("alert tones unavailable. Check the audio output.")
        val pause = if (started) alert.earcon.pcm16().size * 1000L / Earcon.RATE + 60 else 0
        handler.postDelayed({ if (mine == token) speak(alert.text, mine) }, pause)
        // A silent engine must not block later alerts.
        handler.postDelayed({ if (mine == token) stop() }, pause + 6000)
    }

    private fun speak(text: String, mine: Long) {
        val speech = engine
        if (!voiceReady || speech == null) { handler.postDelayed({ finish(mine.toString()) }, 200); return }
        if (speech.speak(text, TextToSpeech.QUEUE_FLUSH, Bundle(), mine.toString()) != TextToSpeech.SUCCESS) {
            onStatus("speech output unavailable. Alert tones only."); finish(mine.toString())
        }
    }

    private fun finish(id: String?) { if (id == token.toString()) stop() }

    fun stop() {
        if (playing == null) return
        token++; playing = null
        try { engine?.stop() } catch (_: RuntimeException) { }
        current?.let { try { it.stop() } catch (_: RuntimeException) { }; try { it.release() } catch (_: RuntimeException) { } }
        current = null
        if (Build.VERSION.SDK_INT >= 26) focus?.let { manager.abandonAudioFocusRequest(it) }
        else @Suppress("DEPRECATION") manager.abandonAudioFocus(listener)
        focus = null
        onActive(false)
    }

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
