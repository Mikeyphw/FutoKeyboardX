package org.futo.inputmethod.latin.uix.collections
fun main() {
    for (test in listOf(PrivatePanelMountChecks::replacedMountCannotMutateOrRetireSuccessor,
        PrivatePanelMountChecks::interruptedOperationsCannotBeReplayed, PrivatePanelMountChecks::completedOperationsAndParentClose)) {
        test(); println("PASS ${test.name}")
    }
}
