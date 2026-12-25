package org.floodlight.replay.artifact

import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.io.Reader
import java.security.MessageDigest
import java.security.NoSuchAlgorithmException

/** Identity is metadata, not a claim that any artifact has been installed or executed. */
data class ArtifactIdentity(val id: String, val sha256: String, val sizeBytes: Long) {
    init {
        require(id.matches(Regex("[a-z][a-z0-9_-]{0,63}")))
        require(sha256.matches(Regex("[0-9a-f]{64}")))
        require(sizeBytes in 1..300_000_000L)
    }
}

/** An immutable identity snapshot; duplicate IDs and oversized manifests are rejected. */
class ArtifactRegistry(identities: List<ArtifactIdentity>) {
    private val byId: Map<String, ArtifactIdentity>

    init {
        require(identities.isNotEmpty() && identities.size <= 64)
        byId = identities.associateBy { it.id }
        require(byId.size == identities.size) { "duplicate artifact identity" }
    }

    fun find(id: String): ArtifactIdentity? = byId[id]
    fun ids(): Set<String> = byId.keys.toSet()

    companion object {
        /** The caller owns and closes the reader. CSV: id, lowercase SHA-256, size in bytes. */
        fun parse(reader: Reader): ArtifactRegistry {
            val entries = mutableListOf<ArtifactIdentity>()
            val input = reader.buffered()
            var lineCount = 0
            while (true) {
                val text = StringBuilder()
                var readAny = false
                while (true) {
                    val ch = input.read()
                    if (ch == -1) break
                    readAny = true
                    if (ch == '\n'.code) break
                    require(text.length < 256) { "manifest line too long" }
                    text.append(ch.toChar())
                }
                if (!readAny && text.isEmpty()) break
                require(++lineCount <= 128) { "manifest too large" }
                val line = text.toString().trimEnd('\r')
                if (line.isBlank() || line.startsWith("#")) continue
                val fields = line.split(',')
                require(fields.size == 3)
                entries.add(ArtifactIdentity(fields[0], fields[1], fields[2].toLong()))
                require(entries.size <= 64)
            }
            return ArtifactRegistry(entries)
        }
    }
}

/** Supplies offline bytes; implementations must not download or change data during a read. */
fun interface OfflineArtifactSource {
    @Throws(IOException::class)
    fun open(identity: ArtifactIdentity): InputStream?
}

/**
 * Reads an already-provisioned artifact in an app-private directory.
 * This is not an adversarial filesystem confinement primitive; it never downloads or writes.
 */
class LocalArtifactSource(private val directory: File) : OfflineArtifactSource {
    override fun open(identity: ArtifactIdentity): InputStream? {
        val root = directory.canonicalFile
        val candidate = File(root, fileName(identity)).canonicalFile
        if (candidate.parentFile != root) throw SecurityException("artifact path outside directory")
        if (!candidate.exists()) return null
        return try { FileInputStream(candidate) }
        catch (error: FileNotFoundException) { throw IOException("artifact cannot be opened", error) }
    }

    companion object {
        fun fileName(identity: ArtifactIdentity): String = "${identity.id}-${identity.sha256}.artifact"
    }
}

/** A private byte snapshot. It is not a signed provenance or runtime security boundary. */
class VerifiedArtifact private constructor(val identity: ArtifactIdentity, private val snapshot: ByteArray) {
    fun openStream(): InputStream = ByteArrayInputStream(snapshot)

    companion object {
        internal fun verify(registry: ArtifactRegistry, id: String, source: OfflineArtifactSource,
                            maxSnapshotBytes: Int): ArtifactCheck {
            val identity = registry.find(id) ?: return ArtifactCheck.Unknown
            if (identity.sizeBytes > maxSnapshotBytes) return ArtifactCheck.Unsupported
            val opened = try {
                source.open(identity) ?: return ArtifactCheck.Missing
            } catch (_: FileNotFoundException) {
                return ArtifactCheck.Missing
            } catch (_: IOException) {
                return ArtifactCheck.ReadFailed
            } catch (_: RuntimeException) {
                return ArtifactCheck.ReadFailed
            }
            return try {
                opened.use { stream ->
                    val data = ByteArray(identity.sizeBytes.toInt())
                    var offset = 0
                    var zeroReads = 0
                    while (offset < data.size) {
                        val count = stream.read(data, offset, data.size - offset)
                        if (count < 0) return ArtifactCheck.Corrupt
                        if (count == 0) {
                            if (++zeroReads >= 4) return ArtifactCheck.ReadFailed
                            continue
                        }
                        zeroReads = 0
                        offset += count
                    }
                    if (stream.read() != -1) return ArtifactCheck.Corrupt
                    val digest = MessageDigest.getInstance("SHA-256").digest(data)
                    val expected = identity.sha256.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
                    if (!MessageDigest.isEqual(digest, expected)) return ArtifactCheck.Corrupt
                    ArtifactCheck.Verified(VerifiedArtifact(identity, data))
                }
            } catch (_: IOException) {
                ArtifactCheck.ReadFailed
            } catch (_: NoSuchAlgorithmException) {
                ArtifactCheck.Unsupported
            } catch (_: RuntimeException) {
                ArtifactCheck.ReadFailed
            }
        }
    }
}

sealed interface ArtifactCheck {
    data class Verified(val artifact: VerifiedArtifact) : ArtifactCheck
    data object Missing : ArtifactCheck
    data object Unknown : ArtifactCheck
    data object Corrupt : ArtifactCheck
    data object Unsupported : ArtifactCheck
    data object ReadFailed : ArtifactCheck
}

/**
 * Bounded in-memory snapshot verifier; no model session is created.
 * Blocking sources have no wall-clock timeout; callers must schedule and cancel appropriately.
 */
class OfflineArtifactVerifier(
    private val registry: ArtifactRegistry,
    private val maxSnapshotBytes: Int = 32 * 1024 * 1024,
) {
    init { require(maxSnapshotBytes in 1..32 * 1024 * 1024) }
    fun verify(id: String, source: OfflineArtifactSource): ArtifactCheck =
        VerifiedArtifact.verify(registry, id, source, maxSnapshotBytes)
}
