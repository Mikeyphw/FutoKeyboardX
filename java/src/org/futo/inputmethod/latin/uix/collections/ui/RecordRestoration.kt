package org.futo.inputmethod.latin.uix.collections.ui

/** In-memory return ticket. Equal record IDs do not make two navigation requests interchangeable. */
internal class RecordRestorationRequest(val recordId: String)

internal fun restorationIndex(request: RecordRestorationRequest, current: RecordRestorationRequest?,
                              ids: List<String>, headerCount: Int, authorized: Boolean): Int? {
    if (!authorized || current !== request || headerCount < 0) return null
    val index = ids.indexOf(request.recordId)
    if (index < 0 || ids.lastIndexOf(request.recordId) != index || index > Int.MAX_VALUE - headerCount) return null
    return headerCount + index
}

/** An obsolete callback must never consume a successor, even for the same record. */
internal fun consumeRestoration(expected: RecordRestorationRequest, current: RecordRestorationRequest?): RecordRestorationRequest? =
    if (current === expected) null else current
