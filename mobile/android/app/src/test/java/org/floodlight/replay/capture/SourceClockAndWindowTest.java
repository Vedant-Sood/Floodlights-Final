package org.floodlight.replay.capture;

import static org.junit.Assert.*;
import org.junit.Test;

public class SourceClockAndWindowTest {
    @Test public void mappingRequiresVerifiedAnchorAndNeverUsesReceiptAsCapture() {
        SourceClock c=new SourceClock(); c.start(1);
        assertEquals(SourceClock.Status.UNKNOWN,c.audio(1,false,16000,1000,2_000_000_000L,1800,2_100_000_000L,200_000_000L).status);
        SourceClock.Mapping m=c.audio(1,true,16000,1000,2_000_000_000L,1800,2_100_000_000L,200_000_000L);
        assertEquals(SourceClock.Status.READY,m.status); assertEquals(2_050_000_000L,m.nanos);
        assertEquals(SourceClock.Status.INVALID,c.audio(1,true,16000,999,1_999_000_000L,1800,2_100_000_000L,200_000_000L).status);
        assertEquals(SourceClock.Status.STALE,c.audio(1,true,16000,1100,2_006_250_000L,1800,3_000_000_000L,200_000_000L).status);
        assertEquals(SourceClock.Status.INVALID,c.audio(1,true,16000,1200,2_012_500_000L,Long.MAX_VALUE,3_000_000_000L,200_000_000L).status);
        assertEquals(SourceClock.Status.UNKNOWN,c.audio(2,true,16000,0,1,0,2,1).status);
        c.stop(); assertEquals(SourceClock.Status.UNKNOWN,c.audio(1,true,16000,0,1,0,2,1).status);
        c.start(2); assertEquals(SourceClock.Status.UNKNOWN,c.audio(2,true,16000,-1,-1,0,2,1).status);
    }
    @Test public void pipelineNeverEstablishesMappingWithoutVerification() {
        LiveCapturePipeline p=new LiveCapturePipeline(); p.audioStart(7); p.setEnabled(true);
        p.audio(7,1,new short[800],800,0,-1,-1);
        assertEquals("UNKNOWN",p.audioMappingStatus(7,800,1000,10,100));
        p.audioStop(7); p.audioStart(8);
        assertEquals("UNKNOWN",p.audioMappingStatus(7,800,1000,10,100));
        p.setEnabled(false); assertFalse(p.inferenceEnabled());
    }
    @Test public void oldCameraMetadataIsDiscardedOnRestartAndStop() {
        LiveCapturePipeline p=new LiveCapturePipeline(); p.cameraStart(3);
        p.cameraTimestampSource(3,true); assertEquals(Boolean.TRUE,p.snapshot(0).cameraRealtimeReported);
        p.cameraStart(4); p.cameraTimestampSource(3,true); assertNull(p.snapshot(0).cameraRealtimeReported);
        p.cameraTimestampSource(4,false); assertEquals(Boolean.FALSE,p.snapshot(0).cameraRealtimeReported);
        p.cameraStop(); p.cameraTimestampSource(4,true); assertNull(p.snapshot(0).cameraRealtimeReported);
    }
    @Test public void cropAndRotateRespectPixelCoordinates() {
        byte[] pixels=new byte[3*2*3]; for(int i=0;i<6;i++) pixels[i*3]=(byte)(i+1);
        byte[] rotated=HeldPerceptionBridge.diagnosticCropRotate(pixels,3,2,1,0,3,2,90);
        assertArrayEquals(new byte[]{5,0,0,2,0,0,6,0,0,3,0,0},rotated);
        assertArrayEquals(new byte[]{6,0,0,5,0,0,3,0,0,2,0,0},HeldPerceptionBridge.diagnosticCropRotate(pixels,3,2,1,0,3,2,180));
        assertThrows(IllegalArgumentException.class,()->HeldPerceptionBridge.diagnosticCropRotate(pixels,3,2,0,0,4,2,90));
    }
}
