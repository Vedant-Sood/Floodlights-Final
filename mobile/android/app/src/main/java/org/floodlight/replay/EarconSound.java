package org.floodlight.replay;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import org.floodlight.replay.earcons.Earcon;

/** One locally synthesized practice earcon in a static track. */
final class EarconSound implements ToneProbe.Sound {
    private final AudioTrack track;
    private final boolean ready;

    EarconSound(Earcon earcon) {
        short[] pcm = earcon.pcm16();
        track = new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                .setAudioFormat(new AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(Earcon.RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(pcm.length * 2).build();
        ready = track.write(pcm, 0, pcm.length) == pcm.length
                && track.getState() == AudioTrack.STATE_INITIALIZED;
    }

    /** Leaves room for output latency before the track is released. */
    static long durationMs(Earcon earcon) { return earcon.pcm16().length * 1000L / Earcon.RATE + 300; }

    @Override public boolean start() {
        if (!ready) return false;
        track.play();
        return track.getPlayState() == AudioTrack.PLAYSTATE_PLAYING;
    }
    @Override public void stop() { if (ready) track.stop(); }
    @Override public void release() { track.release(); }
}
