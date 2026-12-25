package org.floodlight.replay.perception;

import java.util.Collections;
import java.util.concurrent.atomic.AtomicLong;

/** Generated data only, no native session or physical input. */
public final class FakeWorkerEvidence {
    public static PerceptionWorker.Result<PerceptionWorker.VisionEvidence> vision(long now, int classId, boolean observed) {
        PerceptionWorker.Backend fake = new PerceptionWorker.Backend() {
            public PerceptionWorker.VisionEvidence camera(int w,int h,byte[] data) {
                return new PerceptionWorker.VisionEvidence(observed ? PerceptionWorker.EvidenceState.OBSERVED : PerceptionWorker.EvidenceState.UNAVAILABLE,
                    observed ? Collections.singletonList(new PerceptionWorker.Detection(classId, 0.5f, 0.1f, 0.1f, 0.9f, 0.9f)) : Collections.emptyList(),
                    PerceptionWorker.EvidenceState.UNAVAILABLE,null);
            }
            public PerceptionWorker.AudioEvidence audio(int rate,long start,float[] data) { return null; }
            public void reset() { }
        };
        PerceptionWorker worker=new PerceptionWorker(() -> now,200,200,fake);
        return worker.camera(worker.generation(),now,1,1,new byte[3]);
    }
    public static PerceptionWorker.Result<PerceptionWorker.AudioEvidence> readyAudio() {
        AtomicLong clock=new AtomicLong();
        PerceptionWorker.Backend fake = new PerceptionWorker.Backend() {
            int count;
            public PerceptionWorker.VisionEvidence camera(int w,int h,byte[] data) { return null; }
            public PerceptionWorker.AudioEvidence audio(int rate,long start,float[] data) {
                return ++count == 10 ? new PerceptionWorker.AudioEvidence(40,1000,new float[521]) : null;
            }
            public void reset() { }
        };
        PerceptionWorker worker=new PerceptionWorker(clock::get,200,200,fake);
        PerceptionWorker.Result<PerceptionWorker.AudioEvidence> result=null;
        for(int i=0;i<10;i++) {
            clock.set(100L*(i+1));
            result=worker.audio(worker.generation(),clock.get(),16000,1600L*i,new float[1600]);
        }
        return result;
    }
    public static PerceptionWorker.Result<PerceptionWorker.AudioEvidence> unavailableAudio(long now) {
        PerceptionWorker worker=new PerceptionWorker(() -> now,200,200);
        return worker.audio(worker.generation(),now,16000,0,new float[1600]);
    }
}
