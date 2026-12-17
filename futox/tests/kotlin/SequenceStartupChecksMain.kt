package org.futo.inputmethod.latin.uix.collections

fun main() {
    listOf(SequenceStartupChecks::oneSnapshotAndPrepareBeforeAttach,
        SequenceStartupChecks::failuresDoNotReplayOrAdvance,
        SequenceStartupChecks::revocationAtEachBoundary).forEach { it(); println("PASS ${it.name}") }
}
