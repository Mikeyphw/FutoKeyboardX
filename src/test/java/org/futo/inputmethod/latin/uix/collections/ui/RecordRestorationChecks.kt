package org.futo.inputmethod.latin.uix.collections.ui

object RecordRestorationChecks {
    fun reorderedAndHeaderOffset() {
        val request = RecordRestorationRequest("b")
        check(restorationIndex(request, request, listOf("a", "b", "c"), 4, true) == 5)
        check(restorationIndex(request, request, listOf("c", "a", "b"), 6, true) == 8)
        check(restorationIndex(request, request, listOf("b"), 0, true) == 0)
    }
    fun missingAmbiguousOrUnauthorized() {
        val request = RecordRestorationRequest("b")
        check(restorationIndex(request, request, listOf("a"), 4, true) == null)
        check(restorationIndex(request, request, listOf("b", "b"), 4, true) == null)
        check(restorationIndex(request, request, listOf("b"), 4, false) == null)
        check(restorationIndex(request, request, listOf("b"), -1, true) == null)
        check(restorationIndex(request, request, listOf("a", "b"), Int.MAX_VALUE, true) == null)
        check(restorationIndex(request, null, listOf("b"), 4, true) == null)
    }
    fun successorIsolationAndSingleConsumption() {
        val old = RecordRestorationRequest("b")
        val next = RecordRestorationRequest("b")
        check(restorationIndex(old, next, listOf("b"), 4, true) == null)
        check(consumeRestoration(old, next) === next)
        check(consumeRestoration(next, next) == null)
        check(consumeRestoration(next, null) == null)
        check(restorationIndex(next, next, listOf("b"), 4, true) == 4)
    }
}
