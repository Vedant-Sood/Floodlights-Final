package org.floodlight.replay.capture;

/** Explicit bounded BOOTTIME anchor projection; not proof that a device's read counter is aligned. */
final class SourceClock {
    enum Status { READY, UNKNOWN, INVALID, STALE }
    static final class Mapping {
        final Status status; final long nanos;
        Mapping(Status status,long nanos) { this.status=status; this.nanos=nanos; }
    }
    private long generation=-1, lastPosition=-1, lastNanos=-1;
    synchronized void start(long generation) { this.generation=generation; lastPosition=-1; lastNanos=-1; }
    synchronized void stop() { generation=-1; lastPosition=-1; lastNanos=-1; }
    /** Requires an independently verified BOOTTIME source and read-index/frame-position alignment.
     * Receipt time is used solely as a bound, never substituted for capture time. */
    synchronized Mapping audio(long generation, boolean verified, int rate, long anchorFrame, long anchorNs,
                               long readEndFrame, long nowNs, long maxAgeNs) {
        if(generation!=this.generation || generation<0 || !verified || anchorFrame<0 || anchorNs<=0 || nowNs<=0)
            return new Mapping(Status.UNKNOWN,-1);
        if(rate!=16000 || readEndFrame<0 || maxAgeNs<=0 || anchorNs>nowNs ||
                (lastPosition>=0 && (anchorFrame<lastPosition || anchorNs<lastNanos)))
            return new Mapping(Status.INVALID,-1);
        long delta;
        try { delta=Math.subtractExact(readEndFrame,anchorFrame); }
        catch(ArithmeticException e) { return new Mapping(Status.INVALID,-1); }
        // No extrapolation beyond five seconds of samples, regardless of caller budget.
        if(delta < -5L*rate || delta > 5L*rate) return new Mapping(Status.INVALID,-1);
        long offset=(delta*1_000_000_000L)/rate, mapped;
        try { mapped=Math.addExact(anchorNs,offset); }
        catch(ArithmeticException e) { return new Mapping(Status.INVALID,-1); }
        if(mapped<=0 || mapped>nowNs) return new Mapping(Status.INVALID,-1);
        lastPosition=anchorFrame; lastNanos=anchorNs;
        if(nowNs-mapped>maxAgeNs) return new Mapping(Status.STALE,-1);
        return new Mapping(Status.READY,mapped);
    }
}
