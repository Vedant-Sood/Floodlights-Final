package org.floodlight.replay.live

import org.floodlight.replay.depth.DepthFixtureAdapter
import org.floodlight.replay.perception.LiveBackends
import org.floodlight.replay.perception.PerceptionWorker
import org.floodlight.replay.yamnet.YamNetFixtureScores
import org.floodlight.replay.yolox.YoloXFixtureAdapter

/** Desktop pre- and postprocessing around the three models. */
class LiveInference(private val models: LiveModelSet, labels: List<YoloXFixtureAdapter.ClassSpec>,
                    private val findable: List<YoloXFixtureAdapter.ClassSpec> = emptyList()) {
    private val specs = labels.toList()
    private val names = specs.associate { it.id to it.label }
    /** Small things in the latest picture, for Describe and Find only. Detector thread. */
    var small: List<YoloXFixtureAdapter.FixtureDetection> = emptyList()
        private set
    /** Costs time on every picture, so it is on only while a tool needs it. */
    @Volatile var wantSmall = false

    fun label(classId: Int): String = names.getValue(classId)

    fun detect(width: Int, height: Int, bgr: ByteArray): List<PerceptionWorker.Detection> {
        val prepared = YoloXFixtureAdapter.prepare(width, height, bgr)
        val result = models.detector.run(longArrayOf(1, 3, 416, 416), prepared.copyNchw())
        check(result.shape.contentEquals(longArrayOf(1, 3549, 85)))
        small = if (!wantSmall || findable.isEmpty()) emptyList() else YoloXFixtureAdapter.decode(result.data, prepared, findable)
        return YoloXFixtureAdapter.decode(result.data, prepared, specs).sortedByDescending { it.score }.take(64).mapNotNull {
            val left = it.left.toFloat(); val top = it.top.toFloat()
            val right = it.right.toFloat(); val bottom = it.bottom.toFloat()
            if (left >= right || top >= bottom) null
            else PerceptionWorker.Detection(it.classId, it.score, left, top, right, bottom)
        }
    }

    fun depth(width: Int, height: Int, bgr: ByteArray): FloatArray {
        val ready = DepthFixtureAdapter.prepareBicubicFixture(width, height, bgr)
        check(ready is DepthFixtureAdapter.Preparation.Ready) { "unsupported frame" }
        val size = ready.input.size
        val result = models.depth.run(longArrayOf(1, 3, size.height.toLong(), size.width.toLong()), ready.input.copyNchw())
        check(result.shape.contentEquals(longArrayOf(1, size.height.toLong(), size.width.toLong())))
        check(result.data.all { it.isFinite() })
        return DepthFixtureAdapter.linearResizeFixture(result.data, size.width, size.height, 96, 54)
    }

    /** Highest score per class over the output rows. */
    fun classify(window: FloatArray): FloatArray {
        require(window.size == LiveBackends.WINDOW)
        val result = models.audio.run(longArrayOf(window.size.toLong()), window)
        val classes = YamNetFixtureScores.CLASSES
        check(result.shape.size == 2 && result.shape[0] in 1..32 && result.shape[1] == classes.toLong())
        return FloatArray(classes) { column ->
            (0 until result.shape[0].toInt()).maxOf { result.data[it * classes + column] }
        }
    }
}
