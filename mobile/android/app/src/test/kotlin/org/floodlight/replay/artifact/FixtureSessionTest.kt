package org.floodlight.replay.artifact

import java.io.ByteArrayInputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

class FixtureSessionTest {
    private val identity = ArtifactIdentity("fixture", "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", 3)
    private val verified = (OfflineArtifactVerifier(ArtifactRegistry(listOf(identity))).verify(identity.id,
        OfflineArtifactSource { ByteArrayInputStream(byteArrayOf(97, 98, 99)) }) as ArtifactCheck.Verified).artifact

    @Test fun fakeSessionIsDeterministicAndClosesExactlyOnce() {
        var evaluations = 0
        var closes = 0
        val adapter = object : FixtureAdapter {
            override val expectedIdentity = identity
            override fun open(artifact: VerifiedArtifact): FixtureAdapterOpen {
                assertArrayEquals(byteArrayOf(97, 98, 99), artifact.openStream().use { it.readBytes() })
                return FixtureAdapterOpen.Ready(object : FixtureSession {
                    override fun evaluate(input: FixturePacket): FixturePacket {
                        evaluations++
                        return FixturePacket.copyOf(input.copyBytes().reversedArray())
                    }
                    override fun close() { closes++ }
                })
            }
        }
        val handle = (ManagedFixtureSession.open(adapter, verified) as ManagedOpen.Ready).session
        val original = byteArrayOf(1, 2, 3)
        val packet = FixturePacket.copyOf(original)
        original[0] = 9
        val first = (handle.evaluate(packet) as FixtureCall.Success).output.copyBytes()
        assertArrayEquals(byteArrayOf(3, 2, 1), first)
        first[0] = 9
        assertArrayEquals(byteArrayOf(3, 2, 1), (handle.evaluate(packet) as FixtureCall.Success).output.copyBytes())
        assertArrayEquals(byteArrayOf(1, 2, 3), packet.copyBytes())
        handle.close()
        handle.close()
        assertSame(FixtureCall.Closed, handle.evaluate(packet))
        assertEquals(FixtureSessionState.CLOSED, handle.state)
        assertEquals(2, evaluations)
        assertEquals(1, closes)
        assertThrows(IllegalArgumentException::class.java) { FixturePacket.copyOf(ByteArray(65_537)) }
    }

    @Test fun mismatchUnavailableUnsupportedAndOpenFailuresAreExplicit() {
        var calls = 0
        fun adapter(expected: ArtifactIdentity, result: () -> FixtureAdapterOpen) = object : FixtureAdapter {
            override val expectedIdentity = expected
            override fun open(artifact: VerifiedArtifact): FixtureAdapterOpen { calls++; return result() }
        }
        val other = ArtifactIdentity("other", identity.sha256, identity.sizeBytes)
        assertSame(ManagedOpen.IdentityMismatch, ManagedFixtureSession.open(adapter(other) { FixtureAdapterOpen.Failed }, verified))
        assertEquals(0, calls)
        val differentHash = identity.copy(sha256 = "0".repeat(64))
        assertSame(ManagedOpen.IdentityMismatch, ManagedFixtureSession.open(adapter(differentHash) { FixtureAdapterOpen.Failed }, verified))
        assertEquals(0, calls)
        assertSame(ManagedOpen.Unsupported, ManagedFixtureSession.open(adapter(identity) { FixtureAdapterOpen.Unsupported }, verified))
        assertSame(ManagedOpen.RuntimeUnavailable, ManagedFixtureSession.open(adapter(identity) { FixtureAdapterOpen.RuntimeUnavailable }, verified))
        assertSame(ManagedOpen.Failed, ManagedFixtureSession.open(adapter(identity) { FixtureAdapterOpen.Failed }, verified))
        assertSame(ManagedOpen.Failed, ManagedFixtureSession.open(adapter(identity) { throw IllegalStateException("open failed") }, verified))
        assertEquals(4, calls)
    }

    @Test fun evaluationFailureClosesOnceAndNeverRunsAgain() {
        var calls = 0
        var closes = 0
        val adapter = object : FixtureAdapter {
            override val expectedIdentity = identity
            override fun open(artifact: VerifiedArtifact) = FixtureAdapterOpen.Ready(object : FixtureSession {
                override fun evaluate(input: FixturePacket): FixturePacket { calls++; throw IllegalStateException("run failed") }
                override fun close() { closes++ }
            })
        }
        val handle = (ManagedFixtureSession.open(adapter, verified) as ManagedOpen.Ready).session
        val input = FixturePacket.copyOf(byteArrayOf(1))
        assertSame(FixtureCall.Failed, handle.evaluate(input))
        assertSame(FixtureCall.Failed, handle.evaluate(input))
        handle.close()
        assertEquals(FixtureSessionState.FAILED, handle.state)
        assertEquals(1, calls)
        assertEquals(1, closes)
    }

