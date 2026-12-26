package org.floodlight.replay.parity

import org.floodlight.replay.audio.AudioWindow
import org.floodlight.replay.audio.events.FixtureLabelScore
import org.floodlight.replay.audio.events.FixtureLoudness
import org.floodlight.replay.audio.events.PersistenceOutcome
import org.floodlight.replay.audio.events.SyntheticAudioPersistence
import org.floodlight.replay.audio.events.syntheticPcmLoudness
import org.floodlight.replay.live.AlertArbiter
import org.floodlight.replay.live.AlertSeverity
import org.floodlight.replay.live.LiveAlert
import org.floodlight.replay.live.LiveSession
import org.floodlight.replay.terrain.GroundObjectTracker
import org.floodlight.replay.terrain.SyntheticTerrainClassification
import org.floodlight.replay.tracking.Association
import org.floodlight.replay.tracking.Detection
import org.floodlight.replay.tracking.FrameStatus
import org.floodlight.replay.tracking.ReplayTracker
import org.floodlight.replay.vision.Box
import org.junit.Assert.*
import org.junit.Test

/** The rules the live app uses, on random generated cases written by parity_desktop_fixture.py. */
class DesktopParityTest {
    private fun rows(name: String) = checkNotNull(javaClass.getResource("/parity/desktop-$name.csv")).readText().lines()
        .filter { it.isNotBlank() && !it.startsWith("#") }.map { it.split("|") }
    private fun box(v: List<String>) = Box(v[0].toDouble(), v[1].toDouble(), v[2].toDouble(), v[3].toDouble())
    private fun parts(text: String) = text.split(";").filter { it.isNotEmpty() }.map { it.split(":") }
    /** Reports every difference at once. */
    private fun same(name: String, differences: List<String>) =
        assertTrue("$name: ${differences.size} differences\n" + differences.take(8).joinToString("\n") { it.take(400) }, differences.isEmpty())

    @Test fun trackerMatches() {
        val wrong = mutableListOf<String>()
        for ((case, frames) in rows("tracker").groupBy { it[0] }) {
            val tracker = ReplayTracker()
            for (f in frames) {
                val result = tracker.frame(0, f[1].toLong(), parts(f[2]).map { Detection(it[0], box(it.drop(1))) })
                assertEquals(FrameStatus.OBSERVED, result.status)
                val (matched, new) = result.observations.partition { it.association == Association.MATCHED }
                val actual = matched.joinToString(",") { "${it.trackId}=${it.detectionIndex}" } + "|" + new.joinToString(",") { "${it.trackId}" }
                if (actual != "${f[3]}|${f[4]}") { wrong.add("$case at ${f[1]}: $actual instead of ${f[3]}|${f[4]}"); break }
            }
        }
        same("tracker", wrong)
    }

    /** The same whole numbers and noise as the desktop script. */
    private fun plane(rows: Int, cols: Int, scale: Int, seed: Long, noise: Int, shapes: List<List<Int>>): FloatArray {
        val values = LongArray(rows * cols)
        for (s in shapes) for (row in s[0] until s[1]) for (col in s[2] until s[3]) values[row * cols + col] = s[4].toLong() + s[5] * (row - s[0])
        var state = seed
        return FloatArray(values.size) { i ->
            state = (state * 1103515245 + 12345) % 2147483648
            (values[i] + (state shr 8) % noise).toFloat() / scale.toFloat()
        }
    }
    @Test fun terrainMatches() {
        val wrong = mutableListOf<String>()
        for ((case, frames) in rows("terrain").groupBy { it[0] }) {
            val rules = LiveSession.terrainRules(); val ground = GroundObjectTracker()
            for (f in frames) {
                val rows = f[1].toInt(); val cols = f[2].toInt(); val t = f[4].toLong()
                val raw = plane(rows, cols, f[3].toInt(), f[5].toLong(), f[6].toInt(), parts(f[7]).map { s -> s.map(String::toInt) })
                val boxes = parts(f[8]).map(::box)
                val found = rules.observe(0, t, t, rows, cols, raw, boxes).persistent.joinToString(",") { it.name.lowercase() }.ifEmpty { "-" }
                val thing = ground.observe(rows, cols, raw, boxes, t)?.let { String.format(java.util.Locale.ROOT, "%.6f:%.6f", it.left, it.right) } ?: "-"
                if ("$found|$thing" != "${f[9]}|${f[10]}") { wrong.add("$case at $t: $found|$thing instead of ${f[9]}|${f[10]} for ${f.take(9)}"); break }
            }
        }
        same("terrain", wrong)
    }

    @Test fun soundEventsMatch() {
        val wrong = mutableListOf<String>()
        for ((case, windows) in rows("sound").groupBy { it[0] }) {
            val rules = SyntheticAudioPersistence(0.35, LiveSession.AUDIO_AGE_MS); var number = 0L; var last = 0L
            for (f in windows) {
                if (f[1] == "reset") { rules.resetEvidence(0, last, true); continue }
                last = f[1].toLong()
                val labels = f[2].split(";").map { FixtureLabelScore(it.substringBeforeLast("="), it.substringAfterLast("=").toDouble()) }
                val level = (syntheticPcmLoudness(FloatArray(15_360).also { it.fill(f[3].toFloat()) }) as FixtureLoudness.Value).dbfs
                val result = rules.submitLabels(AudioWindow(0, number++, last - 960, last), last, last, labels, level)
                assertEquals(PersistenceOutcome.ACCEPTED, result.outcome)
                val actual = result.snapshot.events.joinToString(",") { "${it.category.name.lowercase()}:${it.score}" }
                if (actual != f[4]) { wrong.add("$case at $last: $actual instead of ${f[4]}"); break }
            }
        }
        same("sound", wrong)
    }

    @Test fun alertChoiceMatches() {
        val wrong = mutableListOf<String>()
        var rules = AlertArbiter()
        for ((line, f) in rows("alerts").withIndex()) when (f[0]) {
            "new" -> rules = AlertArbiter()
            "submit" -> rules.submit(LiveAlert(f[3], AlertSeverity.valueOf(f[4]), f[2], f[1].toLong(), f[5].toLong(), f[6].toDoubleOrNull()), f[1].toLong())
            "cancel" -> rules.cancel(f[1])
            else -> {
                val out = rules.pop(f[1].toLong(), if (f[2] == "-") null else AlertSeverity.valueOf(f[2]))?.text ?: "-"
                if (out != f[3]) wrong.add("line $line: $out instead of ${f[3]}")
            }
        }
        same("alerts", wrong)
    }
}
