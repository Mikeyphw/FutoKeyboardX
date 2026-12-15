package org.futo.inputmethod.latin.uix.collections

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.util.UUID

/** Collection membership is independent of the referenced media or sequence payload. */
enum class CollectionKind { EMOJI_SEQUENCE, STICKER }

data class CollectionEntry(val kind: CollectionKind, val id: String) {
    init { require(validId(id)) }
}

data class KeyboardCollection(val id: String, val name: String, val entries: List<CollectionEntry>) {
    init {
        require(validId(id))
        require(name.isNotBlank() && name == name.trim() && name.length <= 80 && name.none { it.isISOControl() })
        require(entries.size <= 1024 && entries.distinct().size == entries.size)
    }
}

internal fun validId(id: String): Boolean = id.length in 1..128 &&
    id.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it in "-_." } && id != "." && id != ".."

/** Bounded versioned record. Version 1 is read without rewriting; the first
 * successful mutation atomically upgrades to version 3, retaining sequence data and sticker presentation. */
internal object CollectionCodec {
    private const val V1 = 0x46584331
    private const val V2 = 0x46584332
    private const val V3 = 0x46584333
    private const val MAX_BYTES = 8 * 1024 * 1024
    private const val MAX_COLLECTIONS = 128

    private fun validate(state: SequenceLibrary) {
        val collections = state.collections
        require(collections.size <= MAX_COLLECTIONS)
        require(collections.map { it.id }.distinct().size == collections.size)
        require(collections.map { it.name }.distinct().size == collections.size)
        require(state.sequences.size <= SequenceRecord.MAX_ITEMS)
        val ids = state.sequences.map { it.id }.toSet()
        require(ids.size == state.sequences.size)
        require(state.recents.size <= SequenceRecord.MAX_RECENTS && state.recents.distinct().size == state.recents.size)
        require(state.recents.all { it in ids })
        StickerShelf(state.stickers.details, state.stickers.recents)
    }

    fun encode(state: SequenceLibrary): ByteArray {
        validate(state)
        // Bound allocation before building the byte array (modified UTF uses at most three bytes per UTF-16 unit).
        val upper = state.collections.sumOf { c -> 16L + 3L * (c.id.length + c.name.length) + c.entries.sumOf { 4L + 3L * (it.kind.name.length + it.id.length) } } +
            state.sequences.sumOf { 7L + 3L * (it.id.length + it.label.length + it.text.length) } +
            state.recents.sumOf { 2L + 3L * it.length } +
            state.stickers.details.entries.sumOf { 11L + 3L * (it.key.length + it.value.label.length) + it.value.tags.sumOf { tag -> 2L + 3L * tag.length } } +
            state.stickers.recents.sumOf { 2L + 3L * it.length } + 56L
        require(upper <= MAX_BYTES) { "Collection and sequence storage limit reached" }
        val output = ByteArrayOutputStream()
        DataOutputStream(output).use { stream ->
            stream.writeInt(V3)
            stream.writeInt(state.collections.size)
            state.collections.forEach { collection ->
                stream.writeUTF(collection.id)
                stream.writeUTF(collection.name)
                stream.writeInt(collection.entries.size)
                collection.entries.forEach { entry ->
                    stream.writeUTF(entry.kind.name)
                    stream.writeUTF(entry.id)
                }
            }
            stream.writeInt(state.sequences.size)
            state.sequences.forEach { record ->
                stream.writeUTF(record.id)
                stream.writeUTF(record.label)
                stream.writeUTF(record.text)
                stream.writeBoolean(record.favorite)
            }
            stream.writeInt(state.recents.size)
            state.recents.forEach(stream::writeUTF)
            stream.writeInt(state.stickers.details.size)
            state.stickers.details.toSortedMap().forEach { (id, details) ->
                stream.writeUTF(id); stream.writeUTF(details.label); stream.writeBoolean(details.favorite)
                stream.writeInt(details.tags.size); details.tags.forEach(stream::writeUTF)
            }
            stream.writeInt(state.stickers.recents.size)
            state.stickers.recents.forEach(stream::writeUTF)
        }
        val bytes = output.toByteArray()
        return (bytes + java.security.MessageDigest.getInstance("SHA-256").digest(bytes)).also { require(it.size <= MAX_BYTES) }
    }

