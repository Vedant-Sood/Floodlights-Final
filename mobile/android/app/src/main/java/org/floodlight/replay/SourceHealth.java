package org.floodlight.replay;

/** Receipt health for one foreground diagnostic session, using one monotonic clock. */
final class SourceHealth {
    enum State { STOPPED, STARTING, ACTIVE, DEGRADED, FAILED }

    private final long timeoutMs;
    private long generation;
    private long startedMs;
    private long lastReceiptMs;
    private State state = State.STOPPED;

    SourceHealth(long timeoutMs) {
        if (timeoutMs <= 0) throw new IllegalArgumentException("timeout must be positive");
        this.timeoutMs = timeoutMs;
    }

    synchronized long start(long nowMs) {
        generation++;
        startedMs = nowMs;
        lastReceiptMs = -1;
        state = State.STARTING;
        return generation;
    }

    synchronized boolean isCurrent(long token) {
        return token == generation && state != State.STOPPED && state != State.FAILED;
    }

    /** Called at receipt, not capture. Late callbacks from previous sessions are ignored. */
    synchronized boolean received(long token, long nowMs) {
        if (!isCurrent(token) || nowMs < startedMs || (lastReceiptMs >= 0 && nowMs < lastReceiptMs)) {
            return false;
        }
        lastReceiptMs = nowMs;
        boolean changed = state != State.ACTIVE;
        state = State.ACTIVE;
        return changed;
    }

    synchronized boolean check(long nowMs) {
        if (state != State.STARTING && state != State.ACTIVE) return false;
        long reference = lastReceiptMs < 0 ? startedMs : lastReceiptMs;
        if (nowMs < reference || nowMs - reference > timeoutMs) {
            state = State.DEGRADED;
            return true;
        }
        return false;
    }

    synchronized boolean fail(long token) {
        if (!isCurrent(token)) return false;
        state = State.FAILED;
        return true;
    }

    synchronized void stop() {
        generation++;
        state = State.STOPPED;
    }

    synchronized boolean isState(long token, State expected) {
        return token == generation && state == expected;
    }

    synchronized State state() { return state; }
}
