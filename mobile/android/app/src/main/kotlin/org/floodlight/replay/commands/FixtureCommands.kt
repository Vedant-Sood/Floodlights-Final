package org.floodlight.replay.commands

import java.text.Normalizer
import java.util.Locale

/** Provenance is a caller assertion, not an authentication or OCR security boundary. */
enum class FixtureTextSource { TYPED, GENERATED }
enum class FixtureIntent { STATUS, HELP, MORE_HELP, REPEAT, CANCEL }
enum class ParseStatus { MATCHED, UNKNOWN, AMBIGUOUS, MALFORMED }
data class CommandResult(val status: ParseStatus, val normalized: String? = null, val intent: FixtureIntent? = null)
enum class KeyboardControl { STATUS, HELP, REPEAT, CANCEL }

/** Closed replay-only grammar. Returns descriptions only; never executes commands. */
object FixtureCommands {
    private const val MAX_LENGTH = 160
    private val phrases: Map<String, FixtureIntent> = buildMap {
        fun add(intent: FixtureIntent, vararg text: String) { text.forEach { put(it, intent) } }
        add(FixtureIntent.STATUS, "status", "system status", "health", "check status", "how are my sensors")
        add(FixtureIntent.HELP, "help", "help me", "commands", "what can i say", "list commands")
        add(FixtureIntent.MORE_HELP, "more help", "all commands", "more commands")
        add(FixtureIntent.REPEAT, "repeat", "say that again", "repeat that", "again", "repeat last message")
        add(FixtureIntent.CANCEL, "cancel", "cancel speech", "stop talking", "stop speaking", "never mind", "cancel that")
    }
    private val politeReadOnly = setOf(FixtureIntent.STATUS, FixtureIntent.HELP, FixtureIntent.REPEAT)
    private val separators = Regex("\\s+(?:and|then)\\s+|[;,]")
    private fun spacing(code: Int) = Character.isWhitespace(code) || Character.isSpaceChar(code)

    private fun normalize(input: String?): String? {
        if (input == null || input.length > MAX_LENGTH) return null
        var offset = 0
        while (offset < input.length) {
            val cp = Character.codePointAt(input, offset)
            val type = Character.getType(cp)
            if ((Character.isISOControl(cp) && cp != 9 && cp != 10 && cp != 13) ||
                type == Character.FORMAT.toInt() || type == Character.SURROGATE.toInt()) return null
            offset += Character.charCount(cp)
        }
        val decomposed = Normalizer.normalize(input.lowercase(Locale.ROOT), Normalizer.Form.NFKD)
        if (decomposed.length > MAX_LENGTH * 4) return null
        val out = StringBuilder(); var pendingSpace = false; offset = 0
        while (offset < decomposed.length) {
            val cp = Character.codePointAt(decomposed, offset); offset += Character.charCount(cp)
            val type = Character.getType(cp)
            if (type == Character.NON_SPACING_MARK.toInt() || type == Character.COMBINING_SPACING_MARK.toInt() ||
                type == Character.ENCLOSING_MARK.toInt()) continue
            if (cp == '\''.code || cp == 0x2019) continue
            if (spacing(cp)) { if (out.isNotEmpty()) pendingSpace = true; continue }
            if (pendingSpace) { out.append(' '); pendingSpace = false }
            out.appendCodePoint(cp)
            if (out.length > MAX_LENGTH) return null
        }
        val result = out.toString().trim { it == ' ' || it == '.' || it == '!' || it == '?' }
        return result.takeIf { it.isNotEmpty() }
    }
    private fun exact(text: String): FixtureIntent? {
        phrases[text]?.let { return it }
        val unwrapped = text.removePrefix("please ").removeSuffix(" please")
        return phrases[unwrapped]?.takeIf { it in politeReadOnly }
    }
    fun parse(text: String?, source: FixtureTextSource): CommandResult {
        // Only typed/generated entry points exist; this does not verify caller provenance.
        @Suppress("UNUSED_VARIABLE") val callerAssertion = source
        val normalized = normalize(text) ?: return CommandResult(ParseStatus.MALFORMED)
        exact(normalized)?.let { return CommandResult(ParseStatus.MATCHED, normalized, it) }
        val parts = separators.split(normalized).map { it.trim() }.filter { it.isNotEmpty() }
        val recognized = parts.mapNotNull(::exact).toSet()
        if (parts.size > 1 && recognized.size > 1) return CommandResult(ParseStatus.AMBIGUOUS, normalized)
        return CommandResult(ParseStatus.UNKNOWN, normalized)
    }
    /** Explicit keyboard controls produce fixture intents only and never open a microphone. */
    fun keyboard(control: KeyboardControl): CommandResult = CommandResult(ParseStatus.MATCHED, intent = when (control) {
        KeyboardControl.STATUS -> FixtureIntent.STATUS
        KeyboardControl.HELP -> FixtureIntent.HELP
        KeyboardControl.REPEAT -> FixtureIntent.REPEAT
        KeyboardControl.CANCEL -> FixtureIntent.CANCEL
    })
}