    fun decode(bytes: ByteArray): SequenceLibrary {
        require(bytes.size in 8..MAX_BYTES)
        val magic = java.nio.ByteBuffer.wrap(bytes).int
        require(magic == V1 || magic == V2 || magic == V3) { "Unsupported collection format" }
        val data = if (magic != V1) {
            require(bytes.size >= 48)
            val body = bytes.copyOf(bytes.size - 32)
            require(java.security.MessageDigest.isEqual(java.security.MessageDigest.getInstance("SHA-256").digest(body), bytes.copyOfRange(bytes.size - 32, bytes.size))) { "Collection integrity check failed" }
            body
        } else bytes
        return DataInputStream(ByteArrayInputStream(data)).use { stream ->
            require(stream.readInt() == magic)
            val count = stream.readInt()
            require(count in 0..MAX_COLLECTIONS)
            val collections = List(count) {
                val id = stream.readUTF()
                val name = stream.readUTF()
                val entries = stream.readInt()
                require(entries in 0..1024)
                KeyboardCollection(id, name, List(entries) {
                    CollectionEntry(CollectionKind.valueOf(stream.readUTF()), stream.readUTF())
                })
            }
            val sequences = if (magic != V1) {
                val size = stream.readInt()
                require(size in 0..SequenceRecord.MAX_ITEMS)
                List(size) {
                    val id = stream.readUTF(); val label = stream.readUTF(); val text = stream.readUTF()
                    val favorite = stream.readUnsignedByte()
                    require(favorite in 0..1)
                    SequenceRecord(id, label, text, favorite == 1)
                }
            } else emptyList()
            val recents = if (magic != V1) {
                val size = stream.readInt()
                require(size in 0..SequenceRecord.MAX_RECENTS)
                List(size) { stream.readUTF() }
            } else emptyList()
            val stickers = if (magic == V3) {
                val size = stream.readInt(); require(size in 0..StickerShelf.MAX_ITEMS)
                val details = linkedMapOf<String, StickerDetails>()
                repeat(size) {
                    val id = stream.readUTF(); val label = stream.readUTF(); val favorite = stream.readUnsignedByte()
                    require(favorite in 0..1 && id !in details)
                    val tagCount = stream.readInt(); require(tagCount in 0..16)
                    details[id] = StickerDetails(label, favorite == 1, List(tagCount) { stream.readUTF() })
                }
                val recentSize = stream.readInt(); require(recentSize in 0..StickerShelf.MAX_RECENTS)
                StickerShelf(details, List(recentSize) { stream.readUTF() })
            } else StickerShelf()
            SequenceLibrary(collections, sequences, recents, stickers).also { validate(it); require(stream.read() == -1) }
        }
    }
}

/** Implementations must atomically replace the complete record or preserve the old one. */
interface CollectionStorage {
    fun read(): ByteArray?
    fun replace(bytes: ByteArray)
    // Production storage checks the permit again after staging and before atomic publication.
    fun replaceAuthorized(bytes: ByteArray, permitted: () -> Boolean) {
        check(permitted()); replace(bytes)
    }
}

/** Use a single instance per storage location. All changes read and commit under one lock. */
class CollectionStore(private val storage: CollectionStorage, private val newId: () -> String = { UUID.randomUUID().toString() }) {
    private var permit: () -> Boolean = { true }

    /** Scope a worker's authorization to operations performed while holding the store lock.
     * Nested scopes can only narrow authority, and exceptions cannot leak it to a successor. */
    @Synchronized internal fun <T> withAuthorization(authorized: () -> Boolean, action: (CollectionStore) -> T): T {
        val previous = permit
        permit = { previous() && authorized() }
        try { check(permit()); return action(this) } finally { permit = previous }
    }

    @Synchronized fun library(): SequenceLibrary {
        check(permit())
        val state = storage.read()?.let(CollectionCodec::decode) ?: SequenceLibrary()
        check(permit())
        return state
    }

    private fun replace(state: SequenceLibrary, authorized: () -> Boolean = { true }) {
        val encoded = CollectionCodec.encode(state)
        val current = { permit() && authorized() }
        check(current())
        storage.replaceAuthorized(encoded, current)
    }
    @Synchronized fun snapshot(): List<KeyboardCollection> = library().collections

    /** The backup engine holds the repository and store locks in that order. */
    @Synchronized internal fun commitBackupMerge(expected: SequenceLibrary, merged: SequenceLibrary, authorized: () -> Boolean) {
        check(library() == expected) { "Collection changed during restore" }
        if (merged != expected) replace(merged, authorized)
    }

