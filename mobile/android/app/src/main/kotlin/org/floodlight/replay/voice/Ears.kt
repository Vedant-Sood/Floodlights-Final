package org.floodlight.replay.voice

import android.content.Context
import java.io.File
import java.io.FileNotFoundException
import java.util.concurrent.FutureTask
import java.util.zip.ZipInputStream
import org.floodlight.replay.artifact.ArtifactRegistry
import org.floodlight.replay.artifact.OfflineArtifactSource
import org.floodlight.replay.live.ModelsUnavailable
import org.floodlight.replay.live.OrtModels
import org.json.JSONArray
import org.json.JSONObject
import org.vosk.LibVosk
import org.vosk.LogLevel
import org.vosk.Model
import org.vosk.Recognizer

/** What each recognizer heard. [second] is null when the second one is not available. */
class Heard(val first: String, val second: String?)

/**
 * Two different recognizers for one command: Whisper may hear any words, Vosk only [phrases].
 * They tend to make different mistakes. Slow to open; not for the main thread.
 */
class Ears(context: Context, phrases: List<String>) : AutoCloseable {
    private val vocabulary: Array<ByteArray?>
    private val whisper: OrtModels.Speech
    private val list: ListEar?

    init {
        val registry = context.assets.open("voice-artifacts.csv").bufferedReader().use(ArtifactRegistry::parse)
        val source = OfflineArtifactSource { identity ->
            val end = when (identity.id) { "voice-vocab" -> "json"; "voice-list" -> "zip"; else -> "onnx" }
            try { context.assets.open("models/${identity.id}.$end") } catch (_: FileNotFoundException) { null }
        }
        val names = JSONObject(OrtModels.bytes(registry, source, "voice-vocab").toString(Charsets.UTF_8))
        vocabulary = Whisper.vocabulary(names.keys().asSequence().map { it to names.getInt(it) }.asIterable())
        whisper = OrtModels.Speech(registry, source)
        // Without it, risky commands need a spoken yes.
        list = try { ListEar(folder(context, registry, source), phrases)
        } catch (_: Exception) { null } catch (_: LinkageError) { null } catch (_: OutOfMemoryError) { null }
    }

    fun hear(pcm: FloatArray): Heard {
        val other = list?.let { ear -> FutureTask { ear.hear(pcm) }.also { Thread(it, "floodlight-voice-list").start() } }
        val first = try { whisper.decode(Whisper.logMel(pcm)) { next -> Whisper.words(vocabulary, next) } }
            catch (failure: Throwable) { try { other?.get() } catch (_: Exception) { }; throw failure }
        return Heard(first, try { other?.get() } catch (_: Exception) { null })
    }
    override fun close() { whisper.close(); list?.close() }

    /** Vosk reads its model from files, so the checked archive is unpacked once into the app's private storage. */
    private fun folder(context: Context, registry: ArtifactRegistry, source: OfflineArtifactSource): File {
        val home = File(context.noBackupFilesDir, "voice-list-$VERSION")
        if (home.isDirectory) return home
        val bytes = OrtModels.bytes(registry, source, "voice-list")
        val part = File(context.noBackupFilesDir, "voice-list.part").apply { deleteRecursively() }
        unpack(bytes, part)
        if (!part.renameTo(home)) throw ModelsUnavailable("The voice list could not be unpacked.")
        return home
    }

    private class ListEar(folder: File, phrases: List<String>) : AutoCloseable {
        private val model: Model
        private val allowed = JSONArray(phrases).toString()
        init { LibVosk.setLogLevel(LogLevel.WARNINGS); model = Model(folder.path) }
        fun hear(pcm: FloatArray): String {
            // A little silence at the end lets it finish the last word.
            val sound = ShortArray(pcm.size + 4800) { if (it < pcm.size) (pcm[it] * 32767).toInt().coerceIn(-32768, 32767).toShort() else 0 }
            val words = StringBuilder()
            try {
                Recognizer(model, Whisper.RATE.toFloat(), allowed).use { recognizer ->
                    for (start in sound.indices step 4000) {
                        val piece = sound.copyOfRange(start, minOf(start + 4000, sound.size))
                        if (recognizer.acceptWaveForm(piece, piece.size)) words.append(text(recognizer.result)).append(' ')
                    }
                    words.append(text(recognizer.finalResult))
                }
            } finally { sound.fill(0) }
            return words.toString().trim()
        }
        private fun text(json: String) = JSONObject(json).optString("text")
        override fun close() = model.close()
    }

    companion object {
        private const val VERSION = "20663dca"

        /** Drops the archive's top folder. Names may not leave [into]. */
        fun unpack(bytes: ByteArray, into: File) {
            val root = into.canonicalFile
            ZipInputStream(bytes.inputStream()).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    val name = entry.name.substringAfter('/')
                    if (entry.isDirectory || name.isEmpty()) continue
                    val file = File(root, name).canonicalFile
                    require(file.path.startsWith(root.path + File.separator)) { "Unexpected file name." }
                    file.parentFile!!.mkdirs()
                    file.outputStream().use { zip.copyTo(it) }
                }
            }
        }
    }
}
