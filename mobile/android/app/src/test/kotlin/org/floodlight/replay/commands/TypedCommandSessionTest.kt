package org.floodlight.replay.commands

import org.junit.Assert.*
import org.junit.Test

class TypedCommandSessionTest {
    private var cancels = 0
    private var playing = false
    private val session = TypedCommandSession({ "Camera: not started." }, { cancels++; playing.also { playing = false } })

    @Test fun statusReportsStateAndNeverImpliesDetection() =
        assertEquals("Camera: not started. Live hazard detection is unavailable.", session.reply("Status?"))

    @Test fun repeatReturnsTheLastReplyWithoutNesting() {
        assertEquals("Nothing to repeat.", session.reply("repeat"))
        val help = session.reply("help")
        assertEquals("Repeating. $help", session.reply("again"))
        assertEquals("Repeating. $help", session.reply("say that again"))
    }

    @Test fun cancelReportsWhetherASoundWasPlaying() {
        assertEquals("No sound was playing.", session.reply("cancel"))
        playing = true
        assertEquals("Sound stopped.", session.reply("stop talking"))
        assertEquals(2, cancels)
    }

    @Test fun rejectedTextIsNotEchoedOrActedOn() {
        for (text in listOf(null, "", "is it safe to cross", "status and cancel", "a".repeat(500))) {
            val answer = session.reply(text)
            assertFalse(answer, answer.contains("cross") || answer.contains("aaa"))
        }
        assertEquals(0, cancels)
    }
}
