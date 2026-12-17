package org.futo.inputmethod.latin.uix.collections

internal object PrivateActivityAdmissionsChecks {
    fun oneShotComponentAndProcessIsolation() {
        var nonce = 0
        val first = PrivateActivityAdmissions({ 0L }, { "ticket-${nonce++}" })
        val second = PrivateActivityAdmissions({ 0L }, { "ticket-${nonce++}" })
        val ticket = first.issue("manager")
        check(!second.consume(ticket, "manager")) // new process, original Intent only
        check(first.consume(ticket, "manager"))
        check(!first.consume(ticket, "manager"))
        val wrong = first.issue("manager")
        check(!first.consume(wrong, "import"))
        check(!first.consume(wrong, "manager"))
        check(!first.consume(null, "manager"))
    }
    fun expiresCancelsAndBoundsPendingLaunches() {
        var time = 0L; var nonce = 0
        val admissions = PrivateActivityAdmissions({ time }, { "ticket-${nonce++}" }, 2, 10)
        val first = admissions.issue("one")
        val second = admissions.issue("two")
        check(runCatching { admissions.issue("three") }.isFailure)
        admissions.cancel(first)
        check(!admissions.consume(first, "one"))
        val third = admissions.issue("three")
        time = 10
        check(!admissions.consume(second, "two"))
        val fourth = admissions.issue("four")
        check(!admissions.consume(third, "three"))
        check(admissions.consume(fourth, "four"))
    }
}