    @Synchronized private fun mutate(change: (SequenceLibrary) -> SequenceLibrary) {
        val before = library()
        val after = change(before)
        check(permit())
        if (after != before) replace(after)
    }

    @Synchronized private fun update(change: (MutableList<KeyboardCollection>) -> Unit) {
        mutate { state -> state.copy(collections = state.collections.toMutableList().also(change)) }
    }

    @Synchronized fun create(name: String): String {
        val id = newId()
        update { it.add(KeyboardCollection(id, name.trim(), emptyList())) }
        return id
    }

    fun rename(id: String, name: String) = update { list ->
        val index = list.indexOfFirst { it.id == id }
        require(index >= 0)
        list[index] = list[index].copy(name = name.trim())
    }

    /** Removes membership only, never the referenced emoji sequence or sticker. */
    fun delete(id: String) = update { require(it.removeAll { collection -> collection.id == id }) }

    fun reorder(id: String, destination: Int) = update { list ->
        require(destination in list.indices)
        val index = list.indexOfFirst { it.id == id }
        require(index >= 0)
        list.add(destination, list.removeAt(index))
    }

    private fun changeEntries(id: String, change: (MutableList<CollectionEntry>) -> Unit) = update { list ->
        val index = list.indexOfFirst { it.id == id }
        require(index >= 0)
        val entries = list[index].entries.toMutableList()
        change(entries)
        list[index] = list[index].copy(entries = entries)
    }

    fun add(id: String, entry: CollectionEntry) = changeEntries(id) { entries ->
        if (entry !in entries) entries.add(entry)
    }

    fun remove(id: String, entry: CollectionEntry) = changeEntries(id) { require(it.remove(entry)) }

    fun reorderEntry(id: String, entry: CollectionEntry, destination: Int) = changeEntries(id) { entries ->
        require(destination in entries.indices && entry in entries)
        entries.remove(entry)
        entries.add(destination, entry)
    }

    /** Atomic cross-collection move; a duplicate destination is refused without data loss. */
    fun moveEntry(from: String, to: String, entry: CollectionEntry) = update { list ->
        require(from != to)
        val source = list.indexOfFirst { it.id == from }
        val target = list.indexOfFirst { it.id == to }
        require(source >= 0 && target >= 0)
        require(entry in list[source].entries && entry !in list[target].entries)
        list[source] = list[source].copy(entries = list[source].entries - entry)
        list[target] = list[target].copy(entries = list[target].entries + entry)
    }

    /** All payload and membership updates use the same atomic state replacement. */
    @Synchronized fun createSequence(label: String, text: String, collection: String? = null): SequenceRecord =
        importSequences(listOf(SequenceDraft(label, text)), collection).single()

    @Synchronized fun importSequences(drafts: List<SequenceDraft>, collection: String? = null): List<SequenceRecord> {
        require(drafts.isNotEmpty() && drafts.size <= SequenceRecord.MAX_ITEMS)
        val records = drafts.map { SequenceRecord(newId(), it.label, it.text, it.favorite) }
        mutate { state ->
            require(state.sequences.size + records.size <= SequenceRecord.MAX_ITEMS)
            val ids = state.sequences.map { it.id }.toSet() + state.collections.flatMap { it.entries }.filter { it.kind == CollectionKind.EMOJI_SEQUENCE }.map { it.id }
            require(records.map { it.id }.distinct().size == records.size && records.none { it.id in ids })
            val groups = if (collection == null) state.collections else {
                require(state.collections.any { it.id == collection })
                state.collections.map { group -> if (group.id != collection) group else group.copy(entries = group.entries + records.map { it.entry }) }
            }
            state.copy(collections = groups, sequences = state.sequences + records)
        }
        return records
    }

    fun editSequence(expected: SequenceRecord, label: String, text: String) = mutate { state ->
        require(state.sequences.any { it == expected }) { "Sequence changed; reload before editing" }
        state.copy(sequences = state.sequences.map { if (it.id == expected.id) it.copy(label = label, text = text) else it })
    }

    @Synchronized fun duplicateSequence(expected: SequenceRecord): SequenceRecord {
        require(expected in library().sequences) { "Sequence changed" }
        return createSequence(expected.label, expected.text)
    }

