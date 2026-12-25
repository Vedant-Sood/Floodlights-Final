package org.floodlight.replay.live

/**
 * Splits a long answer into short parts with quiet gaps, because the app cannot listen for
 * warning sounds while it speaks. Sounds during a part are still missed. Single caller.
 */
class LongAnswer(text: String, private val pauseMs: Long) {
    private val parts = ArrayDeque(split(text))
    private var last: String? = null
    private var quietMs = -1L
    val done get() = parts.isEmpty()

    /** The next part once speech has been quiet for long enough. */
    fun next(nowMs: Long, speaking: Boolean): String? {
        if (speaking || parts.isEmpty()) { quietMs = -1; return null }
        if (quietMs < 0) quietMs = nowMs
        if (last != null && nowMs - quietMs < pauseMs) return null
        quietMs = -1
        return parts.removeFirst().also { last = it }
    }

    /** A warning cut the current part off, so it is said again. */
    fun interrupted() { last?.let(parts::addFirst); last = null; quietMs = -1 }

    companion object {
        const val PART = 140
        /** Long enough for a horn to be recognized between two parts; see LiveSessionTest. */
        const val LISTEN_MS = 2500L

        /** Ends parts at sentences where possible, otherwise between words. No text is lost. */
        fun split(text: String, limit: Int = PART): List<String> {
            val out = mutableListOf<String>()
            var rest = text.trim()
            while (rest.length > limit) {
                val head = rest.substring(0, limit + 1)
                val sentence = Regex("[.!?\\n]\\s").findAll(head).lastOrNull()?.range?.first?.plus(1)?.takeIf { it >= limit / 3 }
                val cut = sentence ?: head.indexOfLast(Char::isWhitespace).takeIf { it > 0 } ?: limit
                out.add(rest.substring(0, cut).trim())
                rest = rest.substring(cut).trim()
            }
            if (rest.isNotEmpty()) out.add(rest)
            return out
        }
    }
}
