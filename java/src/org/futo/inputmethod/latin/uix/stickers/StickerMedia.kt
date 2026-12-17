package org.futo.inputmethod.latin.uix.stickers

import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.File
import java.io.FilterInputStream
import java.util.zip.CRC32

/** Import limits apply to encoded bytes, canvas size and every declared animation frame.
 * No image or animation is ever inflated by this container reader. */
object StickerLimits {
    const val MAX_FILE_BYTES = 16L * 1024 * 1024
    const val MAX_LIBRARY_BYTES = 128L * 1024 * 1024
    const val MAX_ITEMS = 256
    const val MAX_DIMENSION = 4096
    const val MAX_PIXELS = 16L * 1024 * 1024
    const val MAX_FRAMES = 256
    const val MAX_FRAME_PIXELS = 128L * 1024 * 1024
    const val THUMBNAIL_EDGE = 160
    const val PREVIEW_EDGE = 512
}

enum class StickerFormat(val mime: String) {
    PNG("image/png"), WEBP("image/webp"), JPEG("image/jpeg"), GIF("image/gif")
}

data class StickerMediaInfo(val format: StickerFormat, val width: Int, val height: Int, val frames: Int = 1) {
    init {
        require(width in 1..StickerLimits.MAX_DIMENSION && height in 1..StickerLimits.MAX_DIMENSION)
        require(width.toLong() * height <= StickerLimits.MAX_PIXELS)
        require(frames in 1..StickerLimits.MAX_FRAMES)
        require(width.toLong() * height * frames <= StickerLimits.MAX_FRAME_PIXELS)
    }
    val animated: Boolean get() = frames > 1
}

/** Strict, bounded container identification before invoking an Android image decoder.
 * Codec support and a real sampled decode are checked separately by the caller. */
