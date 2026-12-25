package org.floodlight.replay.commands

/**
 * Text replies to typed commands. It can read the displayed state and stop a practice sound;
 * it cannot start a sensor, change a permission, give route advice or keep what was typed.
 */
class TypedCommandSession @JvmOverloads constructor(
    private val status: () -> String, private val cancelSound: () -> Boolean,
    private val live: () -> String = { "Live hazard detection is unavailable." },
) {
    private var last: String? = null

    fun reply(text: String?): String {
        val result = FixtureCommands.parse(text, FixtureTextSource.TYPED)
        val answer = when (result.status) {
            ParseStatus.MALFORMED -> "Nothing readable was typed. Type help for commands."
            ParseStatus.UNKNOWN -> "Command not recognized. Type help for commands."
            ParseStatus.AMBIGUOUS -> "More than one command found. Type one at a time."
            ParseStatus.MATCHED -> when (result.intent!!) {
                FixtureIntent.STATUS -> status() + " " + live()
                FixtureIntent.HELP -> "Type status, repeat, cancel or more help."
                FixtureIntent.MORE_HELP -> "Status reads the sensor checks. Repeat gives the last reply again. " +
                    "Cancel stops a sound. Commands never start the camera or microphone, " +
                    "and never say that a path or crossing is safe."
                FixtureIntent.REPEAT -> return last?.let { "Repeating. $it" } ?: "Nothing to repeat."
                FixtureIntent.CANCEL -> if (cancelSound()) "Sound stopped." else "No sound was playing."
            }
        }
        last = answer
        return answer
    }
}
