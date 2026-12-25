package org.floodlight.replay

/** Offline replay types only. They are not connected to camera, models, or audio output. */
enum class SyntheticSeverity { INFO, WARNING, CRITICAL }
enum class ObservationState { UNAVAILABLE, UNCERTAIN, OBSERVED }

data class SyntheticNotice(
    val key: String,
    val severity: SyntheticSeverity,
    val captureMs: Long,
    val submittedMs: Long,
    val expiresMs: Long,
    val interrupt: Boolean = true,
)

sealed interface SyntheticInput {
    val generation: Long
    val nowMs: Long
    data class Detection(
        override val generation: Long,
        override val nowMs: Long,
        val notice: SyntheticNotice,
    ) : SyntheticInput
    data class State(
        override val generation: Long,
        override val nowMs: Long,
        val state: ObservationState,
    ) : SyntheticInput
}

/** The source is a synthetic fixture index and timestamp, never a camera frame. */
data class SyntheticSample(val generation: Long, val index: Int, val captureMs: Long)

sealed interface SyntheticDetectorEvent {
    data class Notice(val key: String, val severity: SyntheticSeverity, val expiresMs: Long,
                      val interrupt: Boolean = true) : SyntheticDetectorEvent
    data object Uncertain : SyntheticDetectorEvent
    data object Unavailable : SyntheticDetectorEvent
}

fun interface SyntheticDetector {
    fun detect(sample: SyntheticSample): SyntheticDetectorEvent
}

enum class SubmitResult { ACCEPTED, ACCEPTED_EVICTED, STALE, OUT_OF_ORDER, OLD_GENERATION, EXPIRED, CAPACITY, DUPLICATE, CLOCK_ERROR, DETECTOR_FAILURE }

enum class OverflowAction { QUEUE_EVICTED, QUEUE_REJECTED, HISTORY_EVICTED, HISTORY_BLOCKED, SEQUENCE_EXHAUSTED }

data class OverflowRecord(
    val atMs: Long,
    val action: OverflowAction,
    val incomingKey: String,
    val incomingSeverity: SyntheticSeverity,
    val displacedKey: String? = null,
    val displacedSeverity: SyntheticSeverity? = null,
)

