package org.futo.inputmethod.latin.uix.stickers

import org.futo.inputmethod.latin.uix.collections.CollectionCodec
import org.futo.inputmethod.latin.uix.collections.CollectionKind
import org.futo.inputmethod.latin.uix.collections.CollectionStore
import org.futo.inputmethod.latin.uix.collections.SequenceLibrary
import org.futo.inputmethod.latin.uix.collections.StickerShelf
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.security.DigestInputStream
import java.security.DigestOutputStream
import java.security.MessageDigest

/** Versioned, uncompressed stream. No externally supplied file paths, ZIP expansion or platform serialization. */
internal object CollectionBackup {
    private const val MAGIC = 0x46584231 // FXB1
    private const val VERSION = 1
    private const val MAX_METADATA = 8 * 1024 * 1024
    private val idPattern = Regex("[0-9a-f]{64}")
    private fun hash() = MessageDigest.getInstance("SHA-256")
    private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it.toInt() and 255) }
    private fun guard(authorized: () -> Boolean) {
        check(authorized() && !Thread.currentThread().isInterrupted) { "Backup operation revoked" }
    }

    data class Media(val record: StickerRecord, val file: File)
    data class Snapshot(val library: SequenceLibrary, val media: List<Media>)

    private fun validate(library: SequenceLibrary, media: Set<String>) {
        val sequences = library.sequences.map { it.id }.toSet()
        require(library.recents.isEmpty() && library.stickers.recents.isEmpty())
        require(library.stickers.details.keys.all { it in media })
        require(library.collections.all { group -> group.entries.all {
            when (it.kind) {
                CollectionKind.STICKER -> it.id in media
                CollectionKind.EMOJI_SEQUENCE -> it.id in sequences
            }
        } })
    }

    /** History is deliberately excluded; dangling references are refused, never silently discarded. */
    fun portable(library: SequenceLibrary): SequenceLibrary = library.copy(
        recents = emptyList(), stickers = library.stickers.copy(recents = emptyList()))

    private fun copyExact(input: InputStream, output: OutputStream, size: Long, authorized: () -> Boolean): String {
        val digest = hash()
        val buffer = ByteArray(32 * 1024)
        var left = size
        while (left > 0) {
            guard(authorized)
            val n = input.read(buffer, 0, minOf(left, buffer.size.toLong()).toInt())
            guard(authorized)
            require(n > 0) { "Truncated backup media" }
            digest.update(buffer, 0, n); output.write(buffer, 0, n); left -= n
        }
        guard(authorized)
        return hex(digest.digest())
    }

    fun write(output: OutputStream, library: SequenceLibrary, records: List<StickerRecord>,
              authorized: () -> Boolean, read: (StickerRecord, (File) -> Unit) -> Unit) {
        guard(authorized)
        val state = portable(library)
        val ids = records.map { it.id }.toSet()
        require(ids.size == records.size && records.size <= StickerLimits.MAX_ITEMS)
        require(records.sumOf { it.size } <= StickerLimits.MAX_LIBRARY_BYTES)
        validate(state, ids)
        val metadata = CollectionCodec.encode(state)
        val digest = hash()
        val hashed = DigestOutputStream(output, digest)
        val stream = DataOutputStream(hashed)
        stream.writeInt(MAGIC); stream.writeInt(VERSION); stream.writeInt(metadata.size); stream.write(metadata)
        stream.writeInt(records.size)
        for (record in records.sortedBy { it.id }) {
            guard(authorized)
            stream.writeUTF(record.id); stream.writeLong(record.size)
            read(record) { file ->
                file.inputStream().use { input ->
                    require(copyExact(input, stream, record.size, authorized) == record.id)
                    require(input.read() == -1)
                }
            }
        }
        guard(authorized)
        hashed.on(false); stream.write(digest.digest()); stream.flush()
    }

    /** Caller owns an empty, private staging directory. Only fixed numeric names are created. */
    fun read(input: InputStream, directory: File, authorized: () -> Boolean): Snapshot {
        guard(authorized)
        require(directory.isDirectory && directory.canonicalFile == directory.absoluteFile && directory.list()?.isEmpty() == true)
        val digest = hash()
        val hashed = DigestInputStream(input, digest)
        val stream = DataInputStream(hashed)
        require(stream.readInt() == MAGIC && stream.readInt() == VERSION) { "Unsupported backup format" }
        val length = stream.readInt(); require(length in 8..MAX_METADATA)
        val metadata = ByteArray(length); stream.readFully(metadata)
        guard(authorized)
        val library = CollectionCodec.decode(metadata)
        val count = stream.readInt(); require(count in 0..StickerLimits.MAX_ITEMS)
        val ids = mutableSetOf<String>(); var total = 0L
        val records = List(count) { index ->
            guard(authorized)
            val id = stream.readUTF(); require(idPattern.matches(id) && ids.add(id))
            val size = stream.readLong(); require(size in 12..StickerLimits.MAX_FILE_BYTES)
            total += size; require(total <= StickerLimits.MAX_LIBRARY_BYTES)
            val file = File(directory, "media-$index")
            check(file.createNewFile())
            FileOutputStream(file).use { output ->
                require(copyExact(stream, output, size, authorized) == id) { "Backup media integrity mismatch" }
                output.fd.sync()
            }
            Media(StickerRecord(id, size, StickerMedia.inspect(file, authorized = authorized)), file)
        }
        hashed.on(false)
        val expected = ByteArray(32); stream.readFully(expected)
        require(MessageDigest.isEqual(digest.digest(), expected) && stream.read() == -1) { "Backup integrity mismatch" }
        validate(library, ids); guard(authorized)
        return Snapshot(library, records)
    }

    /** Existing metadata is never overwritten. Exact repeated restores are idempotent. */
    fun merge(before: SequenceLibrary, incoming: SequenceLibrary): SequenceLibrary {
        fun <T> combine(old: List<T>, new: List<T>, id: (T) -> String): List<T> {
            val existing = old.associateBy(id)
            require(new.all { existing[id(it)] == null || existing[id(it)] == it }) { "Backup identity conflict" }
            return old + new.filter { id(it) !in existing }
        }
        val groups = combine(before.collections, incoming.collections) { it.id }
        require(groups.map { it.name }.distinct().size == groups.size) { "Backup pack name conflict" }
        val details = before.stickers.details
        require(incoming.stickers.details.all { (id, value) -> details[id] == null || details[id] == value }) { "Backup sticker metadata conflict" }
        return before.copy(collections = groups, sequences = combine(before.sequences, incoming.sequences) { it.id },
            stickers = StickerShelf(details + incoming.stickers.details, before.stickers.recents)).also { CollectionCodec.encode(it) }
    }

    fun preflight(snapshot: Snapshot, repo: StickerRepository, store: CollectionStore, authorized: () -> Boolean) = synchronized(repo) {
        synchronized(store) {
            guard(authorized)
            val ids = snapshot.media.map { it.record.id }.toSet()
            require(ids.size == snapshot.media.size)
            validate(snapshot.library, ids)
            val before = store.library()
            val existingIds = repo.list().map { it.id }.toSet()
            validate(portable(before), existingIds)
            validate(portable(merge(before, snapshot.library)), existingIds + ids)
            repo.preflightRestore(snapshot.media.map { it.record to it.file }, authorized)
            guard(authorized)
        }
    }

    /** Preflight every conflict, capacity and original before publication. Metadata is committed once.
     * A crash between original publication and metadata commit can leave ungrouped originals;
     * they remain private and a later explicit restore deduplicates them. No destructive rollback. */
    fun restore(snapshot: Snapshot, repo: StickerRepository, store: CollectionStore, authorized: () -> Boolean) = synchronized(repo) {
        synchronized(store) {
            preflight(snapshot, repo, store, authorized)
            val existing = repo.list()
            val byId = existing.associateBy { it.id }
            val before = store.library()
            val after = merge(before, snapshot.library)
            val added = snapshot.media.filter { it.record.id !in byId }
            for (item in added) {
                guard(authorized)
                val imported = item.file.inputStream().use { repo.importSticker(it, item.record.media.format.mime, authorized) }
                check(imported.record == item.record)
            }
            guard(authorized)
            val expected = (existing + added.map { it.record }).sortedBy { it.id }
            check(repo.list() == expected) { "Restore publication mismatch" }
            store.commitBackupMerge(before, after, authorized)
        }
    }
}
