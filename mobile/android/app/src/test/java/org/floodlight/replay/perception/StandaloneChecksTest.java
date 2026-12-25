package org.floodlight.replay.perception;

import org.junit.Test;

/** Runs the standalone contract checks as part of the ordinary unit test task. */
public final class StandaloneChecksTest {
    @Test public void nanosecondAudioWorker() throws Exception { NsAudioWorkerCheck.main(new String[0]); }
    @Test public void pcm16Ingress() { Pcm16IngressCheck.main(new String[0]); }
    @Test public void perceptionWorkerContract() throws Exception { PerceptionWorkerContractCheck.main(new String[0]); }
}
