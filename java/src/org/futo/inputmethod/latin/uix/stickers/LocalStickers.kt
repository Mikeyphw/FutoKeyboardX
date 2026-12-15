package org.futo.inputmethod.latin.uix.stickers

import android.content.Context
import android.content.ComponentCallbacks2
import android.content.res.Configuration
import android.os.PowerManager
import org.futo.inputmethod.latin.uix.collections.SequenceLockObserver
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
    // Registered callbacks belong to the application process; only their admission flag is retained.
    private var previewObserversInstalled = false
    private data class PreviewKey(val record: StickerRecord, val edge: Int)
    private val previews = StickerPreviewCache<PreviewKey, Bitmap>(8L * 1024 * 1024, 128) { it.allocationByteCount.toLong() }
    // Suspended waiters do not occupy decoder threads. Only one preview can verify/decode at once.
    internal val playbackRequests = StickerPlaybackRequests()
    private val animationDecoder = StickerPlaybackDecoder()
    private val previewLoader = StickerPreviewLoader<PreviewKey, File, Bitmap>(previews)

    private fun previewAllowed(context: Context): Boolean =
        LocalCollections.unlocked(context) && context.getSystemService(PowerManager::class.java)?.isInteractive == true

    @Synchronized private fun installPreviewObservers(app: Context) {
        if (previewObserversInstalled) return
        val observer = SequenceLockObserver(app) { previews.clear(); playbackRequests.stopAll() }
        try {
            app.registerComponentCallbacks(object : ComponentCallbacks2 {
                override fun onConfigurationChanged(newConfig: Configuration) = Unit
                override fun onLowMemory() { previews.clear(); playbackRequests.stopAll() }
                override fun onTrimMemory(level: Int) {
                    // A hidden activity is not itself memory pressure: the IME can still use
                    // these previews. All actual trim-pressure levels drop retained references.
                    if (level != ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) { previews.clear(); playbackRequests.stopAll() }
                }
            })
            previewObserversInstalled = true
        } catch (failure: RuntimeException) {
            observer.close()
            throw failure
        }
    }

    @Synchronized fun get(context: Context): StickerRepository {
        val app = context.applicationContext
        check(!app.isDeviceProtectedStorage && LocalCollections.unlocked(app))
        installPreviewObservers(app)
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
            },
            onDeleted = { id -> previews.invalidate { it.record.id == id }; playbackRequests.stopRecord(id) }
        ).also { instance = it }
    }

    /** Still previews share a bounded process cache. Original verification is mandatory even on hits.
     * The ticket is captured before queueing and checked again on UI publication. */
    internal suspend fun preview(context: Context, record: StickerRecord, edge: Int,
                                 authorized: () -> Boolean, deliver: (Bitmap) -> Unit): Boolean {
        require(edge in 1..StickerLimits.PREVIEW_EDGE)
        val app = context.applicationContext
        return previewLoader.load(PreviewKey(record, edge), { authorized() && previewAllowed(app) },
            // Verify under the same repository lock as lookup, decode and delete.
            readVerified = { permitted, consume -> get(app).read(record, permitted, consume) },
            decode = { original -> decode(original, record.media, edge) }, deliver = deliver)
    }

    internal fun clearPreviewCache() = previews.clear()
    internal fun previewCacheSnapshot() = previews.snapshot()
    internal fun previewCacheEntry(record: StickerRecord, edge: Int) = previews.entryState(PreviewKey(record, edge))

    /** Explicit selected-item playback only. The decoder retains a bounded copy, not an open
     * repository file or external URI; import, preview and send never rewrite the original. */
    internal suspend fun animatedPreview(context: Context, record: StickerRecord, edge: Int, authorized: () -> Boolean): Drawable {
        val app = context.applicationContext
        return animationDecoder.load({ authorized() && previewAllowed(app) }) { permitted ->
            decodeAnimation(app, record, edge, permitted)
        }
    }

    private fun decodeAnimation(context: Context, record: StickerRecord, edge: Int, permitted: () -> Boolean): Drawable {
        require(StickerAnimationPlan.available(Build.VERSION.SDK_INT, record.media))
        val plan = StickerAnimationPlan.forMedia(record.media, edge)
        if (Build.VERSION.SDK_INT >= 28) {
            return get(context).read(record, permitted) { file ->
                check(permitted())
                val bytes = file.readBytes()
                require(bytes.size.toLong() == record.size && bytes.size <= StickerLimits.MAX_FILE_BYTES)
                check(permitted())
                val drawable = ImageDecoder.decodeDrawable(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { decoder, info, _ ->
                    check(permitted())
                    require(info.isAnimated && info.size.width == record.media.width && info.size.height == record.media.height &&
                        info.mimeType == record.media.format.mime)
                    decoder.setTargetSize(plan.width, plan.height)
                    decoder.setOnPartialImageListener { false }
                }
                require(drawable is AnimatedImageDrawable && drawable.intrinsicWidth in 1..plan.width &&
                    drawable.intrinsicHeight in 1..plan.height)
                // Respect frame timing, but one play request never starts an unbounded loop.
                drawable.repeatCount = 0
                check(permitted())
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
