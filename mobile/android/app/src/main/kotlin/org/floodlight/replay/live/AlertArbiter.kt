package org.floodlight.replay.live

import org.floodlight.replay.earcons.Earcon

enum class AlertSeverity(val cooldownMs: Long, val earcon: Earcon) {
    INFO(15_000, Earcon.INFO), WARNING(5_000, Earcon.WARNING), CRITICAL(2_000, Earcon.CRITICAL)
}

/** One uncertain observation worth mentioning. It is never evidence that a way is clear. */
data class LiveAlert(
    val text: String, val severity: AlertSeverity, val key: String,
    val captureMs: Long, val expiresMs: Long, val distanceM: Double? = null,
    val earcon: Earcon = severity.earcon,
)

/** Port of the desktop AlertArbiter: severity order, expiry, cooldown and preemption. Single caller. */
class AlertArbiter {
    private class Item(val alert: LiveAlert, val atMs: Long, val order: Long)
    private val queue = mutableListOf<Item>()
    private val played = mutableMapOf<String, Item>()
    private var sequence = 0L

    /** Drops waiting alerts and cooldowns whose key matches. */
    fun forget(match: (String) -> Boolean) { queue.removeAll { match(it.alert.key) }; played.keys.removeAll(match) }

    /** Forgets waiting alerts whose key starts with [prefix]. */
    fun cancel(prefix: String) { queue.removeAll { it.alert.key.startsWith(prefix) } }

    /** The alert could not be played, so a repeat may be tried after [RETRY_MS] instead of the full cooldown. */
    fun missed(alert: LiveAlert, nowMs: Long) {
        val item = played[alert.key]?.takeIf { it.alert === alert } ?: return
        played[alert.key] = Item(alert, minOf(item.atMs, nowMs - alert.severity.cooldownMs + RETRY_MS), item.order)
    }

    /** Among equals the smallest [atMs] goes first; like desktop, hazards pass their capture time. */
    fun submit(alert: LiveAlert, atMs: Long) {
        queue.add(Item(alert, atMs, sequence++))
        if (queue.size > 64) queue.remove(queue.maxWith(ORDER))
    }

    fun pop(nowMs: Long, playing: AlertSeverity?): LiveAlert? {
        queue.removeAll { it.alert.expiresMs <= nowMs }
        played.values.removeAll { nowMs - it.atMs >= 15_000 }
        while (true) {
            val item = queue.minWithOrNull(ORDER) ?: return null
            val alert = item.alert
            // Only critical alerts interrupt, and only something less severe.
            if (playing != null && (playing >= alert.severity ||
                    (alert.severity != AlertSeverity.CRITICAL && playing != AlertSeverity.INFO))) return null
            queue.remove(item)
            val before = played[alert.key]
            if (before != null) {
                val old = before.alert.distanceM
                val nearer = alert.distanceM != null && old != null && old > 0 && alert.distanceM <= old / 2
                if (nowMs - before.atMs < alert.severity.cooldownMs && !nearer && alert.severity <= before.alert.severity) continue
            }
            played[alert.key] = Item(alert, nowMs, item.order)
            return alert
        }
    }
    companion object {
        const val RETRY_MS = 1000L
        private val ORDER = compareByDescending<Item> { it.alert.severity }.thenBy { it.atMs }.thenBy { it.order }
    }
}
