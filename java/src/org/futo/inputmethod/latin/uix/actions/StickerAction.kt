package org.futo.inputmethod.latin.uix.actions

import org.futo.inputmethod.latin.uix.collections.ui.collectionDisplayFragment
import org.futo.inputmethod.latin.uix.collections.ui.CollectionTextButton
import org.futo.inputmethod.latin.uix.collections.ui.CollectionButton
import org.futo.inputmethod.latin.uix.collections.ui.collectionControlState
import org.futo.inputmethod.latin.uix.collections.ui.CollectionSpacing
import org.futo.inputmethod.latin.uix.collections.ui.CollectionVisualTheme
import org.futo.inputmethod.latin.uix.collections.ui.CollectionPreviewSurface
import org.futo.inputmethod.latin.uix.collections.ui.CollectionFilterChip
import org.futo.inputmethod.latin.uix.collections.ui.CollectionOutlinedCard
import org.futo.inputmethod.latin.uix.collections.ui.CollectionRestoration
import org.futo.inputmethod.latin.uix.collections.ui.restoreCollectionRecord
import org.futo.inputmethod.latin.uix.collections.ui.collectionRecordFocus
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.Role
import android.os.Build
import android.net.Uri
import android.text.InputFilter
import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import org.futo.inputmethod.latin.uix.ActionTextEditor
import org.futo.inputmethod.latin.uix.ActionEditTextInputConnection
import org.futo.inputmethod.latin.uix.stickers.StickerCatalog
import org.futo.inputmethod.latin.uix.stickers.StickerFilter
import org.futo.inputmethod.latin.uix.stickers.StickerSort
import org.futo.inputmethod.latin.uix.stickers.StickerLibrary
import org.futo.inputmethod.latin.uix.stickers.StickerTarget
import org.futo.inputmethod.latin.uix.stickers.StickerDeliveryResult
import org.futo.inputmethod.latin.uix.stickers.StickerDeliveryPolicy
import org.futo.inputmethod.latin.uix.stickers.NativeEditorStatus
import org.futo.inputmethod.latin.uix.stickers.NativeMediaStatus
import org.futo.inputmethod.latin.uix.stickers.nativeMediaStatus
import org.futo.inputmethod.latin.uix.stickers.reviewNativeEditor
import org.futo.inputmethod.latin.uix.stickers.StickerAnimationPlan
import org.futo.inputmethod.latin.uix.stickers.StickerAnimationView
import org.futo.inputmethod.latin.uix.stickers.StickerShareProvider
import org.futo.inputmethod.latin.uix.stickers.StickerManagerActivity
import org.futo.inputmethod.latin.uix.stickers.label
import java.util.concurrent.atomic.AtomicReference
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.Dp
import org.futo.inputmethod.latin.uix.collections.ui.CollectionViewport
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.key
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.futo.inputmethod.latin.R
import org.futo.inputmethod.latin.uix.Action
import org.futo.inputmethod.latin.uix.ActionWindow
import org.futo.inputmethod.latin.uix.CloseResult
import org.futo.inputmethod.latin.uix.DialogRequestItem
import org.futo.inputmethod.latin.uix.KeyboardManagerForAction
import org.futo.inputmethod.latin.uix.collections.PrivatePanelMounts
import org.futo.inputmethod.latin.uix.collections.LocalCollections
import org.futo.inputmethod.latin.uix.collections.SequenceLockObserver
import org.futo.inputmethod.latin.uix.stickers.stickerPlaybackVisibility
import org.futo.inputmethod.latin.uix.stickers.rememberStickerPlayback
import org.futo.inputmethod.latin.uix.stickers.rememberStickerPreview
import org.futo.inputmethod.latin.uix.stickers.LocalStickers
import org.futo.inputmethod.latin.uix.stickers.StickerImportActivity
import org.futo.inputmethod.latin.uix.stickers.StickerLimits
import org.futo.inputmethod.latin.uix.stickers.StickerRecord
import org.futo.inputmethod.latin.uix.stickers.normalizeStickerPanelCollection
import java.util.concurrent.atomic.AtomicBoolean

