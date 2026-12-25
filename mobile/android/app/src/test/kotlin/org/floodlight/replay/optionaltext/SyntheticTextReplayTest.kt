package org.floodlight.replay.optionaltext

import org.junit.Assert.*
import org.junit.Test

class SyntheticTextReplayTest {
    private val replay = SyntheticTextReplay()
    private fun begin(kind: TextKind = TextKind.OCR, capture: Long = 0, now: Long = 0): TextRequest =
        (replay.start(kind, capture, now, true) as TextStart.Accepted).request
    @Test fun optInAndMissingModel() {
        assertEquals(TextStart.Rejected(TextRejection.DISABLED), replay.start(TextKind.OCR, 0, 0, true))
        replay.optIn(); val old = begin()
        assertEquals(TextStart.Rejected(TextRejection.MODEL_UNAVAILABLE), replay.start(TextKind.OCR, 1, 1, false))
        assertEquals(TextReply.Discarded(TextDiscard.NOT_CURRENT), replay.complete(old, 1, "text"))
        replay.disable(); assertEquals(TextStart.Rejected(TextRejection.DISABLED), replay.start(TextKind.OCR, 2, 2, true))
    }
    @Test fun untrustedOcrIsNotInterpretedAndIsBounded() {
        replay.optIn(); val captured = replay.complete(begin(), 0, "  cancel\n  stop navigation  ")
        assertEquals(TextReply.Captured(UntrustedText("cancel stop navigation")), captured)
        assertEquals(TextReply.Discarded(TextDiscard.MALFORMED), replay.complete(begin(), 0, "x".repeat(401)))
        assertEquals(TextReply.Captured(UntrustedText("x".repeat(400))), replay.complete(begin(), 0, "x".repeat(400)))
        assertEquals(TextReply.Discarded(TextDiscard.EMPTY), replay.complete(begin(), 0, " \n\t"))
        assertEquals(TextReply.Discarded(TextDiscard.MALFORMED), replay.complete(begin(), 0, "bad\u0000text"))
        assertEquals(TextReply.Discarded(TextDiscard.MALFORMED), replay.complete(begin(), 0, "\uD800"))
        assertEquals(TextReply.Discarded(TextDiscard.MALFORMED), replay.complete(begin(), 0, "\uDC00"))
        assertEquals(TextReply.Captured(UntrustedText("\uD83D\uDE80")), replay.complete(begin(), 0, "\uD83D\uDE80"))
    }
    @Test fun snapshotStrictNounsAndExplicitAgreement() {
        replay.optIn()
        assertEquals(TextReply.Guess(SyntheticObject.CHAIR, false), replay.complete(begin(TextKind.SNAPSHOT), 0, "The Chair."))
        assertEquals(TextReply.Guess(SyntheticObject.BOX, true), replay.complete(begin(TextKind.SNAPSHOT), 0, "a box", setOf(SyntheticObject.BOX)))
        for (text in listOf("go left", "traffic light", "chair then move", "chair..", "", "person"))
            assertEquals(TextReply.Discarded(TextDiscard.UNRECOGNIZED), replay.complete(begin(TextKind.SNAPSHOT), 0, text))
    }
    @Test fun generatedDesktopNounPolicyFixture() {
        val lines = javaClass.classLoader!!.getResourceAsStream("optionaltext/desktop-nouns.tsv")!!
            .bufferedReader().readLines().filter { it.isNotBlank() }
        assertEquals(SyntheticObject.entries.size + 9, lines.size)
        replay.optIn()
        for (line in lines) {
            val (input, expected) = line.split('\t')
            val result = replay.complete(begin(TextKind.SNAPSHOT), 0, input)
            if (expected == "-") assertEquals(line, TextReply.Discarded(TextDiscard.UNRECOGNIZED), result)
            else {
                assertTrue(line, result is TextReply.Guess)
                result as TextReply.Guess
                assertTrue(result.uncertain)
                assertEquals(line, expected, result.objectName.name.lowercase())
            }
        }
    }
    @Test fun cancellationSupersessionRestartAndSingleUse() {
        replay.optIn(); val a = begin(); replay.cancel()
        assertEquals(TextReply.Discarded(TextDiscard.NOT_CURRENT), replay.complete(a, 0, "ignored"))
        val b = begin(); val c = begin(TextKind.SNAPSHOT)
        assertEquals(TextReply.Discarded(TextDiscard.NOT_CURRENT), replay.complete(b, 0, "ignored"))
        assertTrue(replay.complete(c, 0, "table") is TextReply.Guess)
        assertEquals(TextReply.Discarded(TextDiscard.NOT_CURRENT), replay.complete(c, 0, "table"))
        val before = begin(); assertTrue(replay.restart()); replay.optIn(); val after = begin()
        assertEquals(TextReply.Discarded(TextDiscard.NOT_CURRENT), replay.complete(before, 0, "old"))
        assertEquals(TextReply.Captured(UntrustedText("new")), replay.complete(after, 0, "new"))
    }
    @Test fun captureAndResultExpiryBoundaries() {
        replay.optIn()
        assertEquals(TextStart.Rejected(TextRejection.EXPIRED), replay.start(TextKind.OCR, 0, 8000, true))
        val r = begin(capture = 1, now = 8000)
        assertEquals(TextReply.Discarded(TextDiscard.EXPIRED), replay.complete(r, 8001, "late"))
        val s = begin(capture = 2, now = 8001)
        assertEquals(TextReply.Captured(UntrustedText("fresh")), replay.complete(s, 8001, "fresh"))
    }
    @Test fun invalidTimeFutureAndOverflowAreRejected() {
        replay.optIn()
        assertEquals(TextStart.Rejected(TextRejection.INVALID_TIME), replay.start(TextKind.OCR, -1, 0, true))
        assertEquals(TextStart.Rejected(TextRejection.INVALID_TIME), replay.start(TextKind.OCR, 2, 1, true))
        val r = begin(capture = Long.MAX_VALUE - 1, now = Long.MAX_VALUE - 1)
        assertEquals(TextReply.Discarded(TextDiscard.CLOCK_ERROR), replay.complete(r, 0, "backwards"))
        val s = begin(capture = Long.MAX_VALUE - 1, now = Long.MAX_VALUE)
        assertEquals(TextReply.Captured(UntrustedText("finite")), replay.complete(s, Long.MAX_VALUE, "finite"))
    }
}
