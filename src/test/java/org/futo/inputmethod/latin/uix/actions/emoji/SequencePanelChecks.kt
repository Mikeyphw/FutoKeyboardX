package org.futo.inputmethod.latin.uix.actions.emoji

import org.futo.inputmethod.latin.uix.collections.CollectionEntry
import org.futo.inputmethod.latin.uix.collections.CollectionKind
import org.futo.inputmethod.latin.uix.collections.KeyboardCollection
import org.futo.inputmethod.latin.uix.collections.SequenceFilter
import org.futo.inputmethod.latin.uix.collections.SequenceLibrary
import org.futo.inputmethod.latin.uix.collections.SequenceRecord

class SequencePanelChecks {
    private val one = SequenceRecord("one", "Greeting", "  👩🏽‍💻\n❤️  ", true)
    private val two = SequenceRecord("two", "Reply", "Aff 🇧🇷")
    private val three = SequenceRecord("three", "Reply", "e\u0301")
    private val pack = KeyboardCollection("pack", "Mixed", listOf(two.entry,
        CollectionEntry(CollectionKind.STICKER, "a".repeat(64)), one.entry,
        CollectionEntry(CollectionKind.EMOJI_SEQUENCE, "missing")))
    private val other = KeyboardCollection("other", "Empty", emptyList())
    private val state = SequenceLibrary(listOf(pack, other), listOf(one, two, three), listOf(two.id, one.id))
    fun originalOrderAndUnicode() {
        val view = presentSequencePanel(state, SequencePanelSelection(), "")
        check(view.rows == listOf(one, two, three))
        check(view.rows.first().text == "  👩🏽‍💻\n❤️  ")
        check(view.rows.last().text == "e\u0301")
    }
    fun filterAndSearch() {
        check(presentSequencePanel(state, SequencePanelSelection(SequenceFilter.FAVORITES), "GREETING").rows == listOf(one))
        check(presentSequencePanel(state, SequencePanelSelection(SequenceFilter.FAVORITES), "aff").rows.isEmpty())
        check(presentSequencePanel(state, SequencePanelSelection(), "🇧🇷").rows == listOf(two))
        check(presentSequencePanel(state, SequencePanelSelection(), "e\u0301").rows == listOf(three))
    }
    fun recentOrderAndAvailability() {
        val view = presentSequencePanel(state, SequencePanelSelection(SequenceFilter.RECENT), "")
        check(view.rows == listOf(two, one) && view.hasRecents)
        check(presentSequencePanel(state, view.selection, "greeting").rows == listOf(one))
        val cleared = presentSequencePanel(state.copy(recents = emptyList()), view.selection, "")
        check(cleared.rows.isEmpty() && !cleared.hasRecents && !cleared.emptyLibrary)
    }
    fun collectionMembershipAndOrdering() {
        val view = presentSequencePanel(state, SequencePanelSelection(SequenceFilter.COLLECTION, pack.id), "")
        check(view.rows == listOf(two, one))
        check(view.collections == listOf(pack, other))
        check(presentSequencePanel(state, view.selection, "aff").rows == listOf(two))
        val empty = presentSequencePanel(state, SequencePanelSelection(SequenceFilter.COLLECTION, other.id), "")
        check(empty.rows.isEmpty() && !empty.emptyLibrary)
    }
    fun staleSelectionFallsBack() {
        val previous = SequencePanelSelection(SequenceFilter.COLLECTION, pack.id)
        val view = presentSequencePanel(state.copy(collections = listOf(other)), previous, "reply")
        check(view.selection == SequencePanelSelection())
        check(view.rows == listOf(two, three))
        check(SequencePanelSelection(SequenceFilter.FAVORITES, pack.id).normalized(state).collection == null)
    }
    fun emptyVersusNoResults() {
        val empty = presentSequencePanel(SequenceLibrary(), SequencePanelSelection(), "")
        check(empty.emptyLibrary && !empty.hasRecents && empty.rows.isEmpty())
        val noMatches = presentSequencePanel(state, SequencePanelSelection(), "does-not-exist")
        check(!noMatches.emptyLibrary && noMatches.rows.isEmpty())
    }
}
