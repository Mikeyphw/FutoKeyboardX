package org.futo.inputmethod.latin.uix.stickers

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.system.Os
import android.system.OsConstants
import org.futo.inputmethod.latin.uix.collections.LocalCollections
import java.io.File
import java.nio.ByteBuffer

/** App-owned original bytes are excluded from backup and never registered as public content. */
object LocalStickers {
    private var instance: StickerRepository? = null

    @Synchronized fun get(context: Context): StickerRepository {
        val app = context.applicationContext
        check(!app.isDeviceProtectedStorage && LocalCollections.unlocked(app))
        return instance ?: StickerRepository(
            File(app.noBackupFilesDir, "futox-stickers-v1"),
            { LocalCollections.unlocked(app) },
            { file, media -> decode(file, media, StickerLimits.THUMBNAIL_EDGE).recycle() },
            { directory ->
                // O_CLOEXEC is public in the Java SDK from API 27, but the Android
                // native ABI has supported the atomic open flag (octal 02000000) earlier.
                // Preserve close-on-exec on API 24–26 without a post-open fcntl race.
                val closeOnExec = if (Build.VERSION.SDK_INT >= 27) OsConstants.O_CLOEXEC else 0x80000
                val fd = Os.open(directory.path, OsConstants.O_RDONLY or OsConstants.O_NOFOLLOW or closeOnExec, 0)
                try {
                    check(OsConstants.S_ISDIR(Os.fstat(fd).st_mode))
                    Os.fsync(fd)
                } finally { Os.close(fd) }
            }
        ).also { instance = it }
    }

    /** Only sampled still previews, including the first frame of animations. No persistent bitmap cache. */
    fun preview(context: Context, record: StickerRecord, edge: Int): Bitmap {
        require(edge in 1..StickerLimits.PREVIEW_EDGE)
        return get(context).read(record) { decode(it, record.media, edge) }
    }

    /** Explicit selected-item playback only. The decoder retains a bounded copy, not an open
     * repository file or external URI; import, preview and send never rewrite the original. */
    internal fun animatedPreview(context: Context, record: StickerRecord, edge: Int): Drawable {
        require(StickerAnimationPlan.available(Build.VERSION.SDK_INT, record.media))
        val plan = StickerAnimationPlan.forMedia(record.media, edge)
        if (Build.VERSION.SDK_INT >= 28) {
            return get(context).read(record) { file ->
                val bytes = file.readBytes()
                require(bytes.size.toLong() == record.size && bytes.size <= StickerLimits.MAX_FILE_BYTES)
                val drawable = ImageDecoder.decodeDrawable(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { decoder, info, _ ->
                    require(info.isAnimated && info.size.width == record.media.width && info.size.height == record.media.height &&
                        info.mimeType == record.media.format.mime)
                    decoder.setTargetSize(plan.width, plan.height)
                    decoder.setOnPartialImageListener { false }
                }
                require(drawable is AnimatedImageDrawable && drawable.intrinsicWidth in 1..plan.width &&
                    drawable.intrinsicHeight in 1..plan.height)
                // Respect frame timing, but one play request never starts an unbounded loop.
                drawable.repeatCount = 0
                drawable
            }
        }
        throw IllegalArgumentException("Animated preview requires Android 9 or later")
    }

    private fun decode(file: File, media: StickerMediaInfo, edge: Int): Bitmap {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        val bitmap: Bitmap? = if (bounds.outWidth == media.width && bounds.outHeight == media.height && bounds.outMimeType == media.format.mime) {
            var sample = 1
            val largest = maxOf(media.width, media.height)
            while ((largest + sample - 1) / sample > edge) sample *= 2
            BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
                inScaled = false
            })
        } else null
        val decoded = bitmap ?: if (Build.VERSION.SDK_INT >= 28) {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
                require(info.size.width == media.width && info.size.height == media.height && info.mimeType == media.format.mime)
                var sample = 1
                val largest = maxOf(media.width, media.height)
                while ((largest + sample - 1) / sample > edge) sample *= 2
                decoder.setTargetSampleSize(sample)
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.setOnPartialImageListener { false }
            }
        } else throw IllegalArgumentException("Sticker decoder unavailable")
        if (decoded.width !in 1..edge || decoded.height !in 1..edge || decoded.allocationByteCount > edge.toLong() * edge * 4) {
            decoded.recycle()
            throw IllegalArgumentException("Sticker preview exceeds allocation bound")
        }
        return decoded
    }
}
