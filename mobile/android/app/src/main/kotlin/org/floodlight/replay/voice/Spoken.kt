package org.floodlight.replay.voice

import kotlin.math.max
import org.floodlight.replay.pace.Pace

enum class Action {
    READ, DESCRIBE, ROOM, FIND, CANNOT_FIND, COLOR, LIGHT, AGAIN, STOP, HELP, STATUS, START_ASSIST, STOP_ASSIST, SPEECH_ON, SPEECH_OFF,
    GO_TO, START_GUIDANCE, STOP_GUIDANCE, NEXT, PACE, TEN_PACES, DISTANCE, OPEN, YES, NO, UNKNOWN,
}
/** [guessed] when the name only sounded like something the app knows. It does not count in comparisons. */
data class Command(val action: Action, val text: String = "") {
    var guessed = false
        private set
    fun asGuess() = Command(action, text).also { it.guessed = true }
}

/** Turns heard words into one of a fixed set of commands. Anything else is unknown, never guessed at. */
class Spoken(private val objects: List<String>, private val rooms: List<String>) {
    fun parse(heard: String): Command {
        Pace.meters(heard.trim().trimEnd('.', '!', '?'))?.let { if (heard.any(Char::isLetter)) return Command(Action.DISTANCE, heard.trim().trimEnd('.', '!', '?')) }
        val said = heard.lowercase().replace("'", "").replace("’", "").replace("colour", "color").replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()
            .removePrefix("floodlight ").removePrefix("please ").removePrefix("can you ").removePrefix("could you ").removeSuffix(" please")
        if (said.isEmpty()) return Command(Action.UNKNOWN)
        PHRASES[said]?.let { return it }
        // Names are kept as they were heard.
        Regex("^(?:take me|navigate|directions|guide me|route|go) to (?:the )?(.+)$").matchEntire(said)?.let { return Command(Action.GO_TO, it.groupValues[1]) }
        Regex("^(?:find|look for|search for|locate|where is|where are|wheres|show me)(?: me)?(?: (?:my|the|a|an|some))? (.+)$").matchEntire(said)?.let { match ->
            val name = match.groupValues[1].removeSuffix(" room").let { if (it == "living" || it == "dining") "$it room" else it }
            known(name)?.let { return Command(Action.FIND, it) }
            return thing(name)?.let { Command(Action.FIND, it).asGuess() } ?: Command(Action.CANNOT_FIND, name)
        }
        val near = PHRASES.keys.filter { PHRASES.getValue(it).action !in EXACT }.map { it to likeness(it, said) }.maxByOrNull { it.second }
        return if (near != null && near.second >= 0.8) PHRASES.getValue(near.first) else Command(Action.UNKNOWN, heard.trim())
    }

    /** The detector label or room that a word means, allowing for small mishearings. */
    fun thing(name: String): String? {
        val all = objects + rooms
        return known(name) ?: (all + SAME.keys).map { it to likeness(it, name) }.maxByOrNull { it.second }
            ?.takeIf { it.second >= 0.6 && name.length >= 4 && it.first.first() == name.first() }?.let { SAME[it.first] ?: it.first }?.takeIf { it in all }
    }

    /** The label or room for a word heard exactly. */
    private fun known(name: String): String? {
        val all = objects + rooms
        SAME[name]?.let { if (it in all) return it }
        return listOf(name, name.removeSuffix("s"), name.removeSuffix("es"), name.replace(" ", "")).firstOrNull { it in all }
    }

    /** Everything the list recognizer may hear. "[unk]" stands for any other words. */
    fun phrases(): List<String> = PHRASES.keys.toList() + (objects + rooms + SAME.keys).distinct().flatMap { thing ->
        listOf("find the", "find my", "find a", "find", "where is the", "where is my").map { "$it $thing" }
    } + "take me to the" + "[unk]"

    /** The list recognizer's words as a command, or null when it was not available. */
    fun parseList(heard: String?): Command? = when { heard == null -> null; "[unk]" in heard -> Command(Action.UNKNOWN); else -> parse(heard) }

