package org.floodlight.replay.perception;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/** Standalone synthetic PCM and fake backend only; no Android or native runtime. */
public final class NsAudioWorkerCheck {
    private static final Pcm16Ingress.MappingState EXACT=Pcm16Ingress.MappingState.CALLER_ASSERTED_EXACT;
    private static void check(boolean ok) { if (!ok) throw new AssertionError(); }
    private static Pcm16Ingress.Block block(Pcm16Ingress ingress,long gen,long n,long base) {
        long start=n*1600, end=base+(n+1)*100_000_000;
        Pcm16Ingress.Outcome o=ingress.offer(gen,start,new short[1600],1600,base+n*100_000_000,end);
        check(o.status==Pcm16Ingress.Status.READY); return o.block;
    }
    private static Pcm16Ingress ingress(long gen,long base) {
        Pcm16Ingress i=new Pcm16Ingress(); check(i.reset(gen,EXACT,EXACT,base)==Pcm16Ingress.Status.READY); return i;
    }
    private static final class Fake implements NsAudioWorker.Backend {
        int calls; boolean output, shift; AtomicLong advanceClock;
        CountDownLatch entered, release;
        public NsAudioWorker.Window audio(long start,float[] pcm) throws Exception {
            calls++; if (advanceClock!=null) advanceClock.addAndGet(200_000_001); if (entered!=null) { entered.countDown(); release.await(); }
            return output ? new NsAudioWorker.Window(shift ? 1 : 0,shift ? 15361 : 15360,new float[521]) : null;
        }
        public void reset() { calls=0; }
    }
    public static void main(String[] args) throws Exception {
        long base=1; AtomicLong now=new AtomicLong(); Fake fake=new Fake();
        NsAudioWorker w=new NsAudioWorker(now::get,200_000_000,fake);
        Pcm16Ingress i=ingress(0,base);
        for (int n=0;n<10;n++) {
            Pcm16Ingress.Block b=block(i,0,n,base); now.set(b.captureEndNs); fake.output=n==9;
            NsAudioWorker.Result r=w.audio(b,EXACT,EXACT); b.close();
            check(r.status==(n==9 ? PerceptionWorker.Status.READY : PerceptionWorker.Status.PENDING));
            if(n==9) { check(r.captureEndNs==960_000_001 && r.completionNs==1_000_000_001);
                check(r.evidence.windowStartNs==base && r.evidence.windowEndNs==960_000_001 && r.evidence.uncertain); }
        }
        Pcm16Ingress.Block duplicate=block(i,0,10,base); now.set(duplicate.captureEndNs);
        check(w.audio(duplicate,EXACT,EXACT).status==PerceptionWorker.Status.INVALID); duplicate.close();
        check(w.restart(0));
        Pcm16Ingress old=ingress(0,base); Pcm16Ingress.Block ob=block(old,0,0,base);
        check(w.audio(ob,EXACT,EXACT).status==PerceptionWorker.Status.OLD_GENERATION); ob.close();
        i=ingress(1,base); Pcm16Ingress.Block b=block(i,1,0,base); now.set(b.captureEndNs+200_000_000);
        fake.output=false; check(w.audio(b,EXACT,EXACT).status==PerceptionWorker.Status.PENDING); b.close();
        b=block(i,1,1,base); now.set(b.captureEndNs+200_000_001);
        check(w.audio(b,EXACT,EXACT).status==PerceptionWorker.Status.STALE); b.close();
        check(w.restart(1)); i=ingress(2,base); b=block(i,2,0,base); now.set(b.captureEndNs);
        check(w.audio(b,Pcm16Ingress.MappingState.UNVERIFIED,EXACT).status==PerceptionWorker.Status.UNAVAILABLE); b.close();
        check(w.restart(2)); i=ingress(3,base); b=block(i,3,0,base); b.close();
        b=block(i,3,1,base); now.set(b.captureEndNs);
        check(w.audio(b,EXACT,EXACT).status==PerceptionWorker.Status.INVALID); b.close();
        check(w.restart(3)); i=ingress(4,base); b=block(i,4,0,base); now.set(b.captureEndNs);
        fake.entered=new CountDownLatch(1); fake.release=new CountDownLatch(1);
        final Pcm16Ingress.Block inFlight=b;
        AtomicReference<NsAudioWorker.Result> result=new AtomicReference<>();
        Thread t=new Thread(() -> result.set(w.audio(inFlight,EXACT,EXACT))); t.start();
        check(fake.entered.await(2,TimeUnit.SECONDS)); check(w.cancel(4)); check(!w.restart(4));
        fake.release.countDown(); t.join(2000); check(!t.isAlive());
        check(result.get().status==PerceptionWorker.Status.CANCELLED && result.get().evidence==null); b.close();
        check(w.restart(4)); fake.entered=null; i=ingress(5,Long.MAX_VALUE-100_000_000);
        b=block(i,5,0,Long.MAX_VALUE-100_000_000); now.set(Long.MAX_VALUE);
        check(w.audio(b,EXACT,EXACT).status==PerceptionWorker.Status.PENDING); b.close();
        Pcm16Ingress.Outcome overflow=i.offer(5,1600,new short[1600],1600,Long.MAX_VALUE,Long.MAX_VALUE);
        check(overflow.status==Pcm16Ingress.Status.INVALID);
        check(w.restart(5)); i=ingress(6,base); b=block(i,6,0,base); now.set(b.captureEndNs);
        check(w.audio(b,EXACT,Pcm16Ingress.MappingState.UNVERIFIED).status==PerceptionWorker.Status.UNAVAILABLE); b.close();
        check(w.restart(6)); i=ingress(7,base); b=block(i,7,0,base); now.set(b.captureEndNs);
        fake.advanceClock=now;
        check(w.audio(b,EXACT,EXACT).status==PerceptionWorker.Status.STALE); b.close(); fake.advanceClock=null;
        NsAudioWorker disabled=new NsAudioWorker(now::get,1);
        i=ingress(0,base); b=block(i,0,0,base);
        check(disabled.audio(b,EXACT,EXACT).status==PerceptionWorker.Status.UNAVAILABLE); b.close();
        System.out.println("PASS: ns audio evidence, exact age, mapping, discontinuity, generation, cancellation and overflow");
    }
}
