package org.futo.inputmethod.latin.uix.stickers

import androidx.compose.foundation.lazy.grid.LazyGridState
import org.futo.inputmethod.latin.uix.collections.ui.CollectionRestoration
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.futo.inputmethod.latin.R
import org.futo.inputmethod.latin.uix.collections.CollectionEntry
import org.futo.inputmethod.latin.uix.collections.CollectionKind
import org.futo.inputmethod.latin.uix.collections.StickerBatchChange
import org.futo.inputmethod.latin.uix.collections.ui.CollectionScreen
import org.futo.inputmethod.latin.uix.collections.ui.CollectionStatus
import androidx.compose.ui.res.stringResource
import org.futo.inputmethod.latin.uix.collections.KeyboardCollection
import org.futo.inputmethod.latin.uix.collections.LocalCollections
import org.futo.inputmethod.latin.uix.collections.SequenceLockObserver
import org.futo.inputmethod.latin.uix.collections.ui.PrivateCollectionActivity
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** Private management surface; collection operations never rewrite original media. */
class StickerManagerActivity : PrivateCollectionActivity() {
    private val revoked = AtomicBoolean(false)
    private val worker = Executors.newSingleThreadExecutor()
    private var observer: SequenceLockObserver? = null
    private var prompt by mutableStateOf<StickerPrompt?>(null)
    private var catalog by mutableStateOf<StickerCatalog?>(null)
    private var group by mutableStateOf<String?>(null)
    private var filter by mutableStateOf(StickerFilter.ALL)
    private var sort by mutableStateOf(StickerSort.DEFAULT)
    private var search by mutableStateOf("")
    private var busy by mutableStateOf(false)
    private val browseState = LazyGridState()
    private val restoration = CollectionRestoration()
    private var detailId by mutableStateOf<String?>(null)
    private var selectedIds by mutableStateOf<Set<String>>(emptySet())
    private var managingPacks by mutableStateOf(false)
    private fun authorized() = !revoked.get() && LocalCollections.unlocked(this) && !Thread.currentThread().isInterrupted
    private val playbackForeground = AtomicBoolean(false)
    private fun playbackAuthorized() = playbackForeground.get() && available()
    private fun available() = authorized() && !isFinishing && !isDestroyed
    private fun clearPrivateState() {
        restoration.clear()
        prompt = null; catalog = null; group = null; search = ""
        detailId = null; selectedIds = emptySet(); managingPacks = false
    }
    override fun onPrivateConfigurationInvalidated() = revoke()

