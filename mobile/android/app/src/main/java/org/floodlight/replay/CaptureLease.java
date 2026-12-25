package org.floodlight.replay;

/** One in-process capture at a time, including while a previous owner is stopping. */
final class CaptureLease<T> {
    private T owner;
    private boolean releaseFailed;

    synchronized boolean acquire(T candidate) {
        if (candidate == null) throw new IllegalArgumentException("owner required");
        if (owner != null || releaseFailed) return false;
        owner = candidate;
        return true;
    }

    synchronized void release(T candidate, boolean succeeded) {
        if (candidate == null || owner != candidate) return;
        owner = null;
        if (!succeeded) releaseFailed = true;
    }

    synchronized boolean isBusy() { return owner != null; }
    synchronized boolean hasFailed() { return releaseFailed; }
}
