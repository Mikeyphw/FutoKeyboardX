package org.futo.inputmethod.latin.uix.collections

fun main() {
    val cases = listOf(SequenceChecks::migration, SequenceChecks::exactRoundTrip,
        SequenceChecks::atomicDeleteAndMove, SequenceChecks::filtersAndOrdering, SequenceChecks::managerFilteredExport, SequenceChecks::editorValidationAndExactSave, SequenceChecks::recentBound,
        SequenceChecks::transfer, SequenceChecks::invalidTransfer, SequenceChecks::corruption, SequenceChecks::insertion)
    cases.forEach { it(SequenceChecks()); println("PASS ${it.name}") }
    println("${cases.size} sequence behavior checks passed")
}
