package org.floodlight.replay;

import static org.junit.Assert.*;
import org.junit.Test;

public class CaptureLeaseTest {
    @Test public void preventsOverlappingOwnersUntilReleaseAndIgnoresLateCleanup() {
        CaptureLease<Object> lease = new CaptureLease<>();
        Object old = new Object();
        Object current = new Object();
        assertTrue(lease.acquire(old));
        assertFalse(lease.acquire(current));
        lease.release(old, true);
        assertTrue(lease.acquire(current));
        lease.release(old, false);
        assertTrue(lease.isBusy());
        assertFalse(lease.hasFailed());
        lease.release(current, true);
        assertFalse(lease.isBusy());
    }

    @Test public void failedReleaseBlocksAnotherCaptureInThisProcess() {
        CaptureLease<Object> lease = new CaptureLease<>();
        Object capture = new Object();
        assertTrue(lease.acquire(capture));
        lease.release(capture, false);
        assertTrue(lease.hasFailed());
        assertFalse(lease.acquire(new Object()));
    }
}
