package org.futo.inputmethod.latin.uix.collections

import org.junit.Test

class PrivateDocumentRequestsTest {
    @Test fun staleAndDuplicateResultsCannotConsumeSuccessor() = PrivateDocumentRequestsChecks.staleAndDuplicateResultsCannotConsumeSuccessor()
    @Test fun revocationAndCrossActivityIsolation() = PrivateDocumentRequestsChecks.revocationAndCrossActivityIsolation()
    @Test fun concurrentDuplicateResultsHaveOneWinner() = PrivateDocumentRequestsChecks.concurrentDuplicateResultsHaveOneWinner()
}
