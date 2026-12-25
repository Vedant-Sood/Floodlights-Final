package org.floodlight.replay.optionaltext

import java.util.Locale

/** Generated string fixtures only. This has no model, image, command, output, or hazard connection. */
enum class TextKind { OCR, SNAPSHOT }
enum class TextRejection { DISABLED, MODEL_UNAVAILABLE, INVALID_TIME, EXPIRED, SEQUENCE_EXHAUSTED }
enum class TextDiscard { NOT_CURRENT, CLOCK_ERROR, EXPIRED, MALFORMED, EMPTY, UNRECOGNIZED }
enum class SyntheticObject {
    BAG, BALL, BED, BENCH, BICYCLE, BOOK, BOTTLE, BOWL, BOX, BUILDING, CABINET,
    CHAIR, CLOCK, COMPUTER, COUCH, CUP, DESK, FLOWER, LAMP, LAPTOP, MONITOR,
    MUG, PAINTING, PHONE, PLANT, SHELF, SOFA, SUITCASE, TABLE, TELEVISION,
    TREE, VASE, WINDOW
}

data class TextRequest internal constructor(val generation: Long, val sequence: Long, val kind: TextKind, val captureMs: Long)
sealed class TextStart {
    data class Accepted(val request: TextRequest) : TextStart()
    data class Rejected(val reason: TextRejection) : TextStart()
}
/** Opaque display-only text wrapper; it is never a command or hazard event. */
data class UntrustedText internal constructor(val value: String)
sealed class TextReply {
    data class Captured(val content: UntrustedText) : TextReply()
    data class Guess(val objectName: SyntheticObject, val agreement: Boolean) : TextReply() {
        val uncertain: Boolean get() = true
    }
    data class Discarded(val reason: TextDiscard) : TextReply()
}

/** One pending fixture request. Time is supplied monotonic replay milliseconds, not sensor time. */
class SyntheticTextReplay {
    companion object { const val MAX_AGE_MS = 8_000L; const val MAX_TEXT_UNITS = 400 }
    private var enabled = false
    private var exhausted = false
    private var generation = 0L
    private var sequence = 0L
    private var nowFloor = -1L
    private var pending: TextRequest? = null

    fun optIn() { if (!exhausted) enabled = true }
    fun disable() { enabled = false; pending = null }
    fun cancel() { pending = null }
    fun restart(): Boolean {
        enabled = false; pending = null; nowFloor = -1; sequence = 0
        if (generation == Long.MAX_VALUE) { exhausted = true; return false }
        generation++; return true
    }
    fun start(kind: TextKind, captureMs: Long, nowMs: Long, modelAvailable: Boolean): TextStart {
        if (exhausted) return TextStart.Rejected(TextRejection.SEQUENCE_EXHAUSTED)
        if (!enabled) return TextStart.Rejected(TextRejection.DISABLED)
        // Any new request supersedes pending work, including a rejected request.
        pending = null
        if (nowMs < 0 || nowMs < nowFloor || captureMs < 0 || captureMs > nowMs) {
            return TextStart.Rejected(TextRejection.INVALID_TIME)
        }
        nowFloor = nowMs
        if (nowMs - captureMs >= MAX_AGE_MS) return TextStart.Rejected(TextRejection.EXPIRED)
        if (!modelAvailable) return TextStart.Rejected(TextRejection.MODEL_UNAVAILABLE)
        if (sequence == Long.MAX_VALUE) { exhausted = true; enabled = false; return TextStart.Rejected(TextRejection.SEQUENCE_EXHAUSTED) }
        val request = TextRequest(generation, ++sequence, kind, captureMs)
        pending = request
        return TextStart.Accepted(request)
    }
    fun complete(request: TextRequest, nowMs: Long, supplied: String, observed: Set<SyntheticObject> = emptySet()): TextReply {
        if (!enabled || pending != request) return TextReply.Discarded(TextDiscard.NOT_CURRENT)
        pending = null // single-use even for malformed, stale, or failed results
        if (nowMs < 0 || nowMs < nowFloor || nowMs < request.captureMs) return TextReply.Discarded(TextDiscard.CLOCK_ERROR)
        nowFloor = nowMs
        if (nowMs - request.captureMs >= MAX_AGE_MS) return TextReply.Discarded(TextDiscard.EXPIRED)
        if (supplied.length > MAX_TEXT_UNITS || !wellFormed(supplied)) return TextReply.Discarded(TextDiscard.MALFORMED)
        if (request.kind == TextKind.OCR) {
            val text = supplied.split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")
            return if (text.isEmpty()) TextReply.Discarded(TextDiscard.EMPTY) else TextReply.Captured(UntrustedText(text))
        }
        var noun = supplied.trim().lowercase(Locale.ROOT).removeSuffix(".")
        for (article in listOf("a ", "an ", "the ")) if (noun.startsWith(article)) { noun = noun.removePrefix(article); break }
        val item = SyntheticObject.entries.firstOrNull { it.name.lowercase(Locale.ROOT) == noun }
            ?: return TextReply.Discarded(TextDiscard.UNRECOGNIZED)
        return TextReply.Guess(item, item in observed) // agreement is explicitly not certainty
    }
    private fun wellFormed(s: String): Boolean {
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c.isHighSurrogate()) {
                if (i + 1 >= s.length || !s[i + 1].isLowSurrogate()) return false
                i += 2; continue
            }
            if (c.isLowSurrogate() || (c.isISOControl() && c != '\n' && c != '\r' && c != '\t')) return false
            i++
        }
        return true
    }
}
