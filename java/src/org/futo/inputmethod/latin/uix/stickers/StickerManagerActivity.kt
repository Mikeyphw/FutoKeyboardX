package org.futo.inputmethod.latin.uix.stickers

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.text.InputFilter
import android.text.InputType
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.futo.inputmethod.latin.R
import org.futo.inputmethod.latin.uix.collections.CollectionEntry
import org.futo.inputmethod.latin.uix.collections.CollectionKind
import org.futo.inputmethod.latin.uix.collections.KeyboardCollection
import org.futo.inputmethod.latin.uix.collections.LocalCollections
import org.futo.inputmethod.latin.uix.collections.SequenceLockObserver
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** Private management surface; collection operations never rewrite original media. */
class StickerManagerActivity : Activity() {
    private val revoked = AtomicBoolean(false)
    private val worker = Executors.newSingleThreadExecutor()
    private var observer: SequenceLockObserver? = null
    private var dialog: AlertDialog? = null
    private var content: LinearLayout? = null
    private var catalog: StickerCatalog? = null
    private var group: String? = null
    private var filter = StickerFilter.ALL
    private var sort = StickerSort.DEFAULT
    private var search = ""
    private var busy = false
    private fun authorized() = !revoked.get() && LocalCollections.unlocked(this)
    private fun available() = authorized() && !isFinishing && !isDestroyed
    private fun revoke() { revoked.set(true); dialog?.dismiss(); content?.removeAllViews(); catalog = null; finish() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        if (!available() || savedInstanceState != null) { revoke(); return }
        title = getString(R.string.futox_sticker_title)
        try { observer = SequenceLockObserver(this) { revoke() } }
        catch (_: RuntimeException) { revoke(); return }
        group = intent.getStringExtra(EXTRA_GROUP)
        if (group != null) filter = StickerFilter.COLLECTION
        refresh(intent.getStringExtra(EXTRA_RECORD))
    }
    override fun onResume() { super.onResume(); if (!available()) revoke() else if (!busy && dialog?.isShowing != true && catalog != null) refresh() }
    override fun onDestroy() { revoked.set(true); dialog?.dismiss(); observer?.close(); worker.shutdownNow(); content = null; catalog = null; super.onDestroy() }

    private fun error() { if (!available()) revoke() else Toast.makeText(this, R.string.settings_unknown_error_title, Toast.LENGTH_LONG).show() }
    private fun runChange(change: () -> Unit = {}, selected: String? = null) {
        if (!available() || busy) return
        busy = true; content?.removeAllViews(); catalog = null
        worker.execute {
            val next = runCatching { check(authorized()); change(); StickerLibrary.catalog(this) }
            runOnUiThread {
                busy = false
                if (!available()) { revoke(); return@runOnUiThread }
                next.fold(onSuccess = { data ->
                    catalog = data; render()
                    selected?.let { id -> data.records.firstOrNull { it.id == id }?.let(::recordMenu) }
                }, onFailure = { error(); finish() })
            }
        }
    }
    private fun refresh(selected: String? = null) = runChange(selected = selected)
    private fun button(root: LinearLayout, label: CharSequence, action: () -> Unit) = Button(this).apply {
        text = label; isAllCaps = false; isSaveEnabled = false
        setOnClickListener { if (available() && !busy) { try { action() } catch (_: Exception) { error() } } }
        root.addView(this)
    }
    private fun button(root: LinearLayout, label: Int, action: () -> Unit) = button(root, getString(label), action)
    private fun show(builder: AlertDialog.Builder) {
        if (!available()) return
        dialog?.dismiss()
        dialog = builder.create().also { d -> d.setOnDismissListener { if (dialog === d) dialog = null }; d.show() }
    }
    private fun choices(title: Int, rows: List<Pair<CharSequence, () -> Unit>>) {
        if (rows.isEmpty()) return
        show(AlertDialog.Builder(this).setTitle(title).setItems(rows.map { it.first }.toTypedArray()) { _, i ->
            if (available() && !busy) try { rows[i].second() } catch (_: Exception) { error() }
        }.setNegativeButton(android.R.string.cancel, null))
    }
    private fun textDialog(title: Int, value: String, limit: Int, action: (String) -> Unit) {
        val editor = EditText(this).apply {
            isSaveEnabled = false; setSingleLine(true)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI
            if (Build.VERSION.SDK_INT >= 26) {
                imeOptions = imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
                importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
            }
            filters = arrayOf(InputFilter.LengthFilter(limit)); setText(value)
        }
        show(AlertDialog.Builder(this).setTitle(title).setView(editor).setPositiveButton(android.R.string.ok) { _, _ ->
            if (available()) action(editor.text.toString())
        }.setNegativeButton(android.R.string.cancel, null))
    }
    private fun confirm(title: Int, message: CharSequence, action: () -> Unit) = show(AlertDialog.Builder(this)
        .setTitle(title).setMessage(message).setPositiveButton(android.R.string.ok) { _, _ -> if (available()) action() }
        .setNegativeButton(android.R.string.cancel, null))

