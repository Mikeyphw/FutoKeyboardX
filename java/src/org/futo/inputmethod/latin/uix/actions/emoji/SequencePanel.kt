package org.futo.inputmethod.latin.uix.actions.emoji

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.futo.inputmethod.latin.R
import org.futo.inputmethod.latin.common.Constants
import org.futo.inputmethod.latin.uix.KeyboardManagerForAction
import org.futo.inputmethod.latin.uix.collections.LocalCollections
import org.futo.inputmethod.latin.uix.collections.SequenceFilter
import org.futo.inputmethod.latin.uix.collections.SequenceInsertResult
import org.futo.inputmethod.latin.uix.collections.SequenceLibrary
import org.futo.inputmethod.latin.uix.collections.SequenceLockObserver
import org.futo.inputmethod.latin.uix.collections.SequenceManagerActivity
import org.futo.inputmethod.latin.uix.collections.SequenceRecord
import org.futo.inputmethod.latin.uix.collections.SequenceTarget

/** A category of the existing emoji action, not another IME or auto-send action. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SequencePanel(manager: KeyboardManagerForAction, target: SequenceTarget?, query: String, editingSearch: Boolean) {
    val context = manager.getContext()
    val view = LocalView.current
    var library by remember { mutableStateOf<SequenceLibrary?>(null) }
    var filter by remember { mutableStateOf(SequenceFilter.ALL) }
    var collection by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<Int?>(null) }
    var revoked by remember { mutableStateOf(false) }
    var recentWarning by remember { mutableStateOf(false) }

    val current = target?.let(manager::isSequenceTargetCurrent) == true
    LaunchedEffect(current) { if (!current) library = null }

    fun refresh() {
        if (target == null || revoked || !manager.isSequenceTargetCurrent(target)) {
            library = null
            error = R.string.action_clipboard_manager_error_device_locked_title.takeIf { !LocalCollections.unlocked(context) }
                ?: R.string.settings_unknown_error_title
            return
        }
        try {
            library = LocalCollections.get(context).library()
            if (filter == SequenceFilter.COLLECTION && library?.collections?.none { it.id == collection } != false) {
                filter = SequenceFilter.ALL; collection = null
            }
            error = null
        } catch (_: Exception) {
            library = null; error = R.string.settings_unknown_error_title
        }
    }
    fun launch(mode: String? = null, record: SequenceRecord? = null) {
        try {
            check(!revoked && target != null && manager.isSequenceTargetCurrent(target))
            if (record != null) require(record in LocalCollections.get(context).library().sequences)
            SequenceManagerActivity.launch(context, mode, record, collection.takeIf { filter == SequenceFilter.COLLECTION })
            manager.closeActionWindow()
        } catch (_: Exception) { error = R.string.settings_unknown_error_title }
    }
    fun insert(record: SequenceRecord) {
        // Search owns a temporary input connection. Finish search before any insertion.
        if (editingSearch || target == null || revoked) return
        recentWarning = false
        try {
            val store = LocalCollections.get(context)
            if (record !in store.library().sequences) { refresh(); return }
            when (manager.insertSequence(target, record.text)) {
                SequenceInsertResult.ACCEPTED -> {
                    runCatching { manager.performHapticAndAudioFeedback(Constants.CODE_EMOJI, view) }
                    if (target.recordRecent) {
                        try { store.recordSequenceUse(record) } catch (_: Exception) { recentWarning = true }
                    }
                    refresh()
                }
                else -> error = R.string.settings_unknown_error_title
            }
        } catch (_: Exception) { error = R.string.settings_unknown_error_title }
    }
    LaunchedEffect(target) { refresh() }
    DisposableEffect(context) {
        val observer = try {
            SequenceLockObserver(context) {
                revoked = true; library = null; manager.closeActionWindow()
            }
        } catch (_: RuntimeException) {
            revoked = true; library = null; null
        }
        onDispose { observer?.close() }
    }
    Column(Modifier.fillMaxWidth()) {
        val state = library
        if (state != null && !revoked && current) {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                TextButton(onClick = { launch(SequenceManagerActivity.MODE_NEW) }, enabled = !editingSearch) { Text(stringResource(R.string.futox_seq_new)) }
                TextButton(onClick = { launch() }, enabled = !editingSearch) { Text(stringResource(R.string.futox_seq_manage)) }
                TextButton(onClick = { filter = SequenceFilter.ALL; collection = null }) { Text((if (filter == SequenceFilter.ALL) "✓ " else "") + stringResource(R.string.futox_seq_all)) }
                TextButton(onClick = { filter = SequenceFilter.FAVORITES; collection = null }) { Text((if (filter == SequenceFilter.FAVORITES) "✓ " else "") + stringResource(R.string.futox_seq_favorites)) }
                TextButton(onClick = { filter = SequenceFilter.RECENT; collection = null }) { Text((if (filter == SequenceFilter.RECENT) "✓ " else "") + stringResource(R.string.action_emoji_category_most_recently_used)) }
                state.collections.forEach { group ->
                    TextButton(onClick = { filter = SequenceFilter.COLLECTION; collection = group.id }) {
                        Text((if (filter == SequenceFilter.COLLECTION && collection == group.id) "✓ " else "") + group.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (filter == SequenceFilter.RECENT && !editingSearch) {
                    TextButton(onClick = {
                        try { LocalCollections.get(context).clearSequenceRecents(); refresh() }
                        catch (_: Exception) { error = R.string.settings_unknown_error_title }
                    }) { Text(stringResource(R.string.action_emoji_clear_recent_emojis_clear)) }
                }
            }
            if (recentWarning) Text(stringResource(R.string.action_emoji_category_most_recently_used) + ": " + stringResource(R.string.settings_unknown_error_title))
            error?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error) }
            val rows = state.query(filter, collection, query)
            if (rows.isEmpty()) Text(stringResource(R.string.action_emoji_search_no_results_found), Modifier.padding(8.dp))
            LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
                items(rows, key = { it.id }) { record ->
                    Surface(Modifier.fillMaxWidth().padding(2.dp).combinedClickable(
                        enabled = !editingSearch,
                        onClick = { insert(record) },
                        onLongClick = { launch(SequenceManagerActivity.MODE_MENU, record) }
                    )) {
                        Column(Modifier.padding(8.dp)) {
                            if (record.favorite || record.label.isNotEmpty()) Text((if (record.favorite) "★ " else "") + record.label,
                                style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(SequenceManagerActivity.shortPreview(record.text), maxLines = 4, overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
            }
        } else error?.let { Text(stringResource(it), Modifier.padding(8.dp), color = MaterialTheme.colorScheme.error) }
    }
}
