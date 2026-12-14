package org.futo.inputmethod.latin.uix.stickers

import org.futo.inputmethod.latin.uix.collections.*
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.security.MessageDigest
import java.util.Base64

/** Exercises real production codec, repository and collection storage behavior. */
class CollectionBackupChecks {
    private val png = Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAACAAAAAQCAYAAAB3AH1ZAAAAK0lEQVR4nO3OMQEAAAiEQDS5zXUwxC9QgCsAliFUJ+cPCCdAgAABAgTEAQfbUgMeWOxQ6AAAAABJRU5ErkJggg==")
    private val animation = Base64.getDecoder().decode("R0lGODlhIAAQAIEAAAD/AAAAAAAAAAAAACH/C05FVFNDQVBFMi4wAwEAAAAh+QQBBQABACwAAAAAIAAQAAAIKAADABhIsKDBgwgTKlzIsKHDhxAjSpxIsaLFixgzatzIsaPHjyAhBgQAIfkEAQoAAQAsAAAAACAAEACB/wAAAAAAAAAAAAAACCcAAQgcSLCgwYMIEypcyLChw4cQI0qcSLGixYsYM2rcyLGjx48QAwIAOw==")
    private class Memory(var bytes: ByteArray? = null) : CollectionStorage {
        var fail = false
        var writes = 0
        override fun read() = bytes?.copyOf()
        override fun replace(bytes: ByteArray) {
            if (fail) throw IOException("Injected metadata publication failure")
            this.bytes = bytes.copyOf(); writes++
        }
    }
    private fun repo(path: File, items: Int = StickerLimits.MAX_ITEMS, bytes: Long = StickerLimits.MAX_LIBRARY_BYTES,
                     decode: (File, StickerMediaInfo) -> Unit = { _, _ -> }, access: () -> Boolean = { true }) =
        StickerRepository(path, access, decode, {}, bytes, items)
    private fun temp(block: (File) -> Unit) {
        val root = Files.createTempDirectory("futox-backup-test").toFile().canonicalFile
        try { block(root) } finally { check(root.deleteRecursively()) }
    }
    private fun refuses(block: () -> Unit) { check(runCatching(block).isFailure) }
    private fun directory(root: File, name: String) = File(root, name).also { check(it.mkdir()) }
    private data class Fixture(val repo: StickerRepository, val state: SequenceLibrary, val archive: ByteArray)
    private fun fixture(root: File): Fixture {
        val repo = repo(File(root, "source"))
        val a = repo.importSticker(ByteArrayInputStream(png), null).record
        val b = repo.importSticker(ByteArrayInputStream(animation), null).record
        val seq = SequenceRecord("sequence-1", "Exact text", "\u0000\r\n\t A\u0301 👩🏽‍💻 \u200f ", true)
        val state = SequenceLibrary(
            listOf(KeyboardCollection("pack-1", "Mixed", listOf(CollectionEntry(CollectionKind.STICKER, b.id), seq.entry,
                CollectionEntry(CollectionKind.STICKER, a.id)))), listOf(seq), listOf(seq.id),
            StickerShelf(mapOf(a.id to StickerDetails("Transparent", true, listOf("tag")), b.id to StickerDetails("Animated")), listOf(b.id)))
        val bytes = ByteArrayOutputStream().also { out ->
            CollectionBackup.write(out, state, repo.list(), { true }) { record, consume -> repo.read(record, consume) }
        }.toByteArray()
        return Fixture(repo, state, bytes)
    }
    private fun read(f: Fixture, root: File, name: String = "staged") =
        CollectionBackup.read(ByteArrayInputStream(f.archive), directory(root, name)) { true }
    fun roundTripOriginalsAndHistory() = temp { root ->
        val f = fixture(root)
        val snapshot = read(f, root)
        check(snapshot.library == CollectionBackup.portable(f.state))
        check(snapshot.library.sequences.single().text == f.state.sequences.single().text)
        check(snapshot.media.any { it.record.media.animated })
        val target = repo(File(root, "target")); val memory = Memory(); val store = CollectionStore(memory)
        CollectionBackup.restore(snapshot, target, store) { true }
        check(store.library() == snapshot.library && memory.writes == 1)
        check(target.list() == f.repo.list())
        target.list().forEach { item ->
            check(target.read(item) { it.readBytes() }.contentEquals(f.repo.read(item) { it.readBytes() }))
        }
        CollectionBackup.restore(snapshot, target, store) { true }
        check(memory.writes == 1 && target.list().size == 2)
        val out = ByteArrayOutputStream()
        CollectionBackup.write(out, store.library(), target.list(), { true }) { record, consume -> target.read(record, consume) }
        check(out.toByteArray().contentEquals(f.archive))
    }
    fun corruptionVersionAndBounds() = temp { root ->
        val f = fixture(root)
        val invalid = listOf(f.archive.copyOf(f.archive.size - 1), f.archive + byteArrayOf(0),
            f.archive.copyOf().also { it[it.lastIndex] = (it.last().toInt() xor 1).toByte() },
            f.archive.copyOf().also { it[7] = 2 }, f.archive.copyOf().also { it[8] = 127 },
            f.archive.copyOf().also { it[it.size - 40] = (it[it.size - 40].toInt() xor 1).toByte() })
        invalid.forEachIndexed { i, bytes -> refuses { CollectionBackup.read(ByteArrayInputStream(bytes), directory(root, "bad-$i")) { true } } }
        // A valid checksum does not authorize a path, duplicate media ID, or oversized item.
        fun forged(id: String, size: Long): ByteArray {
            val body = ByteArrayOutputStream().also { b -> DataOutputStream(b).use { out ->
                out.writeInt(0x46584231); out.writeInt(1)
                val meta = CollectionCodec.encode(SequenceLibrary()); out.writeInt(meta.size); out.write(meta)
                out.writeInt(1); out.writeUTF(id); out.writeLong(size)
            } }.toByteArray()
            return body + MessageDigest.getInstance("SHA-256").digest(body)
        }
        refuses { CollectionBackup.read(ByteArrayInputStream(forged("../outside", 16)), directory(root, "path")) { true } }
        refuses { CollectionBackup.read(ByteArrayInputStream(forged("a".repeat(64), StickerLimits.MAX_FILE_BYTES + 1)), directory(root, "huge")) { true } }
        check(!File(root, "outside").exists())
    }
    fun conflictAndCapacityPreflight() = temp { root ->
        val f = fixture(root); val snapshot = read(f, root)
        val target = repo(File(root, "target")); val memory = Memory(); val store = CollectionStore(memory)
        store.create("Mixed") // same name, distinct ID
        val before = memory.read()!!
        refuses { CollectionBackup.restore(snapshot, target, store) { true } }
        check(target.list().isEmpty() && memory.read()!!.contentEquals(before))
        val empty = CollectionStore(Memory())
        val limited = repo(File(root, "limited"), items = 1)
        refuses { CollectionBackup.restore(snapshot, limited, empty) { true } }
        check(limited.list().isEmpty() && empty.library() == SequenceLibrary())
        val badDecoder = repo(File(root, "decode"), decode = { _, _ -> throw IOException("Decode failure") })
        refuses { CollectionBackup.restore(snapshot, badDecoder, empty) { true } }
        check(badDecoder.list().isEmpty())
        snapshot.media.first().file.appendBytes(byteArrayOf(1))
        refuses { CollectionBackup.restore(snapshot, target, empty) { true } }
        check(target.list().isEmpty())
    }
    fun metadataFailureRetryAndRevocation() = temp { root ->
        val f = fixture(root); val snapshot = read(f, root)
        val target = repo(File(root, "target")); val memory = Memory(); val store = CollectionStore(memory)
        memory.fail = true
        refuses { CollectionBackup.restore(snapshot, target, store) { true } }
        check(store.library() == SequenceLibrary() && target.list() == f.repo.list())
        memory.fail = false
        CollectionBackup.restore(snapshot, target, store) { true }
        check(store.library() == snapshot.library && memory.writes == 1)
        val other = repo(File(root, "other"))
        refuses { CollectionBackup.restore(snapshot, other, CollectionStore(Memory())) { false } }
        check(other.list().isEmpty())
        refuses { CollectionBackup.read(ByteArrayInputStream(f.archive), directory(root, "revoked")) { false } }
        val sink = ByteArrayOutputStream()
        refuses { CollectionBackup.write(sink, f.state, f.repo.list(), { false }) { record, consume -> f.repo.read(record, consume) } }
        check(sink.size() == 0)
    }
    fun cleanupAndStagingOwnership() = temp { root ->
        val f = fixture(root)
        val store = CollectionStore(Memory(CollectionCodec.encode(f.state)))
        store.add("pack-1", CollectionEntry(CollectionKind.STICKER, "old-reference"))
        store.add("pack-1", CollectionEntry(CollectionKind.EMOJI_SEQUENCE, "missing"))
        store.cleanDanglingEntries(f.repo.list().map { it.id }.toSet())
        check(store.library() == f.state)
        val cache = directory(root, "cache")
        val transfer = directory(cache, "futox-collection-transfer-v1")
        val old = directory(transfer, "session-00000000-0000-0000-0000-000000000001")
        File(old, "media-0").writeBytes(png)
        val unrelated = File(transfer, "unrelated").also { it.writeText("keep") }
        BackupStaging.open(cache).use { stage ->
            check(!old.exists() && unrelated.readText() == "keep")
            File(stage.directory, "archive.fxb").writeBytes(f.archive)
            refuses { BackupStaging.open(cache) }
            check(stage.directory.isDirectory)
        }
        check(transfer.list()!!.toList() == listOf("unrelated"))
        val suspicious = directory(transfer, "session-00000000-0000-0000-0000-000000000002")
        Files.createSymbolicLink(File(suspicious, "media-0").toPath(), unrelated.toPath())
        refuses { BackupStaging.open(cache) }
        check(unrelated.readText() == "keep" && Files.isSymbolicLink(File(suspicious, "media-0").toPath()))
    }
}
