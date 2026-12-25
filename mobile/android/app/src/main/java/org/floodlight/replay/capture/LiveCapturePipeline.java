package org.floodlight.replay.capture;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicBoolean;

/** Foreground, memory-only capture diagnostics. No inference or output path exists here. */
public final class LiveCapturePipeline {
    private static final int MAX_WIDTH = 1920, MAX_HEIGHT = 1080;
    private static final int MAX_PIXELS = MAX_WIDTH * MAX_HEIGHT;
    private static final int MAX_AUDIO = 1600;
    private static final long CAMERA_SAMPLE_MS = 200;
    private final HeldPerceptionBridge bridge = new HeldPerceptionBridge();
    private final SourceClock audioClock = new SourceClock();
    private final AtomicBoolean cameraBusy = new AtomicBoolean();
    private final AtomicBoolean audioBusy = new AtomicBoolean();
    public enum CheckState { OFF, WAITING, ACCEPTED, REJECTED }
    private boolean enabled;
    private CheckState cameraCheck=CheckState.OFF, audioCheck=CheckState.OFF;
    private long epoch;
    private long cameraGeneration = -1, audioGeneration = -1;
    private long cameraFirst = -1, cameraLast = -1, cameraReceipts, cameraCopied, cameraDropped, cameraInvalid;
    private long audioLast = -1, audioBlocks, audioCopied, audioInvalid, lastAudioEnd = -1;
    private long lastCameraCopy = -1, lastCameraSourceNs = -1;
    private boolean cameraSourceOrdered, audioTimestampSeen;
    private Boolean cameraRealtimeReported;

    /** Only the device user can opt into memory-only diagnostics; inference remains hard-held. */
    public synchronized void setEnabled(boolean value) {
        if (enabled != value) {
            epoch++; lastAudioEnd=-1; lastCameraCopy=-1;
            audioClock.stop();
            if (value && audioGeneration>=0) audioClock.start(audioGeneration);
            cameraCheck = value ? CheckState.WAITING : CheckState.OFF;
            audioCheck = value ? CheckState.WAITING : CheckState.OFF;
        }
        enabled = value;
        bridge.enabled(value);
    }
    public synchronized boolean isEnabled() { return enabled; }
    public boolean inferenceEnabled() { return false; }
    public synchronized void cameraStart(long generation) {
        bridge.cameraStart(generation);
        cameraGeneration=generation; cameraFirst=-1; cameraLast=-1; cameraReceipts=0;
        cameraCopied=0; cameraDropped=0; cameraInvalid=0; lastCameraCopy=-1;
        lastCameraSourceNs=-1; cameraSourceOrdered=false; cameraRealtimeReported=null; cameraCheck=enabled ? CheckState.WAITING : CheckState.OFF;
    }
    public synchronized void audioStart(long generation) {
        bridge.audioStart(generation);
        audioClock.stop();
        if(enabled) audioClock.start(generation);
        audioGeneration=generation; audioLast=-1; audioBlocks=0; audioCopied=0;
        audioInvalid=0; audioTimestampSeen=false; lastAudioEnd=-1; audioCheck=enabled ? CheckState.WAITING : CheckState.OFF;
    }
    public synchronized void cameraTimestampSource(long generation, Boolean realtime) {
        if(generation==cameraGeneration) cameraRealtimeReported=realtime;
    }
    public synchronized void cameraStop() { bridge.cameraStop(); cameraRealtimeReported=null; cameraGeneration=-1; cameraCheck=enabled ? CheckState.WAITING : CheckState.OFF; }
    public synchronized void audioStop() { audioClock.stop(); bridge.audioStop(); audioGeneration=-1; audioCheck=enabled ? CheckState.WAITING : CheckState.OFF; }
    public synchronized void audioStop(long generation) { if(audioGeneration==generation) audioStop(); }

    /** A plane is borrowed only during the call; dimensions describe the full uncropped image. */
    public static final class Plane {
        final ByteBuffer buffer; final int rowStride, pixelStride;
        public Plane(ByteBuffer buffer, int rowStride, int pixelStride) {
            this.buffer=buffer; this.rowStride=rowStride; this.pixelStride=pixelStride;
        }
    }
    static byte[] copyPlane(Plane plane, int width, int height) {
        if (plane == null || plane.buffer == null || width <= 0 || height <= 0 ||
            plane.rowStride <= 0 || plane.pixelStride <= 0) throw new IllegalArgumentException("invalid plane");
        long rowWidth=(long)(width-1)*plane.pixelStride+1;
        long required=(long)(height-1)*plane.rowStride+rowWidth;
        if (rowWidth > plane.rowStride || required > plane.buffer.remaining() ||
            (long)width*height > MAX_PIXELS) throw new IllegalArgumentException("invalid plane extent");
        ByteBuffer source=plane.buffer.duplicate(); int base=source.position();
        byte[] result=new byte[width*height];
        try {
            for (int y=0;y<height;y++) for (int x=0;x<width;x++)
                result[y*width+x]=source.get(base+y*plane.rowStride+x*plane.pixelStride);
            return result;
        } catch (RuntimeException | Error failure) {
            Arrays.fill(result,(byte)0);
            throw failure;
        }
    }

