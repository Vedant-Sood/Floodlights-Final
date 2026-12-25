package org.floodlight.replay.integration

import org.junit.Assert.assertTrue
import org.junit.Test

class IntegratedDiagnosticTest {
    @Test fun generatedScenarioIsDeterministicAndRepeatable() {
        assertTrue(IntegratedDiagnostic.run())
        assertTrue(IntegratedDiagnostic.run())
    }
}
