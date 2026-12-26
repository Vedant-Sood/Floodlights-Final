package org.floodlight.replay.live

import org.floodlight.replay.perception.PerceptionWorker.Status

/**
 * Decides when to say that sensing is limited, and when it works again. A problem must last a few
 * seconds, or be present most of the time, before it is mentioned. It is repeated while it lasts,
 * because someone who cannot see the screen has no other way to know. Single caller.
 */
class SensingWatch {
    /** Null [problem] means working; [HOLD] means nothing can be judged now, such as during the app's own sound. */
    /** [last] means it will not be fixed without the user, which is said without waiting for the next reminder. */
    /** [brief] is the reminder. The app cannot hear warning sounds while it speaks, so reminders are kept short. */
    class Source(val problem: String?, val back: String, val last: Boolean = false, val brief: String? = null)
    class Notice(val text: String, val limited: Boolean, internal val index: Int, internal val last: Boolean = false, internal val full: String = text)

    private class Track { var level = 0L; var limited = false; var text = ""; var brief: String? = null; var saidText = ""; var back = ""; var last = false; var saidLast = false; var saidMs = -1L; var before = -1L to false }
    private val tracks = mutableListOf<Track>()
    private var lastMs = -1L

    fun reset() { tracks.clear(); lastMs = -1 }
    /** What is limited now. */
    val problems: List<String> get() = tracks.filter { it.limited }.map { it.text }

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
            track.brief = source.brief; track.back = source.back; track.last = source.problem != null && source.last
            if (track.level == LIMIT_MS) track.limited = true else if (track.level == 0L) track.limited = false
        }
        tracks.forEachIndexed { i, track ->
            if (track.limited && (track.saidMs < 0 || nowMs - track.saidMs >= REPEAT_MS || track.last && !track.saidLast)) {
                // Advice on what to do, and anything not said before, is always given in full.
                val again = track.saidMs >= 0 && track.saidText == track.text && !track.last
                return Notice(track.brief?.takeIf { again } ?: track.text, true, i, track.last, track.text)
            }
            if (!track.limited && track.saidMs >= 0) return Notice(track.back, false, i)
        }
        return null
    }

    fun said(notice: Notice, nowMs: Long) { tracks.getOrNull(notice.index)?.apply { before = saidMs to saidLast; saidMs = if (notice.limited) nowMs else -1; saidLast = notice.last; if (notice.limited) saidText = notice.full } }
    /** The notice was cut off, so it is offered again as if it had not been said. */
    fun unsaid(notice: Notice) { tracks.getOrNull(notice.index)?.apply { saidMs = before.first; saidLast = before.second } }

    companion object {
        const val HOLD = ""
        const val LIMIT_MS = 4000L
        const val REPEAT_MS = 60_000L
        private const val MAX_STEP_MS = 1000L

        private const val AGAIN = " Stop Assist and start it again."
        /** Adds what is being done about a problem. */
        private fun Supervisor?.about(part: Supervisor.Part) = when {
            this == null -> ""
            broken(part) -> " Close Floodlight with Force stop in the phone's app settings, then open it again."
            gaveUp(part) -> " Restarting did not help.$AGAIN"
            trying(part) -> " Trying to restart."
            else -> ""
        }
        private fun last(part: Supervisor.Part, fault: Fault?, supervisor: Supervisor?) = fault == Fault.STUCK || supervisor?.gaveUp(part) == true

        /** Camera, floor and sound, in the order they are mentioned. */
        fun sources(s: LiveSnapshot, heat: Int, cameraOnly: Boolean, supervisor: Supervisor? = null) = listOf(
            Source(when {
                s.visionFault == Fault.STUCK -> "Object detection has stopped responding. Hazards ahead will be missed.$AGAIN"
                s.visionFault == Fault.SLOW -> "The phone is too slow to check the camera in time. Hazards ahead will be missed."
                s.vision != Status.READY -> "The camera is not giving results. Hazards ahead will be missed." + supervisor.about(Supervisor.Part.CAMERA)
                else -> s.issue?.text
            }, "The camera is working again. It can still miss hazards.", last(Supervisor.Part.CAMERA, s.visionFault, supervisor), "Camera still limited."),
            Source(when {
                heat >= 3 -> "The phone is hot, so floor checks are paused."
                // Floor checks need the camera, which has its own message.
                s.vision != Status.READY || s.issue != null -> HOLD
                s.depthFault == Fault.STUCK -> "Floor checks have stopped responding. Drops and steps will be missed.$AGAIN"
                s.depth != Status.READY -> "Floor checks are not working. Drops and steps will be missed." + supervisor.about(Supervisor.Part.FLOOR)
                else -> null
            }, "Floor checks are working again. They can still miss hazards.", last(Supervisor.Part.FLOOR, s.depthFault, supervisor), "Floor checks still limited."),
            Source(when {
                cameraOnly -> null
                s.audioFault == Fault.STUCK -> "Sound detection has stopped responding. Warning sounds will be missed.$AGAIN"
                s.audio == Status.BUSY -> HOLD
                s.audioFault == Fault.SLOW -> "The phone is too slow to check sounds in time. Warning sounds will be missed."
                s.audio != Status.READY -> "The microphone is not giving results. Warning sounds will be missed." + supervisor.about(Supervisor.Part.SOUND)
                s.blocked -> "The microphone is turned off or another app is using it. Warning sounds will be missed."
                s.silent -> "The microphone has picked up nothing at all for a minute. Unless it is very quiet here, warning sounds will be missed."
                else -> null
            }, "The microphone is working again. It can still miss sounds.", last(Supervisor.Part.SOUND, s.audioFault, supervisor), "Sound checks still limited."))
    }
}
