package org.futo.inputmethod.latin.uix.collections

import androidx.compose.foundation.lazy.LazyListState
import org.futo.inputmethod.latin.uix.collections.ui.CollectionRestoration
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.view.WindowManager
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.futo.inputmethod.latin.R
import org.futo.inputmethod.latin.uix.collections.ui.PrivateCollectionActivity
import org.futo.inputmethod.latin.uix.collections.ui.SequenceManagerScreen
import org.futo.inputmethod.latin.uix.collections.ui.SequencePrompt
import org.futo.inputmethod.latin.uix.collections.ui.SequencePromptContent
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.Executors

/** Explicit, private sequence editor. External shares enter only through the restricted subclass. */
open class SequenceManagerActivity : PrivateCollectionActivity() {
    protected open val incomingShare = false
    private val browseState = LazyListState()
    private val restoration = CollectionRestoration()
    private var selectedCollection: String? by mutableStateOf(null)
    private var filter by mutableStateOf(SequenceFilter.ALL)
    private var query by mutableStateOf("")
    private var library by mutableStateOf(SequenceLibrary())
    private var mounted = false
    @Volatile private var revoked = false
    private var lockObserver: SequenceLockObserver? = null
    private val io = Executors.newSingleThreadExecutor()
    private sealed interface DocumentRequest {
        data class Import(val type: String) : DocumentRequest
        data class Export(val bytes: ByteArray) : DocumentRequest
    }
    private val documentIO = PrivateDocumentIO()
    private val documents = PrivateDocumentRequests<DocumentRequest>()
    @org.futo.inputmethod.latin.uix.DebugOnly
    internal fun debugPendingDocumentCode(): Int? = documents.pendingCode()

    @org.futo.inputmethod.latin.uix.DebugOnly
    internal fun debugDeliverDocumentResult(code: Int, result: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        onActivityResult(code, result, data)
    }

    private var documentPending by mutableStateOf(false)
    private var busy by mutableStateOf(false)
    private var prompt: SequencePrompt? by mutableStateOf(null)

