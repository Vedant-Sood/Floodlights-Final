package org.floodlight.replay.capture;

import static org.junit.Assert.*;
import org.junit.Test;

public class HeldPerceptionBridgeTest {
    @Test public void lifecycleKeepsStreamsIndependentAndGateHeld() {
        HeldPerceptionBridge b=new HeldPerceptionBridge();
        b.cameraStart(1); b.audioStart(2);
        assertEquals(HeldPerceptionBridge.Availability.STOPPED,b.cameraStatus());
        b.enabled(true);
        assertEquals(HeldPerceptionBridge.Availability.HELD_CLOCK_UNVERIFIED,b.cameraStatus());
        assertEquals(HeldPerceptionBridge.Availability.HELD_CLOCK_UNVERIFIED,b.audioStatus());
        b.audioStop();
        assertEquals(HeldPerceptionBridge.Availability.STOPPED,b.audioStatus());
        assertEquals(HeldPerceptionBridge.Availability.HELD_CLOCK_UNVERIFIED,b.cameraStatus());
        b.audioStart(3); b.cameraStop();
        assertEquals(HeldPerceptionBridge.Availability.STOPPED,b.cameraStatus());
        assertEquals(HeldPerceptionBridge.Availability.HELD_CLOCK_UNVERIFIED,b.audioStatus());
        b.enabled(false);
        assertEquals(HeldPerceptionBridge.Availability.STOPPED,b.audioStatus());
    }
    @Test public void conversionIsBoundedAndDiagnosticOnly() {
        byte[] y={(byte)16,(byte)235,(byte)81,(byte)145}, u={(byte)128}, v={(byte)128};
        byte[] bgr=HeldPerceptionBridge.diagnosticBgr(y,u,v,2,2);
        assertArrayEquals(new byte[]{0,0,0,(byte)255,(byte)255,(byte)255,76,76,76,(byte)150,(byte)150,(byte)150},bgr);
        HeldPerceptionBridge.clear(bgr); assertArrayEquals(new byte[12],bgr);
        assertThrows(IllegalArgumentException.class,()->HeldPerceptionBridge.diagnosticBgr(y,u,v,3,2));
        assertThrows(IllegalArgumentException.class,()->HeldPerceptionBridge.diagnosticBgr(y,u,v,Integer.MAX_VALUE,2));
        short[] pcm={Short.MIN_VALUE,0,Short.MAX_VALUE};
        float[] converted=HeldPerceptionBridge.diagnosticPcm(pcm,3);
        assertArrayEquals(new float[]{-1f,0f,32767f/32768f},converted,0f);
        HeldPerceptionBridge.clear(converted); assertArrayEquals(new float[3],converted,0f);
        assertArrayEquals(new short[]{Short.MIN_VALUE,0,Short.MAX_VALUE},pcm);
        assertThrows(IllegalArgumentException.class,()->HeldPerceptionBridge.diagnosticPcm(new short[1601],1601));
    }
    @Test public void oldGenerationAndTimestampAbsenceStayUnavailable() {
        LiveCapturePipeline p=new LiveCapturePipeline(); p.setEnabled(true); p.audioStart(7); p.audioStop(7); p.audioStart(8);
        p.audio(7,10,new short[]{1},1,0,-1,-1);
        assertEquals(0,p.snapshot(10).audioBlocks);
        p.audio(8,11,new short[]{2},1,0,-1,-1);
        assertEquals(1,p.snapshot(11).audioCopied);
        assertFalse(p.snapshot(11).audioTimestampSeen);
        p.audioStop(7); p.audio(8,12,new short[]{3},1,1,-1,-1);
        assertEquals(2,p.snapshot(12).audioCopied);
        p.setEnabled(false); p.audioStop(8);
        assertFalse(p.inferenceEnabled());
    }

    @Test public void singlePassMatchesTheTwoSteps() {
        java.util.Random random=new java.util.Random(7);
        int width=13,height=9;
        byte[] y=new byte[width*height],u=new byte[7*5],v=new byte[7*5];
        random.nextBytes(y);random.nextBytes(u);random.nextBytes(v);
        for(int[] crop:new int[][]{{0,0,13,9},{3,1,12,8},{5,4,6,5}}) for(int rotation:new int[]{0,90,180,270})
            org.junit.Assert.assertArrayEquals(HeldPerceptionBridge.diagnosticCropRotate(HeldPerceptionBridge.diagnosticBgr(y,u,v,width,height),
                    width,height,crop[0],crop[1],crop[2],crop[3],rotation),
                HeldPerceptionBridge.uprightBgr(y,u,v,width,height,crop[0],crop[1],crop[2],crop[3],rotation));
    }
}
