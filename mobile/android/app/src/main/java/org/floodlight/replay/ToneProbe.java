package org.floodlight.replay;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.os.Build;
import android.os.Handler;

/** A user-initiated test tone; it is not an alert or evidence of audible delivery. */
final class ToneProbe {
    interface Listener { void onStatus(String message); }
    private final AudioManager manager;
    private final Handler handler;
    private final Listener listener;
    private final Runnable onReleaseFailure;
    private AudioManager.OnAudioFocusChangeListener focusListener;
    private AudioFocusRequest focusRequest;
    private ToneGenerator tone;
    private Runnable completion;
    private long generation;
    private boolean hasFocus;
    private boolean releaseFailed;

    ToneProbe(Context context, Handler handler, Listener listener, Runnable onReleaseFailure) {
        manager = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        this.handler = handler;
        this.listener = listener;
        this.onReleaseFailure = onReleaseFailure;
    }

    void start() {
        stop(null);
        if (releaseFailed) {
            listener.onStatus("Audio: output release failed. Force stop Floodlight in app settings before retrying.");
            return;
        }
        final long token = ++generation;
        if (manager == null) { listener.onStatus("Audio: output service unavailable."); return; }
        focusListener = change -> {
            if (token == generation && change < 0) {
                stop("Audio: focus lost; test tone stopped. Select the button to try again.");
            }
        };
        try {
            if (manager.getStreamVolume(AudioManager.STREAM_MUSIC) == 0 ||
                    manager.isStreamMute(AudioManager.STREAM_MUSIC)) {
                focusListener = null;
                listener.onStatus("Audio: media volume is muted. Test tone not played.");
                return;
            }
            int result;
            if (Build.VERSION.SDK_INT >= 26) {
                AudioAttributes attributes = new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build();
                focusRequest = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                        .setAudioAttributes(attributes).setWillPauseWhenDucked(true)
                        .setOnAudioFocusChangeListener(focusListener, handler).build();
                result = manager.requestAudioFocus(focusRequest);
            } else {
                result = manager.requestAudioFocus(focusListener, AudioManager.STREAM_MUSIC,
                        AudioManager.AUDIOFOCUS_GAIN_TRANSIENT);
            }
            if (result != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                focusListener = null;
                focusRequest = null;
                listener.onStatus("Audio: focus unavailable. Test tone not played.");
                return;
            }
            hasFocus = true;
            tone = new ToneGenerator(AudioManager.STREAM_MUSIC, 35);
            if (!tone.startTone(ToneGenerator.TONE_PROP_BEEP, 300)) {
                stop("Audio: test tone could not start.");
                return;
            }
            listener.onStatus("Audio: test tone requested; audible delivery is not verified.");
            completion = () -> {
                if (token == generation) stop("Audio: test tone finished; audible delivery is not verified.");
            };
            handler.postDelayed(completion, 400);
        } catch (RuntimeException failure) {
            stop("Audio: test output failed.");
        }
    }

    /** Stop tone first, then relinquish focus. Late callbacks cannot restart it. */
    void stop(String message) {
        generation++;
        if (completion != null) handler.removeCallbacks(completion);
        completion = null;
        if (tone != null) {
            try { tone.stopTone(); } catch (RuntimeException failure) { releaseFailed = true; }
            try { tone.release(); } catch (RuntimeException failure) { releaseFailed = true; }
            tone = null;
        }
        if (manager != null && hasFocus) {
            try {
                int result = Build.VERSION.SDK_INT >= 26 && focusRequest != null
                        ? manager.abandonAudioFocusRequest(focusRequest)
                        : manager.abandonAudioFocus(focusListener);
                if (result != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) releaseFailed = true;
            } catch (RuntimeException failure) { releaseFailed = true; }
        }
        hasFocus = false;
        focusListener = null;
        focusRequest = null;
        if (releaseFailed) {
            onReleaseFailure.run();
            listener.onStatus("Audio: output release failed. Force stop Floodlight in app settings before retrying.");
        } else if (message != null) listener.onStatus(message);
    }
}
