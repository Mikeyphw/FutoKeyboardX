package org.futo.inputmethod.latin.uix.collections

import org.junit.Test

class PrivateTransferScopeTest {
    @Test fun normalCompletionAndCloseFailure() = PrivateTransferScopeChecks.normalCompletionAndCloseFailure()
    @Test fun revocationDuringOpenDisposesLateDescriptor() = PrivateTransferScopeChecks.revocationDuringOpenDisposesLateDescriptor()
    @Test fun cancellationSignalAndCloseAreIndependent() = PrivateTransferScopeChecks.cancellationSignalAndCloseAreIndependent()
    @Test fun revocationWhileCloseIsInProgressRejectsSuccess() = PrivateTransferScopeChecks.revocationWhileCloseIsInProgressRejectsSuccess()
}
