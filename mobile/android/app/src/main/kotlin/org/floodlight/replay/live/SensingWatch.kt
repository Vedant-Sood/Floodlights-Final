package org.floodlight.replay.live

import org.floodlight.replay.perception.PerceptionWorker.Status

/**
 * Decides when to say that sensing is limited, and when it works again. A problem must last a few
 * seconds, or be present most of the time, before it is mentioned. It is repeated while it lasts,
 * because someone who cannot see the screen has no other way to know. Single caller.
 */
class SensingWatch {
    /** Null [problem] means working; [HOLD] means nothing can be judged now, such as during the app's own sound. */
    class Source(val problem: String?, val back: String)
    class Notice(val text: String, val limited: Boolean, internal val index: Int)

    private class Track { var level = 0L; var limited = false; var text = ""; var back = ""; var saidMs = -1L }
    private val tracks = mutableListOf<Track>()
    private var lastMs = -1L

    fun reset() { tracks.clear(); lastMs = -1 }

    /** What to say now, or null. It is offered again until [said] is called. */
    fun observe(nowMs: Long, sources: List<Source>): Notice? {
        val step = if (lastMs < 0) 0 else (nowMs - lastMs).coerceIn(0, MAX_STEP_MS)
        lastMs = nowMs
        while (tracks.size < sources.size) tracks.add(Track())
        sources.forEachIndexed { i, source ->
            if (source.problem == HOLD) return@forEachIndexed
            val track = tracks[i]
            track.level = (track.level + if (source.problem != null) step else -step).coerceIn(0, LIMIT_MS)
            if (source.problem != null) track.text = source.problem
            track.back = source.back
            if (track.level == LIMIT_MS) track.limited = true else if (track.level == 0L) track.limited = false
        }
        tracks.forEachIndexed { i, track ->
            if (track.limited && (track.saidMs < 0 || nowMs - track.saidMs >= REPEAT_MS)) return Notice(track.text, true, i)
            if (!track.limited && track.saidMs >= 0) return Notice(track.back, false, i)
        }
        return null
    }

    fun said(notice: Notice, nowMs: Long) { tracks.getOrNull(notice.index)?.saidMs = if (notice.limited) nowMs else -1 }

    companion object {
        const val HOLD = ""
        const val LIMIT_MS = 4000L
        const val REPEAT_MS = 60_000L
        private const val MAX_STEP_MS = 1000L

        /** Camera, floor and sound, in the order they are mentioned. */
        fun sources(s: LiveSnapshot, heat: Int, cameraOnly: Boolean) = listOf(
            Source(when {
                s.vision != Status.READY -> "The camera is not giving results. Hazards ahead will be missed."
                else -> s.issue?.text
            }, "The camera is working again. It can still miss hazards."),
            Source(when {
                heat >= 3 -> "The phone is hot, so floor checks are paused."
                // Floor checks need the camera, which has its own message.
                s.vision != Status.READY || s.issue != null -> HOLD
                s.depth != Status.READY -> "Floor checks are not working. Drops and steps will be missed."
                else -> null
            }, "Floor checks are working again. They can still miss hazards."),
            Source(when {
                cameraOnly -> null
                s.audio == Status.BUSY -> HOLD
                s.audio != Status.READY -> "The microphone is not giving results. Warning sounds will be missed."
                s.silent -> "The microphone hears nothing at all. It may be turned off or in use. Warning sounds will be missed."
                else -> null
            }, "The microphone is working again. It can still miss sounds."))
    }
}
