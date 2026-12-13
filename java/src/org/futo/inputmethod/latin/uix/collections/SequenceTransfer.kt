package org.futo.inputmethod.latin.uix.collections

import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction

/** Portable exchange; IDs and recents are deliberately local. No implicit clipboard or network access. */
object SequenceTransfer {
    const val MIME_JSON = "application/json"
    const val MIME_TEXT = "text/plain"
    private const val SCHEMA = "futox.emoji-sequences.v1"
    const val MAX_BYTES = 2 * 1024 * 1024

    fun text(value: String): List<SequenceDraft> = listOf(SequenceDraft("", value))

    fun decodeUtf8(bytes: ByteArray): String {
        require(bytes.size <= MAX_BYTES)
        return Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()
    }

    fun exportJson(drafts: List<SequenceDraft>): String {
        require(drafts.size in 1..SequenceRecord.MAX_ITEMS)
        val out = StringBuilder("{\"schema\":\"$SCHEMA\",\"items\":[")
        drafts.forEachIndexed { i, draft ->
            if (i != 0) out.append(',')
            out.append("{\"label\":"); appendQuoted(out, draft.label)
            out.append(",\"text\":"); appendQuoted(out, draft.text)
            out.append(",\"favorite\":").append(draft.favorite).append('}')
            require(out.length <= MAX_BYTES)
        }
        out.append("]}")
        return out.toString().also { require(it.toByteArray(Charsets.UTF_8).size <= MAX_BYTES) }
    }

    private fun appendQuoted(out: StringBuilder, text: String) {
        out.append('"')
        for (c in text) when (c) {
            '"', '\\' -> out.append('\\').append(c)
            in '\u0000'..'\u001f' -> out.append("\\u").append(c.code.toString(16).padStart(4, '0'))
            else -> out.append(c)
        }
        out.append('"')
    }

    /** Narrow strict JSON parser for the versioned transfer schema. No duplicate/unknown fields. */
    fun importJson(raw: String): List<SequenceDraft> {
        require(raw.length <= MAX_BYTES && validSequenceUnicode(raw) && raw.toByteArray(Charsets.UTF_8).size <= MAX_BYTES)
        return Reader(raw).document()
    }

    private class Reader(private val input: String) {
        private var pos = 0
        private fun ws() { while (pos < input.length && input[pos] in " \t\r\n") pos++ }
        private fun take(c: Char): Boolean { ws(); return if (pos < input.length && input[pos] == c) { pos++; true } else false }
        private fun expect(c: Char) { require(take(c)) { "Invalid sequence JSON" } }
        private fun literal(s: String): Boolean { ws(); return if (input.startsWith(s, pos)) { pos += s.length; true } else false }
        private fun string(limit: Int): String {
            expect('"')
            val out = StringBuilder()
            while (pos < input.length) {
                val c = input[pos++]
                if (c == '"') return out.toString().also { require(validSequenceUnicode(it)) }
                if (c == '\\') {
                    require(pos < input.length)
                    out.append(when (val e = input[pos++]) {
                        '"', '\\', '/' -> e
                        'b' -> '\b'; 'f' -> '\u000c'; 'n' -> '\n'; 'r' -> '\r'; 't' -> '\t'
                        'u' -> { require(pos + 4 <= input.length); val h = input.substring(pos, pos + 4); require(h.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }); pos += 4; h.toInt(16).toChar() }
                        else -> throw IllegalArgumentException("Invalid JSON escape")
                    })
                } else { require(c >= ' '); out.append(c) }
                require(out.length <= limit)
            }
            throw IllegalArgumentException("Unterminated JSON string")
        }
        private fun fields(read: (String) -> Unit) {
            expect('{'); val seen = mutableSetOf<String>()
            require(!take('}'))
            do { val key = string(32); require(seen.add(key)); expect(':'); read(key) } while (take(','))
            expect('}')
        }
        private fun item(): SequenceDraft {
            var label: String? = null; var text: String? = null; var favorite: Boolean? = null
            fields { key -> when (key) {
                "label" -> label = string(120)
                "text" -> text = string(SequenceRecord.MAX_TEXT)
                "favorite" -> favorite = when { literal("true") -> true; literal("false") -> false; else -> throw IllegalArgumentException("Invalid favorite") }
                else -> throw IllegalArgumentException("Unknown item field")
            } }
            return SequenceDraft(requireNotNull(label), requireNotNull(text), requireNotNull(favorite))
        }
        fun document(): List<SequenceDraft> {
            var schema: String? = null; var items: List<SequenceDraft>? = null
            fields { key -> when (key) {
                "schema" -> schema = string(64)
                "items" -> { expect('['); val records = mutableListOf<SequenceDraft>(); require(!take(']'))
                    do { require(records.size < SequenceRecord.MAX_ITEMS); records.add(item()) } while (take(','))
                    expect(']'); items = records }
                else -> throw IllegalArgumentException("Unknown document field")
            } }
            ws(); require(pos == input.length && schema == SCHEMA)
            return requireNotNull(items)
        }
    }
}
