package org.floodlight.replay.integration

import java.io.ByteArrayInputStream
import org.floodlight.replay.*
import org.floodlight.replay.artifact.*
import org.floodlight.replay.audio.*
import org.floodlight.replay.clock.*
import org.floodlight.replay.output.*
import org.floodlight.replay.terrain.*
import org.floodlight.replay.tracking.*
import org.floodlight.replay.vision.*
import org.floodlight.replay.yolox.YoloXFixtureAdapter

/** Fixed generated diagnostic. No sensor input, model inference or audible output. */
object IntegratedDiagnostic {
    @JvmStatic fun run(): Boolean {
        val identity = ArtifactIdentity("fixture", "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", 3)
        val checked = OfflineArtifactVerifier(ArtifactRegistry(listOf(identity))).verify("fixture",
            OfflineArtifactSource { ByteArrayInputStream(byteArrayOf(97, 98, 99)) }) as ArtifactCheck.Verified
        val adapter = object : FixtureAdapter {
            override val expectedIdentity = identity
            override fun open(artifact: VerifiedArtifact) = FixtureAdapterOpen.Ready(object : FixtureSession {
                override fun evaluate(input: FixturePacket) = FixturePacket.copyOf(input.copyBytes().reversedArray())
                override fun close() = Unit
            })
        }
        val session = (ManagedFixtureSession.open(adapter, checked.artifact) as ManagedOpen.Ready).session
        var dispatched = 0
        val sink = object : SimulatedSink {
            override fun dispatch(token: OutputToken, notice: SyntheticNotice): DispatchAck { dispatched++; return DispatchAck.ACCEPTED }
            override fun cancel(token: OutputToken) = true
            override fun reset() = true
        }
        val h = IntegratedReplay(TerrainFixtureAdapter { _, _ -> FixtureAssessment.Uncertain },
            fixtureSession = session, outputSink = sink)
        try {
            val bgr = byteArrayOf(12, 45, 197.toByte())
            val pixels = ByteArray(200 * 100 * 3) { bgr[it % 3] }
            val input = YoloXFixtureAdapter.prepare(200, 100, pixels)
            check(input.value(2, 5, 5) == 197f && input.value(2, 400, 5) == 114f)
            val tensor = FloatArray(YoloXFixtureAdapter.ROWS * YoloXFixtureAdapter.FEATURES)
            val row = 541 * YoloXFixtureAdapter.FEATURES
            tensor[row + 2] = kotlin.math.ln(5.2).toFloat(); tensor[row + 3] = kotlin.math.ln(2.6).toFloat()
            tensor[row + 4] = 0.9f; tensor[row + 7] = 0.9f
            val decoded = YoloXFixtureAdapter.decode(tensor, input,
                listOf(YoloXFixtureAdapter.ClassSpec(2, "fixture", 0.4f)))
            check(decoded.size == 1 && kotlin.math.abs(decoded.single().left - 0.35384615) < 1e-5)
            val c = FixtureClockMap(SourceDomain.BOOT, 20, 30, 20, 0, 5)
            check(c.observe(0, SourceDomain.BOOT, 100, 10, 10, 10) == MappingStatus.MAPPED)
            val capture = checkNotNull(c.map(0, SourceDomain.BOOT, 100, 10).exactFixtureMs())
            val packet = (h.fixtureCall(0, 10, FixturePacket.copyOf(byteArrayOf(1, 2))).value as FixtureCall.Success).output.copyBytes()
            check(packet.contentEquals(byteArrayOf(2, 1)))
            val detection = Detection("fixture", Box(0.0, 0.0, 0.2, 0.2))
            val vision = checkNotNull(h.vision(VisionCapture(0, 0, capture), 10, 10,
                listOf(detection), RelativeDepth(1, 1, floatArrayOf(1f))).value)
            check(vision.clock == ClockOutcome.ACCEPTED && vision.tracks?.observations?.size == 1)
            val audio = checkNotNull(h.audio(AudioWindow(0, 0, 0, 10), 10, 10, listOf(AudioScore("fixture", 0.5))).value)
            check(audio.evidence?.status == AudioStatus.OBSERVED && audio.evidence.direction == Direction.UNKNOWN)
            check(h.driveOutput(0, 10).value?.kind == OutputEventKind.IDLE && dispatched == 0)
            val notice = SyntheticNotice("fixture-only", SyntheticSeverity.WARNING, 11, 11, 100)
            check(h.injectSyntheticNotice(0, 11, notice).value == SubmitResult.ACCEPTED)
            val selected = checkNotNull(h.driveOutput(0, 11).value)
            check(selected.kind == OutputEventKind.DISPATCHED && dispatched == 1)
            check(h.completeOutput(checkNotNull(selected.token), 11, true).value?.kind == OutputEventKind.COMPLETED)
            return true
        } finally { h.cancel() }
    }
}
