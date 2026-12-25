package org.floodlight.replay.perception;

/** Pure interval-free freshness check. No Android clock or native runtime is read. */
public final class ExactNsFreshness {
    public enum Status { FRESH, STALE, INVALID, OLD_GENERATION, MAPPING_UNAVAILABLE }
    private ExactNsFreshness() { }

    /** Both times must already share the reviewed monotonic domain. The mapping
     * states are caller assertions, not a provenance or containment check. */
    public static Status check(long sourceGeneration, long currentGeneration,
                               Pcm16Ingress.MappingState origin,
                               Pcm16Ingress.MappingState projection,
                               long captureEndNs, long nowNs, long maxAgeNs) {
        if (sourceGeneration < 0 || currentGeneration < 0) return Status.INVALID;
        if (sourceGeneration != currentGeneration) return Status.OLD_GENERATION;
        if (origin != Pcm16Ingress.MappingState.CALLER_ASSERTED_EXACT ||
                projection != Pcm16Ingress.MappingState.CALLER_ASSERTED_EXACT) return Status.MAPPING_UNAVAILABLE;
        if (captureEndNs < 0 || nowNs < captureEndNs || maxAgeNs <= 0) return Status.INVALID;
        return nowNs-captureEndNs > maxAgeNs ? Status.STALE : Status.FRESH;
    }
}
