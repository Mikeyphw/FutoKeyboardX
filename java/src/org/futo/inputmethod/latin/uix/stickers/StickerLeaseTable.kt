package org.futo.inputmethod.latin.uix.stickers

import java.util.UUID

/** A bounded, process-local capability roster. A capability never contains an externally supplied path. */
internal data class StickerLease(val token: String, val record: StickerRecord, val recipient: String,
                                val uid: Int, val expires: Long, val nativeEditorToken: String? = null)

internal class StickerLeaseTable(private val clock: () -> Long, private val newToken: () -> String = { UUID.randomUUID().toString() },
                                private val capacity: Int = 64, private val ttl: Long = 120_000) {
    private val entries = linkedMapOf<String, StickerLease>()
    private val claimed = mutableSetOf<String>()
    init { require(capacity in 1..64 && ttl in 1..120_000) }
    private fun prune() {
        val now = clock()
        entries.entries.removeAll { now >= it.value.expires }
        claimed.retainAll(entries.keys)
    }

    @Synchronized fun issue(record: StickerRecord, capability: StickerEditorCapability, uid: Int, native: Boolean = false): StickerLease {
        val binding = if (native) {
            require(capability.acceptsNative(record))
            requireNotNull(capability.nativeEditorToken)
        } else {
            require(capability.accepts(record.media.format.mime, record.media.animated))
            null
        }
        val recipient = capability.packageName
        require(uid >= 0); prune(); check(entries.size < capacity) { "Sticker grant capacity exhausted" }
        val token = newToken()
        check(validToken(token) && token !in entries)
        val now = clock(); require(now >= 0 && now <= Long.MAX_VALUE - ttl)
        return StickerLease(token, record, recipient, uid, now + ttl, binding).also { entries[token] = it }
    }

    @Synchronized fun lookup(token: String, uid: Int, packageName: String?, owner: Boolean): StickerLease? {
        if (!validToken(token)) return null
        prune()
        val entry = entries[token] ?: return null
        return entry.takeIf { owner || (uid == it.uid && packageName == it.recipient) }
    }

    /** One dispatch attempt per opaque URI. The recipient may still read the granted original.
     * Native and ordinary leases are not interchangeable, including after a new editor capture. */
    @Synchronized fun claim(token: String, uid: Int, packageName: String, nativeEditorToken: String?): StickerLease? {
        val entry = lookup(token, uid, packageName, false) ?: return null
        if (entry.nativeEditorToken != nativeEditorToken || !claimed.add(token)) return null
        return entry
    }

    @Synchronized fun revoke(token: String) { entries.remove(token); claimed.remove(token) }
    @Synchronized fun clear(): List<String> = entries.keys.toList().also { entries.clear(); claimed.clear() }

    companion object {
        private val tokenPattern = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
        fun validToken(token: String) = tokenPattern.matches(token)
    }
}