    private val store get() = LocalCollections.get(this)
    private fun authorized() = !revoked && LocalCollections.unlocked(this) && !Thread.currentThread().isInterrupted
    private fun available() = authorized() && !isFinishing && !isDestroyed
    private fun error() {
        if (!available()) { revoke(); return }
        Toast.makeText(this, R.string.settings_unknown_error_title, Toast.LENGTH_LONG).show()
    }
    private fun safely(action: () -> Unit) {
        if (!available()) { revoke(); return }
        if (busy || documents.hasPending()) return
        try { store.withAuthorization(::available) { action() } } catch (failure: Exception) {
            logFailure("action", failure); error()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        if (!available() || savedInstanceState != null || (!incomingShare && !consumePrivateLaunch())) { revoke(); return }
        title = getString(R.string.futox_seq_title)
        try { lockObserver = SequenceLockObserver(this) { revoke() } }
        catch (failure: RuntimeException) { failStartup("observer", failure); return }
        // Prepare the requested screen against one authorized snapshot before attaching
        // any private UI. A failed read/prepare/attach must not leave a blank activity.
        val failure = runSequenceStartup(
            authorized = ::available,
            load = { store.withAuthorization(::available) { it.library() } },
            prepare = { lib ->
                if (incomingShare) {
                    val type = intent.type
                    require(intent.action == Intent.ACTION_SEND && type in listOf(SequenceTransfer.MIME_TEXT, SequenceTransfer.MIME_JSON))
                    // Deliberately do not dereference a stream, ClipData URI or arbitrary external extras.
                    val raw = requireNotNull(intent.getCharSequenceExtra(Intent.EXTRA_TEXT)).toString()
                    updateLibrary(lib)
                    preview(parse(raw, requireNotNull(type)))
                } else {
                    selectedCollection = intent.getStringExtra(EXTRA_COLLECTION)
                        ?.takeIf { id -> lib.collections.any { it.id == id } }
                    updateLibrary(lib)
                    val id = intent.getStringExtra(EXTRA_SEQUENCE)
                    val mode = intent.getStringExtra(EXTRA_MODE)
                    val record = lib.sequences.find { it.id == id }
                    when (mode) {
                        MODE_NEW -> edit(null, lib)
                        MODE_EDIT -> if (record != null) edit(record, lib)
                        MODE_MOVE -> if (record != null) move(record, lib)
                        MODE_MENU -> if (record != null) sequenceMenu(record, lib)
                        else -> Unit
                    }
                    Unit
                }
            },
            attach = ::mountLibrary
        )
        if (failure != null) failStartup(failure.stage.name, failure.cause)
        else {
            // Activity-owned fallback for system Back while an editor is mounted.
            // Do not depend on a transient composition's callback registration.
            onBackPressedDispatcher.addCallback(this, object : androidx.activity.OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    if (!available()) { revoke(); return }
                    val current = prompt
                    if (current != null) cancelPrompt(current) else revoke()
                }
            })
        }
    }

    private fun logFailure(stage: String, failure: Exception) {
        // No exception message, stack trace, Intent, URI, query or record is logged.
        val origin = failure.stackTrace.firstOrNull()
        Log.e("FutoXSequenceStartup", "stage=$stage type=${failure.javaClass.name} " +
            "origin=${origin?.className}.${origin?.methodName}:${origin?.lineNumber}")
    }

    private fun failStartup(stage: String, failure: Exception) {
        logFailure(stage, failure)
        try { if (available()) error() } finally { revoke() }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        revoke()
    }

    override fun onPrivateConfigurationInvalidated() = revoke()

    private fun revoke() {
        if (revoked) return
        revoked = true
        documentIO.revoke(); io.shutdownNow()
        prompt = null
        documents.revoke(); documentPending = false
        clearPrivateState()
        revokeCollectionContent()
        finish()
    }
    override fun onDestroy() {
        revoked = true
        lockObserver?.close(); lockObserver = null
        prompt = null
        documents.revoke(); documentPending = false
        clearPrivateState()
        documentIO.revoke(); io.shutdownNow()
        super.onDestroy()
    }
    override fun onResume() {
        super.onResume()
        if (!available()) revoke()
        else if (!mounted) revoke()
        else if (!busy && !documents.hasPending() && prompt == null) safely { showLibrary() }
    }

    /** Consume non-form actions before dispatch. Only definite validation failures retain a form.
     * Never retry an uncertain write or retain a form because the post-write refresh failed. */
    private fun resolvePrompt(expected: SequencePrompt, action: () -> Unit, retainOnFailure: Boolean) {
        if (prompt !== expected) return
        if (!available()) { revoke(); return }
        if (busy || documentPending) return
        if (!retainOnFailure) prompt = null
        try {
            store.withAuthorization(::available) { action() }
        } catch (failure: Exception) {
            if (prompt === expected && !(retainOnFailure && failure is IllegalArgumentException)) prompt = null
            error()
            if (retainOnFailure && prompt == null) safely { showLibrary() }
            return
        }
        if (prompt === expected) prompt = null
        if (retainOnFailure) safely { showLibrary() }
    }

    private fun managerAction(action: () -> Unit) {
        if (prompt != null) return
        safely(action)
    }

    private fun cancelPrompt(expected: SequencePrompt) {
        if (prompt === expected) {
            // Refresh before exposing the browse composition so its return ticket
            // cannot be consumed against a stale roster.
            safely { updateLibrary(store.library()) }
            prompt = null
        }
    }

    private fun choose(title: CharSequence, options: List<Pair<CharSequence, () -> Unit>>) {
        if (options.isEmpty()) return
        prompt = SequencePrompt.Choice(title.toString(), options.map { it.first.toString() to it.second })
    }
    private fun confirm(title: CharSequence, message: CharSequence, accept: () -> Unit) {
        prompt = SequencePrompt.Confirmation(title.toString(), message.toString(), accept)
    }

    private fun clearPrivateState() {
        restoration.clear()
        prompt = null
        library = SequenceLibrary()
        selectedCollection = null
        filter = SequenceFilter.ALL
        query = ""
        mounted = false
    }

    /** New/imported records must not disappear behind an old search or favorites/recents filter. */
    private fun revealNewRecords() {
        restoration.clear()
        query = ""
        filter = if (selectedCollection == null) SequenceFilter.ALL else SequenceFilter.COLLECTION
    }

    private fun showLibrary() {
        if (!available()) { revoke(); return }
        updateLibrary(store.library())
        mountLibrary()
    }

    private fun updateLibrary(lib: SequenceLibrary) {
        if (selectedCollection != null && lib.collections.none { it.id == selectedCollection }) { restoration.clear(); selectedCollection = null }
        if (selectedCollection != null) filter = SequenceFilter.COLLECTION
        else if (filter == SequenceFilter.COLLECTION) filter = SequenceFilter.ALL
        library = lib
    }

    private fun mountLibrary() {
        if (mounted) return
        check(available())
        setCollectionContent {
            val current = prompt
            if (current !is SequencePrompt.Editor) SequenceManagerScreen(
                library = library, filter = filter, collection = selectedCollection, query = query,
                busy = busy || documentPending, allowBackup = !incomingShare, browseState = browseState, restoration = restoration,
                restoreEnabled = current == null && !busy && !documentPending, authorized = ::available,
                onBack = { revoke() },
                onQuery = { value -> managerAction { if (value.length <= 512) { restoration.clear(); query = value } } },
                onFilter = { next, group -> managerAction {
                    require(next != SequenceFilter.COLLECTION || library.collections.any { it.id == group })
                    restoration.clear(); selectedCollection = if (next == SequenceFilter.COLLECTION) group else null
                    filter = next
                } },
                onNew = { managerAction { restoration.clear(); edit(null) } },
                onCollections = { managerAction { restoration.clear(); collectionMenu() } },
                onImport = { managerAction { restoration.clear(); importMenu() } },
                onExport = { records -> managerAction {
                    restoration.clear()
                    // Recheck the complete visible selection before opening the export menu.
                    require(records == store.library().query(filter, selectedCollection, query))
                    exportMenu(records)
                } },
                onBackup = { managerAction {
                    restoration.clear()
                    require(!incomingShare)
                    org.futo.inputmethod.latin.uix.stickers.CollectionBackupActivity.launch(this)
                } },
                onEdit = { record -> managerAction { require(record in store.library().sequences); restoration.request(record.id); edit(record) } },
                onFavorite = { record -> managerAction { restoration.clear(); store.favoriteSequence(record, !record.favorite); showLibrary() } },
                onMenu = { record -> managerAction { require(record in store.library().sequences); restoration.request(record.id); sequenceMenu(record) } }
            )
            if (current != null) key(current) {
                SequencePromptContent(current, { cancelPrompt(current) }) { action, retain ->
                    resolvePrompt(current, action, retain)
                }
            }
        }
        mounted = true
    }
    private fun display(record: SequenceRecord): String = buildString {
        if (record.favorite) append("★ ")
        if (record.label.isNotEmpty()) append(record.label).append('\n')
        append(shortPreview(record.text))
    }
    private fun collectionMenu() {
        val lib = store.library()
        val options = mutableListOf<Pair<CharSequence, () -> Unit>>()
        options.add(getString(R.string.futox_seq_new) to { collectionName(null) })
        lib.collections.forEach { group -> options.add(group.name to { manageCollection(group) }) }
        choose(getString(R.string.futox_seq_collections), options)
    }
    private fun collectionName(group: KeyboardCollection?) {
        prompt = SequencePrompt.Name(group?.name.orEmpty()) { name ->
            require(validCollectionEditorName(name))
            if (group == null) selectedCollection = store.create(name) else {
                require(store.snapshot().any { it == group }); store.rename(group.id, name)
            }
        }
    }
    private fun manageCollection(group: KeyboardCollection) {
        val groups = store.snapshot(); val index = groups.indexOf(group); require(index >= 0)
        val opts = mutableListOf<Pair<CharSequence, () -> Unit>>()
        opts.add(getString(R.string.user_dict_settings_context_menu_edit_title) to { collectionName(group) })
        if (index > 0) opts.add(getString(R.string.morekey_settings_move_kind_up) to { store.reorder(group.id, index - 1); showLibrary() })
        if (index + 1 < groups.size) opts.add(getString(R.string.morekey_settings_move_kind_down) to { store.reorder(group.id, index + 1); showLibrary() })
        opts.add(getString(R.string.user_dict_settings_context_menu_delete_title) to {
            confirm(getString(R.string.user_dict_settings_context_menu_delete_title), group.name) {
                require(store.snapshot().any { it == group }); store.delete(group.id); showLibrary()
            }
        })
        choose(group.name, opts)
    }
    private fun edit(record: SequenceRecord?, lib: SequenceLibrary = store.library()) {
        require(record == null || record in lib.sequences)
        val initial = selectedCollection?.takeIf { id -> lib.collections.any { it.id == id } }
        prompt = SequencePrompt.Editor(record, lib.collections, initial) { draft, destination ->
            // Save only exact validated editor values; never use the preview or normalize the sequence.
            if (record == null) {
                require(destination == null || store.snapshot().any { it.id == destination })
                store.createSequence(draft.label, draft.text, destination)
                selectedCollection = destination
                revealNewRecords()
            } else store.editSequence(record, draft.label, draft.text)
        }
    }
    private fun sequenceMenu(record: SequenceRecord, lib: SequenceLibrary = store.library()) {
        require(record in lib.sequences)
        val index = lib.sequences.indexOf(record)
        val opts = mutableListOf<Pair<CharSequence, () -> Unit>>()
        opts.add(getString(R.string.user_dict_settings_context_menu_edit_title) to { edit(record) })
        opts.add(getString(R.string.futox_seq_duplicate) to { store.duplicateSequence(record); showLibrary() })
        opts.add((if (record.favorite) "★ − " else "☆ + ") + getString(R.string.futox_seq_favorites) to { store.favoriteSequence(record, !record.favorite); showLibrary() })
        opts.add(getString(R.string.futox_seq_move) to { move(record) })
        if (index > 0) opts.add(getString(R.string.morekey_settings_move_kind_up) to { store.reorderSequence(record, index - 1); showLibrary() })
        if (index + 1 < lib.sequences.size) opts.add(getString(R.string.morekey_settings_move_kind_down) to { store.reorderSequence(record, index + 1); showLibrary() })
        lib.collections.find { it.id == selectedCollection && record.entry in it.entries }?.let { g ->
            val position = g.entries.indexOf(record.entry)
            if (position > 0) opts.add("${g.name}: ${getString(R.string.morekey_settings_move_kind_up)}" to { store.reorderEntry(g.id, record.entry, position - 1); showLibrary() })
            if (position + 1 < g.entries.size) opts.add("${g.name}: ${getString(R.string.morekey_settings_move_kind_down)}" to { store.reorderEntry(g.id, record.entry, position + 1); showLibrary() })
        }
        opts.add(getString(R.string.futox_seq_export) to { exportMenu(listOf(record)) })
        opts.add(getString(R.string.futox_seq_share) to { shareMenu(record) })
        opts.add(getString(R.string.user_dict_settings_context_menu_delete_title) to {
            confirm(getString(R.string.user_dict_settings_context_menu_delete_title), display(record)) { store.deleteSequence(record); showLibrary() }
        })
        choose(display(record), opts)
    }
    private fun move(record: SequenceRecord, lib: SequenceLibrary = store.library()) {
        require(record in lib.sequences)
        val source = selectedCollection?.takeIf { id -> lib.collections.any { it.id == id && record.entry in it.entries } }
        val destinations = lib.collections.filter { record.entry !in it.entries }
        val opts = mutableListOf<Pair<CharSequence, () -> Unit>>()
        if (source != null) opts.add(getString(R.string.language_settings_resource_remove_button) to { store.assignSequence(record, source, null); showLibrary() })
        destinations.forEach { group -> opts.add(group.name to { store.assignSequence(record, source, group.id); showLibrary() }) }
        opts.add(getString(R.string.futox_seq_new) to {
            // Creation and assignment occur in one atomic replacement, not two writes.
            prompt = SequencePrompt.Name("") { name ->
                require(validCollectionEditorName(name))
                selectedCollection = store.createCollectionForSequence(record, source, name)
            }
        })
        choose(getString(R.string.futox_seq_move), opts)
    }
    private fun parse(raw: String, type: String) = if (type == SequenceTransfer.MIME_JSON) SequenceTransfer.importJson(raw) else SequenceTransfer.text(raw)
    private fun preview(drafts: List<SequenceDraft>) {
        require(drafts.isNotEmpty())
        val destination = selectedCollection
        prompt = SequencePrompt.ImportPreview(drafts.toList()) {
            require(destination == null || store.snapshot().any { it.id == destination })
            store.importSequences(drafts, destination)
            selectedCollection = destination
            revealNewRecords(); showLibrary()
        }
    }
    private fun importMenu() {
        choose(getString(R.string.resource_importer_import_button), listOf(
            "TXT · ${getString(R.string.language_settings_import_resource_from_file)}" to { selectImport(SequenceTransfer.MIME_TEXT) },
            "JSON · ${getString(R.string.language_settings_import_resource_from_file)}" to { selectImport(SequenceTransfer.MIME_JSON) },
            "TXT · ${getString(R.string.action_paste_title)}" to { importClipboard(SequenceTransfer.MIME_TEXT) },
            "JSON · ${getString(R.string.action_paste_title)}" to { importClipboard(SequenceTransfer.MIME_JSON) }
        ))
    }
    private fun importClipboard(type: String) {
        val clip = requireNotNull(getSystemService(ClipboardManager::class.java)?.primaryClip)
        require(clip.itemCount == 1)
        // Never coerce URIs or intents into data; only explicit text is accepted.
        val raw = requireNotNull(clip.getItemAt(0).text).toString()
        preview(parse(raw, type))
    }
    private fun exportMenu(records: List<SequenceRecord>) {
        require(records.isNotEmpty())
        val opts = mutableListOf<Pair<CharSequence, () -> Unit>>()
        opts.add("JSON" to { require(records.all { it in store.library().sequences }); selectExport(SequenceTransfer.MIME_JSON, SequenceTransfer.exportJson(records.map { it.draft })) })
        if (records.size == 1) opts.add("TXT" to { require(records.single() in store.library().sequences); selectExport(SequenceTransfer.MIME_TEXT, records.single().text) })
        choose(getString(R.string.futox_seq_export), opts)
    }
    private fun shareMenu(record: SequenceRecord) {
        fun share(type: String, raw: String) {
            require(record in store.library().sequences && raw.toByteArray(Charsets.UTF_8).size <= 128 * 1024)
            check(available())
            startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType(type).putExtra(Intent.EXTRA_TEXT, raw), getString(R.string.futox_seq_share)))
        }
        choose(getString(R.string.futox_seq_share), listOf(
            "TXT" to { share(SequenceTransfer.MIME_TEXT, record.text) },
            "JSON" to { share(SequenceTransfer.MIME_JSON, SequenceTransfer.exportJson(listOf(record.draft))) },
            getString(R.string.action_copy_title) to {
                require(record in store.library().sequences)
                check(available())
                requireNotNull(getSystemService(ClipboardManager::class.java)).setPrimaryClip(ClipData.newPlainText(getString(R.string.futox_seq_title), record.text))
            }
        ))
    }
    @Suppress("DEPRECATION")
    private fun selectImport(type: String) {
        check(available())
        require(!busy && !documents.hasPending())
        val code = documents.begin(DocumentRequest.Import(type))
        documentPending = true
        try { startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(type), code) }
        catch (failure: RuntimeException) { documents.take(code); documentPending = false; throw failure }
    }
    @Suppress("DEPRECATION")
    private fun selectExport(type: String, raw: String) {
        check(available())
        require(!busy && !documents.hasPending())
        val bytes = raw.toByteArray(Charsets.UTF_8); require(bytes.size <= SequenceTransfer.MAX_BYTES)
        val code = documents.begin(DocumentRequest.Export(bytes))
        documentPending = true
        try { startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(type)
            .putExtra(Intent.EXTRA_TITLE, if (type == SequenceTransfer.MIME_JSON) "emoji-sequences.json" else "emoji-sequence.txt"), code) }
        catch (failure: RuntimeException) { documents.take(code); documentPending = false; throw failure }
    }
    @Deprecated("Framework activity-result callback; no persistent URI permissions are retained")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val request = documents.take(requestCode) ?: return
        documentPending = false
        if (!available()) { revoke(); return }
        if (resultCode != RESULT_OK) return
        safely {
            val uri = requireNotNull(data?.data); require(uri.scheme == "content" && !uri.authority.isNullOrBlank())
            when (request) {
                is DocumentRequest.Import -> documentWork({ parse(readDocument(uri), request.type) }) { preview(it) }
                is DocumentRequest.Export -> documentWork({ writeDocument(uri, request.bytes) }) { showLibrary() }
            }
        }
    }
    private fun <T> documentWork(work: () -> T, done: (T) -> Unit) {
        require(!busy); busy = true
        io.execute {
            val result = runCatching {
                check(authorized()); work().also { check(authorized()) }
            }
            runOnUiThread {
                busy = false
                if (!available()) { revoke(); return@runOnUiThread }
                result.fold({ safely { done(it) } }, { error() })
            }
        }
    }
    private fun readDocument(uri: Uri): String {
        val output = ByteArrayOutputStream()
        documentIO.read(contentResolver, uri, ::authorized) { input ->
            val buffer = ByteArray(8192)
            while (true) {
                check(!revoked && LocalCollections.unlocked(this) && !Thread.currentThread().isInterrupted)
                val n = input.read(buffer); if (n < 0) break
                if (n == 0) throw IOException("Empty document read")
                require(output.size() + n <= SequenceTransfer.MAX_BYTES)
                output.write(buffer, 0, n)
            }
        }
        check(!revoked && LocalCollections.unlocked(this) && !Thread.currentThread().isInterrupted)
        return SequenceTransfer.decodeUtf8(output.toByteArray())
    }
    private fun writeDocument(uri: Uri, bytes: ByteArray) {
        check(!revoked && LocalCollections.unlocked(this) && !Thread.currentThread().isInterrupted)
        // The user selected this destination. Do not retain a URI or write again on a lost result.
        documentIO.write(contentResolver, uri, ::authorized) { stream ->
            for (offset in bytes.indices step 8192) {
                check(!revoked && LocalCollections.unlocked(this) && !Thread.currentThread().isInterrupted)
                stream.write(bytes, offset, minOf(8192, bytes.size - offset))
            }
            check(!revoked && LocalCollections.unlocked(this) && !Thread.currentThread().isInterrupted)
            stream.flush()
        }
        check(authorized())
    }

    companion object {
        const val EXTRA_SEQUENCE = "futox.sequence.id"
        const val EXTRA_COLLECTION = "futox.sequence.collection"
        const val EXTRA_MODE = "futox.sequence.mode"
        const val MODE_NEW = "new"
        const val MODE_EDIT = "edit"
        const val MODE_MOVE = "move"
        const val MODE_MENU = "menu"
        fun launch(context: Context, mode: String? = null, record: SequenceRecord? = null, collection: String? = null) {
            check(LocalCollections.unlocked(context))
            PrivateCollectionActivity.launchPrivate(context, Intent(context, SequenceManagerActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(EXTRA_MODE, mode).putExtra(EXTRA_SEQUENCE, record?.id).putExtra(EXTRA_COLLECTION, collection))
        }
        fun shortPreview(text: String): String {
            if (text.length <= 240) return text
            val end = if (text[239].isHighSurrogate()) 239 else 240
            return text.substring(0, end) + "…"
        }
    }
}

/** Public share target: no privileged actions, edits, sends, URI reads or auto-import. */
class SequenceShareActivity : SequenceManagerActivity() {
    override val incomingShare = true
}
