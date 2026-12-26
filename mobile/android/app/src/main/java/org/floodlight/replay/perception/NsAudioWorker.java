package org.floodlight.replay.perception;

/** Isolated model-neutral 16 kHz worker contract. This is not an Android clock mapping,
 * runtime binding, output signal, or network containment mechanism. */
public final class NsAudioWorker {
    public interface Clock { long nowNs(); }
    /** Fake-only injection until a separately reviewed runtime is bound. */
    interface Backend {
        Window audio(long startSample, float[] pcm) throws Exception;
        void reset() throws Exception;
    }
    /** Backend-supplied model window, expressed in generation-relative sample positions. */
    static final class Window {
        final long startSample, endSample;
        final float[] scores;
        Window(long startSample, long endSample, float[] scores) {
            this.startSample=startSample; this.endSample=endSample;
            this.scores=scores == null ? null : scores.clone();
        }
    }
    public static final class Evidence {
        public final long windowStartNs, windowEndNs;
        public final PerceptionWorker.Direction direction = PerceptionWorker.Direction.UNKNOWN;
        public final boolean uncertain = true;
        private final float[] scores;
        private Evidence(long start, long end, float[] scores) {
            windowStartNs=start; windowEndNs=end; this.scores=scores.clone();
        }
        public float[] copyScores() { return scores.clone(); }
    }
    public static final class Result {
        public final PerceptionWorker.Status status;
        public final long generation, captureEndNs, completionNs;
        public final Evidence evidence;
        private Result(PerceptionWorker.Status status, long generation, long end, long completion, Evidence evidence) {
            this.status=status; this.generation=generation; captureEndNs=end; completionNs=completion; this.evidence=evidence;
        }
    }
    private static final long SAMPLE_NS=62500, BLOCK=1600, WINDOW=15360;
    private final Clock clock;
    private final long maxAgeNs;
    private final Backend backend;
    private long generation, nextSample, baseNs=-1, lastNow=-1, lastWindowEnd=-1;
    private boolean busy, cancelled, failed;
    /** Public path intentionally has no runtime and always reports unavailable. */
    public NsAudioWorker(Clock clock, long maxAgeNs) { this(clock,maxAgeNs,null); }
    NsAudioWorker(Clock clock, long maxAgeNs, Backend backend) {
        if (clock == null || maxAgeNs <= 0) throw new IllegalArgumentException();
        this.clock=clock; this.maxAgeNs=maxAgeNs; this.backend=backend;
    }
    public synchronized long generation() { return generation; }
    private Result result(PerceptionWorker.Status s, long gen, long end, long now, Evidence value) {
        return new Result(s,gen,end,now,value);
    }
    private long readClock() {
        try { return clock.nowNs(); } catch (RuntimeException e) { return -1; }
    }
    private boolean validNow(long now) {
        if (now < 0 || now < lastNow) { failed=true; return false; }
        lastNow=now; return true;
    }
    /** Mapping states are external assertions, never evidence of physical clock provenance.
     * Caller retains ownership of the block and must close it. */
    public Result audio(Pcm16Ingress.Block block, Pcm16Ingress.MappingState origin,
                        Pcm16Ingress.MappingState projection) {
        if (block == null) return result(PerceptionWorker.Status.INVALID,-1,-1,-1,null);
        long gen=block.sourceGeneration, end=block.captureEndNs, start=block.startSample;
        float[] samples;
        synchronized (this) {
            if (gen != generation) return result(PerceptionWorker.Status.OLD_GENERATION,gen,end,-1,null);
            if (cancelled) return result(PerceptionWorker.Status.CANCELLED,gen,end,-1,null);
            if (failed || backend == null) return result(PerceptionWorker.Status.UNAVAILABLE,gen,end,-1,null);
            if (origin != Pcm16Ingress.MappingState.CALLER_ASSERTED_EXACT ||
                    projection != Pcm16Ingress.MappingState.CALLER_ASSERTED_EXACT) {
                failed=true; return result(PerceptionWorker.Status.UNAVAILABLE,gen,end,-1,null);
            }
            if (busy) { failed=true; return result(PerceptionWorker.Status.BUSY,gen,end,-1,null); }
            if (start != nextSample || start < 0 || start > Long.MAX_VALUE-BLOCK ||
                    start+BLOCK > Long.MAX_VALUE/SAMPLE_NS) {
                failed=true; return result(PerceptionWorker.Status.INVALID,gen,end,-1,null);
            }
            long elapsed=(start+BLOCK)*SAMPLE_NS;
            if (end < elapsed || (baseNs >= 0 && end-elapsed != baseNs)) {
                failed=true; return result(PerceptionWorker.Status.INVALID,gen,end,-1,null);
            }
            long now=readClock();
            if (!validNow(now) || now < end) { failed=true; return result(PerceptionWorker.Status.INVALID,gen,end,now,null); }
            if (now-end > maxAgeNs) { failed=true; return result(PerceptionWorker.Status.STALE,gen,end,now,null); }
            try { samples=block.copySamples(); }
            catch (IllegalStateException e) { failed=true; return result(PerceptionWorker.Status.INVALID,gen,end,now,null); }
            if (samples.length != BLOCK) { failed=true; return result(PerceptionWorker.Status.INVALID,gen,end,now,null); }
            if (baseNs < 0) baseNs=end-elapsed;
            nextSample=start+BLOCK; busy=true;
        }
        Window window=null; boolean error=false;
        try { window=backend.audio(start,samples); }
        catch (Exception | LinkageError | OutOfMemoryError e) { error=true; }
        finally { java.util.Arrays.fill(samples,0f); }
        synchronized (this) {
            busy=false;
            if (gen != generation || cancelled) return result(PerceptionWorker.Status.CANCELLED,gen,end,-1,null);
            if (failed || error) { failed=true; return result(PerceptionWorker.Status.FAILED,gen,end,-1,null); }
            long now=readClock();
            if (!validNow(now) || now < end) { failed=true; return result(PerceptionWorker.Status.INVALID,gen,end,now,null); }
            if (now-end > maxAgeNs) { failed=true; return result(PerceptionWorker.Status.STALE,gen,end,now,null); }
            if (window == null) return result(PerceptionWorker.Status.PENDING,gen,end,now,null);
            if (window.startSample < 0 || window.endSample < window.startSample ||
                    window.endSample-window.startSample != WINDOW || window.endSample > nextSample ||
                    window.endSample <= lastWindowEnd || window.scores == null || window.scores.length != 521 ||
                    window.endSample > (Long.MAX_VALUE-baseNs)/SAMPLE_NS) {
                failed=true; return result(PerceptionWorker.Status.INVALID,gen,end,now,null);
            }
            for (float score : window.scores) if (Float.isNaN(score) || Float.isInfinite(score)) {
                failed=true; return result(PerceptionWorker.Status.INVALID,gen,end,now,null);
            }
            long windowEnd=baseNs+window.endSample*SAMPLE_NS;
            long windowStart=baseNs+window.startSample*SAMPLE_NS;
            if (now-windowEnd > maxAgeNs) { failed=true; return result(PerceptionWorker.Status.STALE,gen,windowEnd,now,null); }
            lastWindowEnd=window.endSample;
            return result(PerceptionWorker.Status.READY,gen,windowEnd,now,new Evidence(windowStart,windowEnd,window.scores));
        }
    }
    public synchronized boolean sourceLost(long token) { if (token != generation) return false; failed=true; return true; }
    public synchronized boolean cancel(long token) { if (token != generation) return false; cancelled=true; return true; }
    public synchronized boolean restart(long token) {
        if (token != generation || busy || generation == Long.MAX_VALUE) return false;
        try { if (backend != null) backend.reset(); }
        catch (Exception | LinkageError e) { failed=true; return false; }
        generation++; nextSample=0; baseNs=-1; lastNow=-1; lastWindowEnd=-1; cancelled=false; failed=false;
        return true;
    }
}
