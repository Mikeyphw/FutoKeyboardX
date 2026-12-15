package org.futo.inputmethod.latin.uix.collections

import org.junit.Test

class SequenceTest {
    @Test fun migration() = SequenceChecks().migration()
    @Test fun exactRoundTrip() = SequenceChecks().exactRoundTrip()
    @Test fun atomicDeleteAndMove() = SequenceChecks().atomicDeleteAndMove()
    @Test fun filtersAndOrdering() = SequenceChecks().filtersAndOrdering()
    @Test fun managerFilteredExport() = SequenceChecks().managerFilteredExport()
    @Test fun editorValidationAndExactSave() = SequenceChecks().editorValidationAndExactSave()
    @Test fun recentBound() = SequenceChecks().recentBound()
    @Test fun transfer() = SequenceChecks().transfer()
    @Test fun invalidTransfer() = SequenceChecks().invalidTransfer()
    @Test fun corruption() = SequenceChecks().corruption()
    @Test fun insertion() = SequenceChecks().insertion()
}
