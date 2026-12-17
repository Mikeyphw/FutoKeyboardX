package org.futo.inputmethod.latin.uix.stickers

import kotlinx.coroutines.*
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicBoolean

class StickerPlaybackChecks {
    fun successorAndOwnerIsolation() {
        val requests = StickerPlaybackRequests()
        val manager = Any(); val ime = Any()
        val ended = mutableListOf<StickerPlaybackRequests.Request>()
        val first = requests.begin(manager, "same", ended::add)
        val next = requests.begin(ime, "same", ended::add)
        check(ended == listOf(first) && !requests.current(first) && requests.current(next))
        requests.stop(first); requests.stopOwner(manager)
        check(ended == listOf(first) && requests.current(next))
        requests.stopOwner(ime); requests.stop(next)
        check(ended == listOf(first, next) && !requests.current(next))
        val fresh = requests.begin(ime, "same", ended::add)
        requests.stopRecord("other"); check(requests.current(fresh))
        requests.stopRecord("same"); check(ended.last() === fresh && !requests.current(fresh))
        val after = requests.begin(ime, "same", ended::add)
        requests.stopAll(); check(!requests.current(after) && ended.last() === after)
    }

    fun revocationCallbackCannotConsumeSuccessor() {
        val requests = StickerPlaybackRequests()
        val owner = Any()
        val first = requests.begin(owner, "a") { old -> requests.stop(old) }
        val next = requests.begin(owner, "a") { }
        check(!requests.current(first) && requests.current(next))
        requests.stop(first); check(requests.current(next))
        requests.stopAll(); check(!requests.current(next))
    }

    fun decoderCancellationAndStaleReturn() = runBlocking {
        withTimeout(10_000L) {
            val requests = StickerPlaybackRequests()
            val loader = StickerPlaybackDecoder()
            val entered = CountDownLatch(1); val release = CountDownLatch(1)
            val active = AtomicInteger(); val decodes = AtomicInteger()
            val owner = Any()
            val old = requests.begin(owner, "old") { }
            val pending = async(Dispatchers.Default) {
                runCatching { loader.load({ requests.current(old) }) { permitted ->
                    check(permitted() && active.incrementAndGet() == 1)
                    decodes.incrementAndGet(); entered.countDown()
                    try { check(release.await(5, TimeUnit.SECONDS)); "obsolete" }
                    finally { active.decrementAndGet() }
                } }
            }
            try {
                check(entered.await(5, TimeUnit.SECONDS))
                val next = requests.begin(owner, "next") { }
                val queuedStarted = CompletableDeferred<Unit>()
                val queued = async {
                    queuedStarted.complete(Unit)
                    loader.load({ requests.current(next) }) { error("cancelled waiter decoded") }
                }
                queuedStarted.await(); queued.cancelAndJoin()
                val successor = async {
                    loader.load({ requests.current(next) }) { permitted ->
                        check(permitted() && active.incrementAndGet() == 1)
                        decodes.incrementAndGet(); active.decrementAndGet(); "current"
                    }
                }
                release.countDown()
                check(pending.await().isFailure)
                check(successor.await() == "current" && decodes.get() == 2 && active.get() == 0)
            } finally { release.countDown() }
        }
    }

    fun cancellationDuringNativeDecodeRetainsLane() = runBlocking {
        withTimeout(10_000L) {
            val loader = StickerPlaybackDecoder()
            val entered = CountDownLatch(1); val release = CountDownLatch(1)
            val returned = AtomicBoolean(false)
            val old = launch(Dispatchers.Default) {
                loader.load({ true }) {
                    entered.countDown()
                    check(release.await(5, TimeUnit.SECONDS))
                    returned.set(true); "old"
                }
                error("cancelled result escaped")
            }
            try {
                check(entered.await(5, TimeUnit.SECONDS))
                old.cancel()
                val next = async { loader.load({ true }) { check(returned.get()); "next" } }
                yield(); check(!next.isCompleted)
                release.countDown(); old.join(); check(old.isCancelled && next.await() == "next")
                check(runCatching { loader.load({ false }) { error("revoked decode") } }.isFailure)
            } finally { release.countDown() }
        }
    }
}
