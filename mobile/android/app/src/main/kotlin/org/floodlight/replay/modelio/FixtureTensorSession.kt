package org.floodlight.replay.modelio

/** These are generated fixtures, not model runtimes or execution providers. */
enum class FixtureModel { YOLOX, DEPTH, YAMNET }
data class FixtureToken(val generation: Long, val sequence: Long, val startMs: Long, val endMs: Long)
enum class ModelStatus { READY, MISSING, UNAVAILABLE, UNSUPPORTED, INVALID, STALE, OLD_GENERATION, MISMATCH, CLOSED, CLOCK_ERROR, CAPACITY }
sealed interface TensorReply {
    data class Ready(val shape: List<Int>, val values: FloatArray) : TensorReply
    data class Error(val status: ModelStatus) : TensorReply
}

/** One-shot fake session owns a bounded copy of supplied output; it never runs inference. */
class FixtureTensorSession(
    private val model: FixtureModel,
    private val token: FixtureToken,
    expectedInputShape: List<Int>,
    outputShape: List<Int>,
    values: FloatArray,
    private val available: Boolean = true,
) : AutoCloseable {
    init {
        require(expectedInputShape.size in 1..4 && outputShape.size in 1..4 &&
            expectedInputShape.all { it > 0 } && outputShape.all { it > 0 })
        require(values.size <= 3549 * 85)
    }
    private val expected = expectedInputShape.toList()
    private val shape = outputShape.toList()
    private val data = values.copyOf()
    private var used = false
    var closed = false
        private set
    fun run(requestModel: FixtureModel, requestToken: FixtureToken, inputShape: List<Int>, input: FloatArray): TensorReply {
        if (closed || used) return TensorReply.Error(ModelStatus.CLOSED)
        used = true
        if (requestModel != model || requestToken != token) return TensorReply.Error(ModelStatus.MISMATCH)
        if (!available) return TensorReply.Error(ModelStatus.UNAVAILABLE)
        if (inputShape != expected || input.size > 3 * 416 * 416) return TensorReply.Error(ModelStatus.UNSUPPORTED)
        var count = 1L
        for (dimension in inputShape) {
            if (dimension <= 0 || count > (3L * 416 * 416) / dimension) return TensorReply.Error(ModelStatus.UNSUPPORTED)
            count *= dimension
        }
        if (count != input.size.toLong()) return TensorReply.Error(ModelStatus.UNSUPPORTED)
        if (input.any { !it.isFinite() }) return TensorReply.Error(ModelStatus.INVALID)
        return TensorReply.Ready(shape.toList(), data.copyOf())
    }
    override fun close() { if (!closed) { closed = true; data.fill(0f) } }
}
