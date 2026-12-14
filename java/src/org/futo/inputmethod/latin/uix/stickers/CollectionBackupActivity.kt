package org.futo.inputmethod.latin.uix.stickers

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.futo.inputmethod.latin.R
import org.futo.inputmethod.latin.uix.collections.LocalCollections
import org.futo.inputmethod.latin.uix.collections.SequenceLockObserver
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** Only user-selected document URIs; no exported entry point, broad grants or automatic backup. */
class CollectionBackupActivity : Activity() {
    private val worker = Executors.newSingleThreadExecutor()
    private val revoked = AtomicBoolean(false)
    private var lockObserver: SequenceLockObserver? = null
    private var dialog: AlertDialog? = null
    private var pending = 0
    private var busy = false
    private var staging: BackupStaging? = null // accessed only on the worker
    private var snapshot: CollectionBackup.Snapshot? = null // accessed only on the worker
    private var root: LinearLayout? = null

    private fun authorized() = !revoked.get() && LocalCollections.unlocked(this)
    private fun available() = authorized() && !isFinishing && !isDestroyed
    private fun guard() { check(authorized() && !Thread.currentThread().isInterrupted) }
    private fun revoke() {
        revoked.set(true); dialog?.dismiss(); root?.removeAllViews(); finish()
    }
    private fun cleanup() {
        snapshot = null
        try { staging?.close() } finally { staging = null }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        if (!available() || savedInstanceState != null) { revoke(); return }
        try { lockObserver = SequenceLockObserver(this) { revoke() } }
        catch (_: RuntimeException) { revoke(); return }
        title = getString(R.string.futox_backup_title)
        render()
    }
    override fun onResume() { super.onResume(); if (!available()) revoke() }
    override fun onDestroy() {
        revoked.set(true); dialog?.dismiss(); lockObserver?.close(); root = null
        // Do not race deletion against an in-flight read. Revocation stops the next chunk;
        // the queued cleanup releases the session even when the activity no longer exists.
        worker.execute { runCatching { cleanup() } }
        worker.shutdown()
        super.onDestroy()
    }

