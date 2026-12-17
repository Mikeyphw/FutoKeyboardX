package org.futo.inputmethod.latin.uix.collections.ui

import org.junit.Test

class RecordRestorationTest {
    @Test fun reorderedAndHeaderOffset() = RecordRestorationChecks.reorderedAndHeaderOffset()
    @Test fun missingAmbiguousOrUnauthorized() = RecordRestorationChecks.missingAmbiguousOrUnauthorized()
    @Test fun successorIsolationAndSingleConsumption() = RecordRestorationChecks.successorIsolationAndSingleConsumption()
}
