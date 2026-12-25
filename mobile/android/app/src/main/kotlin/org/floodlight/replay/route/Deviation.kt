package org.floodlight.replay.route

import kotlin.math.max
import kotlin.math.round

/** Notices drifting off the route or walking back along it. GPS error can cause false notices. */
class Deviation(private val route: Route) {
    private var since = -1L
    private var warnedMs = -1L
    private var best = 0.0
    private var lastMs = -1L
    var away = false
        private set

    /** Returns a sentence when the walker should hear one. */
    fun update(fix: Fix, now: Long): String? {
        if (fix.tMs <= lastMs || now - fix.tMs !in 0..5000 || fix.accuracyM !in 0.0..20.0) return null
        lastMs = fix.tMs
        val near = Geo.nearest(fix.at, route.points)
        if (near.error > max(12.0, 1.5 * fix.accuracyM)) {
            if (since < 0) since = now
            if (now - since < 3000 || (warnedMs >= 0 && now - warnedMs < 15_000)) return null
            warnedMs = now; away = true
            return "You are off the route. It is about ${max(5, round(near.error / 5).toInt() * 5)} meters ${direction(fix, near.point)}."
        }
        since = -1
        if (away) { away = false; warnedMs = -1; best = near.along; return "Back on the route." }
        if (near.along > best) best = near.along
        else if (best - near.along > max(15.0, 2 * fix.accuracyM)) { best = near.along; return "You may be walking the wrong way along the route." }
        return null
    }

    private fun direction(fix: Fix, to: Point): String {
        val target = Geo.heading(fix.at, to)
        return fix.headingDeg?.let { Geo.side(Geo.turn(it, target)) } ?: "to the ${Geo.cardinal(target)}"
    }
}
