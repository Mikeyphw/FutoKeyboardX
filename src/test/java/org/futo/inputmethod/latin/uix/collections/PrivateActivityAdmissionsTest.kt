package org.futo.inputmethod.latin.uix.collections

import org.junit.Test

class PrivateActivityAdmissionsTest {
    @Test fun oneShotComponentAndProcessIsolation() = PrivateActivityAdmissionsChecks.oneShotComponentAndProcessIsolation()
    @Test fun expiresCancelsAndBoundsPendingLaunches() = PrivateActivityAdmissionsChecks.expiresCancelsAndBoundsPendingLaunches()
}
