package org.floodlight.replay

import java.io.Reader

/** Parses a bounded synthetic fixture; never reads sensors or calls an output adapter. */
object SyntheticDecisionReplay {
    @JvmStatic
    fun run(reader: Reader): String {
        val pipeline = SyntheticPipeline()
        val result = StringBuilder()
        var count = 0
        var lineCount = 0
        reader.buffered().use { input ->
            while (true) {
                val text = StringBuilder()
                var readAny = false
                while (true) {
                    val ch = input.read()
                    if (ch == -1) break
                    readAny = true
                    if (ch == '\n'.code) break
                    require(text.length < 256) { "fixture line too large" }
                    text.append(ch.toChar())
                }
                if (!readAny && text.isEmpty()) break
                require(++lineCount <= 256) { "fixture has too many lines" }
                val line = text.toString().trimEnd('\r')
                if (line.isBlank() || line.startsWith("#")) continue
                count++
                val fields = line.split(',')
                val operation = fields[0]
                val now = fields[1].toLong()
                when (operation) {
                    "D" -> {
                        require(fields.size == 7)
                        val notice = SyntheticNotice(fields[3], SyntheticSeverity.valueOf(fields[4]),
                            fields[2].toLong(), now, fields[5].toLong(), fields[6].toBooleanStrict())
                        val sample = SyntheticSample(pipeline.generation, count, notice.captureMs)
                        val detector = SyntheticDetector {
                            SyntheticDetectorEvent.Notice(notice.key, notice.severity,
                                notice.expiresMs, notice.interrupt)
                        }
                        val outcome = pipeline.detect(sample, now, detector)
                        result.append("D,").append(outcome).append(',').append(pipeline.state).append('\n')
                    }
                    "S" -> {
                        require(fields.size == 3)
                        val outcome = pipeline.submit(SyntheticInput.State(pipeline.generation, now,
                            ObservationState.valueOf(fields[2])))
                        result.append("S,").append(outcome).append(',').append(pipeline.state).append('\n')
                    }
                    "P" -> {
                        require(fields.size == 3)
                        val playing = if (fields[2] == "-") null else SyntheticSeverity.valueOf(fields[2])
                        val notice = pipeline.pop(now, playing)
                        result.append("P,").append(notice?.key ?: "-").append(',').append(pipeline.state).append('\n')
                    }
                    "R" -> {
                        require(fields.size == 2)
                        pipeline.restart()
                        result.append("R,").append(pipeline.generation).append(',').append(pipeline.state).append('\n')
                    }
                    else -> throw IllegalArgumentException("invalid fixture operation")
                }
            }
        }
        require(count > 0) { "empty fixture" }
        return result.toString()
    }
}
