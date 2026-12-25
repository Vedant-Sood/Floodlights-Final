package org.floodlight.replay.perception;

import java.util.Collections;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/** Standalone fake-only contract checks; no Android, native runtime or model execution. */
public final class PerceptionWorkerContractCheck {
    private static void check(boolean value) { if (!value) throw new AssertionError(); }
    private static final class Fake implements PerceptionWorker.Backend {
        final AtomicLong clock;
        int blocks;
        boolean advance, premature, resetFailure;
        CountDownLatch entered, release;
        Fake(AtomicLong clock) { this.clock=clock; }
        public PerceptionWorker.VisionEvidence camera(int w,int h,byte[] bgr) throws Exception {
            if (entered != null) { entered.countDown(); release.await(); }
            if (advance) clock.addAndGet(201);
            bgr[0]=42;
            return new PerceptionWorker.VisionEvidence(PerceptionWorker.EvidenceState.OBSERVED,
                    Collections.emptyList(), PerceptionWorker.EvidenceState.OBSERVED, new float[96*54]);
        }
        public PerceptionWorker.AudioEvidence audio(int rate,long start,float[] mono) {
            blocks++; mono[0]=1;
            return blocks < 10 && !premature ? null : new PerceptionWorker.AudioEvidence(0,960,new float[521]);
        }
        public void reset() { if (resetFailure) throw new IllegalStateException(); blocks=0; }
    }
    public static void main(String[] args) throws Exception {
        AtomicLong clock=new AtomicLong(1000);
        PerceptionWorker disabled=new PerceptionWorker(clock::get,200,200);
        check(disabled.camera(disabled.generation(), 1000,1,1,new byte[3]).status == PerceptionWorker.Status.UNAVAILABLE);
        check(disabled.audio(disabled.generation(), 1000,16000,0,new float[1600]).status == PerceptionWorker.Status.UNAVAILABLE);

        Fake fake=new Fake(clock);
        PerceptionWorker worker=new PerceptionWorker(clock::get,200,200,fake);
        byte[] pixels=new byte[3];
        PerceptionWorker.Result<PerceptionWorker.VisionEvidence> ready=worker.camera(worker.generation(), 1000,1,1,pixels);
        check(ready.status == PerceptionWorker.Status.READY && pixels[0] == 0 && ready.evidence.uncertain);
        check(ready.captureMs == 1000 && ready.completionMs == 1000);
        check(worker.camera(worker.generation(), 1000,1,1,pixels).status == PerceptionWorker.Status.INVALID);
        clock.set(1100); fake.advance=true;
        check(worker.camera(worker.generation(), 1100,1,1,pixels).status == PerceptionWorker.Status.STALE);
        check(worker.restart(worker.generation())); fake.advance=false;

        clock.set(1000); fake.entered=new CountDownLatch(1); fake.release=new CountDownLatch(1);
        AtomicReference<PerceptionWorker.Result<PerceptionWorker.VisionEvidence>> result=new AtomicReference<>();
        Thread t=new Thread(() -> result.set(worker.camera(worker.generation(), 1000,1,1,pixels))); t.setDaemon(true); t.start();
        check(fake.entered.await(2, TimeUnit.SECONDS));
        worker.cancel(worker.generation()); check(!worker.restart(worker.generation())); fake.release.countDown(); t.join(2000); check(!t.isAlive());
        check(result.get().status == PerceptionWorker.Status.CANCELLED && result.get().evidence == null);
        check(worker.restart(worker.generation())); fake.entered=null;

        for (int i=0;i<10;i++) {
            clock.set((i+1)*100L);
            float[] input=new float[1600];
            PerceptionWorker.Result<PerceptionWorker.AudioEvidence> a=worker.audio(worker.generation(), (i+1)*100L,16000,i*1600L,input);
            check(input[0] == 0);
            check(a.status == (i==9 ? PerceptionWorker.Status.READY : PerceptionWorker.Status.PENDING));
            if (i==9) check(a.captureMs == 960 && a.evidence.direction == PerceptionWorker.Direction.UNKNOWN);
        }
        clock.set(1100);
        check(worker.audio(worker.generation(), 1100,16000,16001,new float[1600]).status == PerceptionWorker.Status.INVALID);
        check(worker.camera(worker.generation(), 1100,1,1,pixels).status == PerceptionWorker.Status.READY);
        check(worker.audio(worker.generation(), 1100,16000,16000,new float[1600]).status == PerceptionWorker.Status.UNAVAILABLE);
        check(worker.restart(worker.generation()));

        fake.blocks=0; fake.premature=true; clock.set(100);
        check(worker.audio(worker.generation(), 100,16000,0,new float[1600]).status == PerceptionWorker.Status.FAILED);
        check(worker.camera(worker.generation(), 100,1,1,pixels).status == PerceptionWorker.Status.READY);
        check(worker.restart(worker.generation()));
        float[] invalid=new float[1600]; invalid[0]=Float.NaN;
        check(worker.audio(worker.generation(), 100,16000,0,invalid).status == PerceptionWorker.Status.INVALID);
        check(worker.audio(worker.generation(), 100,16000,0,new float[1600]).status == PerceptionWorker.Status.UNAVAILABLE);
        check(worker.restart(worker.generation()));
        worker.sourceLost(worker.generation(), PerceptionWorker.Modality.AUDIO);
        check(worker.audio(worker.generation(), 100,16000,0,new float[1600]).status == PerceptionWorker.Status.UNAVAILABLE);
        check(worker.camera(worker.generation(), 100,1,1,pixels).status == PerceptionWorker.Status.READY);
        check(worker.restart(worker.generation()));
        PerceptionWorker.VisionEvidence missing = new PerceptionWorker.VisionEvidence(
                PerceptionWorker.EvidenceState.UNAVAILABLE, Collections.emptyList(),
                PerceptionWorker.EvidenceState.UNAVAILABLE, null);
        check(missing.detectorState == PerceptionWorker.EvidenceState.UNAVAILABLE && missing.copyRelativeDepth() == null);
        boolean rejected=false;
        try { new PerceptionWorker.VisionEvidence(PerceptionWorker.EvidenceState.OBSERVED,
                Collections.emptyList(), PerceptionWorker.EvidenceState.OBSERVED, null); }
        catch (IllegalArgumentException expected) { rejected=true; }
        check(rejected);
        Fake duplicate=new Fake(clock);
        PerceptionWorker duplicateWorker=new PerceptionWorker(clock::get,200,200,duplicate);
        for (int i=0;i<10;i++) { clock.set((i+1)*100L); duplicateWorker.audio(duplicateWorker.generation(), (i+1)*100L,16000,i*1600L,new float[1600]); }
        clock.set(1100);
        check(duplicateWorker.audio(duplicateWorker.generation(), 1100,16000,16000,new float[1600]).status == PerceptionWorker.Status.INVALID);
        check(duplicateWorker.audio(duplicateWorker.generation(), 1200,16000,17600,new float[1600]).status == PerceptionWorker.Status.UNAVAILABLE);
        duplicate.resetFailure=true;
        check(!duplicateWorker.restart(duplicateWorker.generation()));
        check(duplicateWorker.camera(duplicateWorker.generation(), 1100,1,1,pixels).status == PerceptionWorker.Status.UNAVAILABLE);
        long prior=worker.generation(); check(worker.restart(prior));
        check(worker.camera(prior,100,1,1,pixels).status == PerceptionWorker.Status.OLD_GENERATION);
        check(worker.audio(prior,100,16000,0,null).status == PerceptionWorker.Status.OLD_GENERATION);
        check(!worker.sourceLost(prior, PerceptionWorker.Modality.AUDIO));
        check(!worker.cancel(prior) && !worker.restart(prior));
        fake.premature=false; clock.set(100);
        check(worker.audio(worker.generation(),100,16000,0,new float[1600]).status == PerceptionWorker.Status.PENDING);
        System.out.println("PASS: disabled backend, freshness, cancellation, bounds, audio loss and independent vision");
    }
}
