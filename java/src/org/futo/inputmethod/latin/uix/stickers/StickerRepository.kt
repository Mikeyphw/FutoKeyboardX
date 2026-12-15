package org.futo.inputmethod.latin.uix.stickers

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.security.MessageDigest
import java.util.UUID

private val stickerId = Regex("[0-9a-f]{64}")
private fun ByteArray.hex(): String = buildString(size * 2) {
    val digits = "0123456789abcdef"
    for (byte in this@hex) { append(digits[(byte.toInt() and 255) ushr 4]); append(digits[byte.toInt() and 15]) }
}

data class StickerRecord(val id: String, val size: Long, val media: StickerMediaInfo) {
    init { require(stickerId.matches(id) && size in 12..StickerLimits.MAX_FILE_BYTES) }
}

data class StickerImport(val record: StickerRecord, val duplicate: Boolean)

/** Single repository instance per credential-protected storage root. Publication is a directory
 * rename on the same filesystem after both the original and metadata have been synced. */
class StickerRepository(
    directory: File,
    private val access: () -> Boolean,
    private val validateDecode: (File, StickerMediaInfo) -> Unit,
    private val syncDirectory: (File) -> Unit,
    private val maxLibraryBytes: Long = StickerLimits.MAX_LIBRARY_BYTES,
    private val maxItems: Int = StickerLimits.MAX_ITEMS,
    private val onDeleted: (String) -> Unit = {}
) {
    private val root = directory.canonicalFile
    private val pending = Regex("\\.(pending|deleted)-[0-9a-f-]{36}")
    init {
        require(maxLibraryBytes in 1..StickerLimits.MAX_LIBRARY_BYTES && maxItems in 1..StickerLimits.MAX_ITEMS)
        checkAccess()
        check(root.isDirectory || root.mkdirs()) { "Sticker directory unavailable" }
        check(root.isDirectory)
        // A killed import or delete never exposes a partial record. Only remove our own staging names.
        for (file in children()) if (pending.matches(file.name)) removeStaging(file)
    }

    private fun checkAccess() { check(access()) { "Sticker library unavailable while locked" } }
    private fun children(): List<File> = checkNotNull(root.listFiles()) { "Cannot read sticker library" }.toList()
    private fun owned(file: File, parent: File): File {
        check(file.absoluteFile == file.canonicalFile && file.parentFile == parent) { "Invalid sticker path" }
        return file
    }
    private fun entry(id: String): File { require(stickerId.matches(id)); return owned(File(root, id), root) }
    private fun member(dir: File, name: String): File = owned(File(dir, name), dir)
    private fun removeStaging(dir: File) {
        owned(dir, root)
        check(dir.isDirectory)
        for (file in checkNotNull(dir.listFiles())) {
            owned(file, dir)
            check(file.isFile && file.name in setOf("original", "record")) { "Unexpected staging member" }
            check(file.delete()) { "Cannot remove sticker staging member" }
        }
        check(dir.delete()) { "Cannot remove sticker staging directory" }
    }
    private fun metadata(dir: File): StickerRecord {
        check(dir.isDirectory)
        val meta = member(dir, "record")
        check(meta.isFile && meta.length() in 1..512)
        val record = DataInputStream(meta.inputStream().buffered()).use { input ->
            require(input.readInt() == 0x46585331)
            val id = input.readUTF(); val size = input.readLong(); val format = StickerFormat.valueOf(input.readUTF())
            val media = StickerMediaInfo(format, input.readInt(), input.readInt(), input.readInt())
            require(input.read() == -1)
            StickerRecord(id, size, media)
        }
        check(record.id == dir.name)
        val original = member(dir, "original")
        check(original.isFile && original.length() == record.size)
        return record
    }
    private fun records(): List<StickerRecord> {
        val items = children().filter { stickerId.matches(it.name) }.map { metadata(owned(it, root)) }
        check(items.size <= maxItems && items.sumOf { it.size } <= maxLibraryBytes)
        return items.sortedBy { it.id }
    }
    @Synchronized fun list(): List<StickerRecord> { checkAccess(); return records().also { checkAccess() } }

    private fun digest(file: File, authorized: () -> Boolean = { true }): String {
        val hash = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val bytes = ByteArray(8192)
            var total = 0L
            while (true) {
                checkAccess(); check(authorized() && !Thread.currentThread().isInterrupted)
                val n = input.read(bytes)
                if (n < 0) break
                total += n; check(total <= StickerLimits.MAX_FILE_BYTES)
                hash.update(bytes, 0, n)
            }
        }
        return hash.digest().hex()
    }

    private fun verify(record: StickerRecord, authorized: () -> Boolean = { true }): File {
        val dir = entry(record.id)
        check(metadata(dir) == record) { "Sticker record changed" }
        val original = member(dir, "original")
        check(digest(original, authorized) == record.id && StickerMedia.inspect(original, authorized = authorized) == record.media) { "Sticker integrity mismatch" }
        return original
    }

    /** The callback may decode/read but must never retain a file handle beyond this scope. */
    internal fun <T> read(record: StickerRecord, block: (File) -> T): T = read(record, { true }, block)

    @Synchronized internal fun <T> read(record: StickerRecord, authorized: () -> Boolean, block: (File) -> T): T {
        checkAccess(); check(authorized())
        val original = verify(record, authorized)
        checkAccess(); check(authorized())
        val result = block(original)
        checkAccess(); check(authorized())
        return result
    }

    /** Validate complete restore capacity, staged bytes and decoder support before publication. */
    @Synchronized internal fun preflightRestore(items: List<Pair<StickerRecord, File>>, authorized: () -> Boolean) {
        checkAccess(); check(authorized())
        val old = records().associateBy { it.id }
        require(items.map { it.first.id }.distinct().size == items.size)
        val added = items.map { it.first }.filter { it.id !in old }
        require(old.size + added.size <= maxItems && old.values.sumOf { it.size } + added.sumOf { it.size } <= maxLibraryBytes)
        items.forEach { (record, file) ->
            checkAccess(); check(authorized() && !Thread.currentThread().isInterrupted)
            require(file.isFile && file.length() == record.size && digest(file, authorized) == record.id && StickerMedia.inspect(file, authorized = authorized) == record.media)
            val prior = old[record.id]
            if (prior != null) { require(prior == record); verify(prior, authorized) }
            else validateDecode(file, record.media)
        }
        checkAccess(); check(authorized())
    }

    /** Caller owns and closes the external stream. The original is never rewritten or moved. */
    @Synchronized fun importSticker(input: InputStream, declaredMime: String?, authorized: () -> Boolean = { true }): StickerImport {
        fun checkImport() { checkAccess(); check(authorized() && !Thread.currentThread().isInterrupted) { "Sticker import revoked" } }
        checkImport()
        val old = records()
        val stage = owned(File(root, ".pending-${UUID.randomUUID()}"), root)
        check(stage.mkdir())
        try {
            val original = member(stage, "original")
            val hash = MessageDigest.getInstance("SHA-256")
            var total = 0L
            FileOutputStream(original).use { output ->
                val bytes = ByteArray(8192)
                while (true) {
                    checkImport()
                    val n = input.read(bytes)
                    checkImport()
                    if (n < 0) break
                    check(n > 0) { "Invalid source stream" }
                    total += n; require(total <= StickerLimits.MAX_FILE_BYTES) { "Sticker exceeds size limit" }
                    hash.update(bytes, 0, n); output.write(bytes, 0, n)
                }
                output.fd.sync()
            }
            val media = StickerMedia.inspect(original, declaredMime, authorized)
            checkImport()
            val id = hash.digest().hex()
            val record = StickerRecord(id, total, media)
            old.firstOrNull { it.id == id }?.let { existing ->
                check(existing == record); verify(existing, authorized); checkImport()
                return StickerImport(existing, true)
            }
            require(old.size < maxItems && old.sumOf { it.size } + total <= maxLibraryBytes) { "Sticker library is full" }
            validateDecode(original, media)
            checkImport()
            FileOutputStream(member(stage, "record")).use { stream ->
                val output = DataOutputStream(stream)
                output.writeInt(0x46585331); output.writeUTF(id); output.writeLong(total)
                output.writeUTF(media.format.name); output.writeInt(media.width); output.writeInt(media.height); output.writeInt(media.frames)
                output.flush(); stream.fd.sync()
            }
            syncDirectory(stage)
            val destination = entry(id)
            check(!destination.exists()) { "Sticker was concurrently published" }
            checkImport()
            check(stage.renameTo(destination)) { "Cannot publish sticker" }
            syncDirectory(root)
            check(metadata(destination) == record)
            checkImport()
            return StickerImport(record, false)
        } finally {
            if (stage.exists()) removeStaging(stage)
        }
    }

    /** Remove exactly the selected immutable record; a rename makes deletion atomic. */
    @Synchronized fun delete(record: StickerRecord, authorized: () -> Boolean = { true }) {
        fun checkDelete() { checkAccess(); check(authorized() && !Thread.currentThread().isInterrupted) { "Sticker deletion revoked" } }
        checkDelete()
        val dir = entry(record.id)
        check(metadata(dir) == record)
        val deleted = owned(File(root, ".deleted-${UUID.randomUUID()}"), root)
        check(!deleted.exists())
        checkDelete()
        check(dir.renameTo(deleted)) { "Cannot delete sticker" }
        // Invalidate immediately at the deletion linearization point, even if cleanup fails.
        onDeleted(record.id)
        syncDirectory(root)
        removeStaging(deleted)
        syncDirectory(root)
        checkDelete()
    }
}
