package org.futo.inputmethod.latin.uix.stickers

import org.futo.inputmethod.latin.uix.collections.ui.collectionDisplayFragment
import org.futo.inputmethod.latin.uix.collections.ui.CollectionDropdownMenuItem
import org.futo.inputmethod.latin.uix.collections.ui.CollectionOutlinedTextField
import org.futo.inputmethod.latin.uix.collections.ui.CollectionTextButton
import org.futo.inputmethod.latin.uix.collections.ui.CollectionIconToggleButton
import org.futo.inputmethod.latin.uix.collections.ui.CollectionIconButton
import org.futo.inputmethod.latin.uix.collections.ui.CollectionCheckbox
import org.futo.inputmethod.latin.uix.collections.ui.collectionControlState
import org.futo.inputmethod.latin.uix.collections.ui.CollectionSpacing
import org.futo.inputmethod.latin.uix.collections.ui.CollectionPreviewSurface
import org.futo.inputmethod.latin.uix.collections.ui.CollectionFilterChip
import org.futo.inputmethod.latin.uix.collections.ui.CollectionOutlinedCard
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.foundation.lazy.grid.LazyGridState
import org.futo.inputmethod.latin.uix.collections.ui.CollectionRestoration
import org.futo.inputmethod.latin.uix.collections.ui.RecordRestorationRequest
import org.futo.inputmethod.latin.uix.collections.ui.restoreCollectionRecord
import org.futo.inputmethod.latin.uix.collections.ui.collectionRecordFocus
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.heading
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import org.futo.inputmethod.latin.uix.collections.ui.CollectionViewport
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.PopupProperties
import androidx.compose.ui.window.SecureFlagPolicy
import org.futo.inputmethod.latin.R
import org.futo.inputmethod.latin.uix.collections.KeyboardCollection
import org.futo.inputmethod.latin.uix.collections.StickerDetails
import org.futo.inputmethod.latin.uix.collections.ui.CollectionAction
import org.futo.inputmethod.latin.uix.collections.ui.CollectionConfirmation
import org.futo.inputmethod.latin.uix.collections.ui.CollectionNotice
import org.futo.inputmethod.latin.uix.collections.ui.CollectionScreen
import org.futo.inputmethod.latin.uix.collections.ui.CollectionStatus
import org.futo.inputmethod.latin.uix.collections.ui.PrivateCollectionInput
import org.futo.inputmethod.latin.uix.collections.ui.PrivateDialog

