package org.floodlight.replay.perception;

import java.util.Arrays;

/** Narrow 16 kHz mono PCM16 assembler. Caller must establish clock mapping independently.
 * This class does not read Android clocks, own capture generations, or enable inference. */
public final class Pcm16Ingress {
    public enum Status { PENDING, READY, CLOCK_UNAVAILABLE, INVALID, OLD_GENERATION, UNAVAILABLE }
    /** Assertions from a future reviewed caller, not proof of device alignment. */
    public enum MappingState { UNVERIFIED, CALLER_ASSERTED_EXACT }
    private static final int BLOCK = 1600;
    private static final long SAMPLE_NS = 62500;
    public static final class Block implements AutoCloseable {
        public final long sourceGeneration, startSample, captureEndNs, receiptMonotonicNs;
        private final float[] samples;
        private boolean closed;
        private Block(long generation, long start, long end, long receipt, float[] samples) {
            this.sourceGeneration=generation; this.startSample=start; this.captureEndNs=end;
            this.receiptMonotonicNs=receipt; this.samples=samples;
        }
        public synchronized float[] copySamples() {
            if (closed) throw new IllegalStateException("block closed");
            return samples.clone();
        }
        @Override public synchronized void close() { Arrays.fill(samples, 0f); closed=true; }
    }
    public static final class Outcome {
        public final Status status; public final Block block;
        private Outcome(Status status, Block block) { this.status=status; this.block=block; }
    }
    private long generation=-1, baseNs, nextSample, lastReceipt=-1;
    private final float[] pending=new float[BLOCK];
    private int pendingCount;
    private boolean failed=true;

    /** Caller assertion only: exact, independently verified monotonic time of sample zero.
     * A raw AudioTimestamp anchor or receipt time does not satisfy this requirement. */
    public synchronized Status reset(long sourceGeneration, MappingState origin, MappingState projection,
                                     long assertedSampleZeroMonotonicNs) {
        if (sourceGeneration < 0 || sourceGeneration <= generation || origin == null || projection == null)
            throw new IllegalArgumentException("invalid generation or mapping state");
        Arrays.fill(pending,0f); generation=sourceGeneration;
        nextSample=0; pendingCount=0; lastReceipt=-1; failed=true;
        if (origin != MappingState.CALLER_ASSERTED_EXACT || projection != MappingState.CALLER_ASSERTED_EXACT ||
                assertedSampleZeroMonotonicNs < 0) return Status.CLOCK_UNAVAILABLE;
        baseNs=assertedSampleZeroMonotonicNs; failed=false;
        return Status.READY;
    }
    private Outcome fail(Status status) {
        Arrays.fill(pending,0f); pendingCount=0; failed=true; return new Outcome(status,null);
    }
    /** Mapped first-sample and receipt times must share one verified monotonic domain.
     * A missing/unverified mapping is represented by -1 and latches unavailable. */
    public synchronized Outcome offer(long sourceGeneration, long startSample, short[] pcm, int count,
                                      long mappedFirstSampleNs, long receiptMonotonicNs) {
        if (sourceGeneration != generation) return new Outcome(Status.OLD_GENERATION,null);
        if (failed) return new Outcome(Status.UNAVAILABLE,null);
        if (mappedFirstSampleNs < 0 || receiptMonotonicNs < 0) return fail(Status.CLOCK_UNAVAILABLE);
        if (pcm == null || count <= 0 || count > BLOCK || count > pcm.length || startSample != nextSample ||
                startSample > Long.MAX_VALUE-count || startSample > (Long.MAX_VALUE-baseNs)/SAMPLE_NS)
            return fail(Status.INVALID);
        long expected=baseNs+startSample*SAMPLE_NS;
        if (expected != mappedFirstSampleNs || expected > Long.MAX_VALUE-(long)count*SAMPLE_NS ||
                receiptMonotonicNs < expected+(long)count*SAMPLE_NS ||
                (lastReceipt >= 0 && receiptMonotonicNs < lastReceipt)) return fail(Status.INVALID);
        lastReceipt=receiptMonotonicNs;
        Block output=null;
        for (int i=0;i<count;i++) {
            pending[pendingCount++]=pcm[i]/32768f;
            if (pendingCount==BLOCK) {
                long endSample=startSample+i+1;
                if (endSample > (Long.MAX_VALUE-baseNs)/SAMPLE_NS) return fail(Status.INVALID);
                long endNs=baseNs+endSample*SAMPLE_NS;
                output=new Block(generation,endSample-BLOCK,endNs,receiptMonotonicNs,pending.clone());
                Arrays.fill(pending,0f); pendingCount=0;
            }
        }
        nextSample+=count;
        return new Outcome(output == null ? Status.PENDING : Status.READY,output);
    }
    /** Stop/loss clears partial samples. Late prior-generation calls cannot reset state. */
    public synchronized boolean sourceLost(long sourceGeneration) {
        if (sourceGeneration != generation) return false;
        fail(Status.UNAVAILABLE); return true;
    }
}
