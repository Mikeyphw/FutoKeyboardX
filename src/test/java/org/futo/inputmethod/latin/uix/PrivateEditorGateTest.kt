package org.futo.inputmethod.latin.uix

import org.junit.Test

class PrivateEditorGateTest {
    @Test fun irreversibleRevocationAndSuccessorIsolation() = PrivateEditorGateChecks.irreversibleRevocationAndSuccessorIsolation()
    @Test fun revocationSerializesWithInFlightOperation() = PrivateEditorGateChecks.revocationSerializesWithInFlightOperation()
}
