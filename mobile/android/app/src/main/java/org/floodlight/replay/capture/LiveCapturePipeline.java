package org.floodlight.replay.capture;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicBoolean;

/** Foreground, memory-only capture. Data goes nowhere unless the user started live AI, which installs a Sink. */
public final class LiveCapturePipeline {
    private static final int MAX_WIDTH = 1920, MAX_HEIGHT = 1080;
    private static final int MAX_PIXELS = MAX_WIDTH * MAX_HEIGHT;
    private static final int MAX_AUDIO = 1600;
    private static final long CAMERA_SAMPLE_MS = 200;
    private final HeldPerceptionBridge bridge = new HeldPerceptionBridge();
    private final SourceClock audioClock = new SourceClock();
    private final AtomicBoolean cameraBusy = new AtomicBoolean();
    private final AtomicBoolean audioBusy = new AtomicBoolean();
    /** Buffers are borrowed only until return; timestamps are -1 when their clock is unknown. */
    public interface Sink {
        /** False while a frame would only be refused, so the copy can be skipped. */
        default boolean wantsFrame() { return true; }
        void camera(long generation, long captureNs, int rotation, int width, int height, byte[] bgr);
        void audio(long generation, short[] samples, int count, long startFrame, long anchorFrame, long anchorNs);
    }
    private static final long LIVE_CAMERA_SAMPLE_MS = 30;
    private volatile Sink sink;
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

    /** Only the device user can opt in; inference also needs a Sink. */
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
    /** Null returns to discarding everything after the capture check. */
    public void setSink(Sink value) { sink = value; }
    public boolean inferenceEnabled() { return sink != null && isEnabled(); }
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
            byte[] row=new byte[(int)rowWidth];
            for (int y=0;y<height;y++) {
                source.position(base+y*plane.rowStride);
                if (plane.pixelStride==1) { source.get(result,y*width,width); continue; }
                source.get(row,0,row.length);
                for (int x=0;x<width;x++) result[y*width+x]=row[x*plane.pixelStride];
            }
            Arrays.fill(row,(byte)0);
            return result;
        } catch (RuntimeException | Error failure) {
            Arrays.fill(result,(byte)0);
            throw failure;
        }
    }

    /** Whether decoding a picture from another camera would be useful now. */
    public boolean wantsExternal(long generation) {
        Sink wanted=sink;
        synchronized(this) { if(generation!=cameraGeneration || !enabled) return false; }
        return wanted!=null && wanted.wantsFrame();
    }
    /** An upright picture from another camera, with its own estimate of the capture time. */
    public void external(long generation,long receiptMs,long captureNs,int width,int height,byte[] bgr) {
        Sink wanted=sink;
        synchronized(this) {
            if(generation!=cameraGeneration || !enabled || width<=0 || height<=0 || bgr.length!=(long)width*height*3) return;
            if(cameraFirst<0 || receiptMs-cameraFirst>5000) { cameraFirst=receiptMs; cameraReceipts=0; }
            cameraLast=receiptMs; cameraReceipts++; cameraCopied++; cameraCheck=CheckState.ACCEPTED;
        }
        if(wanted!=null) wanted.camera(generation,captureNs,0,width,height,bgr);
    }

    /** The source timestamp domain is deliberately unknown; receipt time is not capture time. */
    public void camera(long generation, long receiptMs, long sourceNs, int width, int height,
                       int cropLeft, int cropTop, int cropRight, int cropBottom, int rotation,
                       boolean yuv420, Plane[] planes) {
        final long acceptedEpoch, captureNs;
        synchronized(this) {
            if (generation != cameraGeneration || receiptMs < 0 || (cameraLast >= 0 && receiptMs < cameraLast)) return;
            if (cameraFirst < 0 || receiptMs-cameraFirst > 5000) { cameraFirst=receiptMs; cameraReceipts=0; }
            cameraLast=receiptMs; cameraReceipts++;
            if (sourceNs > 0) {
                cameraSourceOrdered = lastCameraSourceNs > 0 && sourceNs > lastCameraSourceNs;
                lastCameraSourceNs=sourceNs;
            } else { cameraSourceOrdered=false; lastCameraSourceNs=-1; }
            if (!enabled) return;
            if (lastCameraCopy >= 0 && receiptMs-lastCameraCopy < (sink == null ? CAMERA_SAMPLE_MS : LIVE_CAMERA_SAMPLE_MS)) { cameraDropped++; return; }
            Sink wanted=sink;
            if (wanted!=null && !wanted.wantsFrame()) { cameraDropped++; return; }
            if (!cameraBusy.compareAndSet(false,true)) { cameraDropped++; return; }
            lastCameraCopy=receiptMs; acceptedEpoch=epoch;
            captureNs=Boolean.TRUE.equals(cameraRealtimeReported) && sourceNs>0 ? sourceNs : -1;
        }
        byte[][] copies=new byte[3][]; byte[] transformed=null; boolean ok=false;
        try {
            if (!yuv420 || planes==null || planes.length!=3 || width<=0 || height<=0 ||
                width>MAX_WIDTH || height>MAX_HEIGHT || (long)width*height>MAX_PIXELS ||
                cropLeft<0 || cropTop<0 || cropRight<=cropLeft || cropBottom<=cropTop ||
                cropRight>width || cropBottom>height || !(rotation==0 || rotation==90 || rotation==180 || rotation==270))
                throw new IllegalArgumentException("unsupported frame");
            copies[0]=copyPlane(planes[0],width,height);
            copies[1]=copyPlane(planes[1],(width+1)/2,(height+1)/2);
            copies[2]=copyPlane(planes[2],(width+1)/2,(height+1)/2);
            transformed=HeldPerceptionBridge.uprightBgr(copies[0],copies[1],copies[2],width,height,cropLeft,cropTop,cropRight,cropBottom,rotation);
            Sink target=sink;
            if(target!=null) {
                boolean turned=rotation==90 || rotation==270;
                int w=cropRight-cropLeft, h=cropBottom-cropTop;
                target.camera(generation,captureNs,rotation,turned?h:w,turned?w:h,transformed);
            }
            ok=true;
        } catch (IllegalArgumentException | IndexOutOfBoundsException failure) {
            // Count only; never log or retain pixel content.
        } catch (OutOfMemoryError failure) {
            // Reject this bounded diagnostic attempt and clear any copies already made.
        } finally {
            HeldPerceptionBridge.clear(transformed);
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
            Sink target=sink;
            if(target!=null) target.audio(generation,copy,count,readStartFrame,timestampFrame,timestampNs);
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
