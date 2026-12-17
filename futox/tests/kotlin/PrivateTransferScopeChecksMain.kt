package org.futo.inputmethod.latin.uix.collections

fun main() {
    listOf(PrivateTransferScopeChecks::normalCompletionAndCloseFailure,
        PrivateTransferScopeChecks::revocationDuringOpenDisposesLateDescriptor,
        PrivateTransferScopeChecks::cancellationSignalAndCloseAreIndependent,
        PrivateTransferScopeChecks::revocationWhileCloseIsInProgressRejectsSuccess).forEach {
        it(); println("PASS ${it.name}")
    }
}
