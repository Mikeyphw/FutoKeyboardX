package org.futo.inputmethod.latin.uix.collections

import kotlin.concurrent.thread
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

internal object PrivateDocumentRequestsChecks {
    fun staleAndDuplicateResultsCannotConsumeSuccessor() {
        val requests = PrivateDocumentRequests<String>()
        val first = requests.begin("import")
        check(requests.take(first + 1) == null && requests.hasPending())
        check(runCatching { requests.begin("concurrent") }.isFailure)
        check(requests.take(first) == "import" && !requests.hasPending())
        val second = requests.begin("export")
        check(first != second)
        check(requests.take(first) == null && requests.hasPending())
        check(requests.take(second) == "export")
        check(requests.take(second) == null)
    }

    fun revocationAndCrossActivityIsolation() {
        val old = PrivateDocumentRequests<Any>()
        val next = PrivateDocumentRequests<Any>()
        val payload = Any()
        val oldCode = old.begin(payload)
        old.revoke()
        check(!old.hasPending() && old.take(oldCode) == null)
        check(runCatching { old.begin(payload) }.isFailure)
        val nextCode = next.begin(payload)
        check(nextCode != oldCode && next.take(oldCode) == null)
        check(next.take(nextCode) === payload)
    }

    fun concurrentDuplicateResultsHaveOneWinner() {
        val requests = PrivateDocumentRequests<String>()
        val code = requests.begin("one")
        val start = CountDownLatch(1)
        val winners = AtomicInteger()
        val threads = List(16) {
            thread {
                check(start.await(5, TimeUnit.SECONDS))
                if (requests.take(code) != null) winners.incrementAndGet()
            }
        }
        start.countDown()
        threads.forEach { it.join(5000); check(!it.isAlive) }
        check(winners.get() == 1)
        check(!requests.hasPending())
        val successor = requests.begin("two")
        check(requests.take(code) == null && requests.take(successor) == "two")
    }
}