    private fun revoke() {
        if (!revoked.compareAndSet(false, true)) return
        LocalStickers.playbackRequests.stopOwner(this)
        worker.shutdownNow(); clearPrivateState(); revokeCollectionContent(); finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        if (!available() || savedInstanceState != null || !consumePrivateLaunch()) { revoke(); return }
        title = getString(R.string.futox_sticker_title)
        try { observer = SequenceLockObserver(this) { revoke() } }
        catch (_: RuntimeException) { revoke(); return }
        group = intent.getStringExtra(EXTRA_GROUP)
        if (group != null) filter = StickerFilter.COLLECTION
        setCollectionContent {
            val current = prompt
            val data = catalog
            val detail = data?.records?.firstOrNull { it.id == detailId }
            BackHandler(enabled = current == null) { navigateBack() }
            if (data != null && detail != null) {
                StickerDetailsScreen(detail, data, busy || current != null, { navigateBack() },
                    { managerAction { favorite(detail) } }, { managerAction { recordMenu(detail) } },
                    { managerAction { membership(detail, null) } },
                    { managerAction { editLabel(detail) } }, { managerAction { editTags(detail) } },
                    { pack -> managerAction { removeFromPack(detail, pack) } }, ::available, this, ::playbackAuthorized)
            } else if (detailId != null && data == null) {
                CollectionScreen(stringResource(R.string.futox_sticker_details), { navigateBack() }) {
                    CollectionStatus(stringResource(R.string.futox_backup_working), busy = true)
                }
            } else if (managingPacks) {
                StickerPacksScreen(data, busy || current != null, { navigateBack() },
                    { managerAction { textDialog(R.string.futox_seq_label, "", 80) { name -> packs { it.create(name) } } } },
                    { pack -> managerAction { group = pack.id; filter = StickerFilter.COLLECTION; search = ""; managingPacks = false } },
                    { pack -> managerAction { packMenu(pack) } })
            } else StickerManagerScreen(catalog, filter, group, search, sort, busy || current != null, selectedIds,
                browseState = browseState, restoration = restoration, authorized = ::available,
                onBack = { navigateBack() },
                onQuery = { value -> managerAction { if (value.length <= 120) { restoration.clear(); search = value; selectedIds = emptySet() } } },
                onFilter = { next, id -> managerAction {
                    require(next != StickerFilter.COLLECTION || catalog?.library?.collections?.any { it.id == id } == true)
                    restoration.clear(); filter = next; group = if (next == StickerFilter.COLLECTION) id else null; selectedIds = emptySet()
                } },
                onSort = { next -> managerAction { restoration.clear(); sort = next } },
                onCollections = { managerAction { restoration.clear(); managingPacks = true; selectedIds = emptySet() } },
                onPack = { pack -> managerAction { packMenu(pack) } },
                onBackup = { managerAction { restoration.clear(); CollectionBackupActivity.launch(this) } },
                onImport = { managerAction {
                    restoration.clear()
                    val destination = group
                    require(destination == null || catalog?.library?.collections?.any { it.id == destination } == true)
                    search = ""; selectedIds = emptySet()
                    filter = if (destination == null) StickerFilter.ALL else StickerFilter.COLLECTION
                    StickerImportActivity.launch(this, destination)
                } },
                onClearRecent = { managerAction { packs { it.clearStickerRecents() } } },
                onRecord = { record -> managerAction {
                    require(record in visibleRecords())
                    if (selectedIds.isEmpty()) { restoration.clear(); detailId = record.id } else toggleSelection(record)
                } },
                onMenu = { record -> managerAction { require(record in visibleRecords()); restoration.request(record.id); recordMenu(record) } },
                onSelect = { record -> managerAction { restoration.clear(); toggleSelection(record) } },
                onSelectAll = { managerAction { selectedIds = visibleRecords().map { it.id }.toSet() } },
                onClearSelection = { managerAction { restoration.clear(); selectedIds = emptySet() } },
                onBatch = { managerAction { batchMenu() } },
                onFavorite = { record -> managerAction { restoration.clear(); favorite(record) } })
            if (current != null) key(current) {
                StickerPromptContent(current, { if (prompt === current) prompt = null }) { action ->
                    if (prompt === current && available() && !busy) {
                        prompt = null
                        managerAction(action)
                    }
                }
            }
        }
        refresh(intent.getStringExtra(EXTRA_RECORD))
    }
    override fun onResume() { super.onResume(); playbackForeground.set(true); if (!available()) revoke() else if (!busy && prompt == null && catalog != null) refresh() }
    override fun onPause() { playbackForeground.set(false); LocalStickers.playbackRequests.stopOwner(this); super.onPause() }
    override fun onStop() { playbackForeground.set(false); LocalStickers.playbackRequests.stopOwner(this); super.onStop() }
    override fun onDestroy() { playbackForeground.set(false); LocalStickers.playbackRequests.stopOwner(this); revoked.set(true); observer?.close(); worker.shutdownNow(); clearPrivateState(); super.onDestroy() }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); revoke() }

    private fun error() { if (!available()) revoke() else Toast.makeText(this, R.string.settings_unknown_error_title, Toast.LENGTH_LONG).show() }
    private fun runChange(change: () -> Unit = {}, selected: String? = null) {
        if (!available() || busy) return
        busy = true; prompt = null; catalog = null; selectedIds = emptySet()
        worker.execute {
            val next = runCatching { check(authorized()); change(); StickerLibrary.catalog(this, ::authorized) }
            runOnUiThread {
                busy = false
                if (!available()) { revoke(); return@runOnUiThread }
                next.fold(onSuccess = { data ->
                    catalog = data
                    if (group != null && data.library.collections.none { it.id == group }) { restoration.clear(); group = null; filter = StickerFilter.ALL }
                    if (detailId != null && data.records.none { it.id == detailId }) { restoration.clear(); detailId = null }
                    selected?.let { id -> if (data.records.any { it.id == id }) detailId = id }
                }, onFailure = { error(); revoke() })
            }
        }
    }
    private fun refresh(selected: String? = null) = runChange(selected = selected)
    private inline fun managerAction(action: () -> Unit) {
        LocalStickers.playbackRequests.stopOwner(this)
        if (!available()) { revoke(); return }
        if (busy || prompt != null) return
        try { action() } catch (_: Exception) { error() }
    }
    private fun choices(title: Int, rows: List<Pair<CharSequence, () -> Unit>>) {
        if (rows.isNotEmpty()) prompt = StickerPrompt.Choice(getString(title), rows.map { it.first.toString() to it.second })
    }
    private fun textDialog(title: Int, value: String, limit: Int, action: (String) -> Unit) {
        prompt = StickerPrompt.Name(getString(title), value, limit, action)
    }
    private fun confirm(title: Int, message: CharSequence, action: () -> Unit) {
        prompt = StickerPrompt.Confirmation(getString(title), message.toString(), action)
    }

    private fun edit(record: StickerRecord, action: (org.futo.inputmethod.latin.uix.collections.CollectionStore) -> Unit) = runChange({
        StickerLibrary.edit(this, record, ::authorized, action)
    })
    private fun packs(action: (org.futo.inputmethod.latin.uix.collections.CollectionStore) -> Unit) = runChange({
        check(authorized()); LocalCollections.get(this).withAuthorization(::authorized, action)
    })
    private fun favorite(record: StickerRecord) {
        val data = requireNotNull(catalog)
        require(record in data.records)
        val expected = data.details(record.id).favorite
        edit(record) {
            require((it.library().stickers.details[record.id]?.favorite ?: false) == expected)
            it.favoriteSticker(record.id, !expected)
        }
    }
    private fun navigateBack() {
        LocalStickers.playbackRequests.stopOwner(this)
        if (!available()) { revoke(); return }
        if (prompt != null) { prompt = null; return }
        when {
            detailId != null -> {
                restoration.request(requireNotNull(detailId)); detailId = null
                if (!busy) refresh()
            }
            managingPacks -> managingPacks = false
            selectedIds.isNotEmpty() -> selectedIds = emptySet()
            else -> revoke()
        }
    }
    private fun visibleRecords() = requireNotNull(catalog).query(filter, group, search, sort)
    private fun toggleSelection(record: StickerRecord) {
        require(record in visibleRecords())
        selectedIds = if (record.id in selectedIds) selectedIds - record.id else selectedIds + record.id
    }
    private fun batchMenu() {
        val data = requireNotNull(catalog)
        val records = visibleRecords().filter { it.id in selectedIds }
        require(records.isNotEmpty() && records.size == selectedIds.size)
        val ids = records.map { it.id }
        val active = data.library.collections.firstOrNull { it.id == group }
        val rows = mutableListOf<Pair<CharSequence, () -> Unit>>()
        fun apply(change: StickerBatchChange) = runChange({
            StickerLibrary.locked(this) { repo, store ->
                records.forEach { record -> repo.read(record, ::authorized) { check(authorized()) } }
                store.applyStickerBatch(data.library, ids, change, ::authorized)
            }
        })
        rows.add(getString(R.string.futox_sticker_batch_favorite) to { apply(StickerBatchChange.Favorite(true)) })
        rows.add(getString(R.string.futox_sticker_batch_unfavorite) to { apply(StickerBatchChange.Favorite(false)) })
        rows.add(getString(R.string.futox_sticker_batch_add) to {
            choices(R.string.futox_seq_collections, data.library.collections.map { pack ->
                pack.name to { apply(StickerBatchChange.Membership(null, pack.id)) }
            } + (getString(R.string.futox_seq_new) to {
                textDialog(R.string.futox_seq_label, "", 80) { name -> apply(StickerBatchChange.NewPack(name)) }
            }))
        })
        if (active != null && filter == StickerFilter.COLLECTION) {
            rows.add(getString(R.string.futox_seq_move) to {
                choices(R.string.futox_seq_collections, data.library.collections.filter { it.id != active.id }.map { pack ->
                    pack.name to { apply(StickerBatchChange.Membership(active.id, pack.id)) }
                })
            })
            rows.add(getString(R.string.futox_sticker_batch_remove) to {
                confirm(R.string.futox_sticker_batch_remove, getString(R.string.futox_sticker_batch_remove_confirm, ids.size)) {
                    apply(StickerBatchChange.Membership(active.id, null))
                }
            })
        }
        // Original deletion remains individually atomic; do not imply cross-file rollback.
        rows.add(getString(R.string.user_dict_settings_context_menu_delete_title) to {
            confirm(R.string.user_dict_settings_context_menu_delete_title, getString(R.string.futox_sticker_batch_delete_confirm, ids.size)) {
                runChange({
                    StickerLibrary.locked(this) { repo, store ->
                        synchronized(store) {
                            require(store.library() == data.library)
                            records.forEach { record -> repo.read(record, ::authorized) { check(authorized()) } }
                            var completed = 0
                            try {
                                records.forEach { record ->
                                    check(authorized()); repo.delete(record, ::authorized)
                                    store.forgetSticker(record.id); completed++
                                }
                            } catch (failure: Exception) {
                                val count = completed
                                runOnUiThread { if (available()) Toast.makeText(this, getString(R.string.futox_sticker_batch_partial, count, ids.size), Toast.LENGTH_LONG).show() }
                                throw failure
                            }
                        }
                    }
                })
            }
        })
        choices(R.string.futox_sticker_batch_actions, rows)
    }
    private fun packMenu(pack: KeyboardCollection) {
        val groups = catalog?.library?.collections.orEmpty()
        val index = groups.indexOf(pack)
        if (index < 0) return
        val options = mutableListOf<Pair<CharSequence, () -> Unit>>()
        options.add(getString(R.string.user_dict_settings_context_menu_edit_title) to { textDialog(R.string.futox_seq_label, pack.name, 80) { name -> packs { it.rename(pack.id, name) } } })
        if (index > 0) options.add(getString(R.string.morekey_settings_move_kind_up) to { packs { it.reorder(pack.id, index - 1) } })
        if (index < groups.lastIndex) options.add(getString(R.string.morekey_settings_move_kind_down) to { packs { it.reorder(pack.id, index + 1) } })
        options.add(getString(R.string.user_dict_settings_context_menu_delete_title) to {
            confirm(R.string.futox_seq_collections, getString(R.string.futox_sticker_pack_delete)) { packs { it.delete(pack.id) } }
        })
        choices(R.string.futox_seq_collections, options)
    }
    private fun editLabel(record: StickerRecord) {
        val data = requireNotNull(catalog)
        require(record in data.records)
        val expected = data.details(record.id).label
        textDialog(R.string.futox_seq_label, expected, 120) { label ->
            edit(record) {
                require((it.library().stickers.details[record.id]?.label ?: "") == expected)
                it.labelSticker(record.id, label)
            }
        }
    }
    private fun editTags(record: StickerRecord) {
        val data = requireNotNull(catalog)
        require(record in data.records)
        val expected = data.details(record.id).tags
        textDialog(R.string.futox_sticker_tags, expected.joinToString(", "), 672) { value ->
            edit(record) {
                require(it.library().stickers.details[record.id]?.tags.orEmpty() == expected)
                it.tagSticker(record.id, value.split(',').map(String::trim).filter(String::isNotEmpty))
            }
        }
    }
    private fun removeFromPack(record: StickerRecord, pack: KeyboardCollection) {
        val data = requireNotNull(catalog)
        require(record in data.records && pack in data.library.collections && CollectionEntry(CollectionKind.STICKER, record.id) in pack.entries)
        confirm(R.string.futox_sticker_batch_remove, getString(R.string.futox_sticker_batch_remove_confirm, 1)) {
            edit(record) { it.assignSticker(record.id, pack.id, null) }
        }
    }
    private fun recordMenu(record: StickerRecord) {
        val data = catalog ?: return
        require(record in data.records)
        val info = data.details(record.id)
        val entry = CollectionEntry(CollectionKind.STICKER, record.id)
        val pack = data.library.collections.firstOrNull { it.id == group && entry in it.entries }
        val options = mutableListOf<Pair<CharSequence, () -> Unit>>()
        options.add(getString(R.string.futox_sticker_tags) to { editTags(record) })
        options.add(getString(R.string.futox_seq_label) to { editLabel(record) })
        options.add((if (info.favorite) "✓ " else "") + getString(R.string.futox_seq_favorites) to { favorite(record) })
        options.add(getString(R.string.futox_seq_collections) to { membership(record, null) })
        if (pack != null) {
            val index = pack.entries.indexOf(entry)
            options.add(getString(R.string.futox_seq_move) to { membership(record, pack.id) })
            options.add(getString(R.string.language_settings_resource_remove_button) to { removeFromPack(record, pack) })
            if (index > 0) options.add(getString(R.string.morekey_settings_move_kind_up) to { edit(record) { it.reorderEntry(pack.id, entry, index - 1) } })
            if (index < pack.entries.lastIndex) options.add(getString(R.string.morekey_settings_move_kind_down) to { edit(record) { it.reorderEntry(pack.id, entry, index + 1) } })
        }
        options.add(getString(R.string.user_dict_settings_context_menu_delete_title) to {
            confirm(R.string.user_dict_settings_context_menu_delete_title, getString(R.string.action_clipboard_manager_remove_item_confirm_dialog_image)) {
                runChange({ StickerLibrary.delete(this, record, ::authorized) })
            }
        })
        choices(R.string.futox_sticker_title, options)
    }
    private fun membership(record: StickerRecord, from: String?) {
        val entry = CollectionEntry(CollectionKind.STICKER, record.id)
        val options = catalog?.library?.collections.orEmpty().filter { it.id != from && entry !in it.entries }.map { pack ->
            pack.name to { edit(record) { it.assignSticker(record.id, from, pack.id) } }
        }
        choices(R.string.futox_seq_collections, options + (getString(R.string.futox_seq_new) to {
            textDialog(R.string.futox_seq_label, "", 80) { name -> edit(record) { it.createCollectionForSticker(record.id, from, name) } }
        }))
    }
    companion object {
        private const val EXTRA_RECORD = "sticker_record"
        private const val EXTRA_GROUP = "sticker_group"
        fun launch(context: Context, record: StickerRecord? = null, collection: String? = null) {
            check(LocalCollections.unlocked(context))
            PrivateCollectionActivity.launchPrivate(context, Intent(context, StickerManagerActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(EXTRA_RECORD, record?.id).putExtra(EXTRA_GROUP, collection))
        }
    }
}

internal fun StickerSort.label(): Int = when (this) {
    StickerSort.DEFAULT -> R.string.futox_sticker_order_default
    StickerSort.NAME -> R.string.futox_seq_label
    StickerSort.SIZE -> R.string.futox_sticker_order_size
    StickerSort.FORMAT -> R.string.futox_sticker_order_format
}