    /** The source timestamp domain is deliberately unknown; receipt time is not capture time. */
    public void camera(long generation, long receiptMs, long sourceNs, int width, int height,
                       int cropLeft, int cropTop, int cropRight, int cropBottom, int rotation,
                       boolean yuv420, Plane[] planes) {
        final long acceptedEpoch;
        synchronized(this) {
            if (generation != cameraGeneration || receiptMs < 0 || (cameraLast >= 0 && receiptMs < cameraLast)) return;
            if (cameraFirst < 0 || receiptMs-cameraFirst > 5000) { cameraFirst=receiptMs; cameraReceipts=0; }
            cameraLast=receiptMs; cameraReceipts++;
            if (sourceNs > 0) {
                cameraSourceOrdered = lastCameraSourceNs > 0 && sourceNs > lastCameraSourceNs;
                lastCameraSourceNs=sourceNs;
            } else { cameraSourceOrdered=false; lastCameraSourceNs=-1; }
            if (!enabled) return;
            if (lastCameraCopy >= 0 && receiptMs-lastCameraCopy < CAMERA_SAMPLE_MS) { cameraDropped++; return; }
            if (!cameraBusy.compareAndSet(false,true)) { cameraDropped++; return; }
            lastCameraCopy=receiptMs; acceptedEpoch=epoch;
        }
        byte[][] copies=new byte[3][]; byte[] bgr=null, transformed=null; boolean ok=false;
        try {
            if (!yuv420 || planes==null || planes.length!=3 || width<=0 || height<=0 ||
                width>MAX_WIDTH || height>MAX_HEIGHT || (long)width*height>MAX_PIXELS ||
                cropLeft<0 || cropTop<0 || cropRight<=cropLeft || cropBottom<=cropTop ||
                cropRight>width || cropBottom>height || !(rotation==0 || rotation==90 || rotation==180 || rotation==270))
                throw new IllegalArgumentException("unsupported frame");
            copies[0]=copyPlane(planes[0],width,height);
            copies[1]=copyPlane(planes[1],(width+1)/2,(height+1)/2);
            copies[2]=copyPlane(planes[2],(width+1)/2,(height+1)/2);
            bgr=HeldPerceptionBridge.diagnosticBgr(copies[0],copies[1],copies[2],width,height);
            transformed=HeldPerceptionBridge.diagnosticCropRotate(bgr,width,height,cropLeft,cropTop,cropRight,cropBottom,rotation);
            // Diagnostic conversion only: no model submission and no retention.
            ok=true;
        } catch (IllegalArgumentException | IndexOutOfBoundsException failure) {
            // Count only; never log or retain pixel content.
        } catch (OutOfMemoryError failure) {
            // Reject this bounded diagnostic attempt and clear any copies already made.
        } finally {
            HeldPerceptionBridge.clear(transformed);
            HeldPerceptionBridge.clear(bgr);
            for (byte[] copy:copies) if(copy!=null) Arrays.fill(copy,(byte)0);
            cameraBusy.set(false);
        }
        synchronized(this) {
            if(enabled && epoch==acceptedEpoch && generation==cameraGeneration) {
                if(ok) { cameraCopied++; cameraCheck=CheckState.ACCEPTED; }
                else { cameraInvalid++; cameraCheck=CheckState.REJECTED; }
            }
        }
    }