    fun favoriteSequence(expected: SequenceRecord, favorite: Boolean) = mutate { state ->
        require(expected in state.sequences) { "Sequence changed" }
        state.copy(sequences = state.sequences.map { if (it.id == expected.id) it.copy(favorite = favorite) else it })
    }

    fun deleteSequence(expected: SequenceRecord) = mutate { state ->
        require(expected in state.sequences) { "Sequence changed" }
        state.copy(sequences = state.sequences - expected,
            recents = state.recents - expected.id,
            collections = state.collections.map { it.copy(entries = it.entries - expected.entry) })
    }

    fun reorderSequence(expected: SequenceRecord, destination: Int) = mutate { state ->
        require(expected in state.sequences && destination in state.sequences.indices)
        state.copy(sequences = state.sequences.toMutableList().apply { remove(expected); add(destination, expected) })
    }

    fun recordSequenceUse(expected: SequenceRecord) = mutate { state ->
        require(expected in state.sequences) { "Sequence changed" }
        state.copy(recents = (listOf(expected.id) + (state.recents - expected.id)).take(SequenceRecord.MAX_RECENTS))
    }

    fun clearSequenceRecents() = mutate { it.copy(recents = emptyList()) }

    /** Assign only existing sequences. Moving from a collection is atomic. */
    fun assignSequence(expected: SequenceRecord, from: String?, to: String?) = mutate { state ->
        require(expected in state.sequences && from != to)
        require(from == null || state.collections.any { it.id == from && expected.entry in it.entries })
        require(to == null || state.collections.any { it.id == to && expected.entry !in it.entries })
        state.copy(collections = state.collections.map { group -> when (group.id) {
            from -> group.copy(entries = group.entries - expected.entry)
            to -> group.copy(entries = group.entries + expected.entry)
            else -> group
        } })
    }


    @Synchronized fun createCollectionForSequence(expected: SequenceRecord, from: String?, name: String): String {
        val id = newId()
        mutate { state ->
            require(expected in state.sequences && id !in state.collections.map { it.id })
            require(from == null || state.collections.any { it.id == from && expected.entry in it.entries })
            state.copy(collections = state.collections.map { group ->
                if (group.id == from) group.copy(entries = group.entries - expected.entry) else group
            } + KeyboardCollection(id, name.trim(), listOf(expected.entry)))
        }
        return id
    }


    /** The sticker repository verifies the immutable media before calling these methods. */
    private fun updateSticker(id: String, change: (StickerDetails) -> StickerDetails) = mutate { state ->
        require(validStickerId(id))
        val details = change(state.stickers.details[id] ?: StickerDetails())
        val next = if (details == StickerDetails()) state.stickers.details - id else state.stickers.details + (id to details)
        state.copy(stickers = state.stickers.copy(details = next))
    }

    fun labelSticker(id: String, label: String) {
        require(label.length <= 120 && label.none { it.isISOControl() } && validSequenceUnicode(label))
        updateSticker(id) { it.copy(label = label.trim()) }
    }
    fun tagSticker(id: String, tags: List<String>) = updateSticker(id) { it.copy(tags = tags.map(String::trim)) }
    fun favoriteSticker(id: String, favorite: Boolean) = updateSticker(id) { it.copy(favorite = favorite) }
    fun recordStickerUse(id: String) = mutate { state ->
        require(validStickerId(id))
        state.copy(stickers = state.stickers.copy(recents = (listOf(id) + (state.stickers.recents - id)).take(StickerShelf.MAX_RECENTS)))
    }
    fun clearStickerRecents() = mutate { it.copy(stickers = it.stickers.copy(recents = emptyList())) }

    fun forgetSticker(id: String) = mutate { state ->
        require(validStickerId(id))
        val entry = CollectionEntry(CollectionKind.STICKER, id)
        state.copy(stickers = StickerShelf(state.stickers.details - id, state.stickers.recents - id),
            collections = state.collections.map { it.copy(entries = it.entries - entry) })
    }

    /** Reconcile only actual content-addressed sticker IDs, never legacy references of another kind. */
    fun pruneMissingStickers(live: Set<String>) = mutate { state ->
        require(live.size <= StickerShelf.MAX_ITEMS && live.all(::validStickerId))
        state.copy(stickers = StickerShelf(state.stickers.details.filterKeys { it in live }, state.stickers.recents.filter { it in live }),
            collections = state.collections.map { group -> group.copy(entries = group.entries.filter {
                it.kind != CollectionKind.STICKER || !validStickerId(it.id) || it.id in live
            }) })
    }

