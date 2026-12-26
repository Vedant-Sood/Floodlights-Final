package org.floodlight.replay.voice

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import org.junit.Assert.*
import org.junit.Test

/** Generated sound and typed words. Real voices need people. */
class VoiceTest {
    @Test fun featuresMatchDesktop() {
        val pcm = FloatArray(8000) { val t = it / 16000.0; (0.5 * t * sin(2 * PI * (200 * t + 3000 * t * t))).toFloat() }
        val mel = Whisper.logMel(pcm)
        val rows = checkNotNull(javaClass.getResource("/voice/desktop-features.csv")).readText().lines().filter { it.isNotBlank() && !it.startsWith("#") }
        assertEquals(10, rows.size)
        for (row in rows) {
            val (frame, values) = row.split("|")
            values.split(",").forEachIndexed { band, value -> assertEquals("frame $frame band $band", value.toFloat(), mel[band * Whisper.FRAMES + frame.toInt()], 0.01f) }
        }
    }
    @Test fun decodesPiecesUntilTheEnd() {
        val words = Whisper.vocabulary(listOf("\u0120Find" to 5, "\u0120a" to 6, "\u0120cup" to 7))
        fun next(vararg order: Int): (LongArray) -> FloatArray = { tokens -> FloatArray(51864).also { it[order[tokens.size - 2]] = 1f } }
        assertEquals("Find a cup", Whisper.words(words, next(5, 6, 7, 50256)))
        assertEquals("no speech", "", Whisper.words(words, next(50361)))
        assertEquals("never ends", "", Whisper.words(words, next(*IntArray(24) { 5 })))
    }
    @Test fun noticesTheEndOfSpeech() {
        fun run(seconds: Double, level: (Double) -> Double): Pair<Utterance.State, Double> {
            val u = Utterance(); var state = Utterance.State.WAITING; var t = 0
            while (t < seconds * 16000 && state != Utterance.State.DONE && state != Utterance.State.SILENT) {
                state = u.add(ShortArray(800) { val s = (t + it) / 16000.0; (32767 * level(s) * sin(2 * PI * 300 * s)).toInt().toShort() }, 800); t += 800
            }
            return state to t / 16000.0
        }
        val (state, end) = run(6.0) { if (it in 1.0..2.0) 0.2 else 0.002 }
        assertEquals(Utterance.State.DONE, state); assertEquals(2.8, end, 0.25)
        assertEquals("speaks at once", Utterance.State.DONE, run(6.0) { if (it < 1.0) 0.2 else 0.002 }.first)
        assertEquals("noisy street", Utterance.State.DONE, run(6.0) { if (it in 1.0..2.0) 0.4 else 0.05 }.first)
        val quiet = run(6.0) { 0.002 }; assertEquals(Utterance.State.SILENT, quiet.first); assertEquals(4.5, quiet.second, 0.2)
    }

