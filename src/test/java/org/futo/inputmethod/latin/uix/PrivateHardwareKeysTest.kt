package org.futo.inputmethod.latin.uix

import org.junit.Test

class PrivateHardwareKeysTest {
    @Test fun pairedEventsStayWithOwner() = PrivateHardwareKeysChecks.pairedEventsStayWithOwner()
    @Test fun unmatchedAndOverlappingEvents() = PrivateHardwareKeysChecks.unmatchedAndOverlappingEvents()
}
