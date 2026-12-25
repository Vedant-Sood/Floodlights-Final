package org.floodlight.replay;

import static org.junit.Assert.*;
import org.junit.Test;

public class SourceHealthTest {
    @Test public void reportsStallsAndRecoveryWithoutClaimingCaptureFreshness() {
        SourceHealth health = new SourceHealth(500);
        long token = health.start(1000);
        assertEquals(SourceHealth.State.STARTING, health.state());
        assertFalse(health.check(1500));
        assertTrue(health.check(1501));
        assertEquals(SourceHealth.State.DEGRADED, health.state());
        assertTrue(health.received(token, 1600));
        assertEquals(SourceHealth.State.ACTIVE, health.state());
        assertFalse(health.received(token, 1601));
        assertFalse(health.check(2101));
        assertTrue(health.check(2102));
        assertEquals(SourceHealth.State.DEGRADED, health.state());
    }

    @Test public void rejectsLateCallbacksFromStopFailureAndRestart() {
        SourceHealth health = new SourceHealth(500);
        long old = health.start(10);
        health.stop();
        long current = health.start(20);
        assertFalse(health.received(old, 25));
        assertFalse(health.fail(old));
        assertFalse(health.received(current, 19));
        assertTrue(health.received(current, 25));
        assertFalse(health.received(current, 24));
        assertTrue(health.fail(current));
        assertTrue(health.isState(current, SourceHealth.State.FAILED));
        assertFalse(health.isState(old, SourceHealth.State.FAILED));
        assertFalse(health.received(current, 30));
        assertEquals(SourceHealth.State.FAILED, health.state());
    }

    @Test public void backwardClockIsDegradedAndRequiresNewReceipt() {
        SourceHealth health = new SourceHealth(500);
        long token = health.start(100);
        assertTrue(health.received(token, 110));
        assertTrue(health.check(109));
        assertFalse(health.received(token, 109));
        assertTrue(health.received(token, 111));
    }
}
