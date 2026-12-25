package org.floodlight.replay.capture;

import java.util.Arrays;
import org.floodlight.replay.perception.PerceptionWorker;
import org.floodlight.replay.perception.Pcm16Ingress;

/** Lifecycle binding only. No switch exists to install a backend or submit live samples. */
final class HeldPerceptionBridge {
    enum Availability { STOPPED, HELD_CLOCK_UNVERIFIED }
    private final Pcm16Ingress ingress = new Pcm16Ingress();
    private final PerceptionWorker camera = new PerceptionWorker(() -> 0, 1, 1);
    private final PerceptionWorker audio = new PerceptionWorker(() -> 0, 1, 1);
    private long cameraGeneration = -1, audioGeneration = -1;
    private boolean enabled;

    synchronized void enabled(boolean value) {
        if (enabled == value) return;
        enabled = value;
        if (!value) { camera.cancel(camera.generation()); audio.cancel(audio.generation()); if(audioGeneration>=0) ingress.sourceLost(audioGeneration); }
        else {
            if (cameraGeneration >= 0) camera.restart(camera.generation());
            if (audioGeneration >= 0) audio.restart(audio.generation());
        }
    }
    synchronized void cameraStart(long generation) { cameraGeneration=generation; if (enabled) camera.restart(camera.generation()); }
    synchronized void audioStart(long generation) { audioGeneration=generation; if (enabled) audio.restart(audio.generation()); }
    synchronized void cameraStop() { cameraGeneration=-1; camera.sourceLost(camera.generation(),PerceptionWorker.Modality.CAMERA); camera.cancel(camera.generation()); }
    synchronized void audioStop() { ingress.sourceLost(audioGeneration); audioGeneration=-1; audio.sourceLost(audio.generation(),PerceptionWorker.Modality.AUDIO); audio.cancel(audio.generation()); }
    synchronized Availability cameraStatus() { return status(cameraGeneration); }
    synchronized Availability audioStatus() { return status(audioGeneration); }
    private Availability status(long generation) {
        if (!enabled || generation < 0) return Availability.STOPPED;
        // Receipt timestamps cannot prove capture age; even timestamp ordering is not alignment.
        return Availability.HELD_CLOCK_UNVERIFIED;
    }

    /** Diagnostic-only BT.601 limited-range conversion of tightly copied YUV420 planes.
     * This is not a verified CameraX color-space, crop, rotation or model preprocessing contract. */
    static byte[] diagnosticBgr(byte[] y, byte[] u, byte[] v, int width, int height) {
        long pixels=(long)width*height;
        if (width<=0 || height<=0 || pixels>1920L*1080 || y==null || u==null || v==null ||
                y.length!=pixels || u.length!=(long)((width+1)/2)*((height+1)/2) || v.length!=u.length)
            throw new IllegalArgumentException("invalid YUV planes");
        byte[] bgr=new byte[(int)pixels*3]; int chromaWidth=(width+1)/2;
        for(int row=0;row<height;row++) for(int col=0;col<width;col++) {
            int yy=Math.max(0,(y[row*width+col]&255)-16), uv=(row/2)*chromaWidth+col/2;
            int uu=(u[uv]&255)-128, vv=(v[uv]&255)-128, i=(row*width+col)*3;
            bgr[i]=(byte)clamp((298*yy+516*uu+128)>>8);
            bgr[i+1]=(byte)clamp((298*yy-100*uu-208*vv+128)>>8);
            bgr[i+2]=(byte)clamp((298*yy+409*vv+128)>>8);
        }
        return bgr;
    }
    /** Crop first, then rotate clockwise. The input remains in sensor buffer coordinates.
     * Color interpretation remains unverified and output is diagnostic only. */
    static byte[] diagnosticCropRotate(byte[] bgr,int width,int height,int left,int top,int right,int bottom,int rotation) {
        if(width<=0 || height<=0 || (long)width*height>1920L*1080 || bgr==null || bgr.length!=(long)width*height*3 ||
                left<0 || top<0 || right<=left || bottom<=top || right>width || bottom>height ||
                !(rotation==0 || rotation==90 || rotation==180 || rotation==270)) throw new IllegalArgumentException("invalid geometry");
        int w=right-left,h=bottom-top, outW=(rotation==90 || rotation==270)?h:w;
        byte[] out=new byte[w*h*3];
        for(int y=0;y<h;y++) for(int x=0;x<w;x++) {
            int ox=rotation==90?h-1-y:rotation==180?w-1-x:rotation==270?y:x;
            int oy=rotation==90?x:rotation==180?h-1-y:rotation==270?w-1-x:y;
            int from=((top+y)*width+left+x)*3, to=(oy*outW+ox)*3;
            out[to]=bgr[from]; out[to+1]=bgr[from+1]; out[to+2]=bgr[from+2];
        }
        return out;
    }
    /** The two steps above in one pass over the crop, with the same output. */
    static byte[] uprightBgr(byte[] y,byte[] u,byte[] v,int width,int height,int left,int top,int right,int bottom,int rotation) {
        long pixels=(long)width*height; int chroma=(width+1)/2;
        if (width<=0 || height<=0 || pixels>1920L*1080 || y==null || u==null || v==null ||
                y.length!=pixels || u.length!=(long)chroma*((height+1)/2) || v.length!=u.length ||
                left<0 || top<0 || right<=left || bottom<=top || right>width || bottom>height ||
                !(rotation==0 || rotation==90 || rotation==180 || rotation==270)) throw new IllegalArgumentException("invalid image");
        int w=right-left,h=bottom-top;
        // Where the first pixel lands, and how far each source column and row moves in the output.
        int start=rotation==90?h-1:rotation==180?w*h-1:rotation==270?(w-1)*h:0;
        int across=rotation==90?h:rotation==180?-1:rotation==270?-h:1;
        int down=rotation==90?-1:rotation==180?-w:rotation==270?1:w;
        byte[] out=new byte[w*h*3];
        for(int row=0;row<h;row++) {
            int line=(top+row)*width+left, colors=((top+row)/2)*chroma, to=(start+row*down)*3;
            for(int col=0;col<w;col++,to+=across*3) {
                int yy=298*Math.max(0,(y[line+col]&255)-16)+128, uv=colors+(left+col)/2;
                int uu=(u[uv]&255)-128, vv=(v[uv]&255)-128;
                out[to]=(byte)clamp((yy+516*uu)>>8);
                out[to+1]=(byte)clamp((yy-100*uu-208*vv)>>8);
                out[to+2]=(byte)clamp((yy+409*vv)>>8);
            }
        }
        return out;
    }
    private static int clamp(int x) { return Math.max(0,Math.min(255,x)); }
    static float[] diagnosticPcm(short[] samples, int count) {
        if(samples==null || count<=0 || count>1600 || count>samples.length) throw new IllegalArgumentException("invalid PCM");
        float[] out=new float[count];
        for(int i=0;i<count;i++) out[i]=samples[i]/32768f;
        return out;
    }
    static void clear(byte[] data) { if(data!=null) Arrays.fill(data,(byte)0); }
    static void clear(float[] data) { if(data!=null) Arrays.fill(data,0f); }
}
