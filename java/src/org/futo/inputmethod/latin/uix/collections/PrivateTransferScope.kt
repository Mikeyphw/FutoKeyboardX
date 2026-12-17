package org.futo.inputmethod.latin.uix.collections

import java.io.Closeable
import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicBoolean

/** One live transfer per activity. Revocation is permanent; the UI never waits on a provider.
 * Cancellation of an open and closing an already opened stream are independent best-effort
 * operations: a remote provider may block either. Late opens are disposed, never consumed. */
internal class PrivateTransferScope(
    private val dispatchCancellation: (() -> Unit) -> Unit = { action ->
        Thread({ runCatching(action) }, "private-document-cancel").apply { isDaemon = true }.start()
    }
) {
    private class Transfer(val cancelOpen: () -> Unit) {
        var resource: Closeable? = null
        val closeClaimed = AtomicBoolean(false)
        fun close(resource: Closeable) {
            if (closeClaimed.compareAndSet(false, true)) resource.close()
        }
    }
    private var revoked = false
    private var active: Transfer? = null

    @Synchronized private fun begin(cancelOpen: () -> Unit): Transfer {
        if (revoked) throw CancellationException("Document session revoked")
        check(active == null) { "Document transfer already active" }
        return Transfer(cancelOpen).also { active = it }
    }

    @Synchronized private fun admit(transfer: Transfer, resource: Closeable): Boolean {
        if (revoked || active !== transfer) return false
        transfer.resource = resource
        return true
    }

    @Synchronized private fun checkCurrent(transfer: Transfer) {
        if (revoked || active !== transfer || Thread.currentThread().isInterrupted)
            throw CancellationException("Document session revoked")
    }

    fun <R : Closeable, T> use(cancelOpen: () -> Unit, open: () -> R, work: (R) -> T): T {
        val transfer = begin(cancelOpen)
        try {
            checkCurrent(transfer)
            val resource = open()
            try {
                if (!admit(transfer, resource)) throw CancellationException("Obsolete document open")
                checkCurrent(transfer)
                val result = work(resource)
                checkCurrent(transfer)
                // Close may commit an external write or fail. Do not report success before it returns.
                transfer.close(resource)
                checkCurrent(transfer)
                return result
            } catch (failure: Throwable) {
                try { transfer.close(resource) } catch (closing: Throwable) { if (closing !== failure) failure.addSuppressed(closing) }
                throw failure
            }
        } finally {
            synchronized(this) { if (active === transfer) active = null }
        }
    }

    fun revoke() {
        val (transfer, resource) = synchronized(this) {
            if (revoked) return
            revoked = true
            val transfer = active ?: return
            transfer to transfer.resource
        }
        // Never invoke provider code while holding the registry monitor or on the UI thread.
        dispatchCancellation { transfer.cancelOpen() }
        if (resource != null) dispatchCancellation { transfer.close(resource) }
    }
}
