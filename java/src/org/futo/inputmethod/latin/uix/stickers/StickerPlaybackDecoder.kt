package org.futo.inputmethod.latin.uix.stickers

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Native decoders may not be interruptible. Never release the single lane until a native call
 * returns, and reject even a successful return after the original request has been revoked. */
internal class StickerPlaybackDecoder(private val dispatcher: CoroutineDispatcher = Dispatchers.IO) {
    private val lane = Mutex()
    suspend fun <T> load(authorized: () -> Boolean, decode: (() -> Boolean) -> T): T {
        val job = currentCoroutineContext()
        val permitted = { job.isActive && authorized() }
        fun guard() { job.ensureActive(); check(authorized()) }
        try {
            return lane.withLock {
                guard()
                withContext(dispatcher) {
                    guard()
                    decode(permitted).also { guard() }
                }.also { guard() }
            }
        } catch (failure: Exception) {
            // A repository/native guard can throw on cancellation before control returns
            // here. Preserve structured cancellation rather than fail the parent scope.
            job.ensureActive()
            throw failure
        }
    }
}
