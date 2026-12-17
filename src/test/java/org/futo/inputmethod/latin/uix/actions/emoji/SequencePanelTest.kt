package org.futo.inputmethod.latin.uix.actions.emoji

import org.junit.Test

class SequencePanelTest {
    @Test fun originalOrderAndUnicode() = SequencePanelChecks().originalOrderAndUnicode()
    @Test fun filterAndSearch() = SequencePanelChecks().filterAndSearch()
    @Test fun recentOrderAndAvailability() = SequencePanelChecks().recentOrderAndAvailability()
    @Test fun collectionMembershipAndOrdering() = SequencePanelChecks().collectionMembershipAndOrdering()
    @Test fun staleSelectionFallsBack() = SequencePanelChecks().staleSelectionFallsBack()
    @Test fun emptyVersusNoResults() = SequencePanelChecks().emptyVersusNoResults()
}