    @Test fun closeFailureIsLatchedAndNeverRetried() {
        var closes = 0
        val adapter = object : FixtureAdapter {
            override val expectedIdentity = identity
            override fun open(artifact: VerifiedArtifact) = FixtureAdapterOpen.Ready(object : FixtureSession {
                override fun evaluate(input: FixturePacket): FixturePacket = input
                override fun close() { closes++; throw IllegalStateException("release failed") }
            })
        }
        val handle = (ManagedFixtureSession.open(adapter, verified) as ManagedOpen.Ready).session
        handle.close()
        handle.close()
        assertEquals(FixtureSessionState.CLOSE_FAILED, handle.state)
        assertSame(FixtureCall.CloseFailed, handle.evaluate(FixturePacket.copyOf(byteArrayOf())))
        assertEquals(1, closes)
    }

    @Test fun failureThenCloseFailureIsDistinct() {
        var closes = 0
        val adapter = object : FixtureAdapter {
            override val expectedIdentity = identity
            override fun open(artifact: VerifiedArtifact) = FixtureAdapterOpen.Ready(object : FixtureSession {
                override fun evaluate(input: FixturePacket): FixturePacket { throw IllegalStateException("run failed") }
                override fun close() { closes++; throw IllegalStateException("release failed") }
            })
        }
        val handle = (ManagedFixtureSession.open(adapter, verified) as ManagedOpen.Ready).session
        assertSame(FixtureCall.CloseFailed, handle.evaluate(FixturePacket.copyOf(byteArrayOf())))
        assertEquals(FixtureSessionState.CLOSE_FAILED, handle.state)
        handle.close()
        assertEquals(1, closes)
    }

    @Test fun concurrentCloseWaitsForActiveCallAndPreventsAnotherCall() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val closeAttempted = CountDownLatch(1)
        val events = java.util.Collections.synchronizedList(mutableListOf<String>())
        val adapter = object : FixtureAdapter {
            override val expectedIdentity = identity
            override fun open(artifact: VerifiedArtifact) = FixtureAdapterOpen.Ready(object : FixtureSession {
                override fun evaluate(input: FixturePacket): FixturePacket {
                    events.add("start")
                    entered.countDown()
                    check(release.await(5, TimeUnit.SECONDS))
                    events.add("end")
                    return input
                }
                override fun close() { events.add("close") }
            })
        }
        val handle = (ManagedFixtureSession.open(adapter, verified) as ManagedOpen.Ready).session
        val executor = Executors.newFixedThreadPool(2)
        try {
            val running = executor.submit<FixtureCall> { handle.evaluate(FixturePacket.copyOf(byteArrayOf(1))) }
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            val closing = executor.submit { closeAttempted.countDown(); handle.close() }
            assertTrue(closeAttempted.await(5, TimeUnit.SECONDS))
            release.countDown()
            assertTrue(running.get(5, TimeUnit.SECONDS) is FixtureCall.Success)
            closing.get(5, TimeUnit.SECONDS)
            assertEquals(listOf("start", "end", "close"), events)
            assertSame(FixtureCall.Closed, handle.evaluate(FixturePacket.copyOf(byteArrayOf())))
        } finally {
            release.countDown()
            executor.shutdownNow()
        }
    }

    @Test fun reentrantCallsCannotUseOrReturnAfterClose() {
        lateinit var handle: ManagedFixtureSession
        var nested: FixtureCall? = null
        var closes = 0
        val adapter = object : FixtureAdapter {
            override val expectedIdentity = identity
            override fun open(artifact: VerifiedArtifact) = FixtureAdapterOpen.Ready(object : FixtureSession {
                override fun evaluate(input: FixturePacket): FixturePacket {
                    nested = handle.evaluate(input)
                    handle.close()
                    return input
                }
                override fun close() { closes++ }
            })
        }
        handle = (ManagedFixtureSession.open(adapter, verified) as ManagedOpen.Ready).session
        assertSame(FixtureCall.Closed, handle.evaluate(FixturePacket.copyOf(byteArrayOf(1))))
        assertSame(FixtureCall.Busy, nested)
        assertEquals(1, closes)
    }
}
