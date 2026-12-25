package org.floodlight.replay.integration

import java.io.ByteArrayInputStream
import org.floodlight.replay.*
import org.floodlight.replay.artifact.*
import org.floodlight.replay.audio.*
import org.floodlight.replay.terrain.*
import org.floodlight.replay.tracking.*
import org.floodlight.replay.vision.*
import org.junit.Assert.*
import org.junit.Test

class IntegratedReplayTest {
    private val identity = ArtifactIdentity("fixture", "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", 3)
    private fun session(fail: Boolean = false, failClose: Boolean = false, onClose: () -> Unit = {}): ManagedFixtureSession {
        val verified = (OfflineArtifactVerifier(ArtifactRegistry(listOf(identity))).verify(identity.id,
            OfflineArtifactSource { ByteArrayInputStream(byteArrayOf(97, 98, 99)) }) as ArtifactCheck.Verified).artifact
        val adapter = object : FixtureAdapter {
            override val expectedIdentity = identity
            override fun open(artifact: VerifiedArtifact) = FixtureAdapterOpen.Ready(object : FixtureSession {
                override fun evaluate(input: FixturePacket): FixturePacket {
                    if (fail) throw IllegalStateException("fixture failure")
                    return FixturePacket.copyOf(input.copyBytes().reversedArray())
                }
                override fun close() { onClose(); if (failClose) throw IllegalStateException("fixture close failed") }
            })
        }
        return (ManagedFixtureSession.open(adapter, verified) as ManagedOpen.Ready).session
    }
    private val terrain = TerrainFixtureAdapter { _, _ -> FixtureAssessment.Candidate("fixture terrain") }
    private fun depth() = RelativeDepth(1, 1, floatArrayOf(1f))
    private fun detection(category: String = "box") = Detection(category, Box(0.0, 0.0, 0.2, 0.2))
    private fun notice(key: String, severity: SyntheticSeverity, t: Long) = SyntheticNotice(key, severity, t, t, t + 100)

