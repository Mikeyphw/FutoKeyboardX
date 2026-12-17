package org.futo.inputmethod.latin.uix

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

internal object PrivateEditorGateChecks {
    fun irreversibleRevocationAndSuccessorIsolation() {
        val old = PrivateEditorGate()
        var mutations = 0
        check(old.access(false) { mutations++; true })
        check(old.revoke())
        check(!old.revoke())
        check(!old.isActive())
        check(!old.access(false) { mutations++; true })
        check(old.access<String?>(null) { error("revoked query read") } == null)
        check(mutations == 1)
        val successor = PrivateEditorGate()
        check(successor.access(true) { true })
        check(!old.access(false) { error("stale connection operated") })
        check(successor.isActive())
    }

    fun revocationSerializesWithInFlightOperation() {
        val gate = PrivateEditorGate()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val revokeStarted = CountDownLatch(1)
        val revokeFinished = CountDownLatch(1)
        val executed = AtomicBoolean(false)
        val operation = thread {
            check(gate.access(false) {
                entered.countDown()
                check(release.await(5, TimeUnit.SECONDS))
                executed.set(true)
                true
            })
        }
        check(entered.await(5, TimeUnit.SECONDS))
        val revoker = thread {
            revokeStarted.countDown()
            check(gate.revoke())
            check(executed.get())
            revokeFinished.countDown()
        }
        try {
            check(revokeStarted.await(5, TimeUnit.SECONDS))
            check(!revokeFinished.await(50, TimeUnit.MILLISECONDS))
        } finally { release.countDown() }
        check(revokeFinished.await(5, TimeUnit.SECONDS))
        operation.join(5000); revoker.join(5000)
        check(!operation.isAlive && !revoker.isAlive)
        check(!gate.access(false) { error("operation started after revocation") })
    }
}
