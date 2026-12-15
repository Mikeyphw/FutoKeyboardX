package org.futo.inputmethod.latin.uix.collections

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.IOException

/** Shared hosted JUnit and standalone JVM behavioral cases. */
class SequenceChecks {
    private class Memory : CollectionStorage {
        var bytes: ByteArray? = null
        var fail = false
        override fun read() = bytes?.copyOf()
        override fun replace(bytes: ByteArray) {
            if (fail) throw IOException("Injected atomic write failure")
            this.bytes = bytes.copyOf()
        }
    }
    private val memory = Memory()
    private var serial = 0
    private val store = CollectionStore(memory) { "id-${++serial}" }
    private val exact = "  .\n👩🏽‍💻❤️\r\n🇧🇷\t\u200b\u2060\u0000e\u0301  "
    private fun refuses(block: () -> Unit) {
        try { block() } catch (_: IllegalArgumentException) { return } catch (_: IOException) { return }
        error("Invalid operation accepted")
    }
    fun migration() {
        val out = ByteArrayOutputStream()
        DataOutputStream(out).use { s ->
            s.writeInt(0x46584331); s.writeInt(1); s.writeUTF("old"); s.writeUTF("Old")
            s.writeInt(2); s.writeUTF("STICKER"); s.writeUTF("image-1"); s.writeUTF("EMOJI_SEQUENCE"); s.writeUTF("orphan")
        }
        val original = out.toByteArray(); memory.bytes = original.copyOf()
        check(store.library().sequences.isEmpty()); check(memory.bytes!!.contentEquals(original))
        refuses { CollectionStore(memory) { "orphan" }.createSequence("x", exact) }
        check(memory.bytes!!.contentEquals(original))
        val row = store.createSequence("test", exact, "old")
        val saved = CollectionStore(memory).library()
        check(saved.sequences.single() == row); check(saved.collections.single().entries.size == 3)
        check(saved.collections.single().entries.first() == CollectionEntry(CollectionKind.STICKER, "image-1"))
        check(java.nio.ByteBuffer.wrap(memory.bytes!!).int == 0x46584333)
    }
    fun exactRoundTrip() {
        val one = store.createSequence("Mixed", exact)
        check(CollectionStore(memory).library().sequences.single().text == exact)
        val two = store.duplicateSequence(one)
        check(one.id != two.id && one.text == two.text)
        val changed = "\n$exact\r\n"
        store.editSequence(two, "Modified", changed)
        refuses { store.editSequence(two, "Stale", "no") }
        check(store.library().sequences.last().text == changed)
    }
    fun atomicDeleteAndMove() {
        val a = store.create("A"); val b = store.create("B"); val row = store.createSequence("x", exact, a)
        store.recordSequenceUse(row); val old = memory.bytes!!.copyOf()
        memory.fail = true; refuses { store.assignSequence(row, a, b) }; refuses { store.deleteSequence(row) }
        check(memory.bytes!!.contentEquals(old)); memory.fail = false
        store.assignSequence(row, a, b); check(store.snapshot().first().entries.isEmpty())
        val c = store.createCollectionForSequence(row, b, "C")
        check(store.snapshot().find { it.id == b }!!.entries.isEmpty())
        check(store.snapshot().find { it.id == c }!!.entries == listOf(row.entry))
        store.deleteSequence(row); check(store.library().recents.isEmpty()); check(store.library().sequences.isEmpty()); check(store.snapshot().all { it.entries.isEmpty() })
    }
    fun filtersAndOrdering() {
        val a = store.create("A"); val one = store.createSequence("FAMILY", exact, a); val two = store.createSequence("Other", "two", a)
        store.favoriteSequence(one, true); val favorite = store.library().sequences.first(); store.recordSequenceUse(favorite); store.recordSequenceUse(two); store.recordSequenceUse(favorite)
        val lib = store.library(); check(lib.query(SequenceFilter.FAVORITES) == listOf(favorite)); check(lib.query(SequenceFilter.RECENT) == listOf(favorite,two))
        check(lib.query(search = "family") == listOf(favorite)); check(lib.query(search = "👩🏽‍💻") == listOf(favorite)); check(lib.query(SequenceFilter.COLLECTION,a) == listOf(favorite,two))
        store.reorderSequence(two,0); store.reorderEntry(a,two.entry,0); check(store.library().query(SequenceFilter.COLLECTION,a) == listOf(two,favorite)); check(store.library().sequences == listOf(two,favorite))
        store.clearSequenceRecents(); check(store.library().recents.isEmpty())
    }
    fun managerFilteredExport() {
        val group = store.create("Collection")
        val one = store.createSequence("Family", exact, group)
        val two = store.createSequence("Family alternate", "alternate")
        store.createSequence("Unrelated", "other", group)
        store.favoriteSequence(one, true)
        val favorite = store.library().sequences.first { it.id == one.id }
        store.recordSequenceUse(two); store.recordSequenceUse(favorite)
        val lib = store.library()
        val visible = lib.query(SequenceFilter.COLLECTION, group, "family")
        check(visible == listOf(favorite))
        check(SequenceTransfer.importJson(SequenceTransfer.exportJson(visible.map { it.draft })) == listOf(favorite.draft))
        check(lib.query(SequenceFilter.RECENT, search = "family") == listOf(favorite, two))
        check(lib.query(SequenceFilter.FAVORITES, search = "👩🏽‍💻") == listOf(favorite))
        check(lib.query(SequenceFilter.FAVORITES, search = "alternate").isEmpty())
        store.favoriteSequence(favorite, false)
        refuses { store.favoriteSequence(favorite, false) }
        check(store.library().query(SequenceFilter.FAVORITES).isEmpty())
    }
    fun editorValidationAndExactSave() {
        check(validSequenceEditorLabel(""))
        check(validSequenceEditorLabel("x".repeat(120)))
        check(!validSequenceEditorLabel("x".repeat(121)))
        check(!validSequenceEditorLabel("line\nbreak"))
        check(!validSequenceEditorLabel("\ud800"))
        check(!validSequenceEditorText(""))
        check(validSequenceEditorText(exact))
        check(validSequenceEditorText("x".repeat(SequenceRecord.MAX_TEXT)))
        check(!validSequenceEditorText("x".repeat(SequenceRecord.MAX_TEXT + 1)))
        check(!validSequenceEditorText("\udc00"))
        check(validCollectionEditorName("  Pack  "))
        check(!validCollectionEditorName("   "))
        check(!validCollectionEditorName("x".repeat(81)))
        check(!validCollectionEditorName("a\nb"))
        check(!validCollectionEditorName("\ud800"))
        val group = store.create("  Pack  ")
        val draft = SequenceDraft("  label  ", exact)
        val created = store.createSequence(draft.label, draft.text, group)
        check(created.draft == draft)
        check(store.library().collections.single().entries == listOf(created.entry))
        store.editSequence(created, "", "\n$exact\r\n")
        check(store.library().sequences.single().text == "\n$exact\r\n")
        check(store.library().collections.single().entries == listOf(created.entry))
        val before = memory.bytes!!.copyOf()
        refuses { store.editSequence(created, "stale", "text") }
        refuses { store.createSequence("", exact, "missing") }
        check(memory.bytes!!.contentEquals(before))
    }
    fun recentBound() {
        val rows = (0..70).map { store.createSequence("", "s-$it") }; rows.forEach(store::recordSequenceUse)
        check(store.library().recents == rows.takeLast(SequenceRecord.MAX_RECENTS).reversed().map { it.id })
    }
    fun transfer() {
        val drafts = listOf(SequenceDraft("quotes\"\\", exact, true), SequenceDraft("", "\n ", false))
        val json = SequenceTransfer.exportJson(drafts)
        check(SequenceTransfer.importJson(SequenceTransfer.decodeUtf8(json.toByteArray())) == drafts)
        check(SequenceTransfer.text(exact).single().text == exact)
        val records = store.importSequences(drafts); check(records.map { it.draft } == drafts)
        check(store.importSequences(drafts).none { it.id in records.map { r -> r.id } })
        val previous = memory.bytes!!.copyOf(); refuses { store.importSequences(drafts,"missing") }; check(memory.bytes!!.contentEquals(previous))
    }
    fun invalidTransfer() {
        val json = SequenceTransfer.exportJson(listOf(SequenceDraft("", "x")))
        for (bad in listOf(json + "x", json.replace("\"favorite\":false", "\"favorite\":false,\"favorite\":true"), json.replace("\"text\":\"x\"", "\"text\":\"\\uD800\""), json.replace("\"text\":\"x\"", "\"text\":\"\\u+123\""), json.replace("\"text\":\"x\"", "\"text\":\"\""), json.replace("\"label\":\"\",", ""), json.replace("\"label\":\"\"", "\"unknown\":\"\""), json.replace("v1", "v2"))) refuses { SequenceTransfer.importJson(bad) }
        refuses { SequenceTransfer.decodeUtf8(byteArrayOf(0xc0.toByte(),0xaf.toByte())) }
        refuses { SequenceDraft("", "\ud800") }; refuses { SequenceDraft("", "x".repeat(SequenceRecord.MAX_TEXT+1)) }; refuses { SequenceDraft("a\n", "x") }
    }
    fun corruption() {
        store.createSequence("",exact); val bad = memory.bytes!!.copyOf(); bad[12] = (bad[12].toInt() xor 1).toByte(); memory.bytes = bad.copyOf()
        refuses { store.createSequence("", "new") }; check(memory.bytes!!.contentEquals(bad))
    }
    fun insertion() {
        var count = 0; var delivered = ""; var finishes = 0; var current = true
        fun commit(s: String): Boolean { count++; delivered=s; return true }
        check(SequenceInsertion.insert(exact, { current }, { finishes++; true }, ::commit) == SequenceInsertResult.ACCEPTED)
        check(count==1 && delivered==exact && finishes==1)
        current=false; check(SequenceInsertion.insert(exact,{current},{error("must not finish")},::commit)==SequenceInsertResult.STALE)
        current=true; check(SequenceInsertion.insert(exact,{current},{current=false;true},::commit)==SequenceInsertResult.STALE)
        current=true; check(SequenceInsertion.insert(exact,{current},{false},::commit)==SequenceInsertResult.REJECTED)
        check(SequenceInsertion.insert("",{true},{true},::commit)==SequenceInsertResult.UNAVAILABLE)
        check(count==1)
        check(SequenceInsertion.insert(exact,{true},{true},{count++;false})==SequenceInsertResult.REJECTED)
        check(SequenceInsertion.insert(exact,{true},{true},{count++;throw IllegalStateException("uncertain")})==SequenceInsertResult.UNKNOWN)
        check(count==3)
    }
}
