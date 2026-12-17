package org.futo.inputmethod.latin.uix.collections

import java.io.IOException

class CollectionStoreChecks {
    private fun equal(expected: Any?, actual: Any?) = check(expected == actual) { "$expected != $actual" }
    private fun equalBytes(expected: ByteArray, actual: ByteArray?) = check(actual != null && expected.contentEquals(actual))
    private inline fun <reified T : Exception> refuses(block: () -> Unit) {
        try { block() } catch (failure: Exception) {
            if (failure is T) return
            throw failure
        }
        error("Expected ${T::class.java.name}")
    }

    private class Memory : CollectionStorage {
        var bytes: ByteArray? = null
        var fail = false
        override fun read(): ByteArray? = bytes?.copyOf()
        override fun replace(bytes: ByteArray) {
            if (fail) throw IOException("write failed")
            this.bytes = bytes.copyOf()
        }
    }
    private val storage = Memory()
    private var serial = 0
    private val store = CollectionStore(storage) { "collection-${++serial}" }
    private val emoji = CollectionEntry(CollectionKind.EMOJI_SEQUENCE, "emoji-1")
    private val sticker = CollectionEntry(CollectionKind.STICKER, "sticker-1")

    fun revokedMetadataWriteAndNestedScopeIsolation() {
        val live = java.util.concurrent.atomic.AtomicBoolean(true)
        var committed: ByteArray? = null
        var stageRevokes = false
        val stagingStorage = object : CollectionStorage {
            override fun read() = committed?.copyOf()
            override fun replace(bytes: ByteArray) { committed = bytes.copyOf() }
            override fun replaceAuthorized(bytes: ByteArray, permitted: () -> Boolean) {
                check(permitted())
                if (stageRevokes) live.set(false)
                check(permitted()) // staging completed; publication has not started
                replace(bytes)
            }
        }
        val scoped = CollectionStore(stagingStorage) { "scoped" }
        val id = scoped.create("Original")
        val before = committed!!.copyOf()
        stageRevokes = true
        refuses<IllegalStateException> { scoped.withAuthorization(live::get) { it.rename(id, "Revoked") } }
        equalBytes(before, committed)
        stageRevokes = false
        live.set(true)
        scoped.withAuthorization(live::get) { outer ->
            refuses<IllegalStateException> { outer.withAuthorization({ false }) { it.rename(id, "Forbidden") } }
            outer.rename(id, "Authorized")
        }
        equal("Authorized", scoped.snapshot().single().name)
        live.set(false)
        // A failed scope must not poison an independent successor.
        scoped.rename(id, "Successor")
        equal("Successor", scoped.snapshot().single().name)
    }

    fun revokedBackupAndBatchCannotPublish() {
        val id = store.create("Original")
        val before = store.library()
        val old = storage.bytes!!.copyOf()
        val merged = before.copy(collections = before.collections.map { it.copy(name = "Restored") })
        refuses<IllegalStateException> { store.commitBackupMerge(before, merged) { false } }
        equalBytes(old, storage.bytes)
        val stickerId = "a".repeat(64)
        refuses<IllegalStateException> { store.applyStickerBatch(before, listOf(stickerId), StickerBatchChange.Favorite(true)) { false } }
        equalBytes(old, storage.bytes)
        store.rename(id, "Successor")
        equal("Successor", store.snapshot().single().name)
    }

    fun createRenameReorderPersist() {
        val a = store.create("First")
        val b = store.create(" Second ")
        store.rename(a, "Renamed")
        store.reorder(b, 0)
        equal(listOf("Second", "Renamed"), CollectionStore(storage).snapshot().map { it.name })
    }

    fun membershipAndMove() {
        val a = store.create("A")
        val b = store.create("B")
        store.add(a, emoji)
        store.add(a, emoji)
        store.add(a, sticker)
        store.reorderEntry(a, sticker, 0)
        equal(listOf(sticker, emoji), store.snapshot()[0].entries)
        store.moveEntry(a, b, sticker)
        equal(listOf(sticker), store.snapshot()[1].entries)
        store.delete(a)
        equal(listOf(sticker), store.snapshot().single().entries)
        store.remove(b, sticker)
        check(store.snapshot().single().entries.isEmpty())
    }

    fun duplicateNamesAndMovesAreAtomic() {
        val a = store.create("A")
        val b = store.create("B")
        store.add(a, emoji)
        store.add(b, emoji)
        val old = storage.bytes!!
        refuses<IllegalArgumentException> { store.rename(a, "B") }
        refuses<IllegalArgumentException> { store.moveEntry(a, b, emoji) }
        equalBytes(old, storage.bytes)
    }

    fun failedWriteAndCorruptionPreserveRecord() {
        val a = store.create("A")
        val old = storage.bytes!!
        storage.fail = true
        refuses<IOException> { store.rename(a, "B") }
        equalBytes(old, storage.bytes)
        storage.fail = false
        storage.bytes = old + byteArrayOf(0)
        refuses<IllegalArgumentException> { store.create("C") }
        equalBytes(old + byteArrayOf(0), storage.bytes)
    }

