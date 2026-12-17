package org.futo.inputmethod.latin.uix.stickers

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import org.futo.inputmethod.latin.R
import org.futo.inputmethod.latin.uix.collections.PrivateDocumentIO
import org.futo.inputmethod.latin.uix.collections.PrivateDocumentRequests
import org.futo.inputmethod.latin.uix.collections.LocalCollections
import org.futo.inputmethod.latin.uix.collections.SequenceLockObserver
import org.futo.inputmethod.latin.uix.collections.ui.CollectionConfirmation
import org.futo.inputmethod.latin.uix.collections.ui.PrivateCollectionActivity
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicBoolean

/** Only user-selected document URIs; no exported entry point, broad grants or automatic backup. */
class CollectionBackupActivity : PrivateCollectionActivity() {
    private val worker = Executors.newSingleThreadExecutor()
    private val revoked = AtomicBoolean(false)
    private var activeWork: Future<*>? = null
    private var lockObserver: SequenceLockObserver? = null
    private data class Prompt(val message: String, val confirmLabel: Int, val accept: () -> Unit)
    private var prompt by mutableStateOf<Prompt?>(null)
    private val documentIO = PrivateDocumentIO()
    private val documents = PrivateDocumentRequests<Int>()
    @org.futo.inputmethod.latin.uix.DebugOnly
    internal fun debugPendingDocumentCode(): Int? = documents.pendingCode()

    @org.futo.inputmethod.latin.uix.DebugOnly
    internal fun debugDeliverDocumentResult(code: Int, result: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        onActivityResult(code, result, data)
    }

    private var pending by mutableIntStateOf(0)
    private var phase by mutableStateOf<BackupPhase?>(null)
    private var transfer by mutableStateOf<BackupTransfer?>(null)
    private var overview by mutableStateOf<BackupSummary?>(null)
    private var review by mutableStateOf<BackupReview?>(null)
    private var result by mutableStateOf<Int?>(null)
    private var staging: BackupStaging? = null // accessed only on the worker
    private var snapshot: CollectionBackup.Snapshot? = null // accessed only on the worker
    private var reviewedInventory: BackupInventory? = null // accessed only on the worker
    private val busy get() = phase != null

    private fun authorized() = !revoked.get() && LocalCollections.unlocked(this) && !Thread.currentThread().isInterrupted
    private fun available() = authorized() && !isFinishing && !isDestroyed
    private fun guard() { check(authorized() && !Thread.currentThread().isInterrupted) }
    private fun idle() = available() && !busy && pending == 0 && prompt == null && review == null
    private fun clearUi() { documents.revoke(); prompt = null; review = null; overview = null; result = null; transfer = null; phase = null; pending = 0 }
    override fun onPrivateConfigurationInvalidated() = revoke()

