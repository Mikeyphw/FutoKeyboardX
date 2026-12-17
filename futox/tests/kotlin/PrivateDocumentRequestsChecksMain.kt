package org.futo.inputmethod.latin.uix.collections

fun main() {
    listOf(PrivateDocumentRequestsChecks::staleAndDuplicateResultsCannotConsumeSuccessor,
        PrivateDocumentRequestsChecks::revocationAndCrossActivityIsolation,
        PrivateDocumentRequestsChecks::concurrentDuplicateResultsHaveOneWinner).forEach {
        it(); println("PASS ${it.name}")
    }
}
