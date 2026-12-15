package org.futo.inputmethod.latin.uix.collections.ui

import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.heading
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.width
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.PopupProperties
import androidx.compose.ui.window.SecureFlagPolicy
import org.futo.inputmethod.latin.R
import org.futo.inputmethod.latin.uix.collections.SequenceFilter
import org.futo.inputmethod.latin.uix.collections.SequenceLibrary
import org.futo.inputmethod.latin.uix.collections.SequenceManagerActivity
import org.futo.inputmethod.latin.uix.collections.SequenceRecord

/** Presentation only: callers own exact records, private state, validation and all mutations. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SequenceManagerScreen(
    library: SequenceLibrary,
    filter: SequenceFilter,
    collection: String?,
    query: String,
    busy: Boolean,
    allowBackup: Boolean,
    browseState: LazyListState, restoration: CollectionRestoration, restoreEnabled: Boolean, authorized: () -> Boolean,
    onBack: () -> Unit,
    onQuery: (String) -> Unit,
    onFilter: (SequenceFilter, String?) -> Unit,
    onNew: () -> Unit,
    onCollections: () -> Unit,
    onImport: () -> Unit,
    onExport: (List<SequenceRecord>) -> Unit,
    onBackup: () -> Unit,
    onEdit: (SequenceRecord) -> Unit,
    onFavorite: (SequenceRecord) -> Unit,
    onMenu: (SequenceRecord) -> Unit
) {
    val rows = remember(library, filter, collection, query) { library.query(filter, collection, query) }
    val ready = restoreCollectionRecord(restoration, rows.map { it.id }, 4,
        restoreEnabled, authorized,
        { id, index -> browseState.layoutInfo.visibleItemsInfo.any { it.key == "sequence-$id" && it.index == index } },
        { index -> browseState.scrollToItem(index) })
    var actionsOpen by remember { mutableStateOf(false) }
    CollectionScreen(stringResource(R.string.futox_seq_title), onBack) {
        Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.TopCenter) {
            CollectionViewport(Modifier.widthIn(max = 680.dp).fillMaxSize()) { viewport ->
                LazyColumn(
                    Modifier.fillMaxSize(), state = browseState,
                    contentPadding = PaddingValues(viewport.spacing.dp),
                    verticalArrangement = Arrangement.spacedBy(viewport.spacing.dp)
                ) {
                    item(key = "new-sequence") {
                        CollectionAction(stringResource(R.string.futox_seq_new), enabled = !busy, primary = true, onClick = onNew)
                    }
                    item(key = "search") {
                        BoxWithConstraints(Modifier.fillMaxWidth()) {
                            val geometry = CollectionGeometry(maxWidth.value, 0f, LocalDensity.current.fontScale)
                            FlowRow(Modifier.fillMaxWidth()) {
                                PrivateSequenceSearch(query, !busy, onQuery, Modifier.width(geometry.searchFieldWidth(maxWidth.value).dp))
                                Box {
                                    IconButton(onClick = { actionsOpen = true }, enabled = !busy) {
                                        Icon(Icons.Default.MoreVert, stringResource(R.string.futox_seq_manage))
                                    }
                                    DropdownMenu(expanded = actionsOpen && !busy, onDismissRequest = { actionsOpen = false },
                                        properties = PopupProperties(focusable = true, securePolicy = SecureFlagPolicy.SecureOn)) {
                                        DropdownMenuItem(text = { Text(stringResource(R.string.futox_seq_collections)) },
                                            onClick = { actionsOpen = false; onCollections() })
                                        DropdownMenuItem(text = { Text(stringResource(R.string.resource_importer_import_button)) },
                                            onClick = { actionsOpen = false; onImport() })
                                        // Explicitly export the exact displayed result set, not hidden records.
                                        DropdownMenuItem(text = { Text("${stringResource(R.string.futox_seq_export)} (${rows.size})") },
                                            enabled = rows.isNotEmpty(), onClick = { actionsOpen = false; onExport(rows) })
                                        if (allowBackup) DropdownMenuItem(text = { Text(stringResource(R.string.futox_backup_title)) },
                                            onClick = { actionsOpen = false; onBackup() })
                                    }
                                }
                            }
                        }
                    }
                    item(key = "filters") {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            item(key = "all") {
                                FilterChip(selected = filter == SequenceFilter.ALL, onClick = { onFilter(SequenceFilter.ALL, null) },
                                    label = { Text(stringResource(R.string.futox_seq_all)) }, enabled = !busy)
                            }
                            item(key = "favorites") {
                                FilterChip(selected = filter == SequenceFilter.FAVORITES, onClick = { onFilter(SequenceFilter.FAVORITES, null) },
                                    label = { Text(stringResource(R.string.futox_seq_favorites)) }, enabled = !busy)
                            }
                            item(key = "recent") {
                                FilterChip(selected = filter == SequenceFilter.RECENT, onClick = { onFilter(SequenceFilter.RECENT, null) },
                                    label = { Text(stringResource(R.string.action_emoji_category_most_recently_used)) }, enabled = !busy)
                            }
                            items(library.collections, key = { "collection-${it.id}" }) { group ->
                                FilterChip(selected = filter == SequenceFilter.COLLECTION && collection == group.id,
                                    onClick = { onFilter(SequenceFilter.COLLECTION, group.id) }, enabled = !busy,
                                    label = { Text(group.name, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 180.dp)) })
                            }
                        }
                    }
                    item(key = "results") { Text(stringResource(R.string.futox_panel_results, rows.size), Modifier.semantics { heading(); liveRegion = LiveRegionMode.Polite }) }
                    if (busy) item(key = "progress") {
                        CollectionStatus(stringResource(R.string.futox_backup_working), busy = true)
                    }
                    if (rows.isEmpty() && !busy) item(key = "empty") {
                        CollectionNotice(stringResource(R.string.action_emoji_search_no_results_found))
                    }
                    items(rows, key = { "sequence-${it.id}" }) { record ->
                        SequenceManagerCard(record, restoreEnabled, collectionRecordFocus(restoration, ready, record.id, restoreEnabled, authorized), { onEdit(record) }, { onFavorite(record) }, { onMenu(record) })
                    }
                }

            }
        }
    }
}

/** Preserve normal emoji/text entry, but keep private search out of IME personalization. */
@Composable
private fun PrivateSequenceSearch(query: String, enabled: Boolean, onQuery: (String) -> Unit, modifier: Modifier = Modifier) {
    PrivateCollectionInput {
        OutlinedTextField(
            value = query, onValueChange = onQuery, modifier = modifier,
            enabled = enabled, singleLine = true,
            label = { Text(stringResource(R.string.settings_search_menu_title)) },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            trailingIcon = if (query.isNotEmpty()) {
                { IconButton(onClick = { onQuery("") }, enabled = enabled) {
                    Icon(Icons.Default.Clear, stringResource(R.string.futox_panel_clear_search))
                } }
            } else null,
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false)
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SequenceManagerCard(record: SequenceRecord, enabled: Boolean, focus: Modifier, onEdit: () -> Unit, onFavorite: () -> Unit, onMenu: () -> Unit) {
    OutlinedCard(modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().semantics { isTraversalGroup = true }.padding(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).heightIn(min = 48.dp).then(focus).semantics { traversalIndex = 0f }.combinedClickable(enabled = enabled, role = Role.Button,
                onClickLabel = stringResource(R.string.user_dict_settings_context_menu_edit_title),
                onLongClickLabel = stringResource(R.string.futox_seq_manage), onClick = onEdit, onLongClick = onMenu), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (record.label.isNotEmpty()) Text(record.label, style = MaterialTheme.typography.titleSmall,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(SequenceManagerActivity.shortPreview(record.text), style = MaterialTheme.typography.bodyLarge,
                    maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
            val name = record.label.ifBlank { SequenceManagerActivity.shortPreview(record.text) }
            val favoriteLabel = "${stringResource(if (record.favorite) R.string.futox_sticker_batch_unfavorite else R.string.futox_sticker_batch_favorite)}: $name"
            IconToggleButton(checked = record.favorite, onCheckedChange = { onFavorite() }, enabled = enabled,
                modifier = Modifier.semantics { contentDescription = favoriteLabel; traversalIndex = 1f }) {
                Text(if (record.favorite) "★" else "☆", Modifier.clearAndSetSemantics { }, style = MaterialTheme.typography.headlineSmall,
                    color = if (record.favorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
            }
            IconButton(onClick = onMenu, enabled = enabled, modifier = Modifier.semantics { traversalIndex = 2f }) {
                Icon(Icons.Default.MoreVert, "${stringResource(R.string.futox_seq_manage)}: $name")
            }
        }
    }
}
