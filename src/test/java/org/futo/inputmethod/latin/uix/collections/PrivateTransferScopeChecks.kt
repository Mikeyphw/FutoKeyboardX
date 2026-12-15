package org.futo.inputmethod.latin.uix.collections

import java.io.Closeable
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

internal object PrivateTransferScopeChecks {
    private fun CountDownLatch.awaitChecked() = check(await(5, TimeUnit.SECONDS))
    private fun Thread.joinChecked() { join(5000); check(!isAlive) }
    private class Resource(private val closed: CountDownLatch = CountDownLatch(0), private val fail: Boolean = false): Closeable {
        val closes = AtomicInteger()
        override fun close() { closes.incrementAndGet(); closed.countDown(); if (fail) throw IOException("fixture close failure") }
    }

    fun normalCompletionAndCloseFailure() {
        val scope = PrivateTransferScope()
        val resource = Resource()
        check(scope.use({}, { resource }) { 42 } == 42)
        check(resource.closes.get() == 1)
        val bad = Resource(fail = true)
        check(runCatching { scope.use({}, { bad }) { 43 } }.exceptionOrNull() is IOException)
        check(bad.closes.get() == 1)
        val next = Resource()
        check(scope.use({}, { next }) { 44 } == 44 && next.closes.get() == 1)
        scope.revoke()
        check(runCatching { scope.use({}, { error("revoked open") }) {} }.isFailure)
    }

    fun revocationDuringOpenDisposesLateDescriptor() {
        val scope = PrivateTransferScope()
        val entered = CountDownLatch(1); val cancel = CountDownLatch(1); val release = CountDownLatch(1)
        val late = Resource(); val result = AtomicReference<Result<Unit>>()
        val worker = thread { result.set(runCatching {
            scope.use({ cancel.countDown() }, { entered.countDown(); release.awaitChecked(); late }) { error("late descriptor consumed") }
        }) }
        try {
            entered.awaitChecked(); scope.revoke(); cancel.awaitChecked()
            check(runCatching { scope.use({}, { error("successor open") }) {} }.isFailure)
        } finally { release.countDown(); worker.joinChecked() }
        check(result.get().isFailure && late.closes.get() == 1)
    }

    fun cancellationSignalAndCloseAreIndependent() {
        val scope = PrivateTransferScope()
        val entered = CountDownLatch(1); val cancelEntered = CountDownLatch(1); val unblockCancel = CountDownLatch(1)
        val closed = CountDownLatch(1); val resource = Resource(closed)
        val result = AtomicReference<Result<Int>>()
        val worker = thread { result.set(runCatching {
            scope.use({ cancelEntered.countDown(); unblockCancel.awaitChecked() }, { resource }) {
                entered.countDown(); closed.awaitChecked(); 7
            }
        }) }
        try {
            entered.awaitChecked(); scope.revoke(); scope.revoke()
            cancelEntered.awaitChecked(); closed.awaitChecked(); worker.joinChecked()
            check(result.get().isFailure && resource.closes.get() == 1)
        } finally { unblockCancel.countDown(); worker.joinChecked() }
    }

    fun revocationWhileCloseIsInProgressRejectsSuccess() {
        val scope = PrivateTransferScope()
        val closing = CountDownLatch(1); val unblock = CountDownLatch(1); val signal = CountDownLatch(1)
        val count = AtomicInteger(); val result = AtomicReference<Result<Int>>()
        val resource = Closeable { count.incrementAndGet(); closing.countDown(); unblock.awaitChecked() }
        val worker = thread { result.set(runCatching { scope.use({ signal.countDown() }, { resource }) { 5 } }) }
        try { closing.awaitChecked(); scope.revoke(); signal.awaitChecked() }
        finally { unblock.countDown(); worker.joinChecked() }
        check(result.get().isFailure && count.get() == 1)
    }
}
