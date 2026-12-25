package org.floodlight.replay;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.os.Build;
import android.os.Handler;
import java.util.Locale;

/** User-initiated test and practice sounds; not alerts or evidence of audible delivery. */
final class ToneProbe {
    interface Listener { void onStatus(String message); }
    /** One playback. Construction may throw; stop and release are each called once. */
    interface Sound {
        boolean start();
        void stop();
        void release();
    }
    interface Factory { Sound create(); }

    private static final class Beep implements Sound {
        private final ToneGenerator tone = new ToneGenerator(AudioManager.STREAM_MUSIC, 35);
        @Override public boolean start() { return tone.startTone(ToneGenerator.TONE_PROP_BEEP, 300); }
        @Override public void stop() { tone.stopTone(); }
        @Override public void release() { tone.release(); }
    }

    private final AudioManager manager;
    private final Handler handler;
    private final Listener listener;
    private final Runnable onReleaseFailure;
    private AudioManager.OnAudioFocusChangeListener focusListener;
    private AudioFocusRequest focusRequest;
    private Sound sound;
    private String label = "test tone";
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

    void start() { start("test tone", 400, Beep::new); }

    /** Plays one sound to completion after [durationMs]; a new start replaces the current one. */
    void start(String name, long durationMs, Factory factory) {
        stop(null);
        label = name;
        final String title = name.substring(0, 1).toUpperCase(Locale.ROOT) + name.substring(1);
        if (releaseFailed) {
            listener.onStatus("Audio: output release failed. Force stop Floodlight in app settings before retrying.");
            return;
        }
        final long token = ++generation;
        if (manager == null) { listener.onStatus("Audio: output service unavailable."); return; }
        focusListener = change -> {
            if (token == generation && change < 0) {
                stop("Audio: focus lost; " + name + " stopped. Select the button to try again.");
            }
        };
        try {
            if (manager.getStreamVolume(AudioManager.STREAM_MUSIC) == 0 ||
                    manager.isStreamMute(AudioManager.STREAM_MUSIC)) {
                focusListener = null;
                listener.onStatus("Audio: media volume is muted. " + title + " not played.");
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
                listener.onStatus("Audio: focus unavailable. " + title + " not played.");
                return;
            }
            hasFocus = true;
            sound = factory.create();
            if (!sound.start()) {
                stop("Audio: " + name + " could not start.");
                return;
            }
            listener.onStatus("Audio: " + name + " requested; audible delivery is not verified.");
            completion = () -> {
                if (token == generation) stop("Audio: " + name + " finished; audible delivery is not verified.");
            };
            handler.postDelayed(completion, durationMs);
        } catch (RuntimeException failure) {
            stop("Audio: test output failed.");
        }
    }

    /** Stops an active sound and says so. Returns false, changing nothing, when none is playing. */
    boolean stopIfPlaying(String reason) {
        if (sound == null) return false;
        stop("Audio: " + label + " stopped" + reason);
        return true;
    }

    /** Stop sound first, then relinquish focus. Late callbacks cannot restart it. */
    void stop(String message) {
        generation++;
        if (completion != null) handler.removeCallbacks(completion);
        completion = null;
        if (sound != null) {
            try { sound.stop(); } catch (RuntimeException failure) { releaseFailed = true; }
            try { sound.release(); } catch (RuntimeException failure) { releaseFailed = true; }
            sound = null;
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
