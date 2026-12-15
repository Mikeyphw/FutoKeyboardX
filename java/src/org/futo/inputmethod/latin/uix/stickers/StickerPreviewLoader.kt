package org.futo.inputmethod.latin.uix.stickers

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** One cancellable admission lane for still previews. The verified read owns its source until
 * the callback returns; neither cache hits nor misses bypass this read. The caller's context
 * receives the result only while its original ticket is valid. */
internal class StickerPreviewLoader<K, S, V : Any>(
    private val cache: StickerPreviewCache<K, V>,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    private val lane = Mutex()

    suspend fun load(key: K, authorized: () -> Boolean,
                     readVerified: (() -> Boolean, (S) -> V) -> V,
                     decode: (S) -> V, deliver: (V) -> Unit): Boolean {
        val ticket = cache.ticket(key)
        val job = currentCoroutineContext()
        val permitted = { job.isActive && authorized() && cache.current(ticket) }
        try {
            val value = lane.withLock {
                check(permitted()) { "Sticker preview revoked" }
                withContext(dispatcher) {
                    readVerified(permitted) { original ->
                        check(permitted())
                        cache.get(ticket) ?: decode(original).also { decoded ->
                            check(cache.publish(ticket, permitted) {
                                check(cache.put(ticket, decoded)) { "Sticker preview exceeds cache budget" }
                            }) { "Sticker preview invalidated" }
                        }
                    }
                }
            }
            // The decoder and repository may have returned before a lock/delete/trim event.
            return cache.publish(ticket, permitted) { deliver(value) }
        } finally { cache.finish(ticket) }
    }
}