    fun invalidIdsNamesAndIndices() {
        refuses<IllegalArgumentException> { CollectionEntry(CollectionKind.STICKER, "../file") }
        refuses<IllegalArgumentException> { store.create(" ") }
        val a = store.create("A")
        refuses<IllegalArgumentException> { store.reorder(a, 1) }
        refuses<IllegalArgumentException> { store.delete("missing") }
    }

    fun concurrentWritesPreserveMembership() {
        val id = store.create("Concurrent")
        val pool = java.util.concurrent.Executors.newFixedThreadPool(4)
        try {
            val tasks = (1..40).map { n -> pool.submit { store.add(id, CollectionEntry(CollectionKind.STICKER, "s-$n")) } }
            tasks.forEach { it.get(10, java.util.concurrent.TimeUnit.SECONDS) }
            equal(40, store.snapshot().single().entries.size)
        } finally { pool.shutdownNow() }
    }

    fun invalidAndUnsupportedBytesAreNotRewritten() {
        for (raw in listOf(byteArrayOf(0), byteArrayOf(0x46, 0x58, 0x43, 0x32, 0, 0, 0, 0))) {
            storage.bytes = raw
            try { store.create("A"); error("Invalid state accepted") } catch (failure: Exception) {
                check(failure is IllegalArgumentException || failure is java.io.EOFException)
            }
            equalBytes(raw, storage.bytes)
        }
    }
    fun standardStickerCapabilityPolicy() {
        val policy = org.futo.inputmethod.latin.uix.stickers.StickerDeliveryPolicy
        equal(org.futo.inputmethod.latin.uix.stickers.StickerDeliveryPolicy.Profile.INSTAGRAM_STANDARD_ONLY,
            policy.profile("com.instagram.android"))
        equal(org.futo.inputmethod.latin.uix.stickers.StickerDeliveryPolicy.Profile.STANDARD,
            policy.profile("com.example.editor"))
        for (packageName in listOf("com.instagram.android", "com.example.editor")) {
            check(policy.accepts(packageName, 35, listOf("image/png"), "image/png", false))
            check(policy.accepts(packageName, 35, listOf("image/*"), "image/webp", false))
            check(policy.accepts(packageName, 35, listOf("*/*"), "image/jpeg", false))
            check(!policy.accepts(packageName, 24, listOf("image/*"), "image/png", false))
            check(!policy.accepts(packageName, 35, emptyList(), "image/png", false))
            check(!policy.accepts(packageName, 35, listOf("image/jpeg"), "image/png", false))
            check(!policy.accepts(packageName, 35, listOf("image/*"), "image/webp", true))
            check(!policy.accepts(packageName, 35, listOf("image/*"), "image/gif", false))
            check(!policy.accepts(packageName, 35, listOf("*/*"), "text/plain", false))
        }
        check(!policy.accepts("", 35, listOf("image/*"), "image/png", false))
    }
    fun animatedEditorCompatibility() {
        val policy = org.futo.inputmethod.latin.uix.stickers.StickerDeliveryPolicy
        val generic = "com.example.editor"
        for (mime in listOf("image/gif", "image/webp")) {
            check(policy.accepts(generic, 25, listOf(mime), mime, true))
            check(!policy.accepts(generic, 24, listOf(mime), mime, true))
            check(!policy.accepts(generic, 35, listOf("image/*", "*/*"), mime, true))
            check(!policy.accepts("com.instagram.android",35,listOf(mime),mime,true))
        }
        check(policy.accepts(generic,35,listOf("image/gif"),"image/gif",false))
        check(!policy.accepts("com.instagram.android",35,listOf("image/gif"),"image/gif",false))
        check(!policy.accepts(generic,35,listOf("image/png"),"image/png",true))
        check(!policy.accepts(generic,35,listOf("image/jpeg"),"image/jpeg",true))
    }
    fun explicitNativeStickerCapabilityPolicy() {
        val policy = org.futo.inputmethod.latin.uix.stickers.StickerDeliveryPolicy
        val token = "01234567-89ab-4cde-8fab-0123456789ab"
        val pkg = "com.instagram.android"
        val native = listOf("image/*", policy.NATIVE_MIME)
        check(policy.nativeAvailable(pkg, 35, native, token))
        for (mime in listOf("image/png", "image/webp")) check(policy.acceptsNative(pkg, 35, native, token, mime, false))
        for (mime in listOf("image/gif", "image/jpeg", "text/plain", policy.NATIVE_MIME)) {
            check(!policy.acceptsNative(pkg, 35, native, token, mime, false))
        }
        check(!policy.acceptsNative(pkg, 35, native, token, "image/webp", true))
        check(!policy.nativeAvailable(pkg, 32, native, token))
        check(!policy.nativeAvailable("com.other.editor", 35, native, token))
        for (bad in listOf(null, "", "not-a-uuid", token.uppercase())) check(!policy.nativeAvailable(pkg, 35, native, bad))
        for (types in listOf(emptyList(), listOf("image/*"), listOf("*/*"), listOf("application/*"))) {
            check(!policy.nativeAvailable(pkg, 35, types, token))
        }
        check(!policy.accepts(pkg, 35, listOf(policy.NATIVE_MIME), "image/png", false))
        check(policy.accepts(pkg, 35, native, "image/png", false))
    }

}
