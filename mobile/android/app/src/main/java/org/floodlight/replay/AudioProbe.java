package org.floodlight.replay;

import android.annotation.SuppressLint;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.AudioTimestamp;
import android.os.Build;
import android.media.MediaRecorder;
import android.os.SystemClock;
import java.util.Arrays;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.LockSupport;

/** Discards microphone samples. At most one probe may remain outstanding. */
final class AudioProbe implements Runnable {
    interface Listener {
        /** Samples are borrowed only until return and must not be retained. */
        void onReceipt(long token, long receiptMs, short[] samples, int count, long readStartFrame,
                       long timestampFrame, long timestampNs);
        void onFailure(long token);
        void onClosed(AudioProbe probe, boolean released);
    }

    private static final int RATE = 16000;
    private final Object lock = new Object();
    private final AtomicBoolean running = new AtomicBoolean(true);
    private final Executor stopExecutor;
    private final Listener listener;
    private final long token;
    private AudioRecord recorder;
    /** Android gives this app only zeros now: the microphone is turned off, or another app has it. Known from Android 10. */
    volatile boolean silenced;

    AudioProbe(long token, Executor stopExecutor, Listener listener) {
        this.token = token;
        this.stopExecutor = stopExecutor;
        this.listener = listener;
    }

    /** Stop may involve a device driver; never wait for it on the UI thread. */
    void stop() {
        if (!running.getAndSet(false)) return;
        stopExecutor.execute(() -> {
            synchronized (lock) {
                if (recorder != null) {
                    try { recorder.stop(); } catch (RuntimeException ignored) { }
                }
            }
        });
    }

    /** Permission is checked before start; a later revocation throws and is reported as a failure. */
    @SuppressLint("MissingPermission")
    @Override public void run() {
        try {
            int minBytes = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT);
            if (minBytes <= 0) throw new IllegalStateException("unsupported audio format");
            synchronized (lock) {
                if (!running.get()) return;
                recorder = new AudioRecord(MediaRecorder.AudioSource.MIC, RATE,
                        AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
                        Math.max(minBytes, RATE));
                if (recorder.getState() != AudioRecord.STATE_INITIALIZED) {
                    throw new IllegalStateException("audio initialization failed");
                }
                recorder.startRecording();
                if (recorder.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) {
                    throw new IllegalStateException("audio start failed");
                }
            }
            short[] samples = new short[RATE / 10];
            long readFrames = 0;
            int reads = 0;
            try {
                while (running.get()) {
                    if (Build.VERSION.SDK_INT >= 29 && reads++ % 10 == 0) {
                        android.media.AudioRecordingConfiguration now = recorder.getActiveRecordingConfiguration();
                        silenced = now != null && now.isClientSilenced();
                    }
                    int count = recorder.read(samples, 0, samples.length);
                    if (count > 0) {
                        if (readFrames > Long.MAX_VALUE - count) throw new IllegalStateException("audio frame counter overflow");
                        long position = -1, stampNs = -1;
                        if (Build.VERSION.SDK_INT >= 24) {
                            try {
                                AudioTimestamp stamp = new AudioTimestamp();
                                if (recorder.getTimestamp(stamp, AudioTimestamp.TIMEBASE_BOOTTIME) == AudioRecord.SUCCESS) {
                                    position = stamp.framePosition; stampNs = stamp.nanoTime;
                                }
                            } catch (RuntimeException ignored) { /* Timestamp is an optional, unverified anchor. */ }
                        }
                        listener.onReceipt(token, SystemClock.elapsedRealtime(), samples, count, readFrames, position, stampNs);
                        readFrames += count;
                    } else if (count < 0) throw new IllegalStateException("audio read failed");
                    else LockSupport.parkNanos(20_000_000L); // Bound repeated zero reads; they are not fresh input.
                }
            } finally { Arrays.fill(samples, (short) 0); }
        } catch (RuntimeException failure) {
            if (running.getAndSet(false)) listener.onFailure(token);
        } finally {
            boolean released = true;
            synchronized (lock) {
                if (recorder != null) {
                    try { recorder.stop(); } catch (RuntimeException ignored) { }
                    try { recorder.release(); } catch (RuntimeException failure) { released = false; }
                    recorder = null;
                }
            }
            listener.onClosed(this, released);
        }
    }
}
