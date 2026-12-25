package org.floodlight.replay.live

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.nio.FloatBuffer
import org.floodlight.replay.artifact.ArtifactCheck
import org.floodlight.replay.artifact.ArtifactRegistry
import org.floodlight.replay.artifact.OfflineArtifactSource
import org.floodlight.replay.artifact.OfflineArtifactVerifier

class ModelOutput(val shape: LongArray, val data: FloatArray)

/** One float32 input and the first float32 output. */
interface LiveModel : AutoCloseable {
    fun run(shape: LongArray, input: FloatArray): ModelOutput
}

class LiveModelSet(val detector: LiveModel, val depth: LiveModel, val audio: LiveModel) : AutoCloseable {
    override fun close() { detector.close(); depth.close(); audio.close() }
}

class ModelsUnavailable(message: String) : Exception(message)

/** CPU sessions over digest-verified bytes. Weights are packaged locally and never downloaded. */
object OrtModels {
    /** Processor threads per model, as measured on a two-big-core phone (docs/PERFORMANCE.md). */
    data class Threads(val detector: Int = 1, val depth: Int = 1, val audio: Int = 1, val spin: Boolean = false,
                       val xnnpack: Int = 1)

    fun load(registry: ArtifactRegistry, source: OfflineArtifactSource, use: Threads = Threads()): LiveModelSet {
        val verifier = OfflineArtifactVerifier(registry)
        val opened = mutableListOf<LiveModel>()
        try {
            for ((id, threads) in listOf("detector" to use.detector, "depth" to use.depth, "audio" to use.audio)) {
                val bytes = when (val check = verifier.verify(id, source)) {
                    is ArtifactCheck.Verified -> check.artifact.openStream().use { it.readBytes() }
                    ArtifactCheck.Missing -> throw ModelsUnavailable("The $id model is not in this build.")
                    else -> throw ModelsUnavailable("The $id model failed its identity check.")
                }
                opened.add(Session(bytes, threads, use.spin, if (id == "detector") use.xnnpack else 0))
            }
        } catch (failure: Throwable) {
            opened.forEach { it.close() }
            throw failure
        }
        return LiveModelSet(opened[0], opened[1], opened[2])
    }

    /** One verified model for a tool. */
    fun open(registry: ArtifactRegistry, source: OfflineArtifactSource, id: String, threads: Int): LiveModel =
        when (val check = OfflineArtifactVerifier(registry).verify(id, source)) {
            is ArtifactCheck.Verified -> Session(check.artifact.openStream().use { it.readBytes() }, threads, false, 0)
            ArtifactCheck.Missing -> throw ModelsUnavailable("The $id model is not in this build.")
            else -> throw ModelsUnavailable("The $id model failed its identity check.")
        }

    private class Session(bytes: ByteArray, threads: Int, spin: Boolean, xnnpack: Int) : LiveModel {
        private val environment = OrtEnvironment.getEnvironment().apply { setTelemetry(false) }
        private val session: OrtSession = OrtSession.SessionOptions().use { options ->
            options.setIntraOpNumThreads(threads)
            options.setInterOpNumThreads(1)
            options.addConfigEntry("session.intra_op.allow_spinning", if (spin) "1" else "0")
            if (xnnpack > 0) options.addXnnpack(mapOf("intra_op_num_threads" to xnnpack.toString()))
            environment.createSession(bytes, options)
        }
        private val input = session.inputNames.single()
        private val output = session.outputNames.first()

        override fun run(shape: LongArray, input: FloatArray): ModelOutput =
            OnnxTensor.createTensor(environment, FloatBuffer.wrap(input), shape).use { tensor ->
                session.run(mapOf(this.input to tensor), setOf(output)).use { result ->
                    val value = result[0] as OnnxTensor
                    val buffer = value.floatBuffer
                    ModelOutput(value.info.shape, FloatArray(buffer.remaining()).also(buffer::get))
                }
            }
        override fun close() = session.close()
    }
}
