package org.floodlight.replay.capture;

import static org.junit.Assert.*;
import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import org.junit.Test;

public class LiveCapturePipelineTest {
    private static LiveCapturePipeline.Plane plane(byte[] data,int row,int pixel) {
        return new LiveCapturePipeline.Plane(ByteBuffer.wrap(data),row,pixel);
    }
    private static LiveCapturePipeline.Plane[] planes() {
        return new LiveCapturePipeline.Plane[] {
                plane(new byte[]{1,2,3,4,99,99,5,6,7,8},6,1),
                plane(new byte[]{10,99,11},4,2), plane(new byte[]{20,99,21},4,2)
        };
    }
    private static void camera(LiveCapturePipeline p,long gen,long now,long stamp,LiveCapturePipeline.Plane[] data) {
        p.camera(gen,now,stamp,4,2,0,0,4,2,90,true,data);
    }
    @Test public void planeCopiesRespectRowPixelStrideAndBufferPosition() {
        LiveCapturePipeline.Plane[] data=planes();
        assertArrayEquals(new byte[]{1,2,3,4,5,6,7,8},LiveCapturePipeline.copyPlane(data[0],4,2));
        assertArrayEquals(new byte[]{10,11},LiveCapturePipeline.copyPlane(data[1],2,1));
        ByteBuffer offset=ByteBuffer.wrap(new byte[]{99,98,4,5,7,8});offset.position(2);
        assertArrayEquals(new byte[]{4,5,7,8},LiveCapturePipeline.copyPlane(new LiveCapturePipeline.Plane(offset,2,1),2,2));
        assertEquals(2,offset.position());
        assertThrows(IllegalArgumentException.class,()->LiveCapturePipeline.copyPlane(plane(new byte[3],6,1),4,2));
        assertThrows(IllegalArgumentException.class,()->LiveCapturePipeline.copyPlane(plane(new byte[16],2,2),4,2));
    }
    @Test public void defaultHeldReceiptsAndNoRawField() {
        LiveCapturePipeline p=new LiveCapturePipeline();assertFalse(p.isEnabled());assertFalse(p.inferenceEnabled());
        p.cameraStart(1);p.audioStart(2);
        camera(p,1,100,1000,null);camera(p,1,200,2000,null);
        p.audio(2,200,null,0,0,-1,-1);
        LiveCapturePipeline.Snapshot s=p.snapshot(250);
        assertEquals(2,s.cameraReceipts);assertEquals(10.0,s.receiptFps,0.0);
        assertEquals(50,s.cameraAgeMs);assertEquals(50,s.audioAgeMs);
        assertEquals(0,s.cameraCopied);assertEquals(0,s.audioCopied);assertTrue(s.cameraSourceOrdered);
        assertFalse(s.audioTimestampSeen);
        for(Field f:LiveCapturePipeline.class.getDeclaredFields())
            assertFalse("raw arrays not retained: "+f.getName(),f.getType().isArray());
    }
    @Test public void boundedPlaneAndPcmCopiesReportButDoNotAlterBorrowedData() {
        LiveCapturePipeline p=new LiveCapturePipeline();p.cameraStart(1);p.audioStart(2);p.setEnabled(true);
        LiveCapturePipeline.Plane[] data=planes();byte original=data[0].buffer.get(0);
        camera(p,1,0,100,data);camera(p,1,100,200,data);camera(p,1,200,300,data);
        short[] samples={4,-5,6};p.audio(2,100,samples,3,0,100,1000000);
        p.audio(2,200,samples,3,3,-1,-1);
        LiveCapturePipeline.Snapshot s=p.snapshot(250);
        assertEquals(2,s.cameraCopied);assertEquals(1,s.cameraDropped);assertEquals(0,s.cameraInvalid);
        assertEquals(LiveCapturePipeline.CheckState.ACCEPTED,s.cameraCheck);
        assertEquals(2,s.audioCopied);assertEquals(0,s.audioInvalid);assertFalse(s.audioTimestampSeen);
        assertEquals(LiveCapturePipeline.CheckState.ACCEPTED,s.audioCheck);
        assertEquals(original,data[0].buffer.get(0));assertArrayEquals(new short[]{4,-5,6},samples);
        assertFalse(p.inferenceEnabled());
    }
    @Test public void malformedFramesAndAudioAreRejectedAndRecoveryIsExplicit() {
        LiveCapturePipeline p=new LiveCapturePipeline();p.cameraStart(1);p.audioStart(2);p.setEnabled(true);
        LiveCapturePipeline.Plane[] shortData=planes();shortData[0]=plane(new byte[3],6,1);
        camera(p,1,0,100,shortData);
        assertEquals(LiveCapturePipeline.CheckState.REJECTED,p.snapshot(0).cameraCheck);
        p.camera(1,200,200,4,2,0,0,4,2,0,false,planes());
        p.camera(1,400,300,4,2,0,0,5,2,0,true,planes());
        p.camera(1,600,400,4,2,0,0,4,2,45,true,planes());
        camera(p,1,800,500,planes());
        p.audio(2,0,new short[1601],1601,0,-1,-1);
        p.audio(2,1,new short[2],2,0,-1,-1);
        p.audio(2,2,new short[2],2,3,-1,-1);
        p.audio(2,3,new short[2],2,5,-1,-1);
        LiveCapturePipeline.Snapshot s=p.snapshot(800);
        assertEquals(4,s.cameraInvalid);assertEquals(1,s.cameraCopied);
        assertEquals(LiveCapturePipeline.CheckState.ACCEPTED,s.cameraCheck);
        assertEquals(2,s.audioInvalid);assertEquals(2,s.audioCopied);
        assertEquals(LiveCapturePipeline.CheckState.ACCEPTED,s.audioCheck);
    }
    @Test public void oldGenerationAndStopCannotPublish() {
        LiveCapturePipeline p=new LiveCapturePipeline();p.setEnabled(true);
        p.cameraStart(1);p.audioStart(1);camera(p,1,0,1,planes());
        p.cameraStop();p.audioStop();camera(p,1,200,2,planes());p.audio(1,200,new short[1],1,0,-1,-1);
        assertEquals(-1,p.snapshot(200).cameraAgeMs);assertEquals(0,p.snapshot(200).audioBlocks);
        p.cameraStart(2);p.audioStart(2);camera(p,1,300,3,planes());p.audio(1,300,new short[1],1,0,-1,-1);
        assertEquals(0,p.snapshot(300).cameraReceipts);assertEquals(0,p.snapshot(300).audioBlocks);
        camera(p,2,300,3,planes());p.audio(2,300,new short[1],1,100,-1,-1);
        p.setEnabled(false);p.setEnabled(true);p.audio(2,400,new short[1],1,500,-1,-1);
        assertEquals(2,p.snapshot(400).audioCopied);assertFalse(p.inferenceEnabled());
        p.audioStop(1);p.audio(2,500,new short[1],1,501,-1,-1);
        assertEquals(3,p.snapshot(500).audioCopied);
        p.setEnabled(false);assertEquals(LiveCapturePipeline.CheckState.OFF,p.snapshot(500).audioCheck);
    }
    @Test public void receiptAgeAndTimestampAvailabilityDoNotAssertCaptureFreshness() {
        LiveCapturePipeline p=new LiveCapturePipeline();p.cameraStart(1);p.audioStart(1);
        camera(p,1,100,0,null);p.audio(1,100,null,0,0,17,12345);
        assertFalse(p.snapshot(100).cameraSourceOrdered);assertTrue(p.snapshot(100).audioTimestampSeen);
        assertEquals(501,p.snapshot(601).cameraAgeMs);assertEquals(-1,p.snapshot(99).cameraAgeMs);
        camera(p,1,200,10,null);assertEquals(10.0,p.snapshot(200).receiptFps,0.0);
        assertEquals(0.0,p.snapshot(1201).receiptFps,0.0);
        camera(p,1,300,9,null);assertFalse(p.snapshot(300).cameraSourceOrdered);
    }
}