    private fun revoke() {
        if (!revoked.compareAndSet(false, true)) return
        documentIO.revoke(); activeWork?.cancel(true); activeWork = null
        clearUi(); revokeCollectionContent(); finish()
    }
    private fun cleanup() {
        snapshot = null; reviewedInventory = null
        try { staging?.close() } finally { staging = null }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        if (!available() || savedInstanceState != null || !consumePrivateLaunch()) { revoke(); return }
        try { lockObserver = SequenceLockObserver(this) { revoke() } }
        catch (_: RuntimeException) { revoke(); return }
        title = getString(R.string.futox_backup_title)
        showContent()
        refresh()
    }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); revoke() }
    override fun onResume() { super.onResume(); if (!available()) revoke() else if (idle()) refresh() }
    override fun onDestroy() {
        revoked.set(true); documentIO.revoke(); activeWork?.cancel(true); activeWork = null
        clearUi(); lockObserver?.close()
        // Queued cleanup cannot race an in-flight read or publication.
        worker.execute { runCatching { cleanup() } }
        worker.shutdown()
        super.onDestroy()
    }

    private fun navigateBack() {
        if (!available()) { revoke(); return }
        if (busy || pending != 0) return
        prompt?.let { resolvePrompt(it, false); return }
        review?.let { resolveReview(it, false); return }
        revoke()
    }

    private fun showContent() {
        if (!available()) return
        setCollectionContent {
            BackHandler { navigateBack() }
            CollectionBackupScreen(overview, review, phase, transfer, pending != 0, result,
                !busy && pending == 0 && prompt == null && review == null,
                ::navigateBack, ::refresh, ::confirmExport, { choose(IMPORT) }, ::confirmCleanup, ::resolveReview,
                { if (idle()) StickerManagerActivity.launch(this) })
            prompt?.let { current ->
                CollectionConfirmation(stringResource(R.string.futox_backup_title), current.message, stringResource(current.confirmLabel),
                    onConfirm = { resolvePrompt(current, true) }, onCancel = { resolvePrompt(current, false) })
            }
        }
    }

    private fun resolvePrompt(expected: Prompt, accept: Boolean) {
        if (!available() || prompt !== expected) return
        prompt = null // Consume before dispatch; repeated confirmation cannot replay the operation.
        if (accept) expected.accept()
    }

    private fun refresh() {
        if (!idle()) return
        work(BackupPhase.OVERVIEW, { inventory().summary }) { overview = it }
    }

    private fun inventory(): BackupInventory = StickerLibrary.locked(this) { repo, store ->
        synchronized(store) { guard(); BackupInventory(store.library(), repo.list()) }
    }

    private fun confirmExport() {
        if (!idle()) return
        prompt = Prompt(getString(R.string.futox_backup_warning), R.string.futox_seq_export) { choose(EXPORT) }
    }

    private fun confirmCleanup() {
        if (!idle()) return
        prompt = Prompt(getString(R.string.futox_backup_cleanup_confirm), R.string.futox_backup_cleanup) {
            work(BackupPhase.CLEANING, {
                StickerLibrary.locked(this) { repo, store ->
                    guard(); store.withAuthorization(::authorized) { it.cleanDanglingEntries(repo.list().map { record -> record.id }.toSet()) }
                }
                // Opening and closing performs the same confined orphan cleanup as transfers.
                BackupStaging.open(cacheDir).use { guard() }
            }) { completed(R.string.futox_backup_done) }
        }
    }

    @Suppress("DEPRECATION")
    private fun choose(kind: Int) {
        if (!idle()) return
        result = null
        try {
            pending = documents.begin(kind)
            val action = if (kind == IMPORT) Intent.ACTION_OPEN_DOCUMENT else Intent.ACTION_CREATE_DOCUMENT
            val request = Intent(action).addCategory(Intent.CATEGORY_OPENABLE).setType("application/octet-stream")
            if (kind == EXPORT) request.putExtra(Intent.EXTRA_TITLE, "futox-collections.fxb")
            startActivityForResult(request, pending)
        } catch (_: Exception) { documents.take(pending); pending = 0; result = R.string.settings_unknown_error_title }
    }
    @Deprecated("Framework document result; transient grants only")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != pending) return
        val kind = documents.take(requestCode) ?: return
        pending = 0
        if (!available()) { revoke(); return }
        if (resultCode != RESULT_OK) return
        val uri = data?.data
        if (uri == null || uri.scheme != "content" || uri.authority.isNullOrBlank()) {
            result = R.string.settings_unknown_error_title; return
        }
        if (kind == EXPORT) work(BackupPhase.STAGING_EXPORT, { export(uri) }) { completed(R.string.futox_backup_export_done) }
        else work(BackupPhase.VERIFYING, { read(uri) }) { counts -> preview(counts) }
    }

    private fun <T> work(operation: BackupPhase, action: () -> T, done: (T) -> Unit) {
        if (!available() || busy) return
        phase = operation; transfer = null
        if (operation != BackupPhase.OVERVIEW) result = null
        activeWork = worker.submit {
            val outcome = runCatching { guard(); action() }
            if (outcome.isFailure) runCatching { cleanup() }
            runOnUiThread {
                if (!available()) { revoke(); return@runOnUiThread }
                activeWork = null; phase = null; transfer = null
                outcome.fold(done, {
                    // A provider can leave a partial external document; never claim rollback or delete it.
                    if (operation in setOf(BackupPhase.OVERVIEW, BackupPhase.RESTORING, BackupPhase.CLEANING)) overview = null
                    // A failed refresh must not erase the result of a completed transfer.
                    if (operation != BackupPhase.OVERVIEW || result == null) result = when (operation) {
                        BackupPhase.STAGING_EXPORT -> R.string.futox_backup_export_uncertain
                        BackupPhase.RESTORING -> R.string.futox_backup_restore_uncertain
                        else -> R.string.futox_backup_failed
                    }
                })
            }
        }
    }

    private fun completed(message: Int) { result = message; refresh() }

    private fun publishProgress(written: Long, total: Long) {
        runOnUiThread {
            if (available() && phase in setOf(BackupPhase.STAGING_EXPORT, BackupPhase.WRITING_EXPORT)) {
                phase = BackupPhase.WRITING_EXPORT; transfer = BackupTransfer(written, total)
            }
        }
    }

    private fun export(uri: Uri) {
        BackupStaging.open(cacheDir).use { stage ->
            val archive = File(stage.directory, "archive.fxb")
            FileOutputStream(archive).use { raw ->
                val output = raw.buffered()
                StickerLibrary.locked(this) { repo, store ->
                    CollectionBackup.write(output, store.library(), repo.list(), ::authorized) { record, consume -> repo.read(record, ::authorized, consume) }
                }
                output.flush(); raw.fd.sync()
            }
            guard()
            val total = archive.length(); require(total > 0)
            var written = 0L; var reported = 0L
            publishProgress(0, total)
            // Never hold repository locks across an external document provider write.
            documentIO.write(contentResolver, uri, ::authorized) { output ->
                archive.inputStream().use { input ->
                    val buffer = ByteArray(32 * 1024)
                    while (true) {
                        guard(); val count = input.read(buffer); if (count < 0) break
                        require(count > 0); guard(); output.write(buffer, 0, count)
                        written += count
                        if (written - reported >= 512 * 1024 || written == total) {
                            publishProgress(written, total); reported = written
                        }
                    }
                }
                guard(); check(written == total); output.flush()
            }
            guard()
        }
    }
    private fun read(uri: Uri): BackupReview {
        cleanup()
        val stage = BackupStaging.open(cacheDir).also { staging = it }
        guard()
        val verified = documentIO.read(contentResolver, uri, ::authorized) { input ->
            CollectionBackup.read(input.buffered(), stage.directory, ::authorized)
        }
        // Preview is based on the verified private snapshot, never a second provider read.
        val local = StickerLibrary.locked(this) { repo, store ->
            synchronized(store) {
                guard(); CollectionBackup.preflight(verified, repo, store, ::authorized)
                BackupInventory(store.library(), repo.list())
            }
        }
        snapshot = verified; reviewedInventory = local
        return local.review(BackupInventory(verified.library, verified.media.map { it.record }))
    }
    private fun preview(counts: BackupReview) { review = counts }

    private fun resolveReview(expected: BackupReview, accept: Boolean) {
        if (!available() || busy || review !== expected) return
        review = null // Consume before dispatch. Cancel always releases the staged archive.
        if (!accept) { work(BackupPhase.DISCARDING, { cleanup() }) {}; return }
        work(BackupPhase.RESTORING, {
            try {
                val verified = requireNotNull(snapshot)
                StickerLibrary.locked(this) { repo, store ->
                    synchronized(store) {
                        guard(); check(requireNotNull(reviewedInventory).matches(BackupInventory(store.library(), repo.list())))
                        CollectionBackup.restore(verified, repo, store, ::authorized)
                    }
                }
            } finally { cleanup() }
        }) { completed(R.string.futox_backup_done) }
    }
    companion object {
        private const val IMPORT = 4301
        private const val EXPORT = 4302
        fun launch(context: Context) {
            check(LocalCollections.unlocked(context))
            PrivateCollectionActivity.launchPrivate(context, Intent(context, CollectionBackupActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }
}