    /** Explicit maintenance only: remove dangling references, not any live media or sequence. */
    fun cleanDanglingEntries(live: Set<String>) = mutate { state ->
        require(live.size <= StickerShelf.MAX_ITEMS && live.all(::validStickerId))
        val sequences = state.sequences.map { it.id }.toSet()
        state.copy(stickers = StickerShelf(state.stickers.details.filterKeys { it in live }, state.stickers.recents.filter { it in live }),
            collections = state.collections.map { group -> group.copy(entries = group.entries.filter {
                if (it.kind == CollectionKind.STICKER) it.id in live else it.id in sequences
            }) })
    }

    /** One validated metadata commit for a selection; stale catalogs cannot overwrite new changes. */
    @Synchronized internal fun applyStickerBatch(expected: SequenceLibrary, ids: List<String>, change: StickerBatchChange,
                                                authorized: () -> Boolean) {
        val state = library()
        require(state == expected)
        check(authorized())
        val next = stickerBatchPostimage(state, ids, change, newId)
        if (next != state) {
            replace(next, authorized)
        }
    }

    /** Move or add membership without creating a second media copy. */
    fun assignSticker(id: String, from: String?, to: String?) = mutate { state ->
        require(validStickerId(id) && from != to)
        val entry = CollectionEntry(CollectionKind.STICKER, id)
        require(from == null || state.collections.any { it.id == from && entry in it.entries })
        require(to == null || state.collections.any { it.id == to && entry !in it.entries })
        state.copy(collections = state.collections.map { group -> when (group.id) {
            from -> group.copy(entries = group.entries - entry)
            to -> group.copy(entries = group.entries + entry)
            else -> group
        } })
    }

    @Synchronized fun createCollectionForSticker(id: String, from: String?, name: String): String {
        require(validStickerId(id))
        val groupId = newId()
        val entry = CollectionEntry(CollectionKind.STICKER, id)
        mutate { state ->
            require(groupId !in state.collections.map { it.id })
            require(from == null || state.collections.any { it.id == from && entry in it.entries })
            state.copy(collections = state.collections.map { group ->
                if (group.id == from) group.copy(entries = group.entries - entry) else group
            } + KeyboardCollection(groupId, name.trim(), listOf(entry)))
        }
        return groupId
    }
}

/** Metadata only. Every ID must already have been verified by the sticker repository. */
internal sealed interface StickerBatchChange {
    data class Favorite(val value: Boolean) : StickerBatchChange
    data class Membership(val from: String?, val to: String?) : StickerBatchChange
    data class NewPack(val name: String) : StickerBatchChange
}

internal fun stickerBatchPostimage(state: SequenceLibrary, ids: List<String>, change: StickerBatchChange,
                                   newId: () -> String): SequenceLibrary {
    require(ids.isNotEmpty() && ids.size <= StickerShelf.MAX_ITEMS && ids.distinct().size == ids.size && ids.all(::validStickerId))
    val entries = ids.map { CollectionEntry(CollectionKind.STICKER, it) }
    return when (change) {
        is StickerBatchChange.Favorite -> {
            val details = state.stickers.details.toMutableMap()
            ids.forEach { id ->
                val next = (details[id] ?: StickerDetails()).copy(favorite = change.value)
                if (next == StickerDetails()) details.remove(id) else details[id] = next
            }
            state.copy(stickers = state.stickers.copy(details = details))
        }
        is StickerBatchChange.Membership -> {
            require(change.from != change.to)
            if (change.from != null) require(state.collections.any { it.id == change.from && it.entries.containsAll(entries) })
            if (change.to != null) require(state.collections.any { it.id == change.to })
            state.copy(collections = state.collections.map { pack -> when (pack.id) {
                change.from -> pack.copy(entries = pack.entries.filterNot { it in entries })
                change.to -> pack.copy(entries = pack.entries + entries.filterNot { it in pack.entries })
                else -> pack
            } })
        }
        is StickerBatchChange.NewPack -> {
            val id = newId()
            val name = change.name.trim()
            require(state.collections.none { it.id == id || it.name == name })
            state.copy(collections = state.collections + KeyboardCollection(id, name, entries))
        }
    }
}
