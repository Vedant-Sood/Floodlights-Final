package org.floodlight.replay.modelio

import org.junit.Assert.assertTrue
import org.junit.Test

class TypedModelDiagnosticTest {
    @Test fun generatedFakeSessionScenarioIsRepeatable() {
        assertTrue(TypedModelDiagnostic.run())
        assertTrue(TypedModelDiagnostic.run())
    }
}
