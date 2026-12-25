package org.floodlight.replay.commands

import java.io.File
import org.floodlight.replay.SyntheticPipeline
import org.junit.Assert.*
import org.junit.Test

class FixtureCommandsTest {
    @Test fun safeSubsetMatchesDesktopGeneratedFixture() {
        val fixture = File(System.getProperty("fixtureDir"), "commands-parity.txt")
        for (line in fixture.readLines().filter { it.isNotBlank() && !it.startsWith("#") }) {
            val fields = line.split("|", limit = 2)
            val result = FixtureCommands.parse(fields[0], FixtureTextSource.GENERATED)
            if (fields[1] == "unknown") assertEquals(line, ParseStatus.UNKNOWN, result.status)
            else {
                assertEquals(line, ParseStatus.MATCHED, result.status)
                assertEquals(line, fields[1], result.intent!!.name.lowercase())
            }
        }
    }
    @Test fun typedAndGeneratedNormalizationAreDeterministic() {
        val a = FixtureCommands.parse("  CÁNCEL\t  SPEECH!?  ", FixtureTextSource.TYPED)
        val b = FixtureCommands.parse("  CÁNCEL\t  SPEECH!?  ", FixtureTextSource.GENERATED)
        assertEquals(a, b); assertEquals("cancel speech", a.normalized); assertEquals(FixtureIntent.CANCEL, a.intent)
        val readOnly = FixtureCommands.parse("PLEASE\n  STATUS PLEASE!", FixtureTextSource.TYPED)
        assertEquals(FixtureIntent.STATUS, readOnly.intent); assertEquals("please status please", readOnly.normalized)
        assertEquals(ParseStatus.UNKNOWN, FixtureCommands.parse("please cancel", FixtureTextSource.TYPED).status)
    }
    @Test fun multipleSupportedCommandsAreAmbiguousAndNeverChooseOne() {
        for (text in listOf("status and help", "cancel; system status", "repeat then cancel", "help, status, cancel")) {
            val result = FixtureCommands.parse(text, FixtureTextSource.TYPED)
            assertEquals(text, ParseStatus.AMBIGUOUS, result.status); assertNull(result.intent)
        }
        assertEquals(ParseStatus.UNKNOWN, FixtureCommands.parse("status and status", FixtureTextSource.TYPED).status)
        assertEquals(ParseStatus.UNKNOWN, FixtureCommands.parse("status and something", FixtureTextSource.TYPED).status)
    }
    @Test fun malformedControlsInvisibleCharactersAndLengthAreRejected() {
        for (text in listOf(null, "", "  .!? ", "status\u0000", "sta\u202Etus", "\uD800", "x".repeat(161))) {
            val result = FixtureCommands.parse(text, FixtureTextSource.TYPED)
            assertEquals(ParseStatus.MALFORMED, result.status); assertNull(result.normalized); assertNull(result.intent)
        }
        assertEquals(ParseStatus.UNKNOWN, FixtureCommands.parse("x".repeat(160), FixtureTextSource.TYPED).status)
    }
    @Test fun unsupportedCommandsNeverBecomeActions() {
        for (text in listOf("emergency", "confirm", "quit", "listen", "read text", "who is here", "navigate to park", "forget person", "remember this person as a")) {
            val result = FixtureCommands.parse(text, FixtureTextSource.TYPED)
            assertEquals(text, ParseStatus.UNKNOWN, result.status); assertNull(result.intent)
        }
    }
    @Test fun keyboardControlsProduceOnlyFixtureIntents() {
        val mapping = mapOf(KeyboardControl.STATUS to FixtureIntent.STATUS, KeyboardControl.HELP to FixtureIntent.HELP,
            KeyboardControl.REPEAT to FixtureIntent.REPEAT, KeyboardControl.CANCEL to FixtureIntent.CANCEL)
        for ((control, intent) in mapping) {
            val result = FixtureCommands.keyboard(control)
            assertEquals(ParseStatus.MATCHED, result.status); assertEquals(intent, result.intent); assertNull(result.normalized)
        }
    }
    @Test fun parsingDoesNotInteractWithSimulatedNoticeQueue() {
        val pipeline = SyntheticPipeline()
        assertEquals(FixtureIntent.STATUS, FixtureCommands.parse("status", FixtureTextSource.TYPED).intent)
        assertEquals(FixtureIntent.CANCEL, FixtureCommands.keyboard(KeyboardControl.CANCEL).intent)
        assertNull(pipeline.pop(0))
    }
}
