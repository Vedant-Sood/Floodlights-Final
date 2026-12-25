package org.floodlight.replay.yamnet

import java.io.File
import org.floodlight.replay.audio.*
import org.junit.Assert.*
import org.junit.Test

class YamNetFixtureTest {
    private fun generated(n: Int, offset: Int = 0) = FloatArray(n) { ((it + offset) % 201 - 100) / 100f }
    private fun asset(name: String) = File(System.getProperty("fixtureDir"), name)
    private fun labels() = asset("yamnet-labels.txt").readLines().filter { it.isNotBlank() && !it.startsWith("#") }.map {
        val fields = it.split("|", limit = 2); YamNetFixtureScores.Label(fields[0].toInt(), fields[1])
    }
    @Test fun generatedWindowsMatchDesktopEndTimesAndOverlap() {
        val stream = FixturePcmStream(); val source = generated(30_720)
        val batch = stream.append(0, 0, 16_000, 1, source)
        assertEquals(WindowStatus.READY, batch.status); assertEquals(3, batch.windows.size)
        val fixture = asset("audio-windows.csv").readLines().filter { it.isNotBlank() && !it.startsWith("#") }
        for ((i, item) in batch.windows.withIndex()) {
            val f = fixture[i].split(",").map { it.toLong() }
            assertEquals(f[0], item.window.sequence); assertEquals(f[1], item.window.startMs); assertEquals(f[2], item.window.endMs)
            assertEquals(Direction.UNKNOWN, item.direction)
            assertArrayEquals(source.copyOfRange(i * 7_680, i * 7_680 + 15_360), item.copySamples(), 0f)
        }
        val saved = batch.windows[0].copySamples(); source.fill(0f); saved.fill(0f)
        assertNotEquals(0f, batch.windows[0].copySamples()[0])
    }
    @Test fun chunkBoundariesDoNotChangeWindowData() {
        val whole = FixturePcmStream().append(0, 0, 16_000, 1, generated(30_720)).windows
        val stream = FixturePcmStream(); val split = mutableListOf<FixturePcmWindow>()
        split += stream.append(0, 0, 16_000, 1, generated(7000)).windows
        split += stream.append(0, 7000, 16_000, 1, generated(10_000, 7000)).windows
        split += stream.append(0, 17_000, 16_000, 1, generated(13_720, 17_000)).windows
        assertEquals(whole.size, split.size)
        for (i in whole.indices) { assertEquals(whole[i].window, split[i].window); assertArrayEquals(whole[i].copySamples(), split[i].copySamples(), 0f) }
    }
    @Test fun missingDiscontinuityAndRestartNeverJoinSamples() {
        val s = FixturePcmStream(); s.append(0, 0, 16_000, 1, generated(8_000))
        assertEquals(WindowStatus.MISSING, s.append(0, 8_000, 16_000, 1, null).status)
        assertEquals(WindowStatus.MISSING, s.append(0, 8_000, 16_000, 1, generated(8_000)).status)
        s.restart(100)
        assertEquals(WindowStatus.OLD_GENERATION, s.append(0, 0, 16_000, 1, generated(15_360)).status)
        val w = s.append(1, 0, 16_000, 1, generated(15_360)).windows.single()
        assertEquals(100L, w.window.startMs); assertEquals(1060L, w.window.endMs)
        assertEquals(WindowStatus.DISCONTINUITY, s.append(1, 15_361, 16_000, 1, generated(1)).status)
        assertEquals(WindowStatus.DISCONTINUITY, s.append(1, 15_360, 16_000, 1, generated(1)).status)
    }
    @Test fun unsupportedRateChannelsAndInvalidPcmFailClosed() {
        val s = FixturePcmStream()
        assertEquals(WindowStatus.UNSUPPORTED_RATE, s.append(0, 0, 48_000, 1, generated(1)).status)
        assertEquals(WindowStatus.UNSUPPORTED_RATE, s.append(0, 0, 16_000, 1, generated(1)).status)
        s.restart(); assertEquals(WindowStatus.UNSUPPORTED_CHANNELS, s.append(1, 0, 16_000, 2, generated(1)).status)
        for (value in listOf(Float.NaN, Float.POSITIVE_INFINITY, 1.01f, -1.01f)) {
            s.restart(); assertEquals(WindowStatus.INVALID, s.append(s.generation, 0, 16_000, 1, floatArrayOf(value)).status)
        }
        s.restart(); assertEquals(WindowStatus.READY, s.append(s.generation, 0, 16_000, 1, floatArrayOf(-1f, 0f, 1f)).status)
    }
    @Test fun boundedChunkAndTimestampOverflowFailBeforeEmission() {
        val s = FixturePcmStream(Long.MAX_VALUE - 100)
        assertEquals(WindowStatus.OVERFLOW, s.append(0, 0, 16_000, 1, generated(15_360)).status)
        assertEquals(WindowStatus.OVERFLOW, s.append(0, 0, 16_000, 1, generated(1)).status)
        s.restart(); val batch = s.append(1, 0, 16_000, 1, generated(FixturePcmStream.MAX_CHUNK + 1))
        assertEquals(WindowStatus.INVALID, batch.status); assertTrue(batch.windows.isEmpty())
    }
    @Test fun pinnedLabelsAndMultirowMaximumMatchGeneratedFixture() {
        val mapping = labels(); assertEquals(23, mapping.size)
        assertEquals("Vehicle horn, car horn, honking", mapping.first { it.index == 302 }.name)
        val scores = FloatArray(3 * 521)
        val fixture = asset("yamnet-scores.csv").readLines().filter { it.isNotBlank() && !it.startsWith("#") }
        for (line in fixture) {
            val f = line.split(","); val id = f[0].toInt()
            for (row in 0..2) scores[row * 521 + id] = f[1 + row].toFloat()
        }
        val result = YamNetFixtureScores.decode(3, 521, scores, mapping) as YamNetFixtureScores.Result.Ready
        assertEquals(mapping.map { it.name }, result.scores.map { it.label })
        for (line in fixture) {
            val f = line.split(","); val label = mapping.first { it.index == f[0].toInt() }
            assertEquals(f[4].toDouble(), result.scores.first { it.label == label.name }.value, 1e-7)
        }
    }
    @Test fun outputShapeAndAllValuesAreValidated() {
        val mapping = labels(); val values = FloatArray(521)
        assertSame(YamNetFixtureScores.Result.UnsupportedShape, YamNetFixtureScores.decode(0, 521, values, mapping))
        assertSame(YamNetFixtureScores.Result.UnsupportedShape, YamNetFixtureScores.decode(33, 521, values, mapping))
        assertSame(YamNetFixtureScores.Result.UnsupportedShape, YamNetFixtureScores.decode(1, 520, values, mapping))
        assertSame(YamNetFixtureScores.Result.UnsupportedShape, YamNetFixtureScores.decode(1, 521, FloatArray(1), mapping))
        for (bad in listOf(Float.NaN, Float.POSITIVE_INFINITY, -0.01f, 1.01f)) {
            values[520] = bad
            assertSame(YamNetFixtureScores.Result.InvalidValues, YamNetFixtureScores.decode(1, 521, values, mapping))
        }
        assertThrows(IllegalArgumentException::class.java) { YamNetFixtureScores.decode(1, 521, FloatArray(521), listOf(mapping[0], mapping[0])) }
        assertThrows(IllegalArgumentException::class.java) { YamNetFixtureScores.Label(521, "invalid") }
    }
    @Test fun validScoresCanFeedExistingEvidenceWithoutCreatingDirectionOrAlerts() {
        val stream = FixturePcmStream(); val evidence = AudioEvidenceReplay(200)
        val window = stream.append(0, 0, 16_000, 1, FloatArray(15_360)).windows.single()
        assertEquals(AudioOutcome.ACCEPTED, evidence.window(window.window, 960))
        val result = YamNetFixtureScores.decode(1, 521, FloatArray(521), labels()) as YamNetFixtureScores.Result.Ready
        assertEquals(AudioOutcome.ACCEPTED, evidence.result(window.window, 960, 960, result.scores))
        assertEquals(AudioStatus.OBSERVED, evidence.status(960).status)
        assertEquals(Direction.UNKNOWN, evidence.status(960).direction)
        assertEquals(WindowStatus.MISSING, stream.append(0, 15_360, 16_000, 1, null).status)
        assertEquals(AudioOutcome.ACCEPTED, evidence.unavailable(0, 961))
        assertEquals(AudioStatus.UNAVAILABLE, evidence.status(961).status)
        stream.restart(); evidence.restart()
        assertEquals(AudioOutcome.OLD_GENERATION, evidence.result(window.window, 960, 960, result.scores))
        assertEquals(AudioStatus.MISSING, evidence.status(0).status)
    }
    @Test fun staleWindowIsNotRestampedAsFreshEvidence() {
        val stream = FixturePcmStream(); val evidence = AudioEvidenceReplay(200)
        val window = stream.append(0, 0, 16_000, 1, FloatArray(15_360)).windows.single()
        assertEquals(AudioOutcome.STALE, evidence.window(window.window, 1161))
        assertEquals(AudioStatus.STALE, evidence.status(1161).status)
    }
}
