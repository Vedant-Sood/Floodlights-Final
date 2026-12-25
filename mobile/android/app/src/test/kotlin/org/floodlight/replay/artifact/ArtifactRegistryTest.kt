package org.floodlight.replay.artifact

import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.io.StringReader
import org.junit.Assert.*
import org.junit.Test
import org.junit.Rule
import org.junit.rules.TemporaryFolder

class ArtifactRegistryTest {
    @get:Rule val temporary = TemporaryFolder()
    private val abc = byteArrayOf(97, 98, 99)
    private val identity = ArtifactIdentity("fixture", "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", 3)
    private val registry = ArtifactRegistry(listOf(identity, ArtifactIdentity("big", identity.sha256, 4)))
    private fun source(bytes: ByteArray) = OfflineArtifactSource { ByteArrayInputStream(bytes) }

    @Test fun packagedInventoryHasExpectedImmutableCoreIdentities() {
        val assets = File(requireNotNull(System.getProperty("fixtureDir")))
        val registry = File(assets, "core-artifacts.csv").reader().use { ArtifactRegistry.parse(it) }
        assertEquals(setOf("detector", "depth", "audio"), registry.ids())
        assertEquals(3_659_407L, registry.find("detector")?.sizeBytes)
        assertEquals("c789161ed43c8269fcd4e67c67eeeb4e80c622da2eb296a20bc6007bd18a0b7d", registry.find("detector")?.sha256)
        assertEquals(27_258_801L, registry.find("depth")?.sizeBytes)
        assertEquals(16_093_603L, registry.find("audio")?.sizeBytes)
        assertNull(registry.find("unknown"))
    }

    @Test fun localSourceReadsOnlyProvisionedFixtureAndReportsChanges() {
        val verifier = OfflineArtifactVerifier(registry)
        val local = LocalArtifactSource(temporary.root)
        assertSame(ArtifactCheck.Missing, verifier.verify(identity.id, local))
        val file = File(temporary.root, LocalArtifactSource.fileName(identity))
        file.writeBytes(abc)
        val result = verifier.verify(identity.id, local)
        assertTrue(result is ArtifactCheck.Verified)
        file.writeBytes(byteArrayOf(1, 2, 3))
        assertSame(ArtifactCheck.Corrupt, verifier.verify(identity.id, local))
        assertArrayEquals(abc, (result as ArtifactCheck.Verified).artifact.openStream().use { it.readBytes() })
    }

    @Test fun validatesIdentityAndCopiesRegistryInput() {
        val list = mutableListOf(identity)
        val registry = ArtifactRegistry(list)
        list.clear()
        assertEquals(identity, registry.find("fixture"))
        assertThrows(IllegalArgumentException::class.java) { ArtifactRegistry(listOf(identity, identity)) }
        assertThrows(IllegalArgumentException::class.java) { ArtifactIdentity("../bad", identity.sha256, 3) }
        assertThrows(IllegalArgumentException::class.java) { ArtifactIdentity("fixture", identity.sha256.uppercase(), 3) }
        assertThrows(IllegalArgumentException::class.java) { ArtifactIdentity("fixture", identity.sha256, 0) }
        assertThrows(IllegalArgumentException::class.java) { ArtifactRegistry.parse(StringReader("#" + "x".repeat(256))) }
        assertThrows(IllegalArgumentException::class.java) { ArtifactRegistry.parse(StringReader("#comment\n".repeat(129))) }
    }

    @Test fun verifiesExactSizeAndDigestAndKeepsPrivateSnapshot() {
        val original = abc.copyOf()
        var closed = 0
        val result = OfflineArtifactVerifier(registry).verify(identity.id, OfflineArtifactSource {
            object : ByteArrayInputStream(original) {
                override fun close() { closed++ }
            }
        })
        assertTrue(result is ArtifactCheck.Verified)
        original[0] = 0
        val artifact = (result as ArtifactCheck.Verified).artifact
        assertEquals(identity, artifact.identity)
        assertArrayEquals(abc, artifact.openStream().use { it.readBytes() })
        val read = artifact.openStream().use { it.readBytes() }
        read[0] = 0
        assertArrayEquals(abc, artifact.openStream().use { it.readBytes() })
        assertEquals(1, closed)
    }

    @Test fun rejectsMissingCorruptUnsupportedAndUnreadableInputs() {
        val verifier = OfflineArtifactVerifier(registry, maxSnapshotBytes = 3)
        assertSame(ArtifactCheck.Missing, verifier.verify(identity.id, OfflineArtifactSource { null }))
        assertSame(ArtifactCheck.Missing, verifier.verify(identity.id, OfflineArtifactSource { throw FileNotFoundException() }))
        assertSame(ArtifactCheck.Corrupt, verifier.verify(identity.id, source(byteArrayOf(97, 98))))
        assertSame(ArtifactCheck.Corrupt, verifier.verify(identity.id, source(byteArrayOf(97, 98, 99, 100))))
        assertSame(ArtifactCheck.Corrupt, verifier.verify(identity.id, source(byteArrayOf(97, 98, 100))))
        var opened = false
        assertSame(ArtifactCheck.Unknown, verifier.verify("not-registered", OfflineArtifactSource { opened = true; null }))
        assertFalse(opened)
        val big = ArtifactIdentity("big", identity.sha256, 4)
        assertSame(ArtifactCheck.Unsupported, verifier.verify(big.id, OfflineArtifactSource { opened = true; null }))
        assertFalse(opened)
        assertSame(ArtifactCheck.ReadFailed, verifier.verify(identity.id, OfflineArtifactSource { throw SecurityException() }))
        assertSame(ArtifactCheck.ReadFailed, verifier.verify(identity.id, OfflineArtifactSource { throw IllegalStateException() }))
        var closed = 0
        assertSame(ArtifactCheck.ReadFailed, verifier.verify(identity.id, OfflineArtifactSource {
            object : InputStream() {
                override fun read(): Int = throw FileNotFoundException("lost while reading")
                override fun read(b: ByteArray, off: Int, len: Int): Int = throw FileNotFoundException("lost while reading")
                override fun close() { closed++ }
            }
        }))
        assertEquals(1, closed)
        assertSame(ArtifactCheck.ReadFailed, verifier.verify(identity.id, OfflineArtifactSource {
            object : InputStream() {
                override fun read(): Int = -1
                override fun read(b: ByteArray, off: Int, len: Int): Int = 0
            }
        }))
        assertSame(ArtifactCheck.ReadFailed, verifier.verify(identity.id, OfflineArtifactSource {
            object : ByteArrayInputStream(abc) {
                override fun close() { throw IOException("close failed") }
            }
        }))
    }

    @Test fun rejectsInvalidVerifierBoundsAndRepeatedEmptyReadsAreBounded() {
        assertThrows(IllegalArgumentException::class.java) { OfflineArtifactVerifier(registry, 0) }
        assertThrows(IllegalArgumentException::class.java) { OfflineArtifactVerifier(registry, 32 * 1024 * 1024 + 1) }
        var calls = 0
        val result = OfflineArtifactVerifier(registry).verify(identity.id, OfflineArtifactSource {
            object : InputStream() {
                override fun read(): Int = -1
                override fun read(b: ByteArray, off: Int, len: Int): Int { calls++; return 0 }
            }
        })
        assertSame(ArtifactCheck.ReadFailed, result)
        assertEquals(4, calls)
    }
}
