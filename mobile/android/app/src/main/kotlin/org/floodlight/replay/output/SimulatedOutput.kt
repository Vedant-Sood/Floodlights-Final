package org.floodlight.replay.output

import org.floodlight.replay.SyntheticNotice
import org.floodlight.replay.SyntheticSeverity
import org.floodlight.replay.SyntheticPipeline

/** All methods are fake synchronous fixture operations; acceptance never means audible delivery. */
interface SimulatedSink {
    fun dispatch(token: OutputToken, notice: SyntheticNotice): DispatchAck
    fun cancel(token: OutputToken): Boolean
    fun reset(): Boolean
}
/** REJECTED guarantees no acceptance; an exception or unprovable outcome is UNCERTAIN. */
enum class DispatchAck { ACCEPTED, REJECTED, UNCERTAIN, NO_ACK }
data class OutputToken(val generation: Long, val sequence: Long)
enum class Route { READY, UNAVAILABLE, BLOCKED }
enum class OutputEventKind {
    IDLE, DISPATCHED, PLAYING, COMPLETED, FAILED, CANCELLED, TIMED_OUT, EXPIRED,
    PREEMPTED, DISPATCH_FAILED, CANCEL_FAILED, ROUTE_UNAVAILABLE, ROUTE_READY,
    BLOCKED, STALE_CALLBACK, RESET_FAILED, DISPATCH_UNCERTAIN, NO_ACK, RETRY_EXHAUSTED
}
data class OutputEvent(val kind: OutputEventKind, val token: OutputToken? = null, val key: String? = null)
data class OutputSnapshot(val route: Route, val active: OutputToken?, val last: OutputEvent)

/** One in-flight synthetic selection. Caller serializes calls and enforces monotonic now/generation. */
class SimulatedOutput(private val sink: SimulatedSink, private val timeoutMs: Long = 5000) {
    init { require(timeoutMs in 1..60_000) }
    private data class Active(val token: OutputToken, val notice: SyntheticNotice, val startedMs: Long)
    private var active: Active? = null
    private var sequence = 0L
    private var route = Route.READY
    private var last = OutputEvent(OutputEventKind.IDLE)
    private fun emit(kind: OutputEventKind, a: Active? = null) = OutputEvent(kind, a?.token, a?.notice?.key).also { last = it }
    private inline fun safe(operation: () -> Boolean): Boolean = try { operation() } catch (_: Exception) { false }
    fun snapshot() = OutputSnapshot(route, active?.token, last)

    private fun stop(kind: OutputEventKind): OutputEvent {
        val old = active ?: return emit(OutputEventKind.IDLE)
        active = null
        return if (safe { sink.cancel(old.token) }) emit(kind, old)
        else { route = Route.BLOCKED; emit(OutputEventKind.CANCEL_FAILED, old) }
    }
    private fun expire(now: Long): OutputEvent? {
        val old = active ?: return null
        return when {
            now >= old.notice.expiresMs -> stop(OutputEventKind.EXPIRED)
            now - old.startedMs >= timeoutMs -> stop(OutputEventKind.TIMED_OUT)
            else -> null
        }
    }
    private fun start(generation: Long, now: Long, notice: SyntheticNotice, preempted: Boolean,
                      commit: () -> Boolean,
                      resolve: (Boolean, Boolean) -> SyntheticPipeline.ReservationOutcome): OutputEvent {
        if (sequence == Long.MAX_VALUE) { resolve(false, false); route = Route.BLOCKED; return emit(OutputEventKind.BLOCKED) }
        val next = Active(OutputToken(generation, sequence++), notice, now)
        val acknowledgment = try { sink.dispatch(next.token, notice) } catch (_: Exception) { DispatchAck.UNCERTAIN }
        return when (acknowledgment) {
            DispatchAck.ACCEPTED -> if (commit()) {
                active = next; emit(if (preempted) OutputEventKind.PREEMPTED else OutputEventKind.DISPATCHED, next)
            } else { route = Route.BLOCKED; emit(OutputEventKind.DISPATCH_UNCERTAIN, next) }
            DispatchAck.REJECTED -> {
                val disposition = resolve(true, false)
                route = Route.UNAVAILABLE
                emit(if (disposition == SyntheticPipeline.ReservationOutcome.RETRY_EXHAUSTED)
                    OutputEventKind.RETRY_EXHAUSTED else OutputEventKind.DISPATCH_FAILED, next)
            }
            DispatchAck.UNCERTAIN, DispatchAck.NO_ACK -> {
                resolve(false, true); route = Route.BLOCKED
                emit(if (acknowledgment == DispatchAck.NO_ACK) OutputEventKind.NO_ACK else OutputEventKind.DISPATCH_UNCERTAIN, next)
            }
        }
    }

    /** Reservation is committed only after fake acceptance, never on failure or ambiguity. */
    fun pump(generation: Long, now: Long, select: (SyntheticSeverity?) -> SyntheticNotice?,
             commit: () -> Boolean,
             resolve: (Boolean, Boolean) -> SyntheticPipeline.ReservationOutcome): OutputEvent {
        expire(now)?.let { return it }
        if (route != Route.READY) return emit(if (route == Route.BLOCKED) OutputEventKind.BLOCKED else OutputEventKind.ROUTE_UNAVAILABLE)
        val current = active
        val next = select(current?.notice?.severity)
        if (next == null) return emit(if (current == null) OutputEventKind.IDLE else OutputEventKind.PLAYING, current)
        if (current != null) {
            val stopped = stop(OutputEventKind.CANCELLED)
            if (stopped.kind == OutputEventKind.CANCEL_FAILED) { resolve(false, false); return stopped }
        }
        return start(generation, now, next, current != null, commit, resolve)
    }
    fun complete(token: OutputToken, now: Long, success: Boolean): OutputEvent {
        expire(now)?.let { return it }
        val old = active
        if (old == null || token != old.token) return emit(OutputEventKind.STALE_CALLBACK)
        active = null
        if (!success) route = Route.UNAVAILABLE
        return emit(if (success) OutputEventKind.COMPLETED else OutputEventKind.FAILED, old)
    }
    fun routeAvailable(available: Boolean): OutputEvent {
        if (route == Route.BLOCKED) return emit(OutputEventKind.BLOCKED)
        if (!available) {
            if (active != null && stop(OutputEventKind.CANCELLED).kind == OutputEventKind.CANCEL_FAILED) return last
            route = Route.UNAVAILABLE; return emit(OutputEventKind.ROUTE_UNAVAILABLE)
        }
        route = Route.READY; return emit(OutputEventKind.ROUTE_READY)
    }
    fun cancel(): OutputEvent = if (active == null) emit(OutputEventKind.IDLE) else stop(OutputEventKind.CANCELLED)
    /** Caller clears arbiter/generation separately. A failed reset stays blocked. */
    fun restart(): OutputEvent {
        if (active != null) stop(OutputEventKind.CANCELLED)
        sequence = 0
        if (!safe { sink.reset() }) { route = Route.BLOCKED; return emit(OutputEventKind.RESET_FAILED) }
        route = Route.READY; return emit(OutputEventKind.IDLE)
    }
}
