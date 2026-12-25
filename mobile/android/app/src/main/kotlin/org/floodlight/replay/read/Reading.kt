package org.floodlight.replay.read

import android.content.Context
import java.io.FileNotFoundException
import org.floodlight.replay.artifact.ArtifactRegistry
import org.floodlight.replay.artifact.OfflineArtifactSource
import org.floodlight.replay.capture.Pixels
import org.floodlight.replay.live.OrtModels

object Reading {
    /** Slow; not for the main thread. The two models are open only during this call. */
    @JvmStatic fun recognize(context: Context, image: Pixels): String {
        val registry = context.assets.open("reading-artifacts.csv").bufferedReader().use(ArtifactRegistry::parse)
        val source = OfflineArtifactSource { identity -> try { context.assets.open("models/${identity.id}.onnx") } catch (_: FileNotFoundException) { null } }
        val characters = context.assets.open("text-characters.txt").bufferedReader().use { it.readLines() }
        OrtModels.open(registry, source, "text-find", 2).use { finder ->
            OrtModels.open(registry, source, "text-read", 2).use { reader -> return TextReader(finder, reader, characters).read(image) }
        }
    }
}
