package org.futo.inputmethod.latin.uix.collections

import org.junit.Test

class SequenceStartupTest {
    @Test fun oneSnapshotAndPrepareBeforeAttach() = SequenceStartupChecks.oneSnapshotAndPrepareBeforeAttach()
    @Test fun failuresDoNotReplayOrAdvance() = SequenceStartupChecks.failuresDoNotReplayOrAdvance()
    @Test fun revocationAtEachBoundary() = SequenceStartupChecks.revocationAtEachBoundary()
}
