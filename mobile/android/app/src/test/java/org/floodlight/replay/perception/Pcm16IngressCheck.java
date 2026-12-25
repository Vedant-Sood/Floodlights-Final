package org.floodlight.replay.perception;

/** Standalone generated-sample checks, no Android sensors or model runtime. */
public final class Pcm16IngressCheck {
    private static final Pcm16Ingress.MappingState A=Pcm16Ingress.MappingState.CALLER_ASSERTED_EXACT;
    private static final Pcm16Ingress.MappingState U=Pcm16Ingress.MappingState.UNVERIFIED;
    private static void check(boolean value) { if (!value) throw new AssertionError(); }
    public static void main(String[] args) {
        Pcm16Ingress ingress=new Pcm16Ingress();
        ingress.reset(3,A,A,1_000_000_000L);
        short[] first=new short[400]; first[0]=Short.MIN_VALUE;
        check(ingress.offer(3,0,first,400,1_000_000_000L,1_025_000_000L).status == Pcm16Ingress.Status.PENDING);
        short[] second=new short[1200]; second[1199]=Short.MAX_VALUE;
        Pcm16Ingress.Outcome out=ingress.offer(3,400,second,1200,1_025_000_000L,1_100_000_000L);
        check(out.status == Pcm16Ingress.Status.READY && out.block.captureEndNs == 1_100_000_000L && out.block.startSample == 0);
        float[] copied=out.block.copySamples();
        check(copied[0] == -1f && copied[1599] == 32767f/32768f);
        copied[0]=0; check(out.block.copySamples()[0] == -1f);
        out.block.close(); boolean closed=false;
        try { out.block.copySamples(); } catch (IllegalStateException expected) { closed=true; }
        check(closed);
        // Unknown/API-23 timestamps cannot be replaced by receipt time.
        check(ingress.offer(3,1600,new short[1600],1600,-1,1_200_000_000L).status == Pcm16Ingress.Status.CLOCK_UNAVAILABLE);
        check(ingress.offer(3,1600,new short[1600],1600,1_100_000_000L,1_200_000_000L).status == Pcm16Ingress.Status.UNAVAILABLE);
        ingress.reset(4,A,A,2_000_000_000L);
        check(!ingress.sourceLost(3));
        check(ingress.offer(3,0,new short[1],1,-1,-1).status == Pcm16Ingress.Status.OLD_GENERATION);
        check(ingress.offer(4,0,new short[1600],1600,2_000_000_000L,2_100_000_000L).status == Pcm16Ingress.Status.READY);
        check(ingress.sourceLost(4));
        check(ingress.offer(4,1600,new short[1],1,2_100_000_000L,2_100_062_500L).status == Pcm16Ingress.Status.UNAVAILABLE);
        ingress.reset(5,A,A,3_000_000_000L);
        check(ingress.offer(5,1,new short[1],1,3_000_062_500L,3_000_125_000L).status == Pcm16Ingress.Status.INVALID);
        check(ingress.reset(6,U,A,3_000_000_001L) == Pcm16Ingress.Status.CLOCK_UNAVAILABLE);
        check(ingress.offer(6,0,new short[1],1,3_000_000_001L,3_000_062_501L).status == Pcm16Ingress.Status.UNAVAILABLE);
        ingress.reset(7,A,A,4_000_000_000L);
        check(ingress.offer(7,0,new short[1000],1000,4_000_000_000L,4_062_500_000L).status == Pcm16Ingress.Status.PENDING);
        Pcm16Ingress.Outcome cross=ingress.offer(7,1000,new short[1000],1000,4_062_500_000L,4_125_000_000L);
        check(cross.status == Pcm16Ingress.Status.READY && cross.block.captureEndNs == 4_100_000_000L);
        cross.block.close();
        Pcm16Ingress.Outcome next=ingress.offer(7,2000,new short[1200],1200,4_125_000_000L,4_200_000_000L);
        check(next.status == Pcm16Ingress.Status.READY && next.block.startSample == 1600 && next.block.captureEndNs == 4_200_000_000L);
        next.block.close();
        check(ingress.reset(8,A,A,5_000_000_001L) == Pcm16Ingress.Status.READY);
        Pcm16Ingress.Outcome fractional=ingress.offer(8,0,new short[1600],1600,5_000_000_001L,5_100_000_001L);
        check(fractional.status == Pcm16Ingress.Status.READY && fractional.block.captureEndNs == 5_100_000_001L);
        check(fractional.block.receiptMonotonicNs == 5_100_000_001L);
        fractional.block.close();
        check(ExactNsFreshness.check(8,8,A,A,5_100_000_001L,5_300_000_001L,200_000_000L) == ExactNsFreshness.Status.FRESH);
        check(ExactNsFreshness.check(8,8,A,A,5_100_000_001L,5_300_000_002L,200_000_000L) == ExactNsFreshness.Status.STALE);
        check(ExactNsFreshness.check(8,8,U,A,5_100_000_001L,5_100_000_001L,1) == ExactNsFreshness.Status.MAPPING_UNAVAILABLE);
        check(ExactNsFreshness.check(8,8,A,U,5_100_000_001L,5_100_000_001L,1) == ExactNsFreshness.Status.MAPPING_UNAVAILABLE);
        check(ExactNsFreshness.check(7,8,A,A,0,0,1) == ExactNsFreshness.Status.OLD_GENERATION);
        check(ExactNsFreshness.check(8,8,A,A,10,9,1) == ExactNsFreshness.Status.INVALID);
        check(ExactNsFreshness.check(8,8,A,A,1,Long.MAX_VALUE,Long.MAX_VALUE) == ExactNsFreshness.Status.FRESH);
        check(ingress.reset(9,A,U,6_000_000_000L) == Pcm16Ingress.Status.CLOCK_UNAVAILABLE);
        check(ingress.offer(9,0,new short[1],1,6_000_000_000L,6_000_062_500L).status == Pcm16Ingress.Status.UNAVAILABLE);
        check(ingress.reset(10,A,A,Long.MAX_VALUE-10) == Pcm16Ingress.Status.READY);
        check(ingress.offer(10,0,new short[1],1,Long.MAX_VALUE-10,Long.MAX_VALUE).status == Pcm16Ingress.Status.INVALID);
        check(ingress.offer(10,0,new short[1],1,Long.MAX_VALUE-10,Long.MAX_VALUE).status == Pcm16Ingress.Status.UNAVAILABLE);
        check(ExactNsFreshness.check(10,10,A,A,1_000_999_999L,1_201_000_000L,200_000_000L) == ExactNsFreshness.Status.STALE);
        System.out.println("PASS: partial PCM16, mapped timing, loss and generation isolation");
    }
}