    /** PCM input is borrowed synchronously; a hardware timestamp is only an unvalidated anchor. */
    public void audio(long generation, long receiptMs, short[] samples, int count,
                      long readStartFrame, long timestampFrame, long timestampNs) {
        final long acceptedEpoch;
        synchronized(this) {
            if (generation != audioGeneration || receiptMs<0 || (audioLast>=0 && receiptMs<audioLast)) return;
            audioLast=receiptMs;audioBlocks++;
            audioTimestampSeen=timestampFrame>=0 && timestampNs>0;
            if (!enabled) return;
            if (!audioBusy.compareAndSet(false,true)) { audioInvalid++; audioCheck=CheckState.REJECTED; return; }
            acceptedEpoch=epoch;
        }
        short[] copy=null; float[] pcm=null; boolean ok=false;
        try {
            if (samples==null || count<=0 || count>MAX_AUDIO || count>samples.length || readStartFrame<0 ||
                readStartFrame>Long.MAX_VALUE-count) throw new IllegalArgumentException("invalid audio block");
            copy=Arrays.copyOf(samples,count);
            pcm=HeldPerceptionBridge.diagnosticPcm(copy,count);
            // No completed window or PCM conversion is sent to a model or stored.
            ok=true;
        } catch (IllegalArgumentException failure) {
            // Reject without retaining the input.
        } catch (OutOfMemoryError failure) {
            // Reject without retaining the input.
        } finally {
            HeldPerceptionBridge.clear(pcm);
            if(copy!=null)Arrays.fill(copy,(short)0);
            audioBusy.set(false);
        }
        synchronized(this) {
            if(enabled && epoch==acceptedEpoch && generation==audioGeneration) {
                if(ok && (lastAudioEnd < 0 || readStartFrame==lastAudioEnd)) {
                    audioCopied++; lastAudioEnd=readStartFrame+count; audioCheck=CheckState.ACCEPTED;
                } else { audioInvalid++; lastAudioEnd=-1; audioCheck=CheckState.REJECTED; }
            }
        }
    }

    /** Timestamp anchors are BOOTTIME on API 24+ but frame alignment is not verified.
     * Never provide a mapped timestamp to the worker until independent verification. */
    public synchronized String audioMappingStatus(long generation,long frame,long timestampFrame,long timestampNs,long nowNs) {
        SourceClock.Mapping mapped=audioClock.audio(generation,false,16000,timestampFrame,timestampNs,frame,nowNs,500_000_000L);
        return mapped.status.name();
    }

    public static final class Snapshot {
        public final boolean enabled, cameraSourceOrdered, audioTimestampSeen;
        public final Boolean cameraRealtimeReported;
        public final CheckState cameraCheck, audioCheck;
        public final long cameraReceipts, cameraCopied, cameraDropped, cameraInvalid, cameraAgeMs;
        public final long audioBlocks, audioCopied, audioInvalid, audioAgeMs;
        public final double receiptFps;
        Snapshot(boolean enabled, boolean cameraSourceOrdered, boolean audioTimestampSeen, Boolean cameraRealtimeReported, CheckState cameraCheck, CheckState audioCheck, long cameraReceipts,
                 long cameraCopied,long cameraDropped,long cameraInvalid,long cameraAgeMs,
                 long audioBlocks,long audioCopied,long audioInvalid,long audioAgeMs,double receiptFps) {
            this.enabled=enabled;this.cameraSourceOrdered=cameraSourceOrdered;this.audioTimestampSeen=audioTimestampSeen;this.cameraRealtimeReported=cameraRealtimeReported;
            this.cameraCheck=cameraCheck;this.audioCheck=audioCheck;
            this.cameraReceipts=cameraReceipts;this.cameraCopied=cameraCopied;this.cameraDropped=cameraDropped;
            this.cameraInvalid=cameraInvalid;this.cameraAgeMs=cameraAgeMs;this.audioBlocks=audioBlocks;
            this.audioCopied=audioCopied;this.audioInvalid=audioInvalid;this.audioAgeMs=audioAgeMs;this.receiptFps=receiptFps;
        }
    }
    public synchronized Snapshot snapshot(long nowMs) {
        long cameraAge=cameraGeneration>=0 && cameraLast>=0 && nowMs>=cameraLast ? nowMs-cameraLast : -1;
        long audioAge=audioGeneration>=0 && audioLast>=0 && nowMs>=audioLast ? nowMs-audioLast : -1;
        double fps=cameraGeneration>=0 && cameraAge>=0 && cameraAge<=1000 && cameraReceipts>1 && cameraLast>cameraFirst
                ? (cameraReceipts-1)*1000.0/(cameraLast-cameraFirst) : 0;
        return new Snapshot(enabled,cameraSourceOrdered,audioTimestampSeen,cameraRealtimeReported,cameraCheck,audioCheck,cameraReceipts,cameraCopied,cameraDropped,
                cameraInvalid,cameraAge,audioBlocks,audioCopied,audioInvalid,audioAge,fps);
    }
}