/** Stable registry entry; explicit original-media or separately selected native-sticker delivery. */
val StickerAction = Action(
    icon = R.drawable.image,
    name = R.string.futox_sticker_title,
    canShowKeyboard = false,
    simplePressImpl = null,
    windowImpl = { manager, _ ->
        object : ActionWindow() {
            private val target = manager.captureStickerTarget()
            private val open = AtomicBoolean(true)
            private val searchState = StickerSearchState()
            override val hasPrivateCollectionSession: Boolean get() = true
            override fun isPrivateCollectionTargetCurrent() = target?.let(manager::isStickerSearchTargetCurrent) == true
            override fun close(): CloseResult { open.set(false); LocalStickers.playbackRequests.stopOwner(open); searchState.clear(); return CloseResult.Default }
            @Composable override fun windowName() = stringResource(R.string.futox_sticker_title)
            @Composable override fun WindowContents(keyboardShown: Boolean) { CollectionVisualTheme { StickerPanel(manager, target, open, searchState) } }
        }
    }
)

/** Only the action window owns the query. A geometry-only recomposition may retain it;
 * replacing or closing the recipient destroys it, not a saved-state bundle. */
private class StickerSearchState {
    val mounts = PrivatePanelMounts()
    val selected = mutableStateOf<StickerRecord?>(null)
    val filter = mutableStateOf(StickerFilter.ALL)
    val collection = mutableStateOf<String?>(null)
    val sort = mutableStateOf(StickerSort.DEFAULT)
    var browseGrid by mutableStateOf(LazyGridState())
    val detailGrid = mutableStateOf(LazyGridState())
    val search = mutableStateOf("")
    val editing = mutableStateOf(false)
    val releasing = mutableStateOf(false)
    val generation = mutableLongStateOf(0L)
    val connection = mutableStateOf<android.view.inputmethod.InputConnection?>(null)
    fun clear() {
        mounts.close(); selected.value = null; collection.value = null
        filter.value = StickerFilter.ALL; sort.value = StickerSort.DEFAULT
        browseGrid = LazyGridState(); detailGrid.value = LazyGridState()
        generation.longValue++
        search.value = ""
        editing.value = false
        releasing.value = false
        connection.value = null
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun StickerPanel(manager: KeyboardManagerForAction, target: StickerTarget?, parentOpen: AtomicBoolean, searchState: StickerSearchState) {
    val context = manager.getContext()
    val scope = rememberCoroutineScope()
    var catalog by remember { mutableStateOf<StickerCatalog?>(null) }
    val mount = remember(searchState) { searchState.mounts.attach() }
    if (mount == null) {
        LaunchedEffect(searchState) { if (parentOpen.get()) manager.closeActionWindow() }
        return
    }
    var selected by searchState.selected
    var filter by searchState.filter
    var collection by searchState.collection
    var sort by searchState.sort
    val search = searchState.search
    var editingSearch by searchState.editing
    var searchReleasing by searchState.releasing
    var searchGeneration by searchState.generation
    var searchConnection by searchState.connection
    val sessionOpen = remember { AtomicBoolean(true) }
    fun sessionAuthorized() = parentOpen.get() && sessionOpen.get() && searchState.mounts.isCurrent(mount) && LocalCollections.unlocked(context)
    fun finishSearch() {
        if (!sessionAuthorized() || !editingSearch) return
        if (target == null || manager.isStickerSearchTargetCurrent(target)) {
            (searchConnection as? ActionEditTextInputConnection)?.takeIf(manager::ownsInputConnection)
                ?.snapshotPrivateQuery()?.let { search.value = it }
        }
        searchReleasing = true; editingSearch = false
        searchConnection?.let { manager.unsetInputConnection(it) }
        searchConnection = null
        searchReleasing = false
        // A finished private editor must not strand its results in the docked viewport.
        if (sessionAuthorized() && (target == null || manager.isStickerTargetCurrent(target))) {
            manager.forceActionWindowAboveKeyboard(false)
        }
    }
    fun searchActive() = editingSearch || searchReleasing
    val restoration = remember { CollectionRestoration() }
    var revoked by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    var revision by remember { mutableIntStateOf(0) }
    var showIntegration by remember { mutableStateOf(false) }
    var preparationFailed by remember { mutableStateOf(false) }
    val allowed = sessionAuthorized() && !revoked && !manager.isDeviceLocked() && LocalCollections.unlocked(context)

    fun revoke() {
        if (revoked || !parentOpen.get() || !searchState.mounts.isCurrent(mount)) return
        restoration.clear(); sessionOpen.set(false); revoked = true; catalog = null; selected = null
        searchGeneration++
        search.value = ""; editingSearch = false; searchReleasing = false; collection = null; filter = StickerFilter.ALL
        showIntegration = false; preparationFailed = false
        manager.closeActionWindow()
    }
    fun authorized() = sessionAuthorized() && !revoked && !manager.isDeviceLocked() && LocalCollections.unlocked(context)
    // The private search field temporarily owns the editor connection; never use it for delivery.
    val current = target?.let(manager::isStickerTargetCurrent) == true
    val baseCurrent = target == null || manager.isStickerSearchTargetCurrent(target)
    LaunchedEffect(current, baseCurrent, editingSearch, searchReleasing, allowed) {
        if (!allowed || !baseCurrent || (!searchActive() && target != null && !manager.isStickerTargetCurrent(target))) revoke()
    }
    DisposableEffect(context) {
        val observer = try {
            SequenceLockObserver(context) { revoke() }
        } catch (_: RuntimeException) { revoke(); null }
        onDispose {
            restoration.clear(); sessionOpen.set(false)
            searchState.mounts.detach(mount)
            observer?.close()
        }
    }
    LaunchedEffect(allowed, revision) {
        if (!allowed) { catalog = null; return@LaunchedEffect }
        busy = true
        try {
            val loaded = withContext(Dispatchers.IO) { StickerLibrary.catalog(context, ::sessionAuthorized) }
            if (authorized()) {
                val normalized = normalizeStickerPanelCollection(loaded, filter, collection)
                filter = normalized.first; collection = normalized.second
                catalog = loaded; selected = selected?.takeIf { it in loaded.records }; error = false
            }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { if (authorized()) { catalog = null; selected = null; error = true } }
        finally { if (sessionAuthorized()) busy = false }
    }
    fun manage(record: StickerRecord? = null) {
        if (busy || searchActive() || !authorized()) return
        if (target != null && !manager.isStickerTargetCurrent(target)) { revoke(); return }
        if (record != null && catalog?.records?.contains(record) != true) return
        LocalStickers.playbackRequests.stopOwner(parentOpen)
        restoration.clear()
        try { StickerManagerActivity.launch(context, record, collection); revoke() }
        catch (_: Exception) { error = true }
    }
    fun send(record: StickerRecord, native: Boolean = false) {
        if (target == null || busy || searchActive() || !authorized() || selected != record || catalog?.records?.contains(record) != true || !manager.isStickerTargetCurrent(target)) return
        if (native) {
            if (!target.acceptsNative(record)) return
            if (manager.captureStickerTarget()?.let(target::matchesNative) != true) {
                Toast.makeText(context, R.string.futox_ig_status_stale, Toast.LENGTH_LONG).show()
                revoke(); return
            }
        } else if (!target.accepts(record.media.format.mime, record.media.animated)) return
        LocalStickers.playbackRequests.stopOwner(parentOpen)
        if (!searchState.mounts.beginOperation(mount)) return
        restoration.clear(); busy = true; preparationFailed = false
        scope.launch {
            val capability = AtomicReference<Uri?>(null)
            var accepted = false
            var dispatchAttempted = false
            try {
                val uri = withContext(Dispatchers.IO) {
                    StickerShareProvider.prepare(context, record, target.capability, ::sessionAuthorized, native).also(capability::set)
                }
                if (!authorized() || !manager.isStickerTargetCurrent(target) ||
                    (native && manager.captureStickerTarget()?.let(target::matchesNative) != true)) {
                    if (authorized()) Toast.makeText(context, R.string.futox_ig_status_stale, Toast.LENGTH_LONG).show()
                    revoke(); return@launch
                }
                dispatchAttempted = true
                val result = if (native) manager.deliverNativeSticker(target, uri, record.media.animated)
                    else manager.deliverSticker(target, uri, record.media.animated)
                accepted = result == StickerDeliveryResult.ACCEPTED_BY_EDITOR
                if (accepted && !native && target.recordRecent && manager.captureStickerTarget()?.let { target.matches(it) && it.recordRecent } == true) {
                    // History is optional; failure after editor acceptance must not trigger another send.
                    try {
                        withContext(Dispatchers.IO) { StickerLibrary.edit(context, record, ::sessionAuthorized) { it.recordStickerUse(record.id) } }
                    } catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: Exception) { /* Accepted content remains accepted. */ }
                }
                if (authorized()) {
                    val message = deliveryFeedback(result, native)
                    // Native acceptance is processing only; the companion owns queue/refusal feedback.
                    val feedback = if (native) "Instagram · ${context.getString(R.string.futox_sticker_title)}: ${context.getString(message)}"
                        else if (result == StickerDeliveryResult.ERROR) context.getString(R.string.futox_sticker_editor_unconfirmed) + "\n" + context.getString(message)
                        else context.getString(message)
                    Toast.makeText(context, feedback, Toast.LENGTH_LONG).show()
                }
                revoke()
            } catch (cancelled: CancellationException) {
                if (sessionAuthorized()) revoke()
                throw cancelled
            }
            catch (_: Exception) {
                if (dispatchAttempted) {
                    // The editor may already have accepted the request. Never enable a second send in this panel.
                    if (authorized()) runCatching { Toast.makeText(context, R.string.futox_ig_status_result_error, Toast.LENGTH_LONG).show() }
                    revoke()
                } else if (authorized()) preparationFailed = true
            }
            finally {
                try { if (!accepted) capability.get()?.let { StickerShareProvider.revoke(context, it) } }
                finally { searchState.mounts.finishOperation(mount); if (sessionAuthorized()) busy = false }
            }
        }
    }
    if (!allowed || (!searchActive() && target != null && !current) || !baseCurrent) return
    val data = catalog
    val term = search.value
    val records = remember(data, filter, collection, term, sort) { data?.query(filter, collection, term, sort).orEmpty() }
    val enabled = !busy && !searchActive()
    // Do not display a retained selection until this child has verified the catalog.
    val record = selected?.takeIf { data?.records?.contains(it) == true }
    val nativeEditorStatus = target?.takeIf { it.packageName == StickerDeliveryPolicy.INSTAGRAM_PACKAGE }?.let { captured ->
        val initial = captured.capability.nativeEditorStatus()
        // Recheck only for an eligible, visible, non-searching editor. Never replace the captured identity.
        val matches = initial == NativeEditorStatus.READY && !searchActive() && current &&
            manager.captureStickerTarget()?.let(captured::matchesNative) == true
        reviewNativeEditor(initial, searchActive(), current, matches)
    }
    val browseGridState = searchState.browseGrid
    val detailGridState = searchState.detailGrid.value
    val gridState = if (record == null) browseGridState else detailGridState
    fun canRestore() = authorized() && (target == null || manager.isStickerTargetCurrent(target))
    val hasStatus = busy || error || preparationFailed || searchActive() || target == null
    val ready = restoreCollectionRecord(restoration, records.map { it.id },
        3 + (if (nativeEditorStatus != null) 1 else 0) + (if (hasStatus) 1 else 0),
        record == null && enabled && data != null, ::canRestore,
        { id, index -> browseGridState.layoutInfo.visibleItemsInfo.any { it.key == "sticker-$id" && it.index == index } },
        { index -> browseGridState.scrollToItem(index) })
    CollectionViewport { geometry ->
        Column(Modifier.fillMaxSize()) {
            if (editingSearch) {
                val generation = searchGeneration
                Column(Modifier.fillMaxWidth().heightIn(max = geometry.searchLimit.dp).verticalScroll(rememberScrollState())) {
                    val editorHeight = with(LocalDensity.current) { maxOf(48.dp, 16.sp.toDp() * 1.6f) }
                    ActionTextEditor(text = search, modifier = Modifier.fillMaxWidth().heightIn(min = editorHeight),
                        inputFilters = arrayOf(InputFilter.LengthFilter(120)), privateText = true, placeholder = stringResource(R.string.settings_search_menu_title), onEnter = { if (sessionAuthorized() && generation == searchGeneration) finishSearch() },
                        mayAcquirePrivateConnection = { authorized() && generation == searchGeneration && editingSearch && (target == null || manager.isStickerSearchTargetCurrent(target)) },
                        onConnectionAcquired = { if (sessionAuthorized() && generation == searchGeneration) searchConnection = it },
                        afterUnOverride = { if (sessionAuthorized() && generation == searchGeneration) searchReleasing = false })
                    FlowRow {
                        CollectionTextButton(onClick = { if (authorized()) { restoration.clear(); search.value = "" } }) { Text(stringResource(R.string.futox_sticker_panel_clear)) }
                        CollectionTextButton(onClick = { if (sessionAuthorized() && generation == searchGeneration) finishSearch() }) { Text(stringResource(R.string.futox_sticker_panel_done)) }
                    }
                }
            }
            if (record != null) {
                val detailTitle = data?.details(record.id)?.label.orEmpty().ifBlank { stickerDescription(record) }
                Row(Modifier.fillMaxWidth().heightIn(max = geometry.headingLimit.dp).verticalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically) {
                    CollectionTextButton(enabled = !busy, onClick = {
                        if (!busy && !searchActive() && selected == record && canRestore()) {
                            LocalStickers.playbackRequests.stopOwner(parentOpen); restoration.request(record.id); selected = null
                        }
                    }) { Text(stringResource(R.string.futox_sticker_panel_back)) }
                    Text(detailTitle, Modifier.weight(1f).semantics {
                        heading(); testTag = "FutoxStickerDetailTitle"; testTagsAsResourceId = true
                    }, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            // An empty provisional catalog would clamp a retained lazy position to the headers.
            if (data == null) {
                Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(8.dp)) {
                    if (error) {
                        Text(stringResource(R.string.settings_unknown_error_title), color = MaterialTheme.colorScheme.error)
                        CollectionTextButton(onClick = { if (authorized() && !busy) revision++ }, enabled = !busy) { Text(stringResource(R.string.futox_panel_retry)) }
                    } else CircularProgressIndicator(Modifier.size(20.dp))
                }
            } else key(record?.id) { LazyVerticalGrid(columns = GridCells.Adaptive(geometry.gridCell(104f).dp), state = gridState, modifier = Modifier.fillMaxWidth().weight(1f).semantics {
                    testTag = "FutoxImeResults"; testTagsAsResourceId = true
                },
                contentPadding = PaddingValues(geometry.spacing.dp), horizontalArrangement = Arrangement.spacedBy(geometry.spacing.dp),
                verticalArrangement = Arrangement.spacedBy(geometry.spacing.dp)) {
                if (record == null) item(key = "toolbar", span = { GridItemSpan(maxLineSpan) }) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(CollectionSpacing.small)) {
                        item { CollectionTextButton(enabled = enabled, onClick = { if (authorized() && !busy && !searchActive()) { LocalStickers.playbackRequests.stopOwner(parentOpen); restoration.clear(); searchGeneration++; editingSearch = true; selected = null } }) {
                            Text(stringResource(R.string.settings_search_menu_title)) } }
                        item { CollectionTextButton(enabled = enabled, onClick = {
                            if (authorized() && !busy && !searchActive() && (target == null || manager.isStickerTargetCurrent(target))) {
                                LocalStickers.playbackRequests.stopOwner(parentOpen)
                                try { StickerImportActivity.launch(context, collection); revoke() }
                                catch (_: RuntimeException) { error = true }
                            }
                        }) { Text(stringResource(R.string.resource_importer_import_button)) } }
                        item { CollectionTextButton(enabled = enabled, onClick = { manage(record) }) { Text(stringResource(R.string.futox_seq_manage)) } }
                        if (term.isNotEmpty() && !editingSearch) item { CollectionTextButton(enabled = !busy, onClick = { if (authorized()) { restoration.clear(); search.value = "" } }) {
                            Text(stringResource(R.string.futox_sticker_panel_clear)) } }
                        if (error) item { CollectionTextButton(enabled = enabled, onClick = { if (authorized() && !busy) revision++ }) { Text(stringResource(R.string.futox_panel_retry)) } }
                    }
                }
                if (record == null && nativeEditorStatus != null) item(key = "instagram-status", span = { GridItemSpan(maxLineSpan) }) {
                    CollectionOutlinedCard(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(CollectionSpacing.medium), verticalArrangement = Arrangement.spacedBy(CollectionSpacing.small)) {
                            Text(stringResource(R.string.futox_ig_status_title), style = MaterialTheme.typography.titleSmall)
                            Text(stringResource(nativeEditorStatus.label()), style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                            CollectionTextButton(onClick = { if (authorized()) showIntegration = !showIntegration }) {
                                Text(stringResource(if (showIntegration) R.string.futox_ig_status_hide else R.string.futox_ig_status_details))
                            }
                            if (showIntegration) {
                                Text(stringResource(R.string.futox_ig_status_reviewed_version, collectionDisplayFragment(StickerDeliveryPolicy.INSTAGRAM_VERSION_NAME)),
                                    style = MaterialTheme.typography.bodySmall)
                                Text(stringResource(R.string.futox_ig_status_requirements), style = MaterialTheme.typography.bodySmall)
                                Text(stringResource(R.string.futox_sticker_panel_native_note), style = MaterialTheme.typography.bodySmall)
                                Text(stringResource(R.string.futox_ig_status_no_fallback), style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
                if (hasStatus) item(key = "status", span = { GridItemSpan(maxLineSpan) }) {
                    Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
                        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                        if (error) Text(stringResource(R.string.settings_unknown_error_title), color = MaterialTheme.colorScheme.error)
                        if (preparationFailed) Text(stringResource(R.string.futox_ig_status_prepare_failed), color = MaterialTheme.colorScheme.error)
                        if (searchActive()) Text(stringResource(R.string.futox_sticker_panel_finish_search))
                        if (target == null) Text(stringResource(R.string.futox_sticker_panel_no_editor))
                    }
                }
                if (record == null) {
                    item(key = "filters", span = { GridItemSpan(maxLineSpan) }) {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(listOf(StickerFilter.ALL to R.string.futox_seq_all, StickerFilter.FAVORITES to R.string.futox_seq_favorites,
                                StickerFilter.RECENT to R.string.action_emoji_category_most_recently_used), key = { it.first.name }) { (next, label) ->
                                CollectionFilterChip(selected = filter == next, enabled = !busy, modifier = Modifier.semantics {
                                    testTag = "FutoxImeFilter_${next.name}"; testTagsAsResourceId = true
                                }, onClick = { if (authorized() && !busy) { restoration.clear(); filter = next; collection = null } },
                                    label = { Text(stringResource(label)) })
                            }
                            items(data?.library?.collections.orEmpty(), key = { "pack-${it.id}" }) { group ->
                                CollectionFilterChip(selected = filter == StickerFilter.COLLECTION && collection == group.id, enabled = !busy,
                                    onClick = { if (authorized() && !busy && catalog?.library?.collections?.any { it.id == group.id } == true) { restoration.clear(); filter = StickerFilter.COLLECTION; collection = group.id } }, label = {
                                        Text(group.name, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 160.dp)) })
                            }
                        }
                    }
                    item(key = "sort", span = { GridItemSpan(maxLineSpan) }) {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            item { Text(stringResource(R.string.futox_sticker_panel_count, records.size), Modifier.padding(horizontal = 4.dp).semantics { heading(); liveRegion = LiveRegionMode.Polite },
                                style = MaterialTheme.typography.labelMedium) }
                            items(StickerSort.entries, key = { it.name }) { next ->
                                CollectionFilterChip(selected = sort == next, enabled = !busy, onClick = { if (authorized() && !busy) { restoration.clear(); sort = next } },
                                    label = { Text(stringResource(next.label())) })
                            }
                        }
                    }
                    if (!busy && records.isEmpty()) item(key = "empty", span = { GridItemSpan(maxLineSpan) }) {
                        Text(stringResource(if (data?.records?.isEmpty() == true) R.string.futox_sticker_panel_empty
                            else R.string.action_emoji_search_no_results_found), Modifier.padding(8.dp))
                    }
                    items(records, key = { "sticker-${it.id}" }) { item ->
                        val detail = data?.details(item.id)
                        val previewLabel = detail?.label.orEmpty().ifBlank { stickerDescription(item) }
                        val focus = Modifier.collectionRecordFocus(restoration, ready, item.id, enabled, ::canRestore, requireWindowFocus = false)
                        CollectionOutlinedCard(Modifier.fillMaxWidth().heightIn(min = 48.dp).then(focus).semantics {
                            testTag = "FutoxImeRecordPrimary"; testTagsAsResourceId = true
                        }.collectionControlState(enabled).combinedClickable(enabled = enabled, role = Role.Button,
                            onClickLabel = stringResource(R.string.futox_sticker_panel_preview),
                            onLongClickLabel = stringResource(R.string.futox_seq_manage),
                            onClick = { if (!busy && !searchActive() && canRestore() && catalog?.query(filter, collection, search.value, sort)?.contains(item) == true) { restoration.clear(); searchState.detailGrid.value = LazyGridState(); selected = item } }, onLongClick = { manage(item) })) {
                            Column(Modifier.padding(5.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                StickerPreview(manager, item, StickerLimits.THUMBNAIL_EDGE, Modifier.fillMaxWidth(),
                                    previewHeight = geometry.previewEdge(104f, geometry.gridCell(104f)).dp, authorized = ::sessionAuthorized)
                                Text((if (detail?.favorite == true) "★ " else "") + collectionDisplayFragment(previewLabel), maxLines = 2,
                                    overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium)
                                if (item.media.animated) Text(stringResource(R.string.futox_sticker_panel_animated),
                                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                } else {
                    item(key = "detail-${record.id}", span = { GridItemSpan(maxLineSpan) }) {
                        CollectionOutlinedCard(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(CollectionSpacing.medium), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(collectionDisplayFragment(stickerDescription(record)), style = MaterialTheme.typography.labelMedium)
                                StickerPreview(manager, record, StickerLimits.PREVIEW_EDGE, Modifier.fillMaxWidth(),
                                    previewHeight = geometry.previewEdge(minOf(220f, geometry.height * 0.45f)).dp, animationControls = enabled, decorative = false, authorized = ::sessionAuthorized, playbackOwner = parentOpen)
                                val supported = enabled && target != null && manager.isStickerTargetCurrent(target) && target.accepts(record.media.format.mime, record.media.animated)
                                val compatibility = target?.takeIf { !searchActive() && manager.isStickerTargetCurrent(it) }
                                    ?.compatibility(record.media.format.mime, record.media.animated)
                                Text(stringResource(if (compatibility == StickerDeliveryPolicy.Compatibility.SUPPORTED)
                                    R.string.futox_sticker_panel_standard_ready else R.string.futox_sticker_panel_standard_unavailable),
                                    style = MaterialTheme.typography.labelLarge)
                                if (compatibility != StickerDeliveryPolicy.Compatibility.SUPPORTED) {
                                    val message = stringResource(standardCompatibilityLabel(compatibility))
                                    Text(message, style = MaterialTheme.typography.bodySmall)
                                    if (!record.media.animated && record.media.format.mime != "image/gif" &&
                                        compatibility in setOf(StickerDeliveryPolicy.Compatibility.API_UNSUPPORTED,
                                            StickerDeliveryPolicy.Compatibility.FORMAT_UNSUPPORTED,
                                            StickerDeliveryPolicy.Compatibility.MIME_UNSUPPORTED)) {
                                        Text(stringResource(R.string.futox_sticker_unsupported), style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                                CollectionButton(enabled = supported, onClick = { send(record) }, modifier = Modifier.fillMaxWidth()) {
                                    Text(stringResource(R.string.futox_sticker_send) + " · ${collectionDisplayFragment(record.media.format.name)}")
                                }
                                if (nativeEditorStatus != null) {
                                    val mediaStatus = nativeMediaStatus(record)
                                    // Diagnostic status cannot authorize delivery; the actual predicate and click-time guard remain required.
                                    val nativeSupported = enabled && nativeEditorStatus == NativeEditorStatus.READY &&
                                        mediaStatus == NativeMediaStatus.READY && target?.acceptsNative(record) == true
                                    Text(stringResource(if (nativeSupported) R.string.futox_sticker_panel_native_ready else R.string.futox_sticker_panel_native_unavailable),
                                        style = MaterialTheme.typography.labelLarge)
                                    Text(stringResource(mediaStatus.label()), style = MaterialTheme.typography.bodySmall)
                                    Text(stringResource(R.string.futox_sticker_panel_native_note), style = MaterialTheme.typography.bodySmall)
                                    CollectionButton(enabled = nativeSupported, onClick = { send(record, native = true) }, modifier = Modifier.fillMaxWidth()) {
                                        Text(stringResource(R.string.futox_sticker_panel_native_send))
                                    }
                                }
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    item { CollectionTextButton(enabled = enabled, onClick = { manage(record) }) { Text(stringResource(R.string.futox_seq_manage)) } }
                                    item { CollectionTextButton(enabled = enabled, onClick = {
                                        if (authorized() && !busy && !searchActive() && selected == record) {
                                            LocalStickers.playbackRequests.stopOwner(parentOpen)
                                            manager.requestDialog(context.getString(R.string.action_clipboard_manager_remove_item_confirm_dialog_image),
                                            listOf(DialogRequestItem(context.getString(android.R.string.cancel)) {},
                                                DialogRequestItem(context.getString(R.string.user_dict_settings_context_menu_delete_title)) {
                                                    if (authorized() && !busy && !searchActive() && selected == record &&
                                                        (target == null || manager.isStickerTargetCurrent(target)) && searchState.mounts.beginOperation(mount)) {
                                                        busy = true
                                                        scope.launch {
                                                            try { withContext(Dispatchers.IO) { StickerLibrary.delete(context, record, ::sessionAuthorized) }; if (authorized()) { selected = null; revision++ } }
                                                            catch (cancelled: CancellationException) { if (sessionAuthorized()) revoke(); throw cancelled }
                                                            catch (_: Exception) { if (authorized()) { selected = null; revision++; error = true } }
                                                            finally { searchState.mounts.finishOperation(mount); if (sessionAuthorized()) busy = false }
                                                        }
                                                    }
                                                }), {})
                                        }
                                    }) { Text(stringResource(R.string.user_dict_settings_context_menu_delete_title)) } }
                                }
                            }
                        }
                    }
                }
            } }
        }
    }
}

private fun stickerDescription(record: StickerRecord) = "${record.media.format.name} · ${record.media.width} × ${record.media.height}" +
    if (record.media.animated) " · ${record.media.frames}" else ""

@Composable
private fun StickerPreview(manager: KeyboardManagerForAction, record: StickerRecord, edge: Int, modifier: Modifier = Modifier,
                           previewHeight: Dp, animationControls: Boolean = false, decorative: Boolean = true, playbackOwner: Any? = null, authorized: () -> Boolean) {
    val context = manager.getContext()
    val (bitmap, failed) = rememberStickerPreview(context, record, edge, authorized)
    val canPlay = animationControls && StickerAnimationPlan.available(Build.VERSION.SDK_INT, record.media)
    val playback = if (playbackOwner != null) rememberStickerPlayback(context, playbackOwner, record, edge, canPlay, authorized) else null
    val description = stringResource(R.string.futox_sticker_media_info, collectionDisplayFragment(record.media.format.name), record.media.width, record.media.height, record.size, record.media.frames)
    Column(modifier) {
        BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            val surface = Modifier.size(minOf(maxWidth, previewHeight))
            CollectionPreviewSurface(if (playback != null) surface.stickerPlaybackVisibility(playback) else surface) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    val drawable = playback?.drawable
                    val image = bitmap
                    if (canPlay && playback != null && playback.playing && drawable != null) key(drawable) {
                        AndroidView(factory = { StickerAnimationView(it) }, modifier = Modifier.fillMaxSize(),
                            update = { it.contentDescription = description; playback.bind(it, drawable) })
                    }
                    else if (image != null) Image(image.asImageBitmap(), contentDescription = if (decorative) null else description, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                    else if (failed) Text(stringResource(R.string.settings_unknown_error_title))
                    else CircularProgressIndicator(Modifier.size(20.dp))
                }
            }
        }
        if (animationControls && record.media.animated) {
            if (canPlay && playback != null) CollectionTextButton(enabled = playback.previewVisible, onClick = playback::toggle) {
                Text(stringResource(if (playback.playing) R.string.futox_sticker_panel_stop else R.string.futox_sticker_panel_play))
            } else Text(stringResource(R.string.voice_input_settings_animate_bubble) + " " +
                stringResource(R.string.language_settings_resource_unsupported_indicator))
            if (playback?.failed == true) Text(stringResource(R.string.settings_unknown_error_title), color = MaterialTheme.colorScheme.error)
        }
    }
}
