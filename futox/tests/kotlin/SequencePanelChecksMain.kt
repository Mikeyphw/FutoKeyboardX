package org.futo.inputmethod.latin.uix.actions.emoji

fun main() {
    val checks = listOf(SequencePanelChecks::originalOrderAndUnicode, SequencePanelChecks::filterAndSearch,
        SequencePanelChecks::recentOrderAndAvailability, SequencePanelChecks::collectionMembershipAndOrdering,
        SequencePanelChecks::staleSelectionFallsBack, SequencePanelChecks::emptyVersusNoResults)
    checks.forEach { it(SequencePanelChecks()); println("PASS ${it.name}") }
    println("${checks.size} sequence panel behavior checks passed")
}
