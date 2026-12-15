package org.futo.inputmethod.latin.uix.collections

import java.util.concurrent.atomic.AtomicInteger

/** One-shot document requests, held only in the live activity. Request codes are never
 * recycled during a process lifetime; exhaustion refuses rather than aliasing a late result. */
internal class PrivateDocumentRequests<T : Any> {
    private var pending: Pair<Int, T>? = null
    private var closed = false

    @Synchronized fun begin(payload: T): Int {
        check(!closed && pending == null)
        val code = nextCode.getAndUpdate { if (it < END) it + 1 else END }
        check(code < END) { "Private document request codes exhausted" }
        pending = code to payload
        return code
    }

    @Synchronized fun take(code: Int): T? {
        val expected = pending ?: return null
        if (closed || expected.first != code) return null
        pending = null
        return expected.second
    }

    @Synchronized fun hasPending(): Boolean = pending != null

    @Synchronized fun pendingCode(): Int? = pending?.first

    @Synchronized fun revoke() {
        closed = true
        pending = null
    }

    private companion object {
        const val END = 0x10000
        val nextCode = AtomicInteger(0x5000)
    }
}
