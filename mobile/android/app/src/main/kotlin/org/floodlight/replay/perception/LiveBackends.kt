package org.floodlight.replay.perception

import org.floodlight.replay.perception.PerceptionWorker.EvidenceState
import org.floodlight.replay.perception.PerceptionWorker.VisionEvidence

/** The only place that installs a model backend into the perception workers. */
object LiveBackends {
    fun interface Detect { fun run(width: Int, height: Int, bgr: ByteArray): List<PerceptionWorker.Detection> }
    /** Returns the 96×54 relative inverse-depth plane. */
    fun interface Depth { fun run(width: Int, height: Int, bgr: ByteArray): FloatArray }
    /** Returns the 521 class scores for one 15,360-sample window. */
    fun interface Classify { fun run(window: FloatArray): FloatArray }

    fun detector(clockMs: () -> Long, maxAgeMs: Long, model: Detect): PerceptionWorker =
        vision(clockMs, maxAgeMs) { w, h, bgr ->
            VisionEvidence(EvidenceState.OBSERVED, model.run(w, h, bgr), EvidenceState.UNAVAILABLE, null)
        }

    fun depth(clockMs: () -> Long, maxAgeMs: Long, model: Depth): PerceptionWorker =
        vision(clockMs, maxAgeMs) { w, h, bgr ->
            VisionEvidence(EvidenceState.UNAVAILABLE, emptyList(), EvidenceState.OBSERVED, model.run(w, h, bgr))
        }

    private fun vision(clockMs: () -> Long, maxAgeMs: Long, run: (Int, Int, ByteArray) -> VisionEvidence) =
        PerceptionWorker(PerceptionWorker.Clock { clockMs() }, maxAgeMs, 1, object : PerceptionWorker.Backend {
            override fun camera(width: Int, height: Int, bgr: ByteArray): VisionEvidence =
                try { run(width, height, bgr) } finally { bgr.fill(0) }
            override fun audio(rate: Int, startSample: Long, mono: FloatArray): PerceptionWorker.AudioEvidence =
                throw UnsupportedOperationException()
            override fun reset() = Unit
        })

    fun audio(clockNs: () -> Long, maxAgeNs: Long, model: Classify): NsAudioWorker =
        NsAudioWorker(NsAudioWorker.Clock { clockNs() }, maxAgeNs, WindowedAudio(model))

    /** Overlapping 960 ms windows with a 480 ms hop, assembled from contiguous 100 ms blocks. */
    private class WindowedAudio(private val model: Classify) : NsAudioWorker.Backend {
        private val pending = FloatArray(WINDOW + BLOCK)
        private var count = 0
        private var windowStart = 0L

        override fun audio(startSample: Long, pcm: FloatArray): NsAudioWorker.Window? {
            check(startSample == windowStart + count && pcm.size == BLOCK)
            pcm.copyInto(pending, count)
            count += pcm.size
            if (count < WINDOW) return null
            val window = pending.copyOf(WINDOW)
            val start = windowStart
            pending.copyInto(pending, 0, HOP, count)
            count -= HOP
            windowStart += HOP
            return try { NsAudioWorker.Window(start, start + WINDOW, model.run(window)) } finally { window.fill(0f) }
        }
        override fun reset() { pending.fill(0f); count = 0; windowStart = 0 }
    }
    const val WINDOW = 15_360
    /** Twice as often as on the desktop, so that a warning sound is noticed sooner. */
    const val HOP = 3_840
    private const val BLOCK = 1_600
}
