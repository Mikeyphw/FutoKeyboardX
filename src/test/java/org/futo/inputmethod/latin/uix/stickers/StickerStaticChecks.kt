package org.futo.inputmethod.latin.uix.stickers

import org.futo.inputmethod.latin.uix.collections.*
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.IOException
import java.nio.file.Files
import java.security.MessageDigest
import java.util.Base64
import javax.imageio.ImageIO

/** Real JVM storage, codec, selection and capability checks; no Android acceptance claim. */
class StickerStaticChecks {
    private class Memory(var bytes: ByteArray? = null) : CollectionStorage {
        var fail = false
        override fun read() = bytes?.copyOf()
        override fun replace(bytes: ByteArray) { if (fail) throw IOException("injected"); this.bytes = bytes.copyOf() }
    }
    private fun id(n: Int) = n.toString(16).padStart(64, '0')
    private fun media(n: Int, format: StickerFormat = StickerFormat.PNG, frames: Int = 1) = StickerRecord(id(n), (n + 12).toLong(), StickerMediaInfo(format, 32, 16, frames))
    private fun refuses(action: () -> Unit) { check(runCatching(action).isFailure) }
    private val a = media(1)
    private val b = media(2, StickerFormat.WEBP)
    private val c = media(3, StickerFormat.JPEG)
    private fun entry(record: StickerRecord) = CollectionEntry(CollectionKind.STICKER, record.id)

