package org.futo.inputmethod.latin.uix.stickers

/** Process-local exclusive playback. Identity, not a record ID or boolean, owns completion.
 * Callbacks run outside the monitor so repository invalidation never waits on a UI callback. */
internal class StickerPlaybackRequests {
    class Request internal constructor(val owner: Any, val recordId: String, internal val stopped: (Request) -> Unit)
    @Volatile private var active: Request? = null

    fun begin(owner: Any, recordId: String, stopped: (Request) -> Unit): Request {
        val next = Request(owner, recordId, stopped)
        val old = synchronized(this) { active.also { active = next } }
        old?.let { it.stopped(it) }
        return next
    }

    fun current(request: Request): Boolean = active === request
    fun hasRequest(recordId: String): Boolean = active?.recordId == recordId
    fun stop(request: Request) = invalidate { it === request }
    fun stopOwner(owner: Any) = invalidate { it.owner === owner }
    fun stopRecord(recordId: String) = invalidate { it.recordId == recordId }
    fun stopAll() = invalidate { true }

    private fun invalidate(matches: (Request) -> Boolean) {
        val old = synchronized(this) {
            active?.takeIf(matches)?.also { active = null }
        }
        old?.let { it.stopped(it) }
    }
}
