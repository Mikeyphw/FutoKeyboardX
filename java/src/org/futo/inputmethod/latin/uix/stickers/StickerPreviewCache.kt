package org.futo.inputmethod.latin.uix.stickers

/** Retained references only: evictions must never recycle resources owned by renderers.
 * Identity-bound tickets cover outstanding requests, including results waiting for UI publication.
 * Callers must verify the original before get/put, and serialize the actual decode lane. */
internal class StickerPreviewCache<K, V : Any>(
    private val maxBytes: Long,
    private val maxEntries: Int,
    private val maxRequests: Int = 512,
    private val weight: (V) -> Long
) {
    init { require(maxBytes > 0 && maxEntries > 0 && maxRequests > 0) }
    private class Entry<V>(val value: V, val bytes: Long) {
        val identity = Any()
        var hits = 0L
    }
    private val entries = LinkedHashMap<K, Entry<V>>(16, 0.75f, true)
    private var bytes = 0L
    class Ticket<K> internal constructor(internal val key: K) { internal var valid = true }
    private val requests = HashSet<Ticket<K>>()
    data class Snapshot(val entries: Int, val bytes: Long)
    /** Opaque diagnostic identity and verified lookup count; never exposes pixel references. */
    data class EntryState(val identity: Any, val hits: Long)
    @Synchronized fun ticket(key: K): Ticket<K> {
        check(requests.size < maxRequests) { "Too many pending sticker previews" }
        return Ticket(key).also { requests.add(it) }
    }
    @Synchronized fun finish(ticket: Ticket<K>) { requests.remove(ticket) }
    @Synchronized fun current(ticket: Ticket<K>): Boolean = ticket in requests && ticket.valid
    @Synchronized fun get(ticket: Ticket<K>): V? {
        if (!current(ticket)) return null
        val entry = entries[ticket.key] ?: return null
        if (entry.hits < Long.MAX_VALUE) entry.hits++
        return entry.value
    }
    @Synchronized fun put(ticket: Ticket<K>, value: V): Boolean {
        val key = ticket.key
        if (!current(ticket)) return false
        val cost = weight(value)
        require(cost > 0)
        if (cost > maxBytes) return false
        entries.remove(key)?.let { bytes -= it.bytes }
        // Make room before addition; no overflow even for a Long.MAX_VALUE budget.
        while (entries.size >= maxEntries || bytes > maxBytes - cost) {
            val iterator = entries.entries.iterator()
            val eldest = iterator.next()
            bytes -= eldest.value.bytes
            iterator.remove()
        }
        entries[key] = Entry(value, cost)
        bytes += cost
        return true
    }
    @Synchronized fun invalidate(matches: (K) -> Boolean) {
        // Invalidated tickets remain counted until their suspended/active callers finish.
        requests.forEach { if (matches(it.key)) it.valid = false }
        val iterator = entries.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (matches(entry.key)) { bytes -= entry.value.bytes; iterator.remove() }
        }
    }
    @Synchronized fun clear() = invalidate { true }
    @Synchronized fun publish(ticket: Ticket<K>, authorized: () -> Boolean, deliver: () -> Unit): Boolean {
        if (!current(ticket) || !authorized()) return false
        deliver()
        return true
    }
    @Synchronized fun snapshot() = Snapshot(entries.size, bytes)
    @Synchronized fun entryState(key: K): EntryState? = entries.entries.firstOrNull { it.key == key }?.value?.let {
        EntryState(it.identity, it.hits)
    }
}