/** No private selection, text or image state is saved beyond this composition. */
@OptIn(ExperimentalLayoutApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
internal fun StickerManagerScreen(
    catalog: StickerCatalog?, filter: StickerFilter, group: String?, query: String, sort: StickerSort, busy: Boolean, selectedIds: Set<String>,
    browseState: LazyGridState, restoration: CollectionRestoration, authorized: () -> Boolean,
    onBack: () -> Unit, onQuery: (String) -> Unit, onFilter: (StickerFilter, String?) -> Unit,
    onSort: (StickerSort) -> Unit, onCollections: () -> Unit, onPack: (KeyboardCollection) -> Unit,
    onBackup: () -> Unit, onImport: () -> Unit, onClearRecent: () -> Unit, onRecord: (StickerRecord) -> Unit, onMenu: (StickerRecord) -> Unit,
    onSelect: (StickerRecord) -> Unit, onSelectAll: () -> Unit, onClearSelection: () -> Unit,
    onBatch: () -> Unit, onFavorite: (StickerRecord) -> Unit
) {
    val rows = remember(catalog, filter, group, query, sort) { catalog?.query(filter, group, query, sort).orEmpty() }
    var menu by remember { mutableStateOf(false) }
    var sortMenu by remember { mutableStateOf(false) }
    val enabled = !busy && catalog != null
    val ready = restoreCollectionRecord(restoration, rows.map { it.id }, 4 +
        (if (selectedIds.isNotEmpty()) 1 else 0) + (if (catalog?.library?.collections?.any { it.id == group } == true) 1 else 0),
        enabled, authorized,
        { id, index -> browseState.layoutInfo.visibleItemsInfo.any { it.key == "sticker-$id" && it.index == index } },
        { index -> browseState.scrollToItem(index) })
    LaunchedEffect(enabled) {
        if (!enabled) { menu = false; sortMenu = false }
    }
    CollectionScreen(stringResource(R.string.futox_sticker_title), onBack, Modifier.imePadding()) {
        Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.TopCenter) {
            CollectionViewport(Modifier.widthIn(max = 960.dp).fillMaxSize()) { geometry ->
                // A provisional empty catalog must not clamp the retained browse state
                // to the headers while the authorized refresh is still running.
                if (catalog == null) CollectionStatus(stringResource(R.string.futox_backup_working), busy = true)
                else LazyVerticalGrid(
                    columns = GridCells.Adaptive(geometry.gridCell(148f).dp), state = browseState,
                    modifier = Modifier.widthIn(max = 960.dp).fillMaxSize().semantics {
                        testTag = "FutoxManagerResults"; testTagsAsResourceId = true
                    },
                    contentPadding = PaddingValues(geometry.spacing.dp),
                    horizontalArrangement = Arrangement.spacedBy(geometry.spacing.dp),
                    verticalArrangement = Arrangement.spacedBy(geometry.spacing.dp)
                ) {
                    if (selectedIds.isNotEmpty()) item(key = "batch-actions", span = { GridItemSpan(maxLineSpan) }) {
                        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(CollectionSpacing.small)) {
                            Text(stringResource(R.string.futox_sticker_selected, selectedIds.size), style = MaterialTheme.typography.titleMedium)
                            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(CollectionSpacing.small)) {
                                CollectionTextButton(onClick = onSelectAll, enabled = enabled) { Text(stringResource(R.string.futox_sticker_select_all)) }
                                CollectionTextButton(onClick = onClearSelection, enabled = enabled) { Text(stringResource(android.R.string.cancel)) }
                            }
                            CollectionAction(stringResource(R.string.futox_sticker_batch_actions), enabled = enabled, primary = true, onClick = onBatch)
                        }
                    }
                    item(key = "search", span = { GridItemSpan(maxLineSpan) }) {
                        BoxWithConstraints(Modifier.fillMaxWidth()) {
                            val searchFieldWidth = geometry.searchFieldWidth(maxWidth.value).dp
                            FlowRow(Modifier.fillMaxWidth()) {
                                PrivateCollectionInput {
                                    CollectionOutlinedTextField(value = query, onValueChange = onQuery, modifier = Modifier.width(searchFieldWidth),
                                        enabled = enabled, singleLine = true,
                                        label = { Text(stringResource(R.string.settings_search_menu_title)) },
                                        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                                        trailingIcon = if (query.isNotEmpty()) {
                                            { CollectionIconButton(onClick = { onQuery("") }, enabled = enabled) {
                                                Icon(Icons.Default.Clear, stringResource(R.string.futox_sticker_panel_clear))
                                            } }
                                        } else null,
                                        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false))
                                }
                                Box {
                                    CollectionIconButton(onClick = { menu = true }, enabled = enabled) {
                                        Icon(Icons.Default.MoreVert, stringResource(R.string.futox_seq_manage))
                                    }
                                    DropdownMenu(expanded = menu && enabled, onDismissRequest = { menu = false },
                                        properties = PopupProperties(focusable = true, securePolicy = SecureFlagPolicy.SecureOn)) {
                                        CollectionDropdownMenuItem(text = { Text(stringResource(R.string.futox_sticker_select_all)) },
                                            enabled = rows.isNotEmpty(), onClick = { menu = false; onSelectAll() })
                                        CollectionDropdownMenuItem(text = { Text(stringResource(R.string.futox_seq_collections)) }, onClick = { menu = false; onCollections() })
                                        CollectionDropdownMenuItem(text = { Text(stringResource(R.string.futox_backup_title)) }, onClick = { menu = false; onBackup() })
                                        if (filter == StickerFilter.RECENT) CollectionDropdownMenuItem(text = { Text(stringResource(R.string.action_emoji_clear_recent_emojis_clear)) },
                                            onClick = { menu = false; onClearRecent() })
                                    }
                                }
                            }
                        }
                    }
                    item(key = "import", span = { GridItemSpan(maxLineSpan) }) {
                        CollectionAction(stringResource(R.string.resource_importer_import_button), enabled = enabled, primary = true, onClick = onImport)
                    }
                    item(key = "filters", span = { GridItemSpan(maxLineSpan) }) {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(CollectionSpacing.medium)) {
                            items(listOf(StickerFilter.ALL to R.string.futox_seq_all, StickerFilter.FAVORITES to R.string.futox_seq_favorites,
                                StickerFilter.RECENT to R.string.action_emoji_category_most_recently_used), key = { it.first.name }) { (next, label) ->
                                CollectionFilterChip(selected = filter == next, onClick = { onFilter(next, null) }, enabled = enabled,
                                    label = { Text(stringResource(label)) })
                            }
                            items(catalog?.library?.collections.orEmpty(), key = { "pack-${it.id}" }) { pack ->
                                CollectionFilterChip(selected = filter == StickerFilter.COLLECTION && group == pack.id, onClick = { onFilter(StickerFilter.COLLECTION, pack.id) },
                                    enabled = enabled, label = { Text(pack.name, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 180.dp)) })
                            }
                        }
                    }
                    item(key = "sort", span = { GridItemSpan(maxLineSpan) }) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text(stringResource(R.string.futox_sticker_panel_count, rows.size), Modifier.semantics { heading(); liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.labelLarge)
                            Box {
                                CollectionTextButton(onClick = { sortMenu = true }, enabled = enabled) { Text("${stringResource(R.string.futox_sticker_sort)}: ${stringResource(sort.label())}") }
                                DropdownMenu(expanded = sortMenu && enabled, onDismissRequest = { sortMenu = false },
                                    properties = PopupProperties(focusable = true, securePolicy = SecureFlagPolicy.SecureOn)) {
                                    StickerSort.entries.forEach { next -> CollectionDropdownMenuItem(text = { Text(stringResource(next.label())) },
                                        onClick = { sortMenu = false; onSort(next) }) }
                                }
                            }
                        }
                    }
                    catalog?.library?.collections?.firstOrNull { it.id == group }?.let { pack ->
                        item(key = "active-pack", span = { GridItemSpan(maxLineSpan) }) {
                            CollectionTextButton(onClick = { onPack(pack) }, enabled = enabled) { Text("${stringResource(R.string.futox_seq_manage)}: ${collectionDisplayFragment(pack.name)}") }
                        }
                    }
                    if (rows.isEmpty()) item(key = "empty", span = { GridItemSpan(maxLineSpan) }) {
                        CollectionNotice(stringResource(R.string.action_emoji_search_no_results_found))
                    }
                    items(rows, key = { "sticker-${it.id}" }) { record ->
                        StickerManagerCard(record, catalog?.details(record.id) ?: StickerDetails(), enabled,
                            selectedIds.isNotEmpty(), record.id in selectedIds, geometry.previewEdge(minOf(220f, geometry.height * 0.35f)).dp,
                            restoration, ready, authorized, { onRecord(record) }, { onSelect(record) }, { onMenu(record) }, { onFavorite(record) })
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun StickerManagerCard(record: StickerRecord, info: StickerDetails, enabled: Boolean, selecting: Boolean, selected: Boolean, previewLimit: Dp, restoration: CollectionRestoration, ready: RecordRestorationRequest?, authorized: () -> Boolean, onOpen: () -> Unit, onSelect: () -> Unit, onMenu: () -> Unit, onFavorite: () -> Unit) {
    val focus = Modifier.collectionRecordFocus(restoration, ready, record.id, enabled, authorized)
    val dimensions = "${record.media.format.name} · ${record.media.width} × ${record.media.height}"
    val name = info.label.ifBlank { dimensions }
    val selectionLabel = "${stringResource(R.string.futox_sticker_select)}: ${collectionDisplayFragment(name)}"
    CollectionOutlinedCard(Modifier.fillMaxWidth(), selected = selected) {
        Column(Modifier.padding(CollectionSpacing.medium).semantics { isTraversalGroup = true }, verticalArrangement = Arrangement.spacedBy(CollectionSpacing.small)) {
            Column(Modifier.fillMaxWidth().heightIn(min = 48.dp).then(focus).semantics { traversalIndex = 0f; testTag = "FutoxRecordPrimary"; testTagsAsResourceId = true }.collectionControlState(enabled).combinedClickable(enabled = enabled, role = Role.Button,
                onClickLabel = stringResource(if (selecting) R.string.futox_sticker_select else R.string.futox_sticker_details),
                onClick = onOpen, onLongClickLabel = selectionLabel, onLongClick = onSelect)) {
                BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    CollectionPreviewSurface(Modifier.size(minOf(maxWidth, previewLimit))) {
                        Box(Modifier.padding(8.dp)) { ManagerThumbnail(record, null, Modifier.fillMaxSize(), authorized = authorized) }
                    }
                }
                Text(name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(collectionDisplayFragment(dimensions), style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (record.media.animated) Text(stringResource(R.string.voice_input_settings_animate_bubble), style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary)
            }
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                CollectionCheckbox(checked = selected, onCheckedChange = { onSelect() }, enabled = enabled,
                    modifier = Modifier.semantics { contentDescription = selectionLabel; traversalIndex = 1f })
                if (!selecting) {
                    val favoriteLabel = "${stringResource(if (info.favorite) R.string.futox_sticker_batch_unfavorite else R.string.futox_sticker_batch_favorite)}: ${collectionDisplayFragment(name)}"
                    CollectionIconToggleButton(checked = info.favorite, onCheckedChange = { onFavorite() }, enabled = enabled,
                        modifier = Modifier.semantics { contentDescription = favoriteLabel; traversalIndex = 2f }) {
                        Text(if (info.favorite) "★" else "☆", Modifier.clearAndSetSemantics { }, style = MaterialTheme.typography.headlineSmall)
                    }
                    CollectionIconButton(onClick = onMenu, enabled = enabled, modifier = Modifier.semantics { traversalIndex = 3f }) { Icon(Icons.Default.MoreVert, "${stringResource(R.string.futox_seq_manage)}: ${collectionDisplayFragment(name)}") }
                }
            }
        }
    }
}

/** Only visible, bounded still thumbnails; shared memory cache, no grid animation. */
@Composable
internal fun ManagerThumbnail(record: StickerRecord, description: String?, modifier: Modifier = Modifier, edge: Int = StickerLimits.THUMBNAIL_EDGE, authorized: () -> Boolean) {
    val context = LocalContext.current
    val (bitmap, failed) = rememberStickerPreview(context, record, edge, authorized)
    Box(modifier, contentAlignment = Alignment.Center) {
        val image = bitmap
        if (image != null) Image(image.asImageBitmap(), contentDescription = description, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        else if (failed) Text(stringResource(R.string.settings_unknown_error_title), style = MaterialTheme.typography.labelSmall)
        else CircularProgressIndicator(Modifier.size(20.dp))
    }
}

/** Identity-bound prompts; the activity consumes each request before dispatching its mutation. */
internal sealed interface StickerPrompt {
    class Choice(val title: String, val options: List<Pair<String, () -> Unit>>) : StickerPrompt
    class Name(val title: String, val initial: String, val limit: Int, val accept: (String) -> Unit) : StickerPrompt
    class Confirmation(val title: String, val message: String, val accept: () -> Unit) : StickerPrompt
}

@Composable
internal fun StickerPromptContent(prompt: StickerPrompt, cancel: () -> Unit, submit: (() -> Unit) -> Unit) {
    when (prompt) {
        is StickerPrompt.Choice -> PrivateDialog(prompt.title, cancel) {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 320.dp)) {
                items(prompt.options) { (label, action) -> CollectionTextButton(onClick = { submit(action) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text(label, Modifier.fillMaxWidth(), maxLines = 3, overflow = TextOverflow.Ellipsis)
                } }
            }
        }
        is StickerPrompt.Name -> {
            var value by remember { mutableStateOf(prompt.initial) }
            PrivateDialog(prompt.title, cancel, stringResource(R.string.futox_editor_save), value.length <= prompt.limit,
                { submit { prompt.accept(value) } }) {
                PrivateCollectionInput {
                    CollectionOutlinedTextField(value = value, onValueChange = { if (it.length <= prompt.limit) value = it },
                        modifier = Modifier.fillMaxWidth(), singleLine = true, label = { Text(prompt.title) },
                        supportingText = { Text("${value.length} / ${prompt.limit}") }, keyboardOptions = KeyboardOptions(autoCorrectEnabled = false))
                }
            }
        }
        is StickerPrompt.Confirmation -> CollectionConfirmation(prompt.title, prompt.message, stringResource(android.R.string.ok), { submit(prompt.accept) }, cancel)
    }
}
