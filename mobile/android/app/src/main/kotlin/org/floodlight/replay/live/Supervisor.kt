package org.floodlight.replay.live

/** Why a part of Assist gives no fresh results. Only [DOWN] is helped by a restart. */
enum class Fault {
    /** Nothing arrives, or the model failed. */
    DOWN,
    /** Results arrive too late to use. Restarting would only add work. */
    SLOW,
    /** A model has not returned. It cannot be stopped safely, so it is left alone. */
    STUCK,
    /** Nothing can be judged now, such as during the app's own sound. */
    HOLD,
}

/**
 * Decides when to switch one source off and on again. Time is added up in small steps, so a clock
 * jump cannot cause a restart. After [DELAYS] is used up the source stays off, and the count starts
 * again only after [HEALTHY_MS] of fresh results. Single caller.
 */
class Recovery {
    enum class Step { STOP, START }
    private var lastMs = -1L
    private var downMs = 0L
    private var goodMs = 0L
    private var waitMs = 0L
    private var attempts = 0
    private var worked = false
    /** Restarts did not help. */
    var gaveUp = false
        private set
    val trying: Boolean get() = !gaveUp && attempts > 0

    /** No restart is possible at all. */
    fun abandon() { gaveUp = true; waitMs = 0; downMs = 0; goodMs = 0 }

    /** [fault] is null while results are fresh. Nothing happens while [allowed] is false. */
    fun observe(nowMs: Long, fault: Fault?, allowed: Boolean): Step? {
        val step = if (lastMs < 0) 0 else (nowMs - lastMs).coerceIn(0, MAX_STEP_MS)
        lastMs = nowMs
        if (!allowed) { downMs = 0; goodMs = 0; return null }
        if (waitMs > 0) {
            waitMs -= step
            if (waitMs > 0) return null
            waitMs = 0; downMs = 0; goodMs = 0; worked = false
            return Step.START
        }
        when (fault) {
            null -> {
                worked = true; gaveUp = false; downMs = (downMs - step).coerceAtLeast(0)
                goodMs += step
                if (goodMs >= HEALTHY_MS) attempts = 0
            }
            Fault.DOWN -> {
                goodMs = 0; downMs += step
                // Opening a source takes longer than noticing that a working one stopped.
                if (gaveUp || downMs < (if (worked) DOWN_MS else OPEN_MS)) return null
                downMs = 0
                if (attempts == DELAYS.size) gaveUp = true else waitMs = DELAYS[attempts++]
                return Step.STOP
            }
            Fault.SLOW, Fault.STUCK -> goodMs = 0
            Fault.HOLD -> Unit
        }
        return null
    }

    companion object {
        /** Not shorter than the time before the problem is spoken, so the user always hears about it. */
        const val DOWN_MS = SensingWatch.LIMIT_MS
        const val OPEN_MS = 10_000L
        const val HEALTHY_MS = 30_000L
        /** The first one also gives the old microphone or camera time to close. */
        val DELAYS = listOf(1000L, 3000L, 9000L)
        private const val MAX_STEP_MS = 1000L
    }
}

/** Restarts the camera, floor checks and microphone separately while Assist is on. Main thread only. */
class Supervisor(private val sources: Sources) {
    enum class Part { CAMERA, FLOOR, SOUND }
    interface Sources {
        /** False without permission, after a failed release, or when the app is no longer in front. */
        fun mayRestart(part: Part): Boolean
        fun switch(part: Part, on: Boolean)
        /** True when the source could not be released, so neither a restart nor Stop and Start can help. */
        fun broken(part: Part): Boolean = false
    }
    private val parts = Part.values().map { Recovery() }

    /** [soundHeld] is true while the microphone is off on purpose or is taking a spoken command. */
    fun observe(nowMs: Long, s: LiveSnapshot, soundHeld: Boolean) {
        for (part in Part.values()) {
            val fault = when (part) { Part.CAMERA -> s.visionFault; Part.FLOOR -> s.depthFault; Part.SOUND -> if (soundHeld) Fault.HOLD else s.audioFault }
            if (broken(part) && fault != null && fault != Fault.HOLD) { parts[part.ordinal].abandon(); continue }
            parts[part.ordinal].observe(nowMs, fault, sources.mayRestart(part))?.let { sources.switch(part, it == Recovery.Step.START) }
        }
    }
    fun broken(part: Part) = sources.broken(part)
    fun gaveUp(part: Part) = parts[part.ordinal].gaveUp
    fun trying(part: Part) = parts[part.ordinal].trying
}
