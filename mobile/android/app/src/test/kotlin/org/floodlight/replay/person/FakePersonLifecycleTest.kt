package org.floodlight.replay.person

import org.junit.Assert.*
import org.junit.Test

class FakePersonLifecycleTest {
    private val store = FakeMemoryBoundary()
    private val session = FakePersonLifecycle(store)
    private val a = FakeToken.TOKEN_0
    private fun enable() { store.secureBoundaryAvailable = true; assertTrue(session.enableForFixture()) }
    private fun enroll(t: FakeToken) {
        assertEquals(FakeRequest.PENDING, session.requestEnrollment(t))
        assertEquals(FakeOutcome.ENROLLED_FIXTURE, session.confirm(true, true))
    }
    @Test fun disabledAndUnavailableHaveNoFallback() {
        assertEquals(FakePersonStatus.DISABLED, session.status)
        assertEquals(FakeObservation.DISABLED, session.observe())
        assertEquals(FakeRequest.DISABLED, session.requestEnrollment(a)); assertFalse(session.enableForFixture())
        assertEquals(FakePersonStatus.UNAVAILABLE, session.status); assertEquals(FakeObservation.UNAVAILABLE, session.observe())
        assertEquals(FakeRequest.UNAVAILABLE, session.requestEnrollment(a)); assertEquals(0, store.operations)
        store.secureBoundaryAvailable = true; assertFalse(session.enableForFixture()); assertEquals(0, store.count())
    }
    @Test fun explicitConsentConfirmationAndCancellation() {
        enable(); assertEquals(FakeObservation.UNKNOWN, session.observe())
        assertEquals(FakeRequest.PENDING, session.requestEnrollment(a)); assertEquals(FakePersonStatus.CONSENT_REQUIRED, session.status)
        assertEquals(FakeRequest.BUSY, session.requestEnrollment(FakeToken.TOKEN_1))
        assertEquals(FakeOutcome.NOT_CONFIRMED, session.confirm(false, true)); assertEquals(0, store.operations)
        assertEquals(FakeRequest.PENDING, session.requestEnrollment(a))
        assertEquals(FakeOutcome.NOT_CONFIRMED, session.confirm(true, false)); assertEquals(0, store.operations)
        assertEquals(FakeRequest.PENDING, session.requestEnrollment(a)); assertEquals(FakeOutcome.CANCELLED, session.cancel())
        assertEquals(FakeOutcome.UNKNOWN, session.confirm(true, true)); assertEquals(0, store.operations)
        enroll(a); assertEquals(FakeRequest.INVALID, session.requestEnrollment(a)); assertEquals(FakeObservation.UNKNOWN, session.observe())
    }
    @Test fun deletionRequiresExplicitAcknowledgment() {
        enable(); enroll(a); assertEquals(FakeRequest.PENDING, session.requestDeletion(a))
        assertEquals(FakeOutcome.NOT_CONFIRMED, session.confirm(false, true)); assertTrue(store.contains(a))
        assertEquals(FakeRequest.PENDING, session.requestDeletion(a)); assertEquals(FakeOutcome.CANCELLED, session.cancel()); assertTrue(store.contains(a))
        assertEquals(FakeRequest.PENDING, session.requestDeletion(a)); assertEquals(FakeOutcome.DELETED_FIXTURE, session.confirm(true, true))
        assertFalse(store.contains(a)); assertEquals(FakeRequest.INVALID, session.requestDeletion(a))
    }
    @Test fun failedOrAmbiguousWritesLatchUnavailableWithoutClaimingOutcome() {
        for (mutates in listOf(false, true)) {
            val b = FakeMemoryBoundary(); b.secureBoundaryAvailable = true
            val s = FakePersonLifecycle(b); assertTrue(s.enableForFixture())
            assertEquals(FakeRequest.PENDING, s.requestEnrollment(a)); b.nextResult = FakeStorageResult.UNCERTAIN; b.mutateOnUncertain = mutates
            assertEquals(FakeOutcome.UNKNOWN, s.confirm(true, true)); assertEquals(mutates, b.contains(a))
            assertEquals(FakePersonStatus.UNAVAILABLE, s.status); assertEquals(FakeObservation.UNAVAILABLE, s.observe())
            assertEquals(FakeRequest.UNAVAILABLE, s.requestEnrollment(FakeToken.TOKEN_1)); assertEquals(1, b.operations)
            s.disable(); assertFalse(s.enableForFixture()); assertEquals(FakePersonStatus.UNAVAILABLE, s.status)
        }
        enable(); enroll(a); assertEquals(FakeRequest.PENDING, session.requestDeletion(a))
        store.nextResult = FakeStorageResult.FAILED
        assertEquals(FakeOutcome.UNAVAILABLE, session.confirm(true, true)); assertTrue(store.contains(a))
        assertEquals(FakePersonStatus.UNAVAILABLE, session.status)
    }
    @Test fun lossOfSecureBoundaryClearsPendingAndNeverWrites() {
        enable(); assertEquals(FakeRequest.PENDING, session.requestEnrollment(a)); store.secureBoundaryAvailable = false
        assertEquals(FakeOutcome.UNAVAILABLE, session.confirm(true, true)); assertEquals(0, store.operations)
        assertEquals(FakeOutcome.UNKNOWN, session.confirm(true, true)); assertEquals(FakePersonStatus.UNAVAILABLE, session.status)
    }
    @Test fun capacityAndRestartAreBoundedAndFailClosed() {
        enable(); enroll(a); enroll(FakeToken.TOKEN_1); enroll(FakeToken.TOKEN_2)
        assertEquals(FakeRequest.CAPACITY, session.requestEnrollment(FakeToken.TOKEN_3)); assertEquals(3, store.count())
        session.restart(); assertEquals(0, store.count()); assertEquals(FakePersonStatus.DISABLED, session.status)
        assertEquals(FakeOutcome.UNKNOWN, session.confirm(true, true)); assertEquals(FakeObservation.DISABLED, session.observe())
    }
    @Test fun disableCancelsPendingWithoutLosingExistingMemory() {
        enable(); enroll(a); assertEquals(FakeRequest.PENDING, session.requestDeletion(a)); session.disable()
        assertEquals(FakeOutcome.UNKNOWN, session.confirm(true, true)); assertTrue(store.contains(a))
        assertEquals(FakeObservation.DISABLED, session.observe()); assertTrue(session.enableForFixture()); assertTrue(store.contains(a))
    }
    @Test fun uncertainDeletionNeverClaimsDeletionEvenWhenFakeBoundaryMutates() {
        enable(); enroll(a); assertEquals(FakeRequest.PENDING, session.requestDeletion(a))
        store.nextResult = FakeStorageResult.UNCERTAIN; store.mutateOnUncertain = true
        assertEquals(FakeOutcome.UNKNOWN, session.confirm(true, true)); assertFalse(store.contains(a))
        assertEquals(FakePersonStatus.UNAVAILABLE, session.status)
    }
}