    @Test fun evidenceAndFakeSessionNeverCreateSyntheticOutput() {
        var closes = 0; val h = IntegratedReplay(terrain, fixtureSession = session { closes++ })
        val call = h.fixtureCall(0, 10, FixturePacket.copyOf(byteArrayOf(1, 2))).value as FixtureCall.Success
        assertArrayEquals(byteArrayOf(2, 1), call.output.copyBytes())
        val v = h.vision(VisionCapture(0, 0, 10), 10, 10, listOf(detection()), depth()).value!!
        assertEquals(ClockOutcome.ACCEPTED, v.clock)
        assertEquals(TerrainStatus.UNCERTAIN, v.terrain!!.status)
        assertEquals(Association.NEW, v.tracks!!.observations.single().association)
        val a = h.audio(AudioWindow(0, 0, 0, 10), 10, 10, listOf(AudioScore("fixture sound", 1.0))).value!!
        assertEquals(AudioStatus.OBSERVED, a.evidence!!.status); assertEquals(Direction.UNKNOWN, a.evidence!!.direction)
        assertNull(h.selectSynthetic(0, 10).value)
        val second = h.vision(VisionCapture(0, 1, 11), 11, 11, listOf(detection()), depth()).value!!
        assertEquals(Association.MATCHED, second.tracks!!.observations.single().association)
        assertTrue(second.tracks!!.observations.single().identityUncertain)
        h.cancel(); assertEquals(1, closes)
    }
    @Test fun missingAndUnavailableRemainSeparateFromOutput() {
        val h = IntegratedReplay(terrain)
        h.missingVision(0, 0); h.missingAudio(0, 0, true)
        val snapshot = h.snapshot(0, 0).value!!
        assertEquals(TerrainStatus.MISSING, snapshot.terrain.status)
        assertEquals(AudioStatus.UNAVAILABLE, snapshot.audio.status)
        assertNull(h.selectSynthetic(0, 0).value)
        val observed = h.vision(VisionCapture(0, 0, 1), 1, 1, listOf(detection()), null).value!!
        assertEquals(TerrainStatus.UNAVAILABLE, observed.terrain!!.status)
        assertEquals(1, observed.tracks!!.observations.size)
        assertNull(h.selectSynthetic(0, 1).value)
    }
    @Test fun injectedPriorityCapacityAndNoSensorEscalation() {
        val h = IntegratedReplay(terrain, queueLimit = 1, trackerCapacity = 1)
        val v = h.vision(VisionCapture(0, 0, 0), 0, 0, listOf(detection(), detection("other")), depth()).value!!
        assertEquals(FrameStatus.CAPACITY, v.tracks!!.status); assertEquals(1, v.tracks!!.rejected)
        assertEquals(SubmitResult.ACCEPTED, h.injectSyntheticNotice(0, 1, notice("low", SyntheticSeverity.INFO, 1)).value)
        assertEquals(SubmitResult.ACCEPTED_EVICTED, h.injectSyntheticNotice(0, 2, notice("high", SyntheticSeverity.CRITICAL, 2)).value)
        assertTrue(h.snapshot(0, 2).value!!.capacityDegraded)
        assertEquals("high", h.selectSynthetic(0, 2).value!!.key)
        assertNull(h.selectSynthetic(0, 2).value)
    }
    @Test fun staleDataNeverReachesTrackerOrOutput() {
        val h = IntegratedReplay(terrain, maxAgeMs = 10)
        val v = h.vision(VisionCapture(0, 0, 0), 0, 11, listOf(detection()), depth()).value!!
        assertEquals(ClockOutcome.STALE, v.clock); assertNull(v.tracks)
        val a = h.audio(AudioWindow(0, 0, 0, 1), 1, 12, listOf(AudioScore("x", 1.0))).value!!
        assertEquals(AudioOutcome.STALE, a.clock); assertEquals(AudioStatus.STALE, a.evidence!!.status)
        assertNull(h.selectSynthetic(0, 12).value)
    }
    @Test fun cancelRejectsAllAndRestartInvalidatesOldGeneration() {
        var closes = 0; val h = IntegratedReplay(terrain, fixtureSession = session { closes++ })
        h.injectSyntheticNotice(0, 1, notice("x", SyntheticSeverity.WARNING, 1)); h.cancel(); h.cancel()
        assertEquals(1, closes); assertEquals(HarnessStatus.CANCELLED, h.selectSynthetic(0, 1).status)
        h.restart(session { closes++ }); assertEquals(1L, h.generation)
        assertEquals(HarnessStatus.OLD_GENERATION, h.vision(VisionCapture(0, 0, 1), 1, 999, listOf(detection()), depth()).status)
        assertEquals(HarnessStatus.OLD_GENERATION, h.missingAudio(0, 999, true).status)
        assertNull(h.selectSynthetic(1, 0).value)
        assertEquals(HarnessStatus.OK, h.fixtureCall(1, 0, FixturePacket.copyOf(byteArrayOf(1))).status)
        h.cancel(); assertEquals(2, closes)
    }
    @Test fun clockRegressionClosesSessionAndRequiresRestart() {
        var closes = 0; val h = IntegratedReplay(terrain, fixtureSession = session { closes++ })
        h.snapshot(0, 5)
        assertEquals(HarnessStatus.INVALID_CLOCK, h.missingVision(0, 4).status)
        assertEquals(1, closes); assertEquals(HarnessStatus.INVALID_CLOCK, h.selectSynthetic(0, 6).status)
        h.restart(); assertEquals(HarnessStatus.OK, h.snapshot(1, 0).status)
        assertEquals(1, closes)
    }
    @Test fun failedSessionDoesNotBecomeSensorOrAlertEvidence() {
        var closes = 0; val h = IntegratedReplay(terrain, fixtureSession = session(true) { closes++ })
        assertSame(FixtureCall.Failed, h.fixtureCall(0, 0, FixturePacket.copyOf(byteArrayOf(1))).value)
        assertEquals(1, closes); assertNull(h.selectSynthetic(0, 0).value)
        assertEquals(TerrainStatus.MISSING, h.snapshot(0, 0).value!!.terrain.status)
        h.cancel(); assertEquals(1, closes)
    }
    @Test fun cancellationAndRestartExposeSessionCloseFailure() {
        var closes = 0
        val h = IntegratedReplay(terrain, fixtureSession = session(failClose = true) { closes++ })
        assertEquals(FixtureSessionState.CLOSE_FAILED, h.cancel())
        assertEquals(FixtureSessionState.CLOSE_FAILED, h.sessionState())
        assertEquals(FixtureSessionState.CLOSE_FAILED, h.restart())
        assertEquals(1, closes); assertNull(h.sessionState())
        val closed = session(); closed.close()
        assertThrows(IllegalArgumentException::class.java) { h.restart(closed) }
        assertEquals(1L, h.generation)
    }
}