    private fun edit(record: StickerRecord, action: (org.futo.inputmethod.latin.uix.collections.CollectionStore) -> Unit) = runChange({
        StickerLibrary.edit(this, record, ::authorized, action)
    })
    private fun packs(action: (org.futo.inputmethod.latin.uix.collections.CollectionStore) -> Unit) = runChange({
        check(authorized()); action(LocalCollections.get(this))
    })
    private fun render() {
        val data = catalog ?: return
        if (group != null && data.library.collections.none { it.id == group }) { group = null; filter = StickerFilter.ALL }
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; isSaveEnabled = false }
        content = root; setContentView(ScrollView(this).apply { isSaveEnabled = false; addView(root) })
        button(root, R.string.futox_backup_title) { CollectionBackupActivity.launch(this) }
        button(root, R.string.settings_search_menu_title) { textDialog(R.string.settings_search_menu_title, search, 120) { search = it; render() } }
        button(root, R.string.futox_seq_all) { filter = StickerFilter.ALL; group = null; render() }
        button(root, R.string.futox_seq_favorites) { filter = StickerFilter.FAVORITES; group = null; render() }
        button(root, R.string.action_emoji_category_most_recently_used) { filter = StickerFilter.RECENT; group = null; render() }
        if (filter == StickerFilter.RECENT) button(root, R.string.action_emoji_clear_recent_emojis_clear) { packs { it.clearStickerRecents() } }
        button(root, R.string.futox_seq_collections) {
            choices(R.string.futox_seq_collections, listOf<Pair<CharSequence, () -> Unit>>(getString(R.string.futox_seq_new) to {
                textDialog(R.string.futox_seq_label, "", 80) { name -> packs { it.create(name) } }
            }) + data.library.collections.map { pack -> pack.name to { group = pack.id; filter = StickerFilter.COLLECTION; render() } })
        }
        data.library.collections.firstOrNull { it.id == group }?.let { pack -> button(root, "${getString(R.string.futox_seq_manage)}: ${pack.name}") { packMenu(pack) } }
        button(root, R.string.futox_sticker_sort) {
            choices(R.string.futox_sticker_sort, StickerSort.entries.map { value -> getString(value.label()) to { sort = value; render() } })
        }
        val rows = data.query(filter, group, search, sort)
        if (rows.isEmpty()) root.addView(TextView(this).apply { setText(R.string.action_emoji_search_no_results_found) })
        rows.forEach { record ->
            val info = data.details(record.id)
            val name = info.label.ifBlank { "${record.media.format.name} · ${record.media.width} × ${record.media.height}" }
            button(root, (if (info.favorite) "★ " else "") + name) { recordMenu(record) }
        }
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
    private fun recordMenu(record: StickerRecord) {
        val data = catalog ?: return
        val info = data.details(record.id)
        val entry = CollectionEntry(CollectionKind.STICKER, record.id)
        val pack = data.library.collections.firstOrNull { it.id == group && entry in it.entries }
        val options = mutableListOf<Pair<CharSequence, () -> Unit>>()
        options.add(getString(R.string.futox_sticker_tags) to {
            textDialog(R.string.futox_sticker_tags, info.tags.joinToString(", "), 672) { value ->
                edit(record) { it.tagSticker(record.id, value.split(',').map(String::trim).filter(String::isNotEmpty)) }
            }
        })
        options.add(getString(R.string.futox_seq_label) to { textDialog(R.string.futox_seq_label, info.label, 120) { label -> edit(record) { it.labelSticker(record.id, label) } } })
        options.add((if (info.favorite) "✓ " else "") + getString(R.string.futox_seq_favorites) to { edit(record) { it.favoriteSticker(record.id, !info.favorite) } })
        options.add(getString(R.string.futox_seq_collections) to { membership(record, null) })
        if (pack != null) {
            val index = pack.entries.indexOf(entry)
            options.add(getString(R.string.futox_seq_move) to { membership(record, pack.id) })
            options.add(getString(R.string.language_settings_resource_remove_button) to { edit(record) { it.assignSticker(record.id, pack.id, null) } })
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
            context.startActivity(Intent(context, StickerManagerActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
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
