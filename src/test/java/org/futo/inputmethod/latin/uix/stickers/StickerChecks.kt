package org.futo.inputmethod.latin.uix.stickers

import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.security.MessageDigest
import java.util.Base64
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Original small, generated images. Test actual encoded containers, not synthetic MIME claims. */
class StickerChecks {
    private data class Sample(val name: String, val format: StickerFormat, val frames: Int, val encoded: String) {
        val bytes get() = Base64.getDecoder().decode(encoded)
    }
    private val samples = listOf(
        Sample("png", StickerFormat.PNG, 1, "iVBORw0KGgoAAAANSUhEUgAAACAAAAAQCAYAAAB3AH1ZAAAAK0lEQVR4nO3OMQEAAAiEQDS5zXUwxC9QgCsAliFUJ+cPCCdAgAABAgTEAQfbUgMeWOxQ6AAAAABJRU5ErkJggg=="),
        Sample("jpeg", StickerFormat.JPEG, 1, "/9j/4AAQSkZJRgABAQAAAQABAAD/2wBDAAgGBgcGBQgHBwcJCQgKDBQNDAsLDBkSEw8UHRofHh0aHBwgJC4nICIsIxwcKDcpLDAxNDQ0Hyc5PTgyPC4zNDL/2wBDAQkJCQwLDBgNDRgyIRwhMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjL/wAARCAAQACADASIAAhEBAxEB/8QAHwAAAQUBAQEBAQEAAAAAAAAAAAECAwQFBgcICQoL/8QAtRAAAgEDAwIEAwUFBAQAAAF9AQIDAAQRBRIhMUEGE1FhByJxFDKBkaEII0KxwRVS0fAkM2JyggkKFhcYGRolJicoKSo0NTY3ODk6Q0RFRkdISUpTVFVWV1hZWmNkZWZnaGlqc3R1dnd4eXqDhIWGh4iJipKTlJWWl5iZmqKjpKWmp6ipqrKztLW2t7i5usLDxMXGx8jJytLT1NXW19jZ2uHi4+Tl5ufo6erx8vP09fb3+Pn6/8QAHwEAAwEBAQEBAQEBAQAAAAAAAAECAwQFBgcICQoL/8QAtREAAgECBAQDBAcFBAQAAQJ3AAECAxEEBSExBhJBUQdhcRMiMoEIFEKRobHBCSMzUvAVYnLRChYkNOEl8RcYGRomJygpKjU2Nzg5OkNERUZHSElKU1RVVldYWVpjZGVmZ2hpanN0dXZ3eHl6goOEhYaHiImKkpOUlZaXmJmaoqOkpaanqKmqsrO0tba3uLm6wsPExcbHyMnK0tPU1dbX2Nna4uPk5ebn6Onq8vP09fb3+Pn6/9oADAMBAAIRAxEAPwDUjjjhiSKJFSNFCqijAUDoAOwp1FFfmp+QN3CiiikB/9k="),
        Sample("webp", StickerFormat.WEBP, 1, "UklGRiQAAABXRUJQVlA4TBgAAAAvH8ADEA8w/xEDGAyBQOIv3QALRPQ/dQM="),
        Sample("webpLossy", StickerFormat.WEBP, 1, "UklGRnYAAABXRUJQVlA4WAoAAAAQAAAAHwAADwAAQUxQSBIAAAABDzCAERFCIJD4SzfAAhH9T91WUDggPgAAAHADAJ0BKiAAEAA+bSySRaQioZgEAEAGxKAJ0ugH4AfgAAiIAAD+5Yc/+1oDg1X+Z//774UR26/zWXTZgAAA"),
        Sample("gif", StickerFormat.GIF, 2, "R0lGODlhIAAQAIEAAAD/AAAAAAAAAAAAACH/C05FVFNDQVBFMi4wAwEAAAAh+QQBBQABACwAAAAAIAAQAAAIKAADABhIsKDBgwgTKlzIsKHDhxAjSpxIsaLFixgzatzIsaPHjyAhBgQAIfkEAQoAAQAsAAAAACAAEACB/wAAAAAAAAAAAAAACCcAAQgcSLCgwYMIEypcyLChw4cQI0qcSLGixYsYM2rcyLGjx48QAwIAOw=="),
        Sample("webpAnim", StickerFormat.WEBP, 2, "UklGRo4AAABXRUJQVlA4WAoAAAASAAAAHwAADwAAQU5JTQYAAAAAAAAAAABBTk1GMgAAAAAAAAAAAB8AAA8AADIAAAJWUDhMGgAAAC8fwAMQDzD/EQMYjPv/R/Q//P////////8BQU5NRigAAAAAAAAAAAAfAAAPAABkAAAAVlA4TA8AAAAvH8ADAAcQ/Y/+ByKi/wEA")
    )
    private val png get() = samples.first().bytes
    private inline fun refuses(block: () -> Unit) {
        var refused = false
        try { block() } catch (_: Exception) { refused = true }
        check(refused) { "Invalid input was accepted" }
    }
    private fun temporary(block: (File) -> Unit) {
        val root = Files.createTempDirectory("sticker-checks-").toFile()
        try { block(root) } finally { check(root.deleteRecursively()) }
    }
    private fun store(root: File, access: () -> Boolean = { true }, decode: (File, StickerMediaInfo) -> Unit = { _, _ -> },
                      sync: (File) -> Unit = {}, bytes: Long = StickerLimits.MAX_LIBRARY_BYTES,
                      items: Int = StickerLimits.MAX_ITEMS) = StickerRepository(root, access, decode, sync, bytes, items)
    private fun put(repo: StickerRepository, bytes: ByteArray, mime: String? = null) = repo.importSticker(ByteArrayInputStream(bytes), mime)
    private fun inspect(root: File, bytes: ByteArray, mime: String? = null): StickerMediaInfo =
        File(root, "sample").also { it.writeBytes(bytes) }.let { StickerMedia.inspect(it, mime) }

