package org.futo.inputmethod.latin.uix.collections
import org.junit.Test
class PrivatePanelMountTest {
    @Test fun replacedMountCannotMutateOrRetireSuccessor() = PrivatePanelMountChecks.replacedMountCannotMutateOrRetireSuccessor()
    @Test fun interruptedOperationsCannotBeReplayed() = PrivatePanelMountChecks.interruptedOperationsCannotBeReplayed()
    @Test fun completedOperationsAndParentClose() = PrivatePanelMountChecks.completedOperationsAndParentClose()
}
