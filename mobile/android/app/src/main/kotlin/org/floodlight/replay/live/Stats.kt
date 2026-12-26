package org.floodlight.replay.live

import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

/**
 * Counts whole milliseconds in fixed one-millisecond bins, so memory does not grow and adding allocates
 * nothing. Percentiles cover every value since the last reset. Above [LIMIT] only the maximum is exact,
 * and a percentile that lands there reports it.
 */
class Recorder {
    private val bins = IntArray(LIMIT + 2)
    private var total = 0
    private var highest = 0L
    @Synchronized fun add(ms: Long) {
        val value = ms.coerceAtLeast(0)
        bins[value.coerceAtMost(LIMIT + 1L).toInt()]++
        total++
        if (value > highest) highest = value
    }
    @Synchronized fun count() = total
    @Synchronized fun max() = highest
    /** Nearest rank, for [percent] from 1 to 100; -1 before there is a value. */
    @Synchronized fun percentile(percent: Int): Long {
        if (total == 0) return -1
        val rank = (total.toLong() * percent + 99) / 100
        var seen = 0L
        for (ms in 0..LIMIT) { seen += bins[ms]; if (seen >= rank) return ms.toLong() }
        return highest
    }
    @Synchronized fun reset() { bins.fill(0); total = 0; highest = 0 }
    @Synchronized fun text() =
        if (total == 0) "none yet" else "p50 ${percentile(50)}, p95 ${percentile(95)}, max $highest, count $total"
    companion object { const val LIMIT = 10_000 }
}

/**
 * Timings and counts of one Assist run. Numbers only, kept in memory only. "Start call" times are when
 * the app asked for a sound, not when anything could be heard.
 */
class Stats {
    val objectWork = Recorder(); val depthWork = Recorder(); val soundWork = Recorder()
    /** Capture, or end of the sound window, to the finished result. */
    val objectAge = Recorder(); val depthAge = Recorder(); val soundAge = Recorder()
    val alertChosen = Recorder(); val toneCall = Recorder(); val speechCall = Recorder()
    /** Camera frames that reached the detector's side; each is processed, skipped or rejected. */
    val offered = AtomicLong(); val processed = AtomicLong(); val skipped = AtomicLong()
    val objectsRejected = AtomicLong()
    val depthAccepted = AtomicLong(); val depthRejected = AtomicLong()
    val soundAccepted = AtomicLong(); val soundRejected = AtomicLong()
    /** When Start was pressed, or -1. */
    @Volatile var startMs = -1L
    @Volatile var loadedMs = -1L
    @Volatile var firstObjectMs = -1L
        private set

    /** Detector thread only. */
    fun objectResult(nowMs: Long) { processed.incrementAndGet(); if (firstObjectMs < 0) firstObjectMs = nowMs }

    fun reset() {
        for (r in listOf(objectWork, depthWork, soundWork, objectAge, depthAge, soundAge, alertChosen, toneCall, speechCall)) r.reset()
        for (c in listOf(offered, processed, skipped, objectsRejected, depthAccepted, depthRejected, soundAccepted, soundRejected)) c.set(0)
        startMs = -1; loadedMs = -1; firstObjectMs = -1
    }

    private fun since(at: Long) = if (startMs < 0 || at < 0) "not yet" else "${at - startMs} ms"
    private fun share(rejected: AtomicLong, accepted: AtomicLong): String {
        val bad = rejected.get(); val all = bad + accepted.get()
        return if (all == 0L) "0 of 0" else String.format(Locale.US, "%d of %d (%.1f%%)", bad, all, 100.0 * bad / all)
    }

    fun summary(nowMs: Long): String {
        val first = firstObjectMs
        val rate = if (first < 0 || nowMs <= first) "" else
            String.format(Locale.US, " (%.1f per second)", (processed.get() - 1).coerceAtLeast(0) * 1000.0 / (nowMs - first))
        return listOf(
            "Measurements since Start. Times are in ms and measured by the software, not at the speaker.",
            "Start to models loaded: ${since(loadedMs)}. Start to first object result: ${since(first)}.",
            "Object model work: ${objectWork.text()}.",
            "Object result age: ${objectAge.text()}.",
            "Depth model work: ${depthWork.text()}.",
            "Depth result age: ${depthAge.text()}.",
            "Sound model work: ${soundWork.text()}.",
            "Sound result age: ${soundAge.text()}.",
            "Capture to alert chosen: ${alertChosen.text()}.",
            "Capture to tone start call: ${toneCall.text()}.",
            "Capture to speech start call: ${speechCall.text()}.",
            "Frames: offered ${offered.get()}, processed ${processed.get()}$rate, skipped while busy ${skipped.get()}.",
            "Rejected as stale or failed: objects ${share(objectsRejected, processed)}, " +
                "depth ${share(depthRejected, depthAccepted)}, sound ${share(soundRejected, soundAccepted)}.",
        ).joinToString("\n")
    }
}