    fun animatedOriginalFidelity() = temporary { root ->
        val repo = store(root)
        for (sample in samples.filter { it.frames > 1 }) {
            val first = put(repo, sample.bytes, sample.format.mime)
            check(first.record.media.animated && first.record.media.frames == sample.frames)
            check(!first.duplicate && put(repo, sample.bytes).duplicate)
            check(store(root).read(first.record) { it.readBytes() }.contentEquals(sample.bytes))
            val plan = StickerAnimationPlan.forMedia(first.record.media, 16)
            check(plan.width == 16 && plan.height == 8)
            check(repo.read(first.record) { it.readBytes() }.contentEquals(sample.bytes))
        }
    }
    fun animationPreviewBounds() {
        val media = StickerMediaInfo(StickerFormat.WEBP,1024,512,256)
        val plan = StickerAnimationPlan.forMedia(media,512)
        check(plan.width == 256 && plan.height == 128)
        check(plan.width.toLong() * plan.height * media.frames <= StickerAnimationPlan.MAX_PREVIEW_FRAME_PIXELS)
        check(!StickerAnimationPlan.available(27,media) && StickerAnimationPlan.available(28,media))
        check(!StickerAnimationPlan.available(35,StickerMediaInfo(StickerFormat.GIF,32,16)))
        refuses { StickerAnimationPlan.forMedia(media,513) }
        refuses { StickerAnimationPlan.forMedia(StickerMediaInfo(StickerFormat.PNG,32,16),512) }
        check(StickerAnimationPlan.MAX_PLAYBACK_MS == 15000L)
    }
    fun allFormats() = temporary { root ->
        for (sample in samples) {
            val info = inspect(root, sample.bytes, sample.format.mime)
            check(info == StickerMediaInfo(sample.format, 32, 16, sample.frames)) { sample.name }
            check(info.animated == (sample.frames > 1))
        }
    }
    fun invalidContainersAndMime() = temporary { root ->
        for (sample in samples) {
            refuses { inspect(root, sample.bytes.copyOf(sample.bytes.size - 1)) }
            refuses { inspect(root, sample.bytes + byteArrayOf(1)) }
            refuses { inspect(root, sample.bytes, "text/plain") }
            check(inspect(root, sample.bytes, "application/octet-stream").format == sample.format)
        }
        refuses { inspect(root, ByteArray(32)) }
        refuses { inspect(root, png.copyOf().also { it[40] = (it[40].toInt() xor 1).toByte() }) }
        refuses { inspect(root, png, "image/jpeg") }
        refuses { StickerMediaInfo(StickerFormat.PNG, 4097, 10) }
        refuses { StickerMediaInfo(StickerFormat.GIF, 4096, 4096, 256) }
    }
    fun exactBytesAndDedup() = temporary { root ->
        var decodes = 0
        val repo = store(root, decode = { file, media -> check(file.readBytes().contentEquals(png)); check(media.format == StickerFormat.PNG); decodes++ })
        val first = put(repo, png, "image/png")
        check(!first.duplicate && decodes == 1)
        val expected = MessageDigest.getInstance("SHA-256").digest(png).joinToString("") { "%02x".format(it.toInt() and 255) }
        check(first.record.id == expected)
        val second = put(repo, png, null)
        check(second.duplicate && second.record == first.record && decodes == 1)
        val reopened = store(root)
        check(reopened.list() == listOf(first.record))
        check(reopened.read(first.record) { it.readBytes() }.contentEquals(png))
        check(root.listFiles()!!.single().listFiles()!!.map { it.name }.toSet() == setOf("original", "record"))
    }
    fun decoderAndSyncFailure() = temporary { root ->
        val repo = store(root, decode = { _, _ -> throw IOException("decode failed") })
        refuses { put(repo, png) }
        check(repo.list().isEmpty() && root.listFiles()!!.isEmpty())
        val failingSync = store(root, sync = { if (it.name.startsWith(".pending-")) throw IOException("fsync failed") })
        refuses { put(failingSync, png) }
        check(failingSync.list().isEmpty() && root.listFiles()!!.isEmpty())
    }
    fun boundedCopyAndQuotas() = temporary { root ->
        val limited = store(root, bytes = png.size.toLong(), items = 1)
        val item = put(limited, png).record
        check(put(limited, png).duplicate)
        refuses { put(limited, samples[1].bytes) }
        check(limited.list() == listOf(item))
        val oversized = object : InputStream() {
            private var left = StickerLimits.MAX_FILE_BYTES + 1
            override fun read(): Int { if (left == 0L) return -1; left--; return 0 }
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (left == 0L) return -1
                val count = minOf(len.toLong(), left).toInt(); b.fill(0, off, off + count); left -= count; return count
            }
        }
        refuses { limited.importSticker(oversized, null) }
        check(limited.list() == listOf(item) && root.listFiles()!!.size == 1)
    }
    fun lockedAndRevoked() = temporary { root ->
        var unlocked = true
        val repo = store(root, access = { unlocked })
        unlocked = false
        refuses { repo.list() }; refuses { put(repo, png) }
        unlocked = true
        var admitted = true
        val stream = object : ByteArrayInputStream(png) {
            override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { admitted = false }
        }
        refuses { repo.importSticker(stream, null) { admitted } }
        check(repo.list().isEmpty())
        val item = put(repo, png).record
        refuses { repo.delete(item) { false } }
        check(repo.list() == listOf(item))
        unlocked = false
        refuses { repo.read(item) { it.readBytes() } }; refuses { repo.delete(item) }
        unlocked = true
        check(repo.list() == listOf(item))
    }
    fun corruptionAndAtomicDelete() = temporary { root ->
        val repo = store(root)
        val record = put(repo, png).record
        val original = File(root, "${record.id}/original")
        original.writeBytes(png.copyOf().also { it[40] = (it[40].toInt() xor 1).toByte() })
        refuses { repo.read(record) { it.readBytes() } }
        refuses { put(repo, png) }
        check(repo.list() == listOf(record))
        // Explicit deletion can remove a damaged original when the metadata identity is intact.
        repo.delete(record)
        check(repo.list().isEmpty() && root.listFiles()!!.isEmpty())
        refuses { repo.delete(record) }
    }
    fun recoverStagingAndRejectSymlink() = temporary { root ->
        val pending = File(root, ".pending-${UUID.randomUUID()}"); check(pending.mkdir()); File(pending, "original").writeBytes(png)
        val deleted = File(root, ".deleted-${UUID.randomUUID()}"); check(deleted.mkdir()); File(deleted, "record").writeText("old")
        val repo = store(root)
        check(!pending.exists() && !deleted.exists())
        val record = put(repo, png).record
        val original = File(root, "${record.id}/original")
        val external = File(root, "untouched"); external.writeBytes(png)
        check(original.delete()); Files.createSymbolicLink(original.toPath(), external.toPath())
        refuses { repo.list() }; refuses { repo.delete(record) }
        check(external.readBytes().contentEquals(png))
    }
    fun concurrentDedup() = temporary { root ->
        val repo = store(root)
        val pool = Executors.newFixedThreadPool(4)
        try {
            val items = (1..12).map { pool.submit<StickerImport> { put(repo, png) } }.map { it.get(10, TimeUnit.SECONDS) }
            check(items.count { !it.duplicate } == 1 && items.map { it.record }.distinct().size == 1)
            check(repo.list() == listOf(items.first().record))
        } finally { pool.shutdownNow() }
    }
    fun uncertainPublicationIsNotReplayed() = temporary { root ->
        val repo = store(root, sync = { if (it == root) throw IOException("post-rename sync failed") })
        refuses { put(repo, png) }
        val recovered = store(root)
        check(recovered.list().size == 1)
        check(put(recovered, png).duplicate)
    }
}
