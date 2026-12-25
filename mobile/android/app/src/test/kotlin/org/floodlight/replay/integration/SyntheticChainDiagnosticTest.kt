package org.floodlight.replay.integration

import org.junit.Assert.assertTrue
import org.junit.Test

class SyntheticChainDiagnosticTest {
    @Test fun generatedChainDiagnosticCompletes() { assertTrue(SyntheticChainDiagnostic.run()) }
}