    companion object {
        /** Starting or stopping these by mistake could hurt someone, so both recognizers must agree. */
        private val RISKY = setOf(Action.START_ASSIST, Action.STOP_ASSIST, Action.SPEECH_ON, Action.SPEECH_OFF, Action.START_GUIDANCE, Action.STOP_GUIDANCE)

        /** False when the person should be asked first. Place names are not on the list, and going there needs its own start. */
        fun sure(first: Command, second: Command?): Boolean = when (first.action) {
            in RISKY -> first == second
            Action.UNKNOWN, Action.CANNOT_FIND, Action.GO_TO, Action.DISTANCE, Action.STOP, Action.NO -> true
            Action.YES -> second == null || second.action != Action.NO
            Action.FIND -> second == first || !first.guessed && (second == null || second.action == Action.UNKNOWN || second.action == Action.CANNOT_FIND)
            else -> second == null || second == first || second.action == Action.UNKNOWN || second.action == Action.CANNOT_FIND
        }
        /** A command to ask about when only the list recognizer heard one. It never runs without a yes. */
        fun rescued(first: Command, second: Command?): Command? = second?.takeIf {
            (first.action == Action.UNKNOWN || first.action == Action.CANNOT_FIND) &&
                it.action !in setOf(Action.UNKNOWN, Action.CANNOT_FIND, Action.YES, Action.NO, Action.STOP, Action.DISTANCE, Action.GO_TO)
        }
        /** How to say a command, for a question. */
        fun wording(command: Command): String = when (command.action) {
            Action.FIND -> "find the ${command.text}"
            Action.START_ASSIST -> "start assist"
            else -> PHRASES.entries.firstOrNull { it.value == command }?.key ?: command.text
        }
        const val HELP = "You can say: read text. Describe. Find my cup, or find the bathroom. What room is this. What color is this. How bright is it. " +
            "Start, or stop assist. Take me to, and a place name. Start guidance, or stop guidance. Measure my pace. Say that again. Or stop."
        /** Opposites sound alike, so these need an exact match. */
        private val EXACT = setOf(Action.START_ASSIST, Action.STOP_ASSIST, Action.SPEECH_ON, Action.SPEECH_OFF, Action.START_GUIDANCE, Action.STOP_GUIDANCE, Action.STOP, Action.YES, Action.NO)
        private val PHRASES: Map<String, Command> = mapOf(
            Command(Action.READ) to "read|read this|read it|read text|read the text|read that|read aloud|what does this say|what does it say",
            Command(Action.DESCRIBE) to "describe|describe this|describe the scene|describe what is around me|what is around me|whats around me|look around|" +
                "what is ahead|whats ahead|what is in front of me|whats in front of me|what do you see",
            Command(Action.ROOM) to "what room is this|which room is this|what room am i in|which room am i in|what place is this|where am i",
            Command(Action.COLOR) to "what color is this|what color is it|color|what color",
            Command(Action.LIGHT) to "how bright is it|how bright is it here|is it dark|is the light on|is it light|light level|how light is it",
            Command(Action.AGAIN) to "say that again|repeat|repeat that|again|what did you say",
            Command(Action.STOP) to "stop|stop speaking|stop talking|stop reading|stop finding|stop looking|cancel|quiet|never mind|be quiet",
            Command(Action.HELP) to "help|help me|what can i say|commands|what can you do|list commands",
            Command(Action.STATUS) to "status|is it on|are you on|are you watching",
            Command(Action.START_ASSIST) to "start|start assist|start assistance|start watching|assist on|turn on assist|begin",
            Command(Action.STOP_ASSIST) to "stop assist|stop assistance|stop watching|assist off|turn off assist",
            Command(Action.SPEECH_ON) to "turn on spoken alerts|turn on speech|speak alerts|spoken alerts on|turn spoken alerts on",
            Command(Action.SPEECH_OFF) to "turn off spoken alerts|turn off speech|stop speaking alerts|spoken alerts off|turn spoken alerts off",
            Command(Action.START_GUIDANCE) to "start guidance|start route|start the route|start walking|guide me|start navigation",
            Command(Action.STOP_GUIDANCE) to "stop guidance|stop route|stop the route|stop navigation|end route",
            Command(Action.NEXT) to "next|next turn|whats next|what is next|where do i go|which way",
            Command(Action.PACE) to "measure my pace|measure my paces|measure pace|calibrate|calibrate my pace|open pace",
            Command(Action.TEN_PACES) to "start ten paces|start 10 paces|count my paces|count ten paces|count 10 paces|ten paces|10 paces",
            Command(Action.YES) to "yes|yeah|yep|yes please|correct|that is right",
            Command(Action.NO) to "no|nope|no thanks|wrong|that is wrong",
            Command(Action.OPEN, "Assist") to "open assist|go home|home|open home",
            Command(Action.OPEN, "Tools") to "open tools|tools",
            Command(Action.OPEN, "Route") to "open route|route|open routes|open map",
            Command(Action.OPEN, "Settings") to "open settings|settings",
        ).flatMap { (command, phrases) -> phrases.split("|").map { it to command } }.toMap()
        private val SAME = mapOf(
            "phone" to "cell phone", "mobile" to "cell phone", "mobile phone" to "cell phone", "sofa" to "couch", "television" to "tv", "table" to "dining table",
            "desk" to "dining table", "mug" to "cup", "glass" to "cup", "fridge" to "refrigerator", "bag" to "backpack", "rucksack" to "backpack", "purse" to "handbag",
            "plant" to "potted plant", "computer" to "laptop", "seat" to "chair", "somebody" to "person", "someone" to "person", "people" to "person", "bike" to "bicycle",
            "remote control" to "remote", "toilets" to "bathroom", "restroom" to "bathroom", "washroom" to "bathroom", "bath" to "bathroom", "loo" to "bathroom",
            "corridor" to "hallway", "hall" to "hallway", "lounge" to "living room", "staircase" to "stairs", "stairway" to "stairs", "steps" to "stairs", "lift" to "elevator",
            "store" to "shop", "supermarket" to "shop", "cafe" to "restaurant", "study" to "office", "reception" to "lobby", "stove" to "oven", "cooker" to "oven",
        )

        /** 1 for equal words, lower for each changed letter. */
        fun likeness(a: String, b: String): Double {
            var row = IntArray(b.length + 1) { it }
            for (i in 1..a.length) {
                val next = IntArray(b.length + 1); next[0] = i
                for (j in 1..b.length) next[j] = minOf(row[j] + 1, next[j - 1] + 1, row[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
                row = next
            }
            return 1 - row[b.length].toDouble() / max(1, max(a.length, b.length))
        }
    }
}
