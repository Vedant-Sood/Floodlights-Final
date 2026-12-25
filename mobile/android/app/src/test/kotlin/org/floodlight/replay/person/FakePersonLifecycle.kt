package org.floodlight.replay.person

/** Unit-test fixtures only. These tokens are not names, identities, or biometric data. */
internal enum class FakeToken { TOKEN_0, TOKEN_1, TOKEN_2, TOKEN_3 }
internal enum class FakeStorageResult { ACKNOWLEDGED, FAILED, UNCERTAIN }
internal enum class FakePersonStatus { DISABLED, READY, CONSENT_REQUIRED, UNAVAILABLE }
internal enum class FakeRequest { PENDING, DISABLED, UNAVAILABLE, BUSY, INVALID, CAPACITY }
internal enum class FakeOutcome { ENROLLED_FIXTURE, DELETED_FIXTURE, CANCELLED, NOT_CONFIRMED, UNKNOWN, UNAVAILABLE }
internal enum class FakeObservation { DISABLED, UNKNOWN, UNAVAILABLE }
private enum class Operation { ENROLL, DELETE }
private data class Pending(val operation: Operation, val token: FakeToken)

/** Fake outcomes do not prove encryption, persistence, or deletion on any platform. */
internal class FakeMemoryBoundary {
    var secureBoundaryAvailable = false
    var nextResult = FakeStorageResult.ACKNOWLEDGED
    var mutateOnUncertain = false
    var operations = 0
        private set
    private val tokens = mutableSetOf<FakeToken>()
    fun contains(token: FakeToken) = token in tokens
    fun count() = tokens.size
    fun write(token: FakeToken, delete: Boolean): FakeStorageResult {
        check(secureBoundaryAvailable)
        operations++
        val result = nextResult
        if (result == FakeStorageResult.ACKNOWLEDGED ||
            (result == FakeStorageResult.UNCERTAIN && mutateOnUncertain)) {
            if (delete) tokens.remove(token) else tokens.add(token)
        }
        return result
    }
    fun wipeFakeMemory() { tokens.clear() }
}

/** Deliberately no score, sample, name, sensor, native, or persistence interface. */
internal class FakePersonLifecycle(private val boundary: FakeMemoryBoundary) {
    companion object { const val CAPACITY = 3 }
    var status = FakePersonStatus.DISABLED
        private set
    private var pending: Pending? = null
    private var faulted = false
    private fun unavailable() { pending = null; faulted = true; status = FakePersonStatus.UNAVAILABLE }

    fun enableForFixture(): Boolean {
        if (faulted || status == FakePersonStatus.UNAVAILABLE) { unavailable(); return false }
        if (status != FakePersonStatus.DISABLED) return false
        if (!boundary.secureBoundaryAvailable) { unavailable(); return false }
        status = FakePersonStatus.READY; return true
    }
    fun disable() { pending = null; status = FakePersonStatus.DISABLED }
    /** Fresh fake session; data is intentionally lost and starts disabled. */
    fun restart() { pending = null; boundary.wipeFakeMemory(); faulted = false; status = FakePersonStatus.DISABLED }
    fun observe(): FakeObservation {
        if (status != FakePersonStatus.DISABLED && !boundary.secureBoundaryAvailable) unavailable()
        return when (status) {
        FakePersonStatus.DISABLED -> FakeObservation.DISABLED
        FakePersonStatus.UNAVAILABLE -> FakeObservation.UNAVAILABLE
        else -> FakeObservation.UNKNOWN
        }
    }
    fun requestEnrollment(token: FakeToken): FakeRequest = request(Operation.ENROLL, token)
    fun requestDeletion(token: FakeToken): FakeRequest = request(Operation.DELETE, token)
    private fun request(operation: Operation, token: FakeToken): FakeRequest {
        if (status == FakePersonStatus.DISABLED) return FakeRequest.DISABLED
        if (status == FakePersonStatus.UNAVAILABLE) return FakeRequest.UNAVAILABLE
        if (!boundary.secureBoundaryAvailable) { unavailable(); return FakeRequest.UNAVAILABLE }
        if (pending != null) return FakeRequest.BUSY
        if (operation == Operation.ENROLL && boundary.contains(token)) return FakeRequest.INVALID
        if (operation == Operation.DELETE && !boundary.contains(token)) return FakeRequest.INVALID
        if (operation == Operation.ENROLL && boundary.count() >= CAPACITY) return FakeRequest.CAPACITY
        pending = Pending(operation, token); status = FakePersonStatus.CONSENT_REQUIRED
        return FakeRequest.PENDING
    }
    fun cancel(): FakeOutcome {
        if (pending == null) return FakeOutcome.UNKNOWN
        if (!boundary.secureBoundaryAvailable) { unavailable(); return FakeOutcome.UNAVAILABLE }
        pending = null; status = FakePersonStatus.READY; return FakeOutcome.CANCELLED
    }
    /** Both confirmations are independent explicit test inputs; neither is inferred. */
    fun confirm(explicitConsent: Boolean, explicitConfirmation: Boolean): FakeOutcome {
        val request = pending ?: return FakeOutcome.UNKNOWN
        pending = null
        if (!boundary.secureBoundaryAvailable) { unavailable(); return FakeOutcome.UNAVAILABLE }
        if (!explicitConsent || !explicitConfirmation) { status = FakePersonStatus.READY; return FakeOutcome.NOT_CONFIRMED }
        val result = boundary.write(request.token, request.operation == Operation.DELETE)
        if (result != FakeStorageResult.ACKNOWLEDGED) {
            unavailable()
            return if (result == FakeStorageResult.UNCERTAIN) FakeOutcome.UNKNOWN else FakeOutcome.UNAVAILABLE
        }
        status = FakePersonStatus.READY
        return if (request.operation == Operation.ENROLL) FakeOutcome.ENROLLED_FIXTURE else FakeOutcome.DELETED_FIXTURE
    }
}
