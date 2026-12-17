package org.futo.inputmethod.latin.uix.collections

import java.util.UUID

/** Internal activity launches carry a one-use, process-local ticket. Even if Android restores
 * an old Intent without a saved-state Bundle, a new process has no matching admission. */
internal class PrivateActivityAdmissions(private val now: () -> Long,
                                         private val nonce: () -> String = { UUID.randomUUID().toString() },
                                         private val limit: Int = 64, private val ttlMillis: Long = 120_000) {
    private data class Admission(val component: String, val issued: Long)
    private val pending = mutableMapOf<String, Admission>()
    init { require(limit > 0 && ttlMillis > 0) }
    private fun live(admission: Admission, time: Long) = time - admission.issued in 0 until ttlMillis

    @Synchronized fun issue(component: String): String {
        require(component.isNotBlank())
        val time = now()
        pending.entries.removeAll { !live(it.value, time) }
        check(pending.size < limit) { "Too many pending private activity launches" }
        val ticket = nonce()
        check(ticket.isNotBlank() && ticket !in pending)
        pending[ticket] = Admission(component, time)
        return ticket
    }

    @Synchronized fun consume(ticket: String?, component: String): Boolean {
        val admission = pending.remove(ticket) ?: return false
        return admission.component == component && live(admission, now())
    }

    @Synchronized fun cancel(ticket: String?) { pending.remove(ticket) }
}
