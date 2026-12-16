package org.futo.inputmethod.latin.uix.actions.emoji

import org.futo.inputmethod.latin.uix.collections.ui.CollectionTextButton
import org.futo.inputmethod.latin.uix.collections.ui.CollectionIconButton
import org.futo.inputmethod.latin.uix.collections.ui.collectionControlState
import org.futo.inputmethod.latin.uix.collections.ui.CollectionSpacing
import org.futo.inputmethod.latin.uix.collections.ui.CollectionFilterChip
import org.futo.inputmethod.latin.uix.collections.ui.CollectionOutlinedCard
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import org.futo.inputmethod.latin.uix.collections.ui.CollectionViewport
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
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

internal class SequencePanelBrowseState {
    val selection = mutableStateOf(SequencePanelSelection())
    val grid = LazyGridState()
}

/** Embedded emoji category. No saved private state and no insertion from a management action. */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
internal fun SequencePanel(manager: KeyboardManagerForAction, target: SequenceTarget?, query: String, editingSearch: Boolean,
                  sessionOpen: () -> Boolean, onRevoked: () -> Unit, browse: SequencePanelBrowseState,
                  searchActive: () -> Boolean, currentQuery: () -> String, interactionCurrent: () -> Boolean) {
    val context = manager.getContext()
    val view = LocalView.current
    var library by remember(target) { mutableStateOf<SequenceLibrary?>(null) }
    var selection by browse.selection
    var error by remember(target) { mutableStateOf<Int?>(null) }
    var revoked by remember(context) { mutableStateOf(false) }
    var recentWarning by remember(target) { mutableStateOf(false) }
    var confirmClear by remember(target, editingSearch) { mutableStateOf(false) }

    // Old composition callbacks must not mutate a successor after geometry remount.
    val childOpen = remember(context, target) { java.util.concurrent.atomic.AtomicBoolean(true) }
    fun childAuthorized() = childOpen.get() && sessionOpen()
    fun actionAuthorized() = childAuthorized() && LocalCollections.unlocked(context) && interactionCurrent() && !searchActive() &&
        target?.let(manager::isSequenceTargetCurrent) == true
    val current = childAuthorized() && target?.let(manager::isSequenceTargetCurrent) == true
    fun revoke() {
        if (revoked || !childAuthorized()) return
        revoked = true; library = null; selection = SequencePanelSelection()
        confirmClear = false; error = null; recentWarning = false
        onRevoked()
        manager.closeActionWindow()
    }
    fun refresh() {
        if (!childAuthorized()) return
        if (target != null && !revoked && !manager.isSequenceTargetCurrent(target)) { revoke(); return }
        if (target == null || revoked) {
            library = null
            error = R.string.action_clipboard_manager_error_device_locked_title.takeIf { !LocalCollections.unlocked(context) }
                ?: R.string.futox_panel_unavailable
            return
        }
        try {
            val next = LocalCollections.get(context).library()
            if (!childAuthorized() || !manager.isSequenceTargetCurrent(target)) { revoke(); return }
            selection = selection.normalized(next)
            library = next
            error = null
        } catch (_: Exception) {
            library = null; error = R.string.settings_unknown_error_title
        }
    }
    fun launch(mode: String? = null, record: SequenceRecord? = null) {
        if (!actionAuthorized() || target == null || revoked) return
        try {
            if (!manager.isSequenceTargetCurrent(target)) { revoke(); return }
            val state = LocalCollections.get(context).library()
            if (record != null && record !in presentSequencePanel(state, selection, currentQuery()).rows) { refresh(); return }
            val active = selection.normalized(state)
            if (active != selection) { refresh(); return }
            SequenceManagerActivity.launch(context, mode, record, active.collection)
            revoke()
        } catch (_: Exception) { error = R.string.settings_unknown_error_title }
    }
    fun insert(record: SequenceRecord) {
        // Search owns a temporary input connection. Finish search before any insertion.
        if (!actionAuthorized() || target == null || revoked) return
        recentWarning = false
        try {
            if (!manager.isSequenceTargetCurrent(target)) { revoke(); return }
            val store = LocalCollections.get(context)
            if (record !in presentSequencePanel(store.library(), selection, currentQuery()).rows) { refresh(); return }
            when (manager.insertSequence(target, record.text)) {
                SequenceInsertResult.ACCEPTED -> {
                    runCatching { manager.performHapticAndAudioFeedback(Constants.CODE_EMOJI, view) }
                    if (target.recordRecent) {
                        try {
                            if (manager.isSequenceTargetCurrent(target)) store.withAuthorization({ childAuthorized() && manager.isSequenceTargetCurrent(target) }) { it.recordSequenceUse(record) }
                        } catch (_: Exception) { recentWarning = true }
                    }
                    refresh()
                }
                else -> {
                    if (!manager.isSequenceTargetCurrent(target)) revoke()
                    else error = R.string.settings_unknown_error_title
                }
            }
        } catch (_: Exception) { error = R.string.settings_unknown_error_title }
    }
    fun clearRecents() {
        if (!actionAuthorized() || !confirmClear || target == null || revoked || selection.filter != SequenceFilter.RECENT) return
        confirmClear = false
        try {
            if (!manager.isSequenceTargetCurrent(target)) { revoke(); return }
            LocalCollections.get(context).withAuthorization({ childAuthorized() && manager.isSequenceTargetCurrent(target) }) { it.clearSequenceRecents() }; refresh()
        } catch (_: Exception) { error = R.string.settings_unknown_error_title }
    }
    LaunchedEffect(target, current) {
        if (target != null && !current) revoke() else refresh()
    }
    DisposableEffect(context, target) {
        val observer = try { SequenceLockObserver(context) { revoke() } }
        catch (_: RuntimeException) { revoke(); null }
        onDispose { childOpen.set(false); observer?.close() }
    }
    val state = library
    if (state == null || revoked || !current) {
        if (!revoked) Column(Modifier.fillMaxWidth().padding(8.dp)) {
            Text(stringResource(error ?: R.string.futox_backup_working), color = if (error != null)
                MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            if (error != null && current && !editingSearch) CollectionTextButton(onClick = { refresh() }) {
                Text(stringResource(R.string.futox_panel_retry))
            }
        }
        return
    }
    val presentation = remember(state, selection, query) { presentSequencePanel(state, selection, query) }
    val enabled = !editingSearch
    // All header content participates in the vertical scroll, including in short landscape IME windows.
    CollectionViewport { geometry ->
        LazyVerticalGrid(columns = GridCells.Adaptive(geometry.gridCell(160f).dp), state = browse.grid, modifier = Modifier.fillMaxSize().semantics {
                testTag = "FutoxImeResults"; testTagsAsResourceId = true
            },
            contentPadding = PaddingValues(geometry.spacing.dp), horizontalArrangement = Arrangement.spacedBy(geometry.spacing.dp),
            verticalArrangement = Arrangement.spacedBy(geometry.spacing.dp)) {
            item(key = "actions", span = { GridItemSpan(maxLineSpan) }) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(CollectionSpacing.small), verticalAlignment = Alignment.CenterVertically) {
                    item { CollectionTextButton(onClick = { launch(SequenceManagerActivity.MODE_NEW) }, enabled = enabled) { Text(stringResource(R.string.futox_seq_new)) } }
                    item { CollectionTextButton(onClick = { launch() }, enabled = enabled) { Text(stringResource(R.string.futox_seq_manage)) } }
                    if (presentation.selection.filter == SequenceFilter.RECENT && presentation.hasRecents) item {
                        CollectionTextButton(onClick = { if (actionAuthorized() && selection.filter == SequenceFilter.RECENT) confirmClear = true }, enabled = enabled) { Text(stringResource(R.string.action_emoji_clear_recent_emojis_clear)) }
                    }
                }
            }
            item(key = "filters", span = { GridItemSpan(maxLineSpan) }) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(listOf(SequenceFilter.ALL to R.string.futox_seq_all, SequenceFilter.FAVORITES to R.string.futox_seq_favorites,
                        SequenceFilter.RECENT to R.string.action_emoji_category_most_recently_used), key = { it.first.name }) { (filter, label) ->
                        CollectionFilterChip(selected = presentation.selection.filter == filter, modifier = Modifier.semantics {
                            testTag = "FutoxImeFilter_${filter.name}"; testTagsAsResourceId = true
                        }, onClick = {
                            if (childAuthorized() && interactionCurrent() && target?.let(manager::isSequenceTargetCurrent) == true) { selection = SequencePanelSelection(filter); confirmClear = false }
                        }, label = { Text(stringResource(label), maxLines = 1) })
                    }
                    items(presentation.collections, key = { "collection-${it.id}" }) { group ->
                        CollectionFilterChip(selected = presentation.selection == SequencePanelSelection(SequenceFilter.COLLECTION, group.id),
                            onClick = { if (childAuthorized() && interactionCurrent() && target?.let(manager::isSequenceTargetCurrent) == true && library?.collections?.any { it.id == group.id } == true) { selection = SequencePanelSelection(SequenceFilter.COLLECTION, group.id); confirmClear = false } },
                            label = { Text(group.name, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 144.dp)) })
                    }
                }
            }
            if (confirmClear && enabled && presentation.selection.filter == SequenceFilter.RECENT) item(key = "confirm", span = { GridItemSpan(maxLineSpan) }) {
                CollectionOutlinedCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(CollectionSpacing.medium)) {
                        Text(stringResource(R.string.futox_panel_clear_confirm))
                        Row {
                            CollectionTextButton(onClick = { if (childAuthorized()) confirmClear = false }) { Text(stringResource(android.R.string.cancel)) }
                            CollectionTextButton(onClick = { clearRecents() }) { Text(stringResource(R.string.action_emoji_clear_recent_emojis_clear)) }
                        }
                    }
                }
            }
            item(key = "status", span = { GridItemSpan(maxLineSpan) }) {
                Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(stringResource(R.string.futox_panel_results, presentation.rows.size), modifier = Modifier.semantics { heading(); liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.labelMedium)
                    if (editingSearch) Text(stringResource(R.string.futox_panel_finish_search), style = MaterialTheme.typography.bodySmall)
                    if (target?.recordRecent == false) Text(stringResource(R.string.futox_panel_no_history), style = MaterialTheme.typography.bodySmall)
                    if (recentWarning) Text(stringResource(R.string.futox_panel_history_failed), color = MaterialTheme.colorScheme.error)
                    error?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error) }
                    if (presentation.rows.isEmpty()) Text(stringResource(if (presentation.emptyLibrary) R.string.futox_panel_empty
                        else R.string.action_emoji_search_no_results_found), style = MaterialTheme.typography.bodyMedium)
                }
            }
            items(presentation.rows, key = { "sequence-${it.id}" }) { record ->
                SequencePanelCard(record, enabled, { insert(record) }, { launch(SequenceManagerActivity.MODE_MENU, record) })
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun SequencePanelCard(record: SequenceRecord, enabled: Boolean, onInsert: () -> Unit, onManage: () -> Unit) {
    val insertLabel = stringResource(R.string.futox_panel_insert)
    val manageLabel = "${stringResource(R.string.futox_seq_manage)}: ${record.label.ifBlank { SequenceManagerActivity.shortPreview(record.text) }}"
    CollectionOutlinedCard(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().semantics { isTraversalGroup = true }, verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).heightIn(min = 48.dp).semantics {
                traversalIndex = 0f; testTag = "FutoxImeRecordPrimary"; testTagsAsResourceId = true
            }.collectionControlState(enabled).combinedClickable(enabled = enabled, role = Role.Button,
                onClickLabel = insertLabel, onLongClickLabel = manageLabel, onClick = onInsert, onLongClick = onManage).padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (record.favorite || record.label.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(CollectionSpacing.small)) {
                    if (record.favorite) Icon(Icons.Default.Star, stringResource(R.string.futox_seq_favorites), tint = MaterialTheme.colorScheme.primary)
                    if (record.label.isNotEmpty()) Text(record.label, style = MaterialTheme.typography.labelMedium,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text(SequenceManagerActivity.shortPreview(record.text), style = MaterialTheme.typography.bodyLarge,
                    maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
            CollectionIconButton(onClick = onManage, enabled = enabled, modifier = Modifier.semantics {
                traversalIndex = 1f; contentDescription = manageLabel
                testTag = "FutoxImeRecordManage"; testTagsAsResourceId = true
            }) { Icon(Icons.Default.MoreVert, null) }
        }
    }
}