    fun legacyV2Migration() {
        val body = ByteArrayOutputStream().also { out -> DataOutputStream(out).use { s ->
            s.writeInt(0x46584332); s.writeInt(1); s.writeUTF("pack"); s.writeUTF("Original"); s.writeInt(2)
            s.writeUTF("STICKER"); s.writeUTF(a.id); s.writeUTF("EMOJI_SEQUENCE"); s.writeUTF("seq")
            s.writeInt(1); s.writeUTF("seq"); s.writeUTF("Old"); s.writeUTF("👋"); s.writeBoolean(true)
            s.writeInt(1); s.writeUTF("seq")
        } }.toByteArray()
        val v2 = body + MessageDigest.getInstance("SHA-256").digest(body)
        val memory = Memory(v2); val store = CollectionStore(memory)
        val prior = store.library(); check(prior.stickers == StickerShelf() && prior.recents == listOf("seq"))
        check(memory.bytes!!.contentEquals(v2))
        store.labelSticker(a.id, "Alpha")
        check(store.library().copy(stickers = StickerShelf()) == prior)
        check(java.nio.ByteBuffer.wrap(memory.bytes!!).int == 0x46584333)
        check(CollectionStore(memory).library().stickers.details[a.id]?.label == "Alpha")
    }
    fun mixedPacksAndAtomicMove() {
        val mem = Memory(); var n = 0; val store = CollectionStore(mem) { "id-${++n}" }
        val one = store.create("one"); val two = store.create("two")
        val seq = store.createSequence("sequence", "🌟", one)
        store.assignSticker(a.id, null, one); store.assignSticker(b.id, null, one)
        store.reorderEntry(one, entry(b), 0)
        check(store.snapshot().first().entries == listOf(entry(b), seq.entry, entry(a)))
        store.assignSticker(a.id, one, two)
        check(store.snapshot()[1].entries == listOf(entry(a)))
        store.assignSticker(b.id, null, two)
        val before = mem.bytes!!.copyOf()
        refuses { store.assignSticker(b.id, one, two) }; check(mem.bytes!!.contentEquals(before))
        mem.fail = true; refuses { store.assignSticker(a.id, two, one) }; check(mem.bytes!!.contentEquals(before))
        mem.fail = false; store.delete(one); check(store.library().sequences == listOf(seq))
        check(store.snapshot().single().entries == listOf(entry(a), entry(b)))
    }
    fun favoritesRecentsAndSorting() {
        val store = CollectionStore(Memory())
        val pack = store.create("Travel")
        store.assignSticker(b.id, null, pack); store.assignSticker(a.id, null, pack)
        store.labelSticker(a.id, "Zulu"); store.tagSticker(a.id, listOf("beach", "summer")); store.labelSticker(b.id, "alpha"); store.favoriteSticker(b.id, true)
        repeat(70) { store.recordStickerUse(id(it + 100)) }; store.recordStickerUse(a.id); store.recordStickerUse(b.id); store.recordStickerUse(a.id)
        val data = StickerCatalog(listOf(c, a, b), store.library())
        check(data.query(StickerFilter.RECENT) == listOf(a,b)); check(store.library().stickers.recents.size == 64)
        check(data.query(StickerFilter.FAVORITES) == listOf(b))
        check(data.query(StickerFilter.COLLECTION, pack) == listOf(b,a))
        check(data.query(search = "TRAVEL") == listOf(a,b)); check(data.query(search = "ALPHA") == listOf(b)); check(data.query(search = "BEACH") == listOf(a)); check(store.library().stickers.details[a.id]?.tags == listOf("beach", "summer"))
        check(data.query(sort = StickerSort.NAME) == listOf(c,b,a)); check(data.query(sort = StickerSort.SIZE) == listOf(a,b,c))
        check(data.query(sort = StickerSort.FORMAT) == listOf(c,a,b)); store.clearStickerRecents(); check(store.library().stickers.recents.isEmpty())
    }
    fun pruneAndCorruption() {
        val mem = Memory(); val store = CollectionStore(mem)
        val pack = store.create("legacy"); val seq = store.createSequence("", "a", pack)
        val legacy = CollectionEntry(CollectionKind.STICKER, "old-reference")
        store.add(pack, legacy); store.assignSticker(a.id, null, pack); store.assignSticker(b.id, null, pack)
        store.favoriteSticker(a.id,true); store.labelSticker(b.id,"B"); store.recordStickerUse(a.id)
        store.pruneMissingStickers(setOf(b.id)); check(store.snapshot().single().entries == listOf(seq.entry, legacy, entry(b)))
        check(store.library().stickers.details.keys == setOf(b.id)); check(store.library().stickers.recents.isEmpty())
        store.forgetSticker(b.id); check(store.snapshot().single().entries == listOf(seq.entry, legacy))
        refuses { store.labelSticker("../bad", "name") }; refuses { store.labelSticker(a.id, "a\n") }; refuses { store.tagSticker(a.id, listOf("One", "one")) }; refuses { store.tagSticker(a.id, listOf("a,b")) }
        val bad = mem.bytes!!.copyOf(); bad[10] = (bad[10].toInt() xor 1).toByte(); mem.bytes = bad
        refuses { store.favoriteSticker(a.id,true) }; check(mem.bytes!!.contentEquals(bad))
    }
    fun capabilityScopeAndExpiry() {
        var now = 10L; var next = 0
        val table = StickerLeaseTable({ now }, { "00000000-0000-0000-0000-${(++next).toString().padStart(12, '0')}" }, 2, 20)
        val editor = StickerEditorCapability("example.editor",35,listOf("image/*"))
        val other = StickerEditorCapability("other.editor",35,listOf("image/*"))
        val one = table.issue(a,editor,123); val two = table.issue(b,other,234)
        check(table.lookup(one.token,123,"example.editor",false) == one)
        check(table.lookup(one.token,234,"example.editor",false) == null)
        check(table.lookup(one.token,123,"other.editor",false) == null)
        check(table.lookup(one.token,123,null,false) == null)
        check(table.lookup(one.token,0,null,true) == one)
        check(table.lookup("../${one.token}",123,"example.editor",false) == null)
        refuses { table.issue(c,other,234) }; table.revoke(one.token)
        check(table.lookup(one.token,123,"example.editor",false) == null)
        table.issue(c,other,234); now = 30
        check(table.lookup(two.token,234,"other.editor",false) == null)
        val fresh = table.issue(a,editor,123); check(table.clear() == listOf(fresh.token)); check(table.lookup(fresh.token,123,"example.editor",false) == null)
        refuses { table.issue(media(4,StickerFormat.WEBP,2),editor,123) }
        refuses { table.issue(media(5,StickerFormat.GIF),editor,123) }
    }
    fun animatedCapabilityBoundToEditor() {
        val gif = media(6,StickerFormat.GIF,2)
        val webp = media(7,StickerFormat.WEBP,2)
        var now = 10L
        val table = StickerLeaseTable({ now }, ttl = 20)
        val advertised = mutableListOf("image/gif")
        val editor = StickerEditorCapability("example.editor",35,advertised)
        advertised.clear(); advertised.add("image/webp")
        val lease = table.issue(gif,editor,123)
        check(table.lookup(lease.token,123,"example.editor",false)?.record == gif)
        check(table.lookup(lease.token,123,"other.editor",false) == null)
        refuses { table.issue(webp,editor,123) }
        refuses { table.issue(gif,StickerEditorCapability("com.instagram.android",35,listOf("image/gif")),123) }
        refuses { table.issue(gif,StickerEditorCapability("example.editor",24,listOf("image/gif")),123) }
        refuses { table.issue(gif,StickerEditorCapability("example.editor",35,listOf("*/*")),123) }
        val next = table.issue(webp,StickerEditorCapability("example.editor",25,listOf("image/webp")),123)
        check(next.record.media.animated)
        now = 30
        check(table.lookup(lease.token,123,"example.editor",false) == null)
        check(table.lookup(next.token,123,"example.editor",false) == null)
    }
    fun transparentOriginalFidelity() {
        val root = Files.createTempDirectory("futox-static").toFile()
        try {
            val repo = StickerRepository(root,{true},{_,_->},{})
            val png = Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAACAAAAAQCAYAAAB3AH1ZAAAAK0lEQVR4nO3OMQEAAAiEQDS5zXUwxC9QgCsAliFUJ+cPCCdAgAABAgTEAQfbUgMeWOxQ6AAAAABJRU5ErkJggg==")
            val webp = Base64.getDecoder().decode("UklGRiQAAABXRUJQVlA4TBgAAAAvH8ADEA8w/xEDGAyBQOIv3QALRPQ/dQM=")
            for ((bytes, mime) in listOf(png to "image/png", webp to "image/webp")) {
                val record = repo.importSticker(ByteArrayInputStream(bytes),mime).record
                check(record.media.format.mime == mime && !record.media.animated)
                val original = repo.read(record) { it.readBytes() }; check(original.contentEquals(bytes))
                if (mime == "image/png") {
                    val decoded = ImageIO.read(ByteArrayInputStream(original)); val expected = ImageIO.read(ByteArrayInputStream(bytes))
                    check(decoded.colorModel.hasAlpha() && decoded.getRGB(0,0,32,16,null,0,32).contentEquals(expected.getRGB(0,0,32,16,null,0,32)))
                }
            }
        } finally { check(root.deleteRecursively()) }
    }
}
