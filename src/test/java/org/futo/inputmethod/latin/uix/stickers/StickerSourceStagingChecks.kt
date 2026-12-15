package org.futo.inputmethod.latin.uix.stickers

import java.io.ByteArrayInputStream
import java.io.InputStream
import java.io.File
import java.nio.file.Files

internal object StickerSourceStagingChecks {
    private fun withCache(action: (File) -> Unit) {
        val cache = Files.createTempDirectory("sticker-source-check").toFile()
        try { action(cache) } finally { check(cache.deleteRecursively()) }
    }
    fun exactBytesAndIndependentStaging() = withCache { cache ->
        val bytes = ByteArray(31_337) { (it * 19).toByte() }
        BackupStaging.openStickerSource(cache).use { stage ->
            val source = File(stage.directory, "media-0")
            stageStickerSource(ByteArrayInputStream(bytes), source) { true }
            check(source.readBytes().contentEquals(bytes))
            check(runCatching { BackupStaging.openStickerSource(cache).close() }.isFailure)
            BackupStaging.open(cache).use { backup -> check(backup.directory.parentFile != stage.directory.parentFile) }
        }
        BackupStaging.openStickerSource(cache).use { check(it.directory.listFiles()?.isEmpty() == true) }
    }
    fun lateReadIsNotWritten() = withCache { cache ->
        var live = true
        val source = object : InputStream() {
            override fun read() = error("single byte read not expected")
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                live = false; b[off] = 1; return 1
            }
        }
        BackupStaging.openStickerSource(cache).use { stage ->
            val file = File(stage.directory, "media-0")
            check(runCatching { stageStickerSource(source, file) { live } }.isFailure)
            check(file.length() == 0L)
        }
    }
    fun oversizedSourceNeverExceedsBound() = withCache { cache ->
        val source = object : InputStream() {
            override fun read() = 0
            override fun read(b: ByteArray, off: Int, len: Int) = len
        }
        BackupStaging.openStickerSource(cache).use { stage ->
            val file = File(stage.directory, "media-0")
            check(runCatching { stageStickerSource(source, file) { true } }.isFailure)
            check(file.length() == StickerLimits.MAX_FILE_BYTES)
        }
        BackupStaging.openStickerSource(cache).use { check(it.directory.listFiles()?.isEmpty() == true) }
    }
}
