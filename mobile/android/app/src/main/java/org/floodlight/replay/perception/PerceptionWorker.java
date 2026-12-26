package org.floodlight.replay.perception;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Model-neutral, single-worker-per-modality boundary. No runtime is installed here.
 * The public constructor is permanently disabled; this is not an egress gate. */
public final class PerceptionWorker {
    public enum Status { READY, PENDING, UNAVAILABLE, STALE, CANCELLED, BUSY, INVALID, FAILED, OLD_GENERATION }
    public enum Direction { UNKNOWN }
    public enum Modality { CAMERA, AUDIO }
    public enum EvidenceState { OBSERVED, UNAVAILABLE }
    public interface Clock { long nowMs(); }
    private static boolean finite(float x) { return !Float.isNaN(x) && !Float.isInfinite(x); }
    public static final class Result<T> {
        public final Status status;
        public final long generation, captureMs, completionMs;
        public final T evidence;
        private Result(Status status, long generation, long captureMs, T evidence) {
            this(status, generation, captureMs, -1, evidence);
        }
        private Result(Status status, long generation, long captureMs, long completionMs, T evidence) {
            this.status=status; this.generation=generation; this.captureMs=captureMs; this.completionMs=completionMs; this.evidence=evidence;
        }
    }
    /** Detector evidence is camera-relative normalized coordinates, never distance or guidance. */
    public static final class Detection {
        public final int classId;
        public final float score, left, top, right, bottom;
        public Detection(int classId, float score, float left, float top, float right, float bottom) {
            if (classId < 0 || classId >= 80 || !finite(score) ||
                    !finite(left) || !finite(top) || !finite(right) || !finite(bottom) ||
                    left < 0 || top < 0 || right > 1 || bottom > 1 || left >= right || top >= bottom)
                throw new IllegalArgumentException("invalid detection");
            this.classId=classId; this.score=score; this.left=left; this.top=top; this.right=right; this.bottom=bottom;
        }
    }
    /** Relative inverse-depth only, with no metric scale or temporal comparability. */
    public static final class VisionEvidence {
        public final List<Detection> detections;
        public final EvidenceState detectorState, depthState;
        private final float[] relativeDepth;
        public final boolean uncertain = true;
        public VisionEvidence(EvidenceState detectorState, List<Detection> detections,
                              EvidenceState depthState, float[] relativeDepth) {
            if (detectorState == null || depthState == null || detections == null || detections.size() > 256 || detections.contains(null) ||
                    (detectorState == EvidenceState.UNAVAILABLE && !detections.isEmpty()) ||
                    ((depthState == EvidenceState.OBSERVED) != (relativeDepth != null)))
                throw new IllegalArgumentException("invalid detections");
            if (relativeDepth != null) {
                if (relativeDepth.length != 96 * 54) throw new IllegalArgumentException("invalid depth shape");
                for (float x : relativeDepth) if (!finite(x)) throw new IllegalArgumentException("invalid depth");
            }
            this.detections = Collections.unmodifiableList(new ArrayList<>(detections));
            this.detectorState=detectorState; this.depthState=depthState;
            this.relativeDepth = relativeDepth == null ? null : relativeDepth.clone();
        }
        public float[] copyRelativeDepth() { return relativeDepth == null ? null : relativeDepth.clone(); }
    }
    /** All 521 finite raw model class scores; no threshold, alert or sound bearing. */
    public static final class AudioEvidence {
        private final float[] scores;
        public final long windowStartMs, windowEndMs;
        public final Direction direction = Direction.UNKNOWN;
        public final boolean uncertain = true;
        public AudioEvidence(long windowStartMs, long windowEndMs, float[] scores) {
            if (windowStartMs < 0 || windowEndMs < windowStartMs || windowEndMs - windowStartMs != 960)
                throw new IllegalArgumentException("invalid audio window");
            if (scores == null || scores.length != 521) throw new IllegalArgumentException("invalid audio shape");
            for (float x : scores) if (!finite(x)) throw new IllegalArgumentException("invalid audio score");
            this.scores = scores.clone();
            this.windowStartMs = windowStartMs; this.windowEndMs = windowEndMs;
        }
        public float[] copyScores() { return scores.clone(); }
    }
    /** Future reviewed runtime adapter; blocking calls cannot be forcibly interrupted here. */
    interface Backend {
        VisionEvidence camera(int width, int height, byte[] bgr) throws Exception;
        /** Null means accepted block but no full output window yet. */
        AudioEvidence audio(int rate, long startSample, float[] mono) throws Exception;
        /** Reset both modalities before a new generation; must clear partial windows. */
        void reset() throws Exception;
    }
    private final Clock clock;
    private final Backend backend;
    private final long cameraAgeMs, audioAgeMs;
    private long generation = 0, lastNow = -1, lastCamera = -1, lastAudio = -1;
    private long nextAudioSample = 0, lastAudioWindowEnd = -1;
    private int audioRate = 0;
    private boolean cameraBusy, audioBusy, cancelled, clockFailed, cameraFailed, audioFailed;

