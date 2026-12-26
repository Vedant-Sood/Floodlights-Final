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
    private class Item(val alert: LiveAlert, val atMs: Long, val order: Long, val fromMs: Long = 0)
    private val queue = mutableListOf<Item>()
    private val played = mutableMapOf<String, Item>()
    private var sequence = 0L
    /** The last alert from [pop] had been offered before. */
    var again = false
        private set

    /** Drops waiting alerts and cooldowns whose key matches. */
    fun forget(match: (key: String) -> Boolean) { queue.removeAll { match(it.alert.key) }; played.keys.removeAll(match) }

    /** Forgets waiting alerts whose key starts with [prefix]. */
    fun cancel(prefix: String) { queue.removeAll { it.alert.key.startsWith(prefix) } }

    /** The alert was not played or was cut off. It is offered again after [RETRY_MS] at most, unless it expires first. */
    fun missed(alert: LiveAlert, nowMs: Long) {
        val item = played[alert.key]?.takeIf { it.alert === alert } ?: return
        val atMs = minOf(item.atMs, nowMs - alert.severity.cooldownMs + RETRY_MS)
        played[alert.key] = Item(alert, atMs, item.order)
        queue.add(Item(alert, nowMs, sequence++, atMs + alert.severity.cooldownMs))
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
            val item = queue.filter { it.fromMs <= nowMs }.minWithOrNull(ORDER) ?: return null
            val alert = item.alert
            // Only critical alerts interrupt, and only something less severe.
            if (playing != null && (playing >= alert.severity ||
                    (alert.severity != AlertSeverity.CRITICAL && playing != AlertSeverity.INFO))) return null
            queue.remove(item)
            val before = played[alert.key]
            if (before != null) {
                val old = before.alert.distanceM
                val nearer = alert.distanceM != null && old != null && old > 0 && alert.distanceM <= old / 2
                if (nowMs - before.atMs < alert.severity.cooldownMs && !nearer && alert.severity <= before.alert.severity) {
                    // The newest words are used if an earlier report waits to be offered again.
                    val waiting = queue.indexOfFirst { it.fromMs > nowMs && it.alert.key == alert.key }
                    if (waiting >= 0) queue[waiting] = Item(alert, item.atMs, item.order, queue[waiting].fromMs)
                    continue
                }
            }
            played[alert.key] = Item(alert, nowMs, item.order)
            again = item.fromMs > 0
            return alert
        }
    }
    companion object {
        const val RETRY_MS = 1000L
        private val ORDER = compareByDescending<Item> { it.alert.severity }.thenBy { it.atMs }.thenBy { it.order }
    }
}
