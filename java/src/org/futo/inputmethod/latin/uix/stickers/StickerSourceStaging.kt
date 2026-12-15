package org.futo.inputmethod.latin.uix.stickers

import java.io.File
import java.io.FileOutputStream
import java.io.InputStream

/** Copy an external source unchanged, outside repository locks. No media is admitted here. */
internal fun stageStickerSource(input: InputStream, destination: File, authorized: () -> Boolean) {
    fun guard() = check(authorized() && !Thread.currentThread().isInterrupted)
    guard()
    check(destination.createNewFile())
    FileOutputStream(destination).use { output ->
        val buffer = ByteArray(8192)
        var total = 0L
        while (true) {
            guard()
            val count = input.read(buffer)
            guard() // A read that began before revocation may still return bytes afterwards.
            if (count < 0) break
            check(count > 0)
            total += count
            require(total <= StickerLimits.MAX_FILE_BYTES) { "Sticker exceeds size limit" }
            output.write(buffer, 0, count)
        }
        guard()
        output.flush()
    }
    guard()
}