    /** Permanently unavailable until a separately reviewed binding is implemented. */
    public PerceptionWorker(Clock clock, long cameraAgeMs, long audioAgeMs) {
        this(clock, cameraAgeMs, audioAgeMs, null);
    }
    // Package-private injection exists for local deterministic fake tests only.
    PerceptionWorker(Clock clock, long cameraAgeMs, long audioAgeMs, Backend backend) {
        if (clock == null || cameraAgeMs <= 0 || audioAgeMs <= 0) throw new IllegalArgumentException();
        this.clock=clock; this.cameraAgeMs=cameraAgeMs; this.audioAgeMs=audioAgeMs; this.backend=backend;
    }
    private synchronized Status admit(Modality kind, long stamp, long now) {
        if (cancelled) return Status.CANCELLED;
        if (clockFailed || (kind == Modality.CAMERA ? cameraFailed : audioFailed)) return Status.UNAVAILABLE;
        if (backend == null) return Status.UNAVAILABLE;
        if (now < 0 || now < lastNow) { clockFailed = true; return Status.INVALID; }
        lastNow = now;
        if (stamp < 0 || stamp > now) return Status.INVALID;
        if (now-stamp > (kind == Modality.CAMERA ? cameraAgeMs : audioAgeMs)) return Status.STALE;
        if (kind == Modality.CAMERA) {
            if (cameraBusy) return Status.BUSY;
            if (stamp <= lastCamera) return Status.INVALID;
            cameraBusy=true; lastCamera=stamp;
        } else {
            if (audioBusy) return Status.BUSY;
            if (stamp <= lastAudio) return Status.INVALID;
            audioBusy=true; lastAudio=stamp;
        }
        return Status.READY;
    }
    private synchronized <T> Result<T> finish(Modality kind, long gen, long stamp, T value, boolean error) {
        if (kind == Modality.CAMERA) cameraBusy=false; else audioBusy=false;
        if (gen != generation || cancelled) return new Result<>(Status.CANCELLED, gen, stamp, null);
        if (clockFailed || (kind == Modality.CAMERA ? cameraFailed : audioFailed) || error || (value == null && kind == Modality.CAMERA)) {
            if (kind == Modality.CAMERA) cameraFailed=true; else audioFailed=true;
            return new Result<>(Status.FAILED, gen, stamp, null);
        }
        long now=clock.nowMs();
        if (now < 0 || now < lastNow) { clockFailed=true; return new Result<>(Status.INVALID, gen, stamp, null); }
        lastNow=now;
        if (now < stamp || now-stamp > (kind == Modality.CAMERA ? cameraAgeMs : audioAgeMs)) {
            if (kind == Modality.AUDIO) audioFailed=true;
            return new Result<>(Status.STALE, gen, stamp, now, null);
        }
        if (kind == Modality.AUDIO && value != null) {
            if (stamp <= lastAudioWindowEnd) { audioFailed=true; return new Result<>(Status.INVALID, gen, stamp, now, null); }
            lastAudioWindowEnd=stamp;
        }
        return new Result<>(value == null ? Status.PENDING : Status.READY, gen, stamp, now, value);
    }
    public synchronized long generation() { return generation; }
    public Result<VisionEvidence> camera(long token, long captureMs, int width, int height, byte[] bgr) {
        synchronized (this) { if (token != generation) return new Result<>(Status.OLD_GENERATION, token, captureMs, null); }
        if (width <= 0 || height <= 0 || (long)width*height > 4_194_304 || bgr == null || bgr.length != (long)width*height*3)
            return new Result<>(Status.INVALID, token, captureMs, null);
        final long gen; final Status status;
        synchronized (this) {
            if (token != generation) return new Result<>(Status.OLD_GENERATION, token, captureMs, null);
            status=admit(Modality.CAMERA, captureMs, clock.nowMs()); gen=generation;
        }
        if (status != Status.READY) return new Result<>(status, gen, captureMs, null);
        try { return finish(Modality.CAMERA, gen, captureMs, backend.camera(width,height,bgr.clone()), false); }
        catch (Exception | LinkageError | OutOfMemoryError failure) { return finish(Modality.CAMERA, gen, captureMs, null, true); }
    }
    /** Mono 100ms blocks, source sample index since this generation's start. */
    public Result<AudioEvidence> audio(long token, long endMs, int rate, long startSample, float[] mono) {
        synchronized (this) { if (token != generation) return new Result<>(Status.OLD_GENERATION, token, endMs, null); }
        if ((rate != 16000 && rate != 44100 && rate != 48000) || startSample < 0 || mono == null || mono.length != rate/10)
            return invalidAudio(token, endMs);
        float[] safeMono=mono.clone();
        for (float x : safeMono) if (!finite(x) || x < -1 || x > 1) return invalidAudio(token, endMs);
        final long gen; final Status status;
        synchronized (this) {
            if (token != generation) return new Result<>(Status.OLD_GENERATION, token, endMs, null);
            if (audioRate != 0 && (audioRate != rate || nextAudioSample != startSample)) {
                audioFailed=true; return new Result<>(Status.INVALID, generation, endMs, null);
            }
            if (audioRate == 0 && startSample != 0) { audioFailed=true; return new Result<>(Status.INVALID, generation, endMs, null); }
            if (startSample > Long.MAX_VALUE - mono.length) { audioFailed=true; return new Result<>(Status.INVALID, generation, endMs, null); }
            status=admit(Modality.AUDIO, endMs, clock.nowMs()); gen=generation;
            if (status == Status.READY) { audioRate=rate; nextAudioSample=startSample+mono.length; }
            else if (status == Status.BUSY || status == Status.STALE || status == Status.INVALID) audioFailed=true;
        }
        if (status != Status.READY) return new Result<>(status, gen, endMs, null);
        try {
            AudioEvidence value=backend.audio(rate,startSample,safeMono);
            if (value != null && (startSample + mono.length < (long)rate * 960 / 1000 || value.windowEndMs > endMs))
                return finish(Modality.AUDIO, gen, endMs, null, true);
            return finish(Modality.AUDIO, gen, value == null ? endMs : value.windowEndMs, value, false);
        }
        catch (Exception | LinkageError | OutOfMemoryError failure) { return finish(Modality.AUDIO, gen, endMs, null, true); }
    }
    private synchronized Result<AudioEvidence> invalidAudio(long token, long endMs) {
        if (token != generation) return new Result<>(Status.OLD_GENERATION, token, endMs, null);
        audioFailed=true; return new Result<>(Status.INVALID, generation, endMs, null);
    }
    /** Invalidate one input without suppressing the other modality. */
    public synchronized boolean sourceLost(long token, Modality kind) {
        if (kind == null) throw new IllegalArgumentException("missing modality");
        if (token != generation) return false;
        if (kind == Modality.CAMERA) cameraFailed=true; else audioFailed=true;
        return true;
    }
    /** Invalidate in-flight results; blocking native calls are not interrupted. */
    public synchronized boolean cancel(long token) { if (token != generation) return false; cancelled=true; return true; }
    /** Restart only after in-flight calls return; never reuse pre-restart results. */
    public synchronized boolean restart(long token) {
        if (token != generation || cameraBusy || audioBusy || generation == Long.MAX_VALUE) return false;
        try { if (backend != null) backend.reset(); }
        catch (Exception | LinkageError failure) { cameraFailed=true; audioFailed=true; return false; }
        generation++; lastNow=-1; lastCamera=-1; lastAudio=-1; nextAudioSample=0; lastAudioWindowEnd=-1; audioRate=0; cancelled=false; clockFailed=false; cameraFailed=false; audioFailed=false;
        return true;
    }
}
