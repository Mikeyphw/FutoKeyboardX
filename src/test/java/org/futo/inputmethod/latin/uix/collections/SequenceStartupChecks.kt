package org.futo.inputmethod.latin.uix.collections

internal object SequenceStartupChecks {
    fun oneSnapshotAndPrepareBeforeAttach() {
        val snapshot = Any()
        val events = mutableListOf<String>()
        val result = runSequenceStartup({ true }, { events.add("load"); snapshot }, {
            check(it === snapshot); events.add("prepare")
        }, { events.add("attach") })
        check(result == null && events == listOf("load", "prepare", "attach"))
    }

    fun failuresDoNotReplayOrAdvance() {
        for ((index, expected) in SequenceStartupStage.entries.withIndex()) {
            val events = mutableListOf<String>()
            val marker = IllegalStateException("private fixture must not reach diagnostics")
            fun step(name: String) { events.add(name); if (events.size == index + 1) throw marker }
            val result = runSequenceStartup({ true }, { step("load"); Unit }, { step("prepare") }, { step("attach") })
            check(result?.stage == expected && result.cause === marker)
            check(events == listOf("load", "prepare", "attach").take(index + 1))
        }
    }

    fun revocationAtEachBoundary() {
        for (allowedChecks in 0..3) {
            var checks = 0
            var effects = 0
            val result = runSequenceStartup({ checks++ < allowedChecks }, { effects++; Unit }, { effects++ }, { effects++ })
            check(result != null)
            check(effects == allowedChecks)
        }
    }
}
