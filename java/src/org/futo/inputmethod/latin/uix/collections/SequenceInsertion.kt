package org.futo.inputmethod.latin.uix.collections

/** A refusal is never retried automatically; an exception may leave delivery uncertain. */
enum class SequenceInsertResult { ACCEPTED, REJECTED, STALE, UNAVAILABLE, UNKNOWN }

object SequenceInsertion {
    /** Exactly one text commit; no key events, send action, whitespace processing or clipboard. */
    fun insert(text: String, current: () -> Boolean, finish: () -> Boolean, commit: (String) -> Boolean): SequenceInsertResult {
        if (text.isEmpty() || text.length > SequenceRecord.MAX_TEXT || !validSequenceUnicode(text)) return SequenceInsertResult.UNAVAILABLE
        return try {
            if (!current()) SequenceInsertResult.STALE
            else if (!finish()) SequenceInsertResult.REJECTED
            else if (!current()) SequenceInsertResult.STALE
            else if (commit(text)) SequenceInsertResult.ACCEPTED else SequenceInsertResult.REJECTED
        } catch (_: RuntimeException) { SequenceInsertResult.UNKNOWN }
    }
}