/** A bounded, deterministic simulator. Only one caller may access an instance at a time. */
class SyntheticPipeline(
    private val maxAgeMs: Long = 200,
    private val queueLimit: Int = 8,
    private val historyLimit: Int = 16,
    private val transactional: Boolean = false,
) {
    init {
        require(maxAgeMs in 1..60_000 && queueLimit in 1..128 && historyLimit in 1..256)
    }

    private data class Queued(val notice: SyntheticNotice, val order: Long, var failures: Int = 0, var quarantined: Boolean = false)
    private data class Played(val severity: SyntheticSeverity, val atMs: Long)
    private val queue = mutableListOf<Queued>()
    private val played = mutableMapOf<String, Played>()
    private var reserved: Queued? = null
    private var sequence = 0L
    private var lastCapture: Long? = null
    private var lastNow: Long? = null
    private var clockFailed = false
    var generation: Long = 0
        private set
    var state: ObservationState = ObservationState.UNAVAILABLE
        private set
    var capacityDegraded: Boolean = false
        private set
    var overflowCount: Long = 0
        private set
    var lastOverflow: OverflowRecord? = null
        private set

    /** Discard prior-generation replay state. No pending result crosses a restart. */
    fun restart() {
        check(generation != Long.MAX_VALUE)
        generation++
        queue.clear()
        reserved = null
        played.clear()
        sequence = 0
        lastCapture = null
        lastNow = null
        clockFailed = false
        state = ObservationState.UNAVAILABLE
        capacityDegraded = false
        overflowCount = 0
        lastOverflow = null
    }

    private fun recordOverflow(record: OverflowRecord) {
        capacityDegraded = true
        if (overflowCount != Long.MAX_VALUE) overflowCount++
        lastOverflow = record
    }

    private fun pruneQueue(nowMs: Long) {
        queue.removeAll { it.notice.expiresMs <= nowMs || !fresh(it.notice.captureMs, nowMs) }
    }

    private fun advance(nowMs: Long): Boolean {
        if (clockFailed) return false
        if (lastNow != null && nowMs < lastNow!!) {
            clockFailed = true
            state = ObservationState.UNAVAILABLE
            queue.clear()
            reserved = null
            played.clear()
            return false
        }
        lastNow = nowMs
        return true
    }

    private fun fresh(capture: Long, now: Long): Boolean =
        now >= capture && (now < Long.MIN_VALUE + maxAgeMs || capture >= now - maxAgeMs)

    fun submit(input: SyntheticInput): SubmitResult {
        if (input.generation != generation) return SubmitResult.OLD_GENERATION
        if (!advance(input.nowMs)) return SubmitResult.CLOCK_ERROR
        if (input is SyntheticInput.State) {
            require(input.state != ObservationState.OBSERVED)
            state = input.state
            return SubmitResult.ACCEPTED
        }
        val notice = (input as SyntheticInput.Detection).notice
        require(notice.key.isNotBlank() && notice.key.length <= 80)
        require(notice.submittedMs == input.nowMs)
        if (!fresh(notice.captureMs, input.nowMs)) {
            state = ObservationState.UNCERTAIN
            return SubmitResult.STALE
        }
        if (lastCapture != null && notice.captureMs <= lastCapture!!) {
            state = ObservationState.UNCERTAIN
            return SubmitResult.OUT_OF_ORDER
        }
        if (notice.expiresMs <= input.nowMs) {
            state = ObservationState.UNCERTAIN
            return SubmitResult.EXPIRED
        }
        // A valid observation is consumed even if capacity later prevents enqueueing.
        // This prevents an older sample from being accepted after an overflow.
        lastCapture = notice.captureMs
        pruneQueue(input.nowMs)
        if (transactional && queue.any { it.notice.key == notice.key }) {
            state = ObservationState.UNCERTAIN
            return SubmitResult.DUPLICATE
        }
        if (sequence == Long.MAX_VALUE) {
            state = ObservationState.UNCERTAIN
            recordOverflow(OverflowRecord(input.nowMs, OverflowAction.SEQUENCE_EXHAUSTED,
                notice.key, notice.severity))
            return SubmitResult.CAPACITY
        }
        var evicted = false
        if (queue.size >= queueLimit) {
            // Keep older entries at equal severity; displace the newest among the lowest.
            val victim = queue.filter { it !== reserved && !it.quarantined }.minWithOrNull(compareBy<Queued> { it.notice.severity.ordinal }
                .thenByDescending { it.order })
            if (victim == null) {
                state = ObservationState.UNCERTAIN
                recordOverflow(OverflowRecord(input.nowMs, OverflowAction.QUEUE_REJECTED, notice.key, notice.severity))
                return SubmitResult.CAPACITY
            }
            if (notice.severity.ordinal <= victim.notice.severity.ordinal) {
                state = ObservationState.UNCERTAIN
                recordOverflow(OverflowRecord(input.nowMs, OverflowAction.QUEUE_REJECTED,
                    notice.key, notice.severity))
                return SubmitResult.CAPACITY
            }
            queue.remove(victim)
            recordOverflow(OverflowRecord(input.nowMs, OverflowAction.QUEUE_EVICTED,
                notice.key, notice.severity, victim.notice.key, victim.notice.severity))
            evicted = true
        }
        state = ObservationState.OBSERVED
        queue.add(Queued(notice, sequence++))
        return if (evicted) SubmitResult.ACCEPTED_EVICTED else SubmitResult.ACCEPTED
    }

    /** Invoke a synthetic detector only for a current-generation, fresh fixture sample. */
    fun detect(sample: SyntheticSample, nowMs: Long, detector: SyntheticDetector): SubmitResult {
        if (sample.generation != generation) return SubmitResult.OLD_GENERATION
        if (!advance(nowMs)) return SubmitResult.CLOCK_ERROR
        if (!fresh(sample.captureMs, nowMs)) {
            state = ObservationState.UNCERTAIN
            return SubmitResult.STALE
        }
        if (lastCapture != null && sample.captureMs <= lastCapture!!) {
            state = ObservationState.UNCERTAIN
            return SubmitResult.OUT_OF_ORDER
        }
        val detected = try {
            detector.detect(sample)
        } catch (_: RuntimeException) {
            if (sample.generation != generation) return SubmitResult.OLD_GENERATION
            state = ObservationState.UNAVAILABLE
            return SubmitResult.DETECTOR_FAILURE
        }
        if (sample.generation != generation) return SubmitResult.OLD_GENERATION
        return when (val event = detected) {
            is SyntheticDetectorEvent.Notice -> submit(SyntheticInput.Detection(generation, nowMs,
                SyntheticNotice(event.key, event.severity, sample.captureMs, nowMs,
                    event.expiresMs, event.interrupt)))
            SyntheticDetectorEvent.Uncertain -> {
                lastCapture = sample.captureMs
                submit(SyntheticInput.State(generation, nowMs, ObservationState.UNCERTAIN))
            }
            SyntheticDetectorEvent.Unavailable -> {
                lastCapture = sample.captureMs
                submit(SyntheticInput.State(generation, nowMs, ObservationState.UNAVAILABLE))
            }
        }
    }

    /** Simulated selection only; it never dispatches audio or other output. */
    fun pop(nowMs: Long, playing: SyntheticSeverity? = null): SyntheticNotice? {
        check(!transactional) { "transactional queue requires reservation" }
        if (!advance(nowMs)) return null
        pruneQueue(nowMs)
        if (state == ObservationState.OBSERVED && lastCapture != null && !fresh(lastCapture!!, nowMs)) {
            state = ObservationState.UNCERTAIN
        }
        // Match desktop's bounded cooldown horizon. Monotonic order avoids overflow.
        played.entries.removeAll { (_, previous) -> elapsedAtLeast(nowMs, previous.atMs, 15_000) }
        while (queue.isNotEmpty()) {
            val item = queue.minWithOrNull(compareByDescending<Queued> { it.notice.severity.ordinal }
                .thenBy { it.notice.submittedMs }.thenBy { it.order })!!
            val notice = item.notice
            if (playing != null && (playing.ordinal >= notice.severity.ordinal ||
                    (!notice.interrupt && playing != SyntheticSeverity.INFO))) return null
            val previous = played[notice.key]
            if (previous != null && notice.severity.ordinal <= previous.severity.ordinal &&
                !elapsedAtLeast(nowMs, previous.atMs, cooldown(notice.severity))) {
                queue.remove(item)
                continue
            }
            if (previous == null && played.size >= historyLimit) {
                // Retain equal/higher-priority cooldown history. Evicting lower-priority
                // history may allow a later duplicate; record that loss explicitly.
                val victim = played.entries.minWithOrNull(
                    compareBy<Map.Entry<String, Played>> { it.value.severity.ordinal }
                        .thenBy { it.value.atMs }.thenBy { it.key })!!
                if (notice.severity.ordinal <= victim.value.severity.ordinal) {
                    recordOverflow(OverflowRecord(nowMs, OverflowAction.HISTORY_BLOCKED,
                        notice.key, notice.severity))
                    return null
                }
                val displacedKey = victim.key
                val displacedSeverity = victim.value.severity
                played.remove(displacedKey)
                recordOverflow(OverflowRecord(nowMs, OverflowAction.HISTORY_EVICTED,
                    notice.key, notice.severity, displacedKey, displacedSeverity))
            }
            queue.remove(item)
            played[notice.key] = Played(notice.severity, nowMs)
            return notice
        }
        return null
    }

    /** Replay-only reservation. A reserved item remains bounded in the queue. */
    fun reserve(nowMs: Long, playing: SyntheticSeverity?): SyntheticNotice? {
        check(transactional && reserved == null)
        if (!advance(nowMs)) return null
        pruneQueue(nowMs)
        if (state == ObservationState.OBSERVED && lastCapture != null && !fresh(lastCapture!!, nowMs)) {
            state = ObservationState.UNCERTAIN
        }
        played.entries.removeAll { (_, previous) -> elapsedAtLeast(nowMs, previous.atMs, 15_000) }
        while (true) {
            val item = queue.filter { !it.quarantined }.minWithOrNull(
                compareByDescending<Queued> { it.notice.severity.ordinal }
                    .thenBy { it.notice.submittedMs }.thenBy { it.order }) ?: return null
            val notice = item.notice
            if (playing != null && (playing.ordinal >= notice.severity.ordinal ||
                    (!notice.interrupt && playing != SyntheticSeverity.INFO))) return null
            val previous = played[notice.key]
            if (previous != null && notice.severity.ordinal <= previous.severity.ordinal &&
                !elapsedAtLeast(nowMs, previous.atMs, cooldown(notice.severity))) {
                queue.remove(item); continue
            }
            if (previous == null && played.size >= historyLimit && played.values.all {
                    notice.severity.ordinal <= it.severity.ordinal }) {
                recordOverflow(OverflowRecord(nowMs, OverflowAction.HISTORY_BLOCKED, notice.key, notice.severity))
                return null
            }
            reserved = item
            return notice
        }
    }

    /** Only fake acceptance commits cooldown; acceptance does not establish delivery. */
    fun commitReservation(nowMs: Long): Boolean {
        check(transactional)
        val item = reserved ?: return false
        if (!advance(nowMs) || item !in queue || item.notice.expiresMs <= nowMs || !fresh(item.notice.captureMs, nowMs)) {
            reserved = null; queue.remove(item); return false
        }
        val notice = item.notice
        if (notice.key !in played && played.size >= historyLimit) {
            val victim = played.entries.minWithOrNull(compareBy<Map.Entry<String, Played>> { it.value.severity.ordinal }
                .thenBy { it.value.atMs }.thenBy { it.key }) ?: return false
            if (notice.severity.ordinal <= victim.value.severity.ordinal) return false
            recordOverflow(OverflowRecord(nowMs, OverflowAction.HISTORY_EVICTED,
                notice.key, notice.severity, victim.key, victim.value.severity))
            played.remove(victim.key)
        }
        queue.remove(item); reserved = null
        played[notice.key] = Played(notice.severity, nowMs)
        return true
    }

    enum class ReservationOutcome { RELEASED, RETRY_EXHAUSTED, QUARANTINED }
    /** REJECTED means definitely not accepted; UNKNOWN includes missing acknowledgment. */
    fun resolveReservation(rejected: Boolean, uncertain: Boolean = false): ReservationOutcome {
        check(transactional && !(rejected && uncertain))
        val item = checkNotNull(reserved)
        reserved = null
        if (uncertain) { item.quarantined = true; return ReservationOutcome.QUARANTINED }
        if (rejected && ++item.failures >= 2) {
            item.quarantined = true
            return ReservationOutcome.RETRY_EXHAUSTED
        }
        return ReservationOutcome.RELEASED
    }

    private fun elapsedAtLeast(now: Long, then: Long, interval: Long): Boolean =
        now >= then && then <= Long.MAX_VALUE - interval && now >= then + interval

    private fun cooldown(severity: SyntheticSeverity): Long = when (severity) {
        SyntheticSeverity.INFO -> 15_000
        SyntheticSeverity.WARNING -> 5_000
        SyntheticSeverity.CRITICAL -> 2_000
    }
}
