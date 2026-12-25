package org.floodlight.replay.artifact

/** Immutable copied bytes for test-only input and output, without a model tensor contract. */
class FixturePacket private constructor(private val bytes: ByteArray) {
    fun copyBytes(): ByteArray = bytes.copyOf()

    companion object {
        fun copyOf(bytes: ByteArray): FixturePacket {
            require(bytes.size <= 65_536)
            return FixturePacket(bytes.copyOf())
        }
    }
}

/**
 * No real runtime is supplied. The adapter owns partial resources on failure;
 * each Ready transfers exclusive ownership of a fresh session to the caller.
 */
interface FixtureAdapter {
    val expectedIdentity: ArtifactIdentity
    fun open(artifact: VerifiedArtifact): FixtureAdapterOpen
}

sealed interface FixtureAdapterOpen {
    data class Ready(val session: FixtureSession) : FixtureAdapterOpen
    data object Unsupported : FixtureAdapterOpen
    data object RuntimeUnavailable : FixtureAdapterOpen
    data object Failed : FixtureAdapterOpen
}

interface FixtureSession : AutoCloseable {
    fun evaluate(input: FixturePacket): FixturePacket
    override fun close()
}

sealed interface ManagedOpen {
    data class Ready(val session: ManagedFixtureSession) : ManagedOpen
    data object IdentityMismatch : ManagedOpen
    data object Unsupported : ManagedOpen
    data object RuntimeUnavailable : ManagedOpen
    data object Failed : ManagedOpen
}

sealed interface FixtureCall {
    data class Success(val output: FixturePacket) : FixtureCall
    data object Closed : FixtureCall
    data object Failed : FixtureCall
    data object CloseFailed : FixtureCall
    data object Busy : FixtureCall
}

enum class FixtureSessionState { ACTIVE, CLOSED, FAILED, CLOSE_FAILED }

/**
 * Serializes calls, prevents use after close, and closes at most once after failure.
 * This wrapper cannot time out or interrupt a blocking delegate.
 */
class ManagedFixtureSession private constructor(private val delegate: FixtureSession) : AutoCloseable {
    @Volatile var state: FixtureSessionState = FixtureSessionState.ACTIVE
        private set
    private var inCall = false

    @Synchronized fun evaluate(input: FixturePacket): FixtureCall {
        return when (state) {
            FixtureSessionState.CLOSED -> FixtureCall.Closed
            FixtureSessionState.FAILED -> FixtureCall.Failed
            FixtureSessionState.CLOSE_FAILED -> FixtureCall.CloseFailed
            FixtureSessionState.ACTIVE -> {
                if (inCall) return FixtureCall.Busy
                inCall = true
                try {
                    val result = delegate.evaluate(input)
                    when (state) {
                        FixtureSessionState.ACTIVE -> FixtureCall.Success(result)
                        FixtureSessionState.CLOSED -> FixtureCall.Closed
                        FixtureSessionState.FAILED -> FixtureCall.Failed
                        FixtureSessionState.CLOSE_FAILED -> FixtureCall.CloseFailed
                    }
                } catch (_: Exception) {
                    if (state == FixtureSessionState.ACTIVE) closeDelegate(FixtureSessionState.FAILED)
                    when (state) {
                        FixtureSessionState.CLOSED -> FixtureCall.Closed
                        FixtureSessionState.CLOSE_FAILED -> FixtureCall.CloseFailed
                        else -> FixtureCall.Failed
                    }
                } finally {
                    inCall = false
                }
            }
        }
    }

    @Synchronized override fun close() {
        if (state == FixtureSessionState.ACTIVE) closeDelegate(FixtureSessionState.CLOSED)
    }

    private fun closeDelegate(successState: FixtureSessionState) {
        // Assign before invoking external code so reentrant close cannot close twice.
        state = successState
        try { delegate.close() } catch (_: Exception) { state = FixtureSessionState.CLOSE_FAILED }
    }

    companion object {
        /** Identity is checked before any adapter code runs. */
        fun open(adapter: FixtureAdapter, artifact: VerifiedArtifact): ManagedOpen {
            return try {
                if (adapter.expectedIdentity != artifact.identity) return ManagedOpen.IdentityMismatch
                when (val opened = adapter.open(artifact)) {
                    is FixtureAdapterOpen.Ready -> ManagedOpen.Ready(ManagedFixtureSession(opened.session))
                    FixtureAdapterOpen.Unsupported -> ManagedOpen.Unsupported
                    FixtureAdapterOpen.RuntimeUnavailable -> ManagedOpen.RuntimeUnavailable
                    FixtureAdapterOpen.Failed -> ManagedOpen.Failed
                }
            } catch (_: Exception) {
                ManagedOpen.Failed
            }
        }
    }
}
