package org.futo.inputmethod.latin.uix.collections

/** Shared standalone and hosted JVM test of production metadata transaction semantics. */
class StickerBatchChecks {
    fun atomicOperations() {
        val a = "a".repeat(64)
        val b = "b".repeat(64)
        val c = "c".repeat(64)
        val ae = CollectionEntry(CollectionKind.STICKER, a)
        val be = CollectionEntry(CollectionKind.STICKER, b)
        val seq = CollectionEntry(CollectionKind.EMOJI_SEQUENCE, "sequence")
        val source = KeyboardCollection("source", "Source", listOf(ae, seq, be))
        val dest = KeyboardCollection("dest", "Destination", listOf(ae))
        val start = SequenceLibrary(listOf(source, dest), stickers = StickerShelf(mapOf(a to StickerDetails("label", false, listOf("tag")))))
        class Memory : CollectionStorage {
            var bytes = CollectionCodec.encode(start)
            var writes = 0
            var fail = false
            override fun read() = bytes
            override fun replace(bytes: ByteArray) { if (fail) error("injected write failure"); this.bytes = bytes; writes++ }
        }
        fun rejected(block: () -> Unit) { check(runCatching(block).isFailure) }
        val storage = Memory()
        val store = CollectionStore(storage) { "new" }
        store.applyStickerBatch(start, listOf(a, b), StickerBatchChange.Favorite(true)) { true }
        check(storage.writes == 1 && store.library().stickers.details[a] == StickerDetails("label", true, listOf("tag")))
        check(store.library().stickers.details[b]?.favorite == true)
        val favorites = store.library()
        store.applyStickerBatch(favorites, listOf(a, b), StickerBatchChange.Favorite(true)) { true }
        check(storage.writes == 1)
        rejected { store.applyStickerBatch(start, listOf(a), StickerBatchChange.Favorite(false)) { true } }
        rejected { store.applyStickerBatch(favorites, listOf(a, a), StickerBatchChange.Favorite(false)) { true } }
        rejected { store.applyStickerBatch(favorites, listOf(a, c), StickerBatchChange.Membership("source", "dest")) { true } }
        check(storage.writes == 1 && store.library() == favorites)
        var guards = 0
        rejected { store.applyStickerBatch(favorites, listOf(a, b), StickerBatchChange.Favorite(false)) { ++guards == 1 } }
        check(storage.writes == 1 && store.library() == favorites)
        store.applyStickerBatch(favorites, listOf(a, b), StickerBatchChange.Membership("source", "dest")) { true }
        val moved = store.library()
        check(storage.writes == 2 && moved.collections[0].entries == listOf(seq) && moved.collections[1].entries == listOf(ae, be))
        store.applyStickerBatch(moved, listOf(a, b), StickerBatchChange.NewPack("New")) { true }
        val created = store.library()
        check(storage.writes == 3 && created.collections.last().entries == listOf(ae, be))
        rejected { store.applyStickerBatch(created, listOf(a), StickerBatchChange.NewPack("New")) { true } }
        rejected { store.applyStickerBatch(created, listOf(a), StickerBatchChange.Membership("dest", "missing")) { true } }
        storage.fail = true
        rejected { store.applyStickerBatch(created, listOf(a, b), StickerBatchChange.Membership("dest", null)) { true } }
        check(storage.writes == 3 && store.library() == created)
        storage.fail = false
        store.applyStickerBatch(created, listOf(a, b), StickerBatchChange.Membership("dest", null)) { true }
        check(storage.writes == 4 && store.library().collections[1].entries.isEmpty())
        val before = store.library()
        store.applyStickerBatch(before, listOf(a, b), StickerBatchChange.Favorite(false)) { true }
        check(storage.writes == 5 && store.library().stickers.details[a] == StickerDetails("label", false, listOf("tag")) && b !in store.library().stickers.details)
        println("PASS: batch atomicity, idempotence, stale and invalid selection, authorization, mixed membership, duplicate destination, new pack, storage failure, removal and favorite preservation")
    }
}