    private val spoken = Spoken(listOf("chair", "cup", "cell phone", "dining table", "book", "bottle", "toilet", "laptop", "couch"), listOf("bathroom", "hallway", "living room", "stairs"))
    @Test fun understandsCommonWordings() {
        fun check(words: String, action: Action, text: String = "") = assertEquals(words, Command(action, text), spoken.parse(words))
        check("Read text.", Action.READ); check("Please read this!", Action.READ); check("What colour is this?", Action.COLOR)
        check("Find my cup.", Action.FIND, "cup"); check("Where is my phone?", Action.FIND, "cell phone"); check("Find My Lap Top", Action.FIND, "laptop")
        check("Find a cheer.", Action.FIND, "chair"); check("Look for the restroom", Action.FIND, "bathroom"); check("Find the corridor", Action.FIND, "hallway")
        check("Find the living room.", Action.FIND, "living room"); check("Find the toilet", Action.FIND, "toilet")
        check("Where is the door?", Action.CANNOT_FIND, "door"); check("Find my keys", Action.CANNOT_FIND, "keys")
        check("What room is this?", Action.ROOM); check("Save that again.", Action.AGAIN); check("Start 10 pieces.", Action.TEN_PACES)
        check("7.2 meters.", Action.DISTANCE, "7.2 meters"); check("Take me to the city library", Action.GO_TO, "city library"); check("Open Settings.", Action.OPEN, "Settings")
    }
    @Test fun oppositesAreNeverMixedUp() {
        assertEquals(Action.START_ASSIST, spoken.parse("Start assist").action); assertEquals(Action.STOP_ASSIST, spoken.parse("Stop assist").action)
        assertEquals(Action.SPEECH_OFF, spoken.parse("Turn off spoken alerts").action)
        for (words in listOf("turn of spoken alerts", "star guidance", "is it safe to cross", "", "...", "thank you")) assertEquals(words, Action.UNKNOWN, spoken.parse(words).action)
    }
    @Test fun riskyCommandsNeedBothRecognizers() {
        fun sure(first: String, second: String?) = Spoken.sure(spoken.parse(first), spoken.parseList(second))
        assertTrue(sure("Stop guidance.", "stop guidance"))
        for (other in listOf("start guidance", "", "[unk]", null)) assertFalse("$other", sure("Stop guidance.", other))
        assertFalse(sure("Start assist", "stop assist")); assertFalse(sure("Turn off spoken alerts", "turn on spoken alerts"))
        assertTrue("stopping speech is always quick", sure("Stop.", "start"))
        assertTrue(sure("Find my cup", "find my cup")); assertTrue(sure("Find my cup", "")); assertTrue(sure("Find my cup", null))
        assertFalse("they heard different things", sure("Find my book", "find a bottle"))
        assertFalse("a name that only sounds alike", sure("Find my botle.", "[unk]")); assertFalse(sure("Find my botle.", null))
        assertTrue(sure("Find my bottles.", "")); assertTrue("both heard it", sure("Find my botle.", "find my bottle"))
        assertTrue("place names are not on the list", sure("Take me to the library", "find the bathroom"))
        assertFalse(sure("Yes.", "no")); assertTrue(sure("Yes.", "yes"))
        assertEquals("stop guidance", Spoken.wording(spoken.parse("stop route"))); assertEquals("find the cup", Spoken.wording(spoken.parse("Find my cup")))
        val phrases = spoken.phrases()
        assertEquals(phrases.size, phrases.distinct().size)
        for (phrase in listOf("yes", "no", "stop guidance", "find my phone", "where is the bathroom", "[unk]")) assertTrue(phrase, phrase in phrases)
        assertFalse("a cut-off name is not a place", spoken.parseList("take me to the")!!.action == Action.FIND)
    }
    @Test fun aCommandOnlyTheListHeardIsAskedAbout() {
        fun rescued(first: String, second: String?) = Spoken.rescued(spoken.parse(first), spoken.parseList(second))
        assertEquals(Command(Action.FIND, "hallway"), rescued("Find the whole way.", "find a hallway"))
        assertEquals(Command(Action.START_GUIDANCE), rescued("Star guy dance.", "start guidance"))
        for (other in listOf("yes", "no", "stop", "", "[unk]", "find a [unk]", null)) assertNull("$other", rescued("Whatever.", other))
        assertNull("the first recognizer understood", rescued("Find my cup.", "find a bottle"))
    }
    @Test fun unpackedNamesStayInside() {
        fun zip(name: String) = java.io.ByteArrayOutputStream().also { out -> java.util.zip.ZipOutputStream(out).use { it.putNextEntry(java.util.zip.ZipEntry(name)); it.write(7) } }.toByteArray()
        val into = java.nio.file.Files.createTempDirectory("voice").toFile()
        try {
            Ears.unpack(zip("top/am/final.mdl"), into); assertEquals(7, java.io.File(into, "am/final.mdl").readBytes().single().toInt())
            assertThrows(IllegalArgumentException::class.java) { Ears.unpack(zip("top/../../outside"), into) }
        } finally { into.deleteRecursively() }
    }
    @Test fun vocabularyKeepsBytes() {
        val words = Whisper.vocabulary(listOf("\u00c3\u00a9" to 0, "\u010a" to 1))
        assertEquals("\u00e9", String(words[0]!!, Charsets.UTF_8)); assertEquals("\n", String(words[1]!!)); assertTrue(abs(Spoken.likeness("abc", "abd") - 2.0 / 3) < 1e-9)
    }
}
