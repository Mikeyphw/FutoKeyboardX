package org.futo.inputmethod.latin.uix.stickers

import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicBoolean
import java.io.File
import java.nio.file.Files
import java.util.Base64
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class StickerPreviewCacheChecks {
    private class Value(val bytes: Long)
    private fun cache(bytes: Long = 8L * 1024 * 1024, entries: Int = 128, requests: Int = 512) =
        StickerPreviewCache<Pair<String, Int>, Value>(bytes, entries, requests) { it.bytes }
    private fun <K, V : Any> StickerPreviewCache<K, V>.store(key: K, value: V) {
        val t = ticket(key); try { check(put(t, value)) } finally { finish(t) }
    }
    private fun <K, V : Any> StickerPreviewCache<K, V>.lookup(key: K): V? {
        val t = ticket(key); return try { get(t) } finally { finish(t) }
    }
    private inline fun refuses(block: () -> Unit) {
        var refused = false
        try { block() } catch (_: IllegalStateException) { refused = true }
        check(refused)
    }
    fun entryAndByteBudgets() {
        val c = cache()
        val value = Value(160L * 160 * 4)
        repeat(256) { c.store("$it" to 160, value); check(c.snapshot().bytes <= 8L * 1024 * 1024) }
        check(c.snapshot().entries == 81 && c.snapshot().bytes == 81 * value.bytes)
        check(c.lookup("0" to 160) == null)
        check(c.lookup("255" to 160) === value)
        c.clear()
        repeat(256) { c.store("$it" to 160, Value(4)) }
        check(c.snapshot().entries == 128 && c.snapshot().bytes == 512L)
        val t = c.ticket("oversize" to 512)
        try { check(!c.put(t, Value(8L * 1024 * 1024 + 1))); check(c.snapshot().entries == 128) }
        finally { c.finish(t) }
        c.clear(); check(c.snapshot().entries == 0 && c.snapshot().bytes == 0L)
        val large = cache(Long.MAX_VALUE, 2)
        large.store("a" to 1, Value(Long.MAX_VALUE)); large.store("b" to 1, Value(1))
        check(large.snapshot().bytes == 1L)
    }
    fun lruAndPreviewSizeIdentity() {
        val c = cache(12, 3)
        val renderer = Value(4)
        c.store("a" to 160, renderer); c.store("a" to 512, Value(4)); c.store("b" to 160, Value(4))
        val before = requireNotNull(c.entryState("a" to 160))
        check(c.lookup("a" to 160) === renderer)
        val after = requireNotNull(c.entryState("a" to 160))
        check(after.identity === before.identity && after.hits == before.hits + 1)
        c.store("c" to 160, Value(4))
        check(c.lookup("a" to 512) == null && c.lookup("a" to 160) === renderer)
        c.store("a" to 160, Value(8))
        check(c.snapshot().entries == 2 && c.snapshot().bytes == 12L)
        c.clear(); check(renderer.bytes == 4L)
    }
    fun deletionAndRevocationTickets() {
        val c = cache()
        val small = c.ticket("a" to 160); val large = c.ticket("a" to 512); val other = c.ticket("b" to 160)
        val value = Value(20); check(c.put(small, value) && c.put(large, value) && c.put(other, value))
        c.invalidate { it.first == "a" }
        check(c.snapshot().entries == 1 && c.snapshot().bytes == 20L)
        for (t in listOf(small, large)) {
            check(!c.current(t) && c.get(t) == null && !c.put(t, value))
            check(!c.publish(t, { true }) { error("stale delivery") })
        }
        check(c.current(other) && c.get(other) === value)
        val successor = c.ticket("a" to 160)
        check(c.put(successor, value)); c.finish(small)
        check(c.current(successor)); check(!c.publish(successor, { false }) { error("unauthorized delivery") })
        c.clear(); check(!c.publish(successor, { true }) { error("post-clear delivery") })
        for (t in listOf(large, other, successor)) c.finish(t)
    }
    fun outstandingBoundAndRaces() {
        val c = cache(requests = 2)
        val t = c.ticket("a" to 1); val second = c.ticket("b" to 1)
        c.clear(); refuses { c.ticket("c" to 1) }
        c.finish(second); val successor = c.ticket("a" to 1)
        val started = CountDownLatch(1); val release = CountDownLatch(1)
        val worker = Executors.newSingleThreadExecutor()
        try {
            val pending = worker.submit<Boolean> {
                started.countDown(); check(release.await(5, TimeUnit.SECONDS))
                c.put(t, Value(1)) || c.publish(t, { true }) { error("stale publication") }
            }
            check(started.await(5, TimeUnit.SECONDS))
            check(c.put(successor, Value(2)))
            release.countDown(); check(!pending.get(5, TimeUnit.SECONDS))
            check(c.get(successor)?.bytes == 2L)
        } finally { release.countDown(); worker.shutdownNow(); c.finish(t); c.finish(successor) }
        check(!c.current(successor))
    }
    fun originalVerificationAndDeleteFailure() {
        val root = Files.createTempDirectory("sticker-preview-cache-").toFile()
        val c = cache()
        val bytes = Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAACAAAAAQCAYAAAB3AH1ZAAAAK0lEQVR4nO3OMQEAAAiEQDS5zXUwxC9QgCsAliFUJ+cPCCdAgAABAgTEAQfbUgMeWOxQ6AAAAABJRU5ErkJggg==")
        var failSync = false
        try {
            val repo = StickerRepository(root, { true }, { _, _ -> }, { check(!failSync) },
                onDeleted = { id -> c.invalidate { it.first == id } })
            val record = repo.importSticker(bytes.inputStream(), "image/png").record
            val key = record.id to 160
            val t = c.ticket(key)
            var decodes = 0
            fun load(): Value = repo.read(record, { c.current(t) }) {
                c.get(t) ?: Value(4).also { decodes++; check(c.put(t, it)) }
            }
            val first = load(); check(load() === first && decodes == 1)
            val original = File(root, "${record.id}/original")
            check(original.readBytes().contentEquals(bytes))
            var inspections = 0
            refuses { StickerMedia.inspect(original, authorized = { ++inspections < 3 }) }
            check(inspections >= 3)
            original.writeBytes(bytes.copyOf().also { it[40] = (it[40].toInt() xor 1).toByte() })
            refuses { load() }; check(decodes == 1)
            original.writeBytes(bytes)
            refuses { repo.read(record, { false }) { error("revoked read") } }
            failSync = true
            refuses { repo.delete(record) }
            check(c.snapshot().entries == 0 && !c.current(t))
            check(!original.exists() && !c.put(t, first))
            c.finish(t)
        } finally { check(root.deleteRecursively()) }
    }
    fun realLoaderSharesVerifiedDecode() = runBlocking {
        withTimeout(10_000L) {
            val c = cache()
            val loader = StickerPreviewLoader<Pair<String, Int>, Unit, Value>(c)
            val verified = AtomicInteger(); val decoded = AtomicInteger(); val active = AtomicInteger()
            val key = "same" to 160
            suspend fun load(key: Pair<String, Int>): Value {
                var result: Value? = null
                check(loader.load(key, { true }, { permitted, consume ->
                    check(permitted() && active.incrementAndGet() == 1)
                    try { verified.incrementAndGet(); consume(Unit) } finally { active.decrementAndGet() }
                }, { decoded.incrementAndGet(); Value(4) }) { result = it })
                return requireNotNull(result)
            }
            val work = List(64) { async { load(key) } }
            val first = work.first().await()
            work.forEach { check(it.await() === first) }
            check(verified.get() == 64 && decoded.get() == 1 && c.snapshot().entries == 1)
            check(load("same" to 512) !== first && decoded.get() == 2)
        }
    }
    fun realLoaderCancellationAndInvalidation() = runBlocking {
        withTimeout(10_000L) {
            val c = cache()
            val loader = StickerPreviewLoader<Pair<String, Int>, Unit, Value>(c)
            val entered = CountDownLatch(1); val release = CountDownLatch(1)
            val decoded = AtomicInteger(); val delivered = AtomicInteger()
            val active = AtomicBoolean(true)
            val key = "record" to 160
            val old = async {
                runCatching { loader.load(key, { active.get() }, { _, consume -> consume(Unit) }, {
                    decoded.incrementAndGet(); entered.countDown(); check(release.await(5, TimeUnit.SECONDS)); Value(4)
                }) { delivered.incrementAndGet() } }
            }
            // Do not block the runBlocking event loop waiting for the async child to start.
            try {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { check(entered.await(5, TimeUnit.SECONDS)) }
                val queued = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { loader.load("queued" to 160, { true }, { _, consume -> consume(Unit) },
                    { error("cancelled queued decoder ran") }) { error("cancelled queued result delivered") } }
                queued.cancelAndJoin()
                c.invalidate { it.first == "record" }
                active.set(false)
                release.countDown()
                check(old.await().isFailure && delivered.get() == 0 && c.snapshot().entries == 0)
                var successor: Value? = null
                check(loader.load(key, { true }, { _, consume -> consume(Unit) }, { decoded.incrementAndGet(); Value(8) }) { successor = it })
                check(successor?.bytes == 8L && decoded.get() == 2 && c.snapshot().bytes == 8L)
                // Invalidation after the verified read returned its bitmap but before UI delivery.
                check(!loader.load(key, { true }, { _, consume -> consume(Unit).also { c.clear() } },
                    { error("unexpected decode") }) { error("post-read stale publication") })
                check(c.snapshot().entries == 0)
            } finally { release.countDown() }
        }
    }

}