object StickerMedia {
    private val pngMagic = byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 13, 10, 26, 10)
    private fun DataInputStream.exact(count: Int) = ByteArray(count).also(::readFully)
    private fun DataInputStream.tag(count: Int = 4) = String(exact(count), Charsets.US_ASCII)
    private fun DataInputStream.le16() = readUnsignedByte() or (readUnsignedByte() shl 8)
    private fun DataInputStream.le24() = le16() or (readUnsignedByte() shl 16)
    private fun DataInputStream.le32() = le24().toLong() or (readUnsignedByte().toLong() shl 24)
    private fun DataInputStream.skipExact(count: Long) {
        require(count >= 0 && count <= StickerLimits.MAX_FILE_BYTES)
        var remaining = count
        while (remaining > 0) {
            val skipped = skip(remaining)
            if (skipped == 0L) { readUnsignedByte(); remaining-- } else remaining -= skipped
        }
    }
    private fun DataInputStream.gifBlocks() {
        while (true) {
            val count = readUnsignedByte()
            if (count == 0) return
            skipExact(count.toLong())
        }
    }

    fun inspect(file: File, declaredMime: String? = null, authorized: () -> Boolean = { true }): StickerMediaInfo {
        fun guard() { check(authorized() && !Thread.currentThread().isInterrupted) { "Sticker inspection revoked" } }
        guard()
        val size = file.length()
        require(size in 12..StickerLimits.MAX_FILE_BYTES) { "Sticker size outside limits" }
        val guarded = object : FilterInputStream(file.inputStream()) {
            override fun read(): Int { guard(); return super.read() }
            override fun read(b: ByteArray, off: Int, len: Int): Int { guard(); return super.read(b, off, len) }
            override fun skip(n: Long): Long { guard(); return super.skip(n) }
        }
        val info = DataInputStream(BufferedInputStream(guarded)).use { input ->
            input.mark(12)
            val magic = input.exact(12)
            input.reset()
            when {
                magic.copyOf(8).contentEquals(pngMagic) -> png(input, size)
                String(magic, 0, 4, Charsets.US_ASCII) == "RIFF" && String(magic, 8, 4, Charsets.US_ASCII) == "WEBP" -> webp(input, size)
                magic[0] == 0xff.toByte() && magic[1] == 0xd8.toByte() -> jpeg(input)
                String(magic, 0, 6, Charsets.US_ASCII) in setOf("GIF87a", "GIF89a") -> gif(input)
                else -> throw IllegalArgumentException("Unsupported sticker format")
            }.also { require(input.read() == -1) { "Unexpected trailing bytes" } }
        }
        guard()
        require(declaredMime == null || declaredMime in setOf("application/octet-stream", "image/*", "*/*", info.format.mime)) {
            "Sticker MIME does not match content"
        }
        return info
    }

    private fun png(input: DataInputStream, size: Long): StickerMediaInfo {
        require(input.exact(8).contentEquals(pngMagic))
        var remaining = size - 8
        var info: StickerMediaInfo? = null
        var dataSeen = false
        var afterData = false
        val buffer = ByteArray(8192)
        while (remaining >= 12) {
            val length = input.readInt().toLong() and 0xffffffffL
            val typeBytes = input.exact(4)
            val type = String(typeBytes, Charsets.US_ASCII)
            require(type.all { it in 'A'..'Z' || it in 'a'..'z' } && length <= remaining - 12)
            val crc = CRC32().apply { update(typeBytes) }
            if (info == null) {
                require(type == "IHDR" && length == 13L)
                val header = input.exact(13)
                crc.update(header)
                val fields = DataInputStream(header.inputStream())
                info = StickerMediaInfo(StickerFormat.PNG, fields.readInt(), fields.readInt())
                val depth = fields.readUnsignedByte(); val color = fields.readUnsignedByte()
                require(when (color) { 0 -> depth in setOf(1, 2, 4, 8, 16); 2, 4, 6 -> depth in setOf(8, 16); 3 -> depth in setOf(1, 2, 4, 8); else -> false })
                require(fields.readUnsignedByte() == 0 && fields.readUnsignedByte() == 0 && fields.readUnsignedByte() in 0..1)
            } else {
                require(type !in setOf("IHDR", "acTL", "fcTL", "fdAT")) { "Unsupported PNG container" }
                require(type[0].isLowerCase() || type in setOf("PLTE", "IDAT", "IEND"))
                if (type == "IDAT") { require(!afterData); if (length > 0) dataSeen = true }
                else if (dataSeen) afterData = true
                var left = length
                while (left > 0) {
                    val count = minOf(left, buffer.size.toLong()).toInt()
                    input.readFully(buffer, 0, count); crc.update(buffer, 0, count); left -= count
                }
            }
            require((input.readInt().toLong() and 0xffffffffL) == crc.value) { "PNG checksum mismatch" }
            remaining -= length + 12
            if (type == "IEND") {
                require(length == 0L && dataSeen && remaining == 0L)
                return requireNotNull(info)
            }
        }
        throw IllegalArgumentException("PNG has no complete end chunk")
    }

    private fun gif(input: DataInputStream): StickerMediaInfo {
        require(input.tag(6) in setOf("GIF87a", "GIF89a"))
        val width = input.le16(); val height = input.le16()
        StickerMediaInfo(StickerFormat.GIF, width, height)
        val packed = input.readUnsignedByte()
        input.skipExact(2)
        if (packed and 128 != 0) input.skipExact(3L shl ((packed and 7) + 1))
        var frames = 0
        while (true) when (input.readUnsignedByte()) {
            0x3b -> return StickerMediaInfo(StickerFormat.GIF, width, height, frames)
            0x21 -> {
                when (input.readUnsignedByte()) {
                    0xf9 -> { require(input.readUnsignedByte() == 4); input.skipExact(4); require(input.readUnsignedByte() == 0) }
                    0xff -> { require(input.readUnsignedByte() == 11); input.skipExact(11); input.gifBlocks() }
                    0x01 -> { require(input.readUnsignedByte() == 12); input.skipExact(12); input.gifBlocks() }
                    else -> input.gifBlocks()
                }
            }
            0x2c -> {
                val x = input.le16(); val y = input.le16(); val w = input.le16(); val h = input.le16()
                require(w > 0 && h > 0 && x + w <= width && y + h <= height)
                val local = input.readUnsignedByte()
                if (local and 128 != 0) input.skipExact(3L shl ((local and 7) + 1))
                require(input.readUnsignedByte() in 2..8)
                require(input.readUnsignedByte().also { if (it > 0) input.skipExact(it.toLong()) } > 0)
                input.gifBlocks()
                frames++
                StickerMediaInfo(StickerFormat.GIF, width, height, frames)
            }
            else -> throw IllegalArgumentException("Invalid GIF block")
        }
    }

    private fun jpeg(input: DataInputStream): StickerMediaInfo {
        require(input.readUnsignedShort() == 0xffd8)
        var info: StickerMediaInfo? = null
        var scanned = false
        var next = -1
        while (true) {
            val marker = if (next >= 0) next.also { next = -1 } else {
                require(input.readUnsignedByte() == 0xff)
                var value: Int
                do { value = input.readUnsignedByte() } while (value == 0xff)
                value
            }
            if (marker == 0xd9) { require(scanned); return requireNotNull(info) }
            require(marker !in setOf(0, 1, 0xd8) && marker !in 0xd0..0xd7)
            val length = input.readUnsignedShort() - 2
            require(length >= 0)
            when (marker) {
                0xc0, 0xc1, 0xc2 -> {
                    require(info == null && length >= 6)
                    require(input.readUnsignedByte() == 8)
                    val height = input.readUnsignedShort(); val width = input.readUnsignedShort()
                    val components = input.readUnsignedByte()
                    require(components in 1..4 && length == 6 + components * 3)
                    info = StickerMediaInfo(StickerFormat.JPEG, width, height)
                    input.skipExact((length - 6).toLong())
                }
                0xda -> {
                    require(info != null && length >= 4)
                    input.skipExact(length.toLong())
                    scanned = true
                    while (true) {
                        if (input.readUnsignedByte() != 0xff) continue
                        var value: Int
                        do { value = input.readUnsignedByte() } while (value == 0xff)
                        if (value == 0 || value in 0xd0..0xd7) continue
                        next = value; break
                    }
                }
                else -> input.skipExact(length.toLong())
            }
        }
    }

    private fun webpImage(input: DataInputStream, tag: String, length: Long): Pair<Int, Int> {
        val dimensions = if (tag == "VP8L") {
            require(length >= 5 && input.readUnsignedByte() == 0x2f)
            val bits = input.le32()
            require(bits ushr 29 == 0L)
            input.skipExact(length - 5)
            (1 + (bits and 0x3fff).toInt()) to (1 + ((bits shr 14) and 0x3fff).toInt())
        } else {
            require(tag == "VP8 " && length >= 10)
            val frame = input.le24()
            require(frame and 1 == 0 && input.le24() == 0x2a019d)
            val width = input.le16() and 0x3fff; val height = input.le16() and 0x3fff
            input.skipExact(length - 10)
            width to height
        }
        StickerMediaInfo(StickerFormat.WEBP, dimensions.first, dimensions.second)
        return dimensions
    }

    private fun webp(input: DataInputStream, size: Long): StickerMediaInfo {
        require(input.tag() == "RIFF" && input.le32() == size - 8 && input.tag() == "WEBP")
        var remaining = size - 12
        var canvas: Pair<Int, Int>? = null
        var image: Pair<Int, Int>? = null
        var animated = false
        var animationHeader = false
        var frames = 0
        while (remaining >= 8) {
            val tag = input.tag(); val length = input.le32(); val pad = length and 1
            require(length + pad <= remaining - 8)
            when (tag) {
                "VP8X" -> {
                    require(canvas == null && image == null && remaining == size - 12 && length == 10L)
                    val flags = input.readUnsignedByte()
                    require(flags and 0xc1 == 0 && input.le24() == 0)
                    animated = flags and 2 != 0
                    canvas = (input.le24() + 1) to (input.le24() + 1)
                    StickerMediaInfo(StickerFormat.WEBP, canvas.first, canvas.second)
                }
                "VP8 ", "VP8L" -> {
                    require(image == null && !animated)
                    image = webpImage(input, tag, length)
                }
                "ANIM" -> {
                    require(animated && !animationHeader && frames == 0 && length == 6L)
                    input.skipExact(length); animationHeader = true
                }
                "ANMF" -> {
                    val bounds = requireNotNull(canvas)
                    require(animated && animationHeader && length >= 24)
                    val x = input.le24() * 2; val y = input.le24() * 2
                    val w = input.le24() + 1; val h = input.le24() + 1
                    input.le24() // duration; preserve original bytes
                    require(input.readUnsignedByte() and 0xfc == 0)
                    require(x.toLong() + w <= bounds.first && y.toLong() + h <= bounds.second)
                    var left = length - 16
                    var frameImage: Pair<Int, Int>? = null
                    var alpha = false
                    while (left >= 8) {
                        val inner = input.tag(); val len = input.le32(); val innerPad = len and 1
                        require(len + innerPad <= left - 8)
                        when (inner) {
                            "ALPH" -> { require(!alpha && frameImage == null && len > 0); alpha = true; input.skipExact(len) }
                            "VP8 ", "VP8L" -> { require(frameImage == null && !(alpha && inner == "VP8L")); frameImage = webpImage(input, inner, len) }
                            else -> throw IllegalArgumentException("Unsupported WebP frame chunk")
                        }
                        if (innerPad != 0L) require(input.readUnsignedByte() == 0)
                        left -= 8 + len + innerPad
                    }
                    require(left == 0L && frameImage == (w to h))
                    frames++
                    StickerMediaInfo(StickerFormat.WEBP, bounds.first, bounds.second, frames)
                }
                else -> input.skipExact(length)
            }
            if (pad != 0L) require(input.readUnsignedByte() == 0)
            remaining -= 8 + length + pad
        }
        require(remaining == 0L)
        if (animated) {
            val bounds = requireNotNull(canvas)
            require(animationHeader && frames > 0 && image == null)
            // A one-frame ANMF container is still animation transport, not a static WebP.
            require(frames >= 2) { "Single-frame animated WebP is not supported" }
            return StickerMediaInfo(StickerFormat.WEBP, bounds.first, bounds.second, frames)
        }
        val bounds = requireNotNull(image)
        require(canvas == null || canvas == bounds)
        return StickerMediaInfo(StickerFormat.WEBP, bounds.first, bounds.second)
    }
}

/** Preview resource budget, independent from the immutable encoded media and send capability. */
internal data class StickerAnimationPlan(val width: Int, val height: Int) {
    companion object {
        const val MAX_PLAYBACK_MS = 15_000L
        const val MAX_PREVIEW_FRAME_PIXELS = 16L * 1024 * 1024
        fun available(api: Int, media: StickerMediaInfo) = api >= 28 && media.animated &&
            media.format in setOf(StickerFormat.GIF, StickerFormat.WEBP)
        fun forMedia(media: StickerMediaInfo, edge: Int): StickerAnimationPlan {
            require(available(28, media) && edge in 1..StickerLimits.PREVIEW_EDGE)
            var sample = 1
            while (true) {
                val width = (media.width + sample - 1) / sample
                val height = (media.height + sample - 1) / sample
                if (maxOf(width, height) <= edge && width.toLong() * height * media.frames <= MAX_PREVIEW_FRAME_PIXELS)
                    return StickerAnimationPlan(width, height)
                sample *= 2
            }
        }
    }
}
