package org.floodlight.replay.live

import android.media.AudioManager

/**
 * Decides when to tell the user that spoken warnings cannot be heard, and when they can be again.
 * It never changes the volume. Working output does not prove that anything was heard. Single caller.
 */
class OutputWatch {
    /** [spoken]: speech is on and allowed. [voice]: null while the speech engine starts. [refusals]: in a row. */
    data class Output(val spoken: Boolean, val muted: Boolean = false, val voice: Boolean? = true,
                      val refusals: Int = 0, val call: Boolean = false, val vibrates: Boolean = true)
    /** [aloud] means sound may work. [force] means vibrate even if switched off, because nothing else would be noticed. */
    class Notice internal constructor(val text: String, val fixed: Boolean, val aloud: Boolean, val force: Boolean,
                                      internal val problem: Problem?, internal val vibrates: Boolean)
    internal enum class Problem(val silent: Boolean, val fixed: String) {
        OFF(false, ""),
        MUTED(true, "Media volume is on again. Warnings will be spoken."),
        BUSY(true, "Sound is available again. Warnings will be spoken."),
        TONES(false, "The voice works again. Warnings will be spoken."),
    }

    private var startMs = -1L
    private var seen: Problem? = null
    private var sinceMs = 0L
    private var told: Problem? = null
    private var toldMs = 0L
    private var toldVibrates = true
    private var triedMs = 0L
    private var current: Problem? = null
    /** The lasting problem in words for the screen, or null. */
    var showing: String? = null
        private set
    /** Warnings make no sound at all now, although speech is on. */
    val silent: Boolean get() = current?.silent == true

    fun reset() { startMs = -1; seen = null; told = null; current = null; showing = null }

    /** What to say now, or null. It is offered again until [said] is called. */
    fun observe(nowMs: Long, o: Output): Notice? {
        val problem = when {
            !o.spoken -> Problem.OFF
            o.muted -> Problem.MUTED
            o.call || o.refusals >= REFUSALS -> Problem.BUSY
            o.voice != true -> Problem.TONES
            else -> null
        }
        if (startMs < 0) { startMs = nowMs; seen = problem; sinceMs = nowMs }
        if (problem != seen) { seen = problem; sinceMs = nowMs }
        val atStart = sinceMs == startMs
        val wait = if (problem == Problem.TONES && o.voice == null) ENGINE_MS else if (atStart) 0 else SETTLE_MS
        if (nowMs - sinceMs < wait) return null
        current = problem
        showing = problem?.let { text(it, o.vibrates) }
        val before = told
        val tell = when {
            // The user's own choice: one reminder at the start.
            problem == Problem.OFF -> { if (!atStart) told = problem; told != problem }
            problem == null -> return if (before == null || before == Problem.OFF) null else fixed(before)
            problem != before || !problem.silent -> problem != before
            toldVibrates && !o.vibrates -> true
            else -> nowMs - toldMs >= REPEAT_MS
        }
        if (tell) return Notice(text(problem, o.vibrates), false, !problem.silent, problem.silent && !o.vibrates, problem, o.vibrates)
        // Only trying to play shows whether another app has let go of the sound.
        return if (problem == Problem.BUSY && !o.call && nowMs - triedMs >= PROBE_MS) fixed(problem) else null
    }
    private fun fixed(problem: Problem) = Notice(problem.fixed, true, true, false, null, true)

    fun said(notice: Notice, nowMs: Long) {
        told = notice.problem; toldMs = nowMs; toldVibrates = notice.vibrates; triedMs = nowMs
    }
    /** The message that sound works again could not be played. */
    fun failed(nowMs: Long) { triedMs = nowMs }

    companion object {
        const val REFUSALS = 2
        /** Long enough to turn the volume through zero. */
        const val SETTLE_MS = 2000L
        const val ENGINE_MS = 10_000L
        const val PROBE_MS = 10_000L
        const val REPEAT_MS = 120_000L

        private fun text(problem: Problem, vibrates: Boolean): String {
            val left = if (vibrates) "Warnings will only vibrate and show on the screen."
                else "There is no vibration either. Warnings will only show on the screen."
            return when (problem) {
                Problem.OFF -> "Speak alerts is off. $left"
                Problem.MUTED -> "Media volume is off, so warnings cannot be heard. $left Turn the volume up."
                Problem.BUSY -> "A call or another app is using the sound, so warnings cannot be heard. $left"
                Problem.TONES -> "This phone has no working on-device English voice. Warnings will be a tone${if (vibrates) " and a vibration" else ""}, without words."
            }
        }

        /** A short sound from another app may play over a warning. Any other loss ends it. */
        fun loses(focusChange: Int) = focusChange == AudioManager.AUDIOFOCUS_LOSS || focusChange == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT
    }
}

/** The sound outputs known when a warning starts. Android first reports the existing ones as added. */
class Routes(known: Collection<Int>) {
    private val ids = known.toMutableSet()
    /** These return true when the outputs changed. */
    fun added(more: Collection<Int>) = ids.addAll(more)
    fun removed(gone: Collection<Int>) = ids.removeAll(gone.toSet())
}