    private fun render() {
        if (!available()) return
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; isSaveEnabled = false
            val pad = (16 * resources.displayMetrics.density).toInt(); setPadding(pad, pad, pad, pad)
        }
        root = layout
        layout.addView(TextView(this).apply {
            setText(R.string.futox_backup_warning)
            isSaveEnabled = false
            accessibilityLiveRegion = android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE
        })
        fun button(label: Int, action: () -> Unit) {
            layout.addView(Button(this).apply {
                setText(label); isAllCaps = false; isSaveEnabled = false
                minimumHeight = (48 * resources.displayMetrics.density).toInt()
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                isEnabled = !busy && pending == 0
                setOnClickListener { if (available() && !busy && pending == 0) action() }
            })
        }
        button(R.string.futox_seq_export) { choose(EXPORT) }
        button(R.string.resource_importer_import_button) { choose(IMPORT) }
        button(R.string.futox_backup_cleanup) {
            dialog = AlertDialog.Builder(this).setMessage(R.string.futox_backup_cleanup_confirm)
                .setPositiveButton(android.R.string.ok) { _, _ -> work({
                    StickerLibrary.locked(this) { repo, store ->
                        guard(); store.cleanDanglingEntries(repo.list().map { it.id }.toSet())
                    }
                    // Opening and closing performs the same confined orphan cleanup as transfers.
                    BackupStaging.open(cacheDir).use { guard() }
                }) { message(R.string.futox_backup_done) } }
                .setNegativeButton(android.R.string.cancel, null).show()
        }
        if (busy) layout.addView(TextView(this).apply { setText(R.string.futox_backup_working); accessibilityLiveRegion = android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE })
        setContentView(ScrollView(this).apply { isSaveEnabled = false; addView(layout) })
    }

    @Suppress("DEPRECATION")
    private fun choose(kind: Int) {
        try {
            pending = kind; render()
            val action = if (kind == IMPORT) Intent.ACTION_OPEN_DOCUMENT else Intent.ACTION_CREATE_DOCUMENT
            val request = Intent(action).addCategory(Intent.CATEGORY_OPENABLE).setType("application/octet-stream")
            if (kind == EXPORT) request.putExtra(Intent.EXTRA_TITLE, "futox-collections.fxb")
            startActivityForResult(request, kind)
        } catch (_: Exception) { pending = 0; message(R.string.settings_unknown_error_title); render() }
    }
    @Deprecated("Framework document result; transient grants only")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != pending || requestCode !in listOf(IMPORT, EXPORT)) return
        pending = 0
        if (!available()) { revoke(); return }
        if (resultCode != RESULT_OK) { render(); return }
        val uri = data?.data
        if (uri == null || uri.scheme != "content") { message(R.string.settings_unknown_error_title); render(); return }
        if (requestCode == EXPORT) work({ export(uri) }) { message(R.string.futox_backup_done) }
        else work({ read(uri) }) { counts -> preview(counts) }
    }

    private fun <T> work(action: () -> T, done: (T) -> Unit) {
        if (!available() || busy) return
        busy = true; render()
        worker.execute {
            val result = runCatching { guard(); action() }
            if (result.isFailure) runCatching { cleanup() }
            runOnUiThread {
                busy = false
                if (!available()) { revoke(); return@runOnUiThread }
                render()
                result.fold(done, { message(R.string.futox_backup_failed) })
            }
        }
    }
    private fun message(id: Int) { if (available()) Toast.makeText(this, id, Toast.LENGTH_LONG).show() }

    private fun export(uri: Uri) {
        BackupStaging.open(cacheDir).use { stage ->
            val archive = File(stage.directory, "archive.fxb")
            FileOutputStream(archive).use { raw ->
                val output = raw.buffered()
                StickerLibrary.locked(this) { repo, store ->
                    CollectionBackup.write(output, store.library(), repo.list(), ::authorized) { record, consume -> repo.read(record, consume) }
                }
                output.flush(); raw.fd.sync()
            }
            guard()
            // Never hold repository locks across an external document provider write.
            requireNotNull(contentResolver.openOutputStream(uri, "wt")).use { output ->
                archive.inputStream().use { input ->
                    val buffer = ByteArray(32 * 1024)
                    while (true) {
                        guard(); val count = input.read(buffer); if (count < 0) break
                        require(count > 0); guard(); output.write(buffer, 0, count)
                    }
                }
                guard(); output.flush()
            }
            guard()
        }
    }
    private fun read(uri: Uri): String {
        cleanup()
        val stage = BackupStaging.open(cacheDir).also { staging = it }
        val verified = requireNotNull(contentResolver.openInputStream(uri)).use { input ->
            CollectionBackup.read(input.buffered(), stage.directory, ::authorized)
        }
        // Preview is based on the verified private snapshot, never a second provider read.
        StickerLibrary.locked(this) { repo, store ->
            guard(); CollectionBackup.preflight(verified, repo, store, ::authorized)
        }
        snapshot = verified
        return getString(R.string.futox_backup_counts, verified.library.collections.size, verified.library.sequences.size,
            verified.media.size, verified.media.sumOf { it.record.size })
    }
    private fun preview(counts: String) {
        // Discard staging if the user cancels or dismisses the dialog.
        val preview = AlertDialog.Builder(this).setTitle(R.string.futox_backup_title)
            .setMessage(counts + "\n\n" + getString(R.string.futox_backup_restore_confirm))
            .setPositiveButton(android.R.string.ok) { _, _ -> work({
                try {
                    val verified = requireNotNull(snapshot)
                    StickerLibrary.locked(this) { repo, store -> CollectionBackup.restore(verified, repo, store, ::authorized) }
                } finally { cleanup() }
            }) { message(R.string.futox_backup_done) } }
            .setNegativeButton(android.R.string.cancel) { _, _ -> work({ cleanup() }) {} }
            .setOnCancelListener { work({ cleanup() }) {} }.create()
        dialog = preview; preview.show()
    }
    companion object {
        private const val IMPORT = 4301
        private const val EXPORT = 4302
        fun launch(context: Context) {
            check(LocalCollections.unlocked(context))
            context.startActivity(Intent(context, CollectionBackupActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }
}
