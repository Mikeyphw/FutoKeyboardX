package org.futo.inputmethod.latin.uix.stickers

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.Process
import android.view.WindowManager
import android.widget.TextView
import android.widget.Toast
import org.futo.inputmethod.latin.R
import org.futo.inputmethod.latin.uix.collections.LocalCollections
import org.futo.inputmethod.latin.uix.collections.SequenceLockObserver
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** Explicit SAF selection or a confirmed external share. No persisted grants, media permission or automatic replay. */
open class StickerImportActivity : Activity() {
    protected open val externalShare = false
    private val io = Executors.newSingleThreadExecutor()
    private val revoked = AtomicBoolean(false)
    private var awaitingDocument = false
    private var importing = false
    private var selectedPack: String? = null
    private var observer: SequenceLockObserver? = null
    private var confirmation: AlertDialog? = null

    private fun authorized() = !revoked.get() && LocalCollections.unlocked(this)
    private fun revoke() { revoked.set(true); confirmation?.dismiss(); finish() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        if (savedInstanceState != null || !authorized()) { revoke(); return }
        title = getString(R.string.futox_sticker_title)
        setContentView(TextView(this).apply { setText(R.string.resource_importer_import_button); isSaveEnabled = false })
        try {
            observer = SequenceLockObserver(this) { revoke() }
            if (externalShare) {
                val sources = shareUris(intent)
                // Verify actual transient read grants before asking to import; do not open any stream yet.
                require(intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
                require(sources.all { checkUriPermission(it, Process.myPid(), Process.myUid(), Intent.FLAG_GRANT_READ_URI_PERMISSION) == PackageManager.PERMISSION_GRANTED })
                confirmation = AlertDialog.Builder(this)
                    .setTitle(R.string.resource_importer_import_button)
                    .setMessage("${getString(R.string.futox_sticker_title)}: ${sources.size}")
                    .setPositiveButton(android.R.string.ok) { _, _ -> choosePack(sources) }
                    .setNegativeButton(android.R.string.cancel) { _, _ -> revoke() }
                    .setOnCancelListener { revoke() }.show()
            } else {
                require(intent.action == null)
                selectedPack = intent.getStringExtra(EXTRA_PACK)
                awaitingDocument = true
                chooseDocument()
            }
        } catch (_: Exception) { fail() }
    }

    @Suppress("DEPRECATION")
    private fun chooseDocument() {
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
            .setType("image/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            .putExtra(Intent.EXTRA_MIME_TYPES, StickerFormat.entries.map { it.mime }.toTypedArray()), REQUEST)
    }

    private fun clips(data: Intent): List<Uri> = data.clipData?.let { clip ->
        require(clip.itemCount in 1..MAX_BATCH)
        List(clip.itemCount) { requireNotNull(clip.getItemAt(it).uri) }
    }.orEmpty()

    private fun validate(sources: List<Uri>): List<Uri> {
        require(sources.size in 1..MAX_BATCH && sources.distinct().size == sources.size)
        require(sources.all { uri -> uri.scheme == "content" && !uri.authority.isNullOrBlank() })
        return sources
    }

    @Suppress("DEPRECATION")
    private fun shareUris(data: Intent): List<Uri> {
        require(data.type == "image/*" || StickerFormat.entries.any { it.mime == data.type })
        require(data.data == null)
        val extras = when (data.action) {
            Intent.ACTION_SEND -> listOfNotNull(data.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))
            Intent.ACTION_SEND_MULTIPLE -> data.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty()
            else -> throw IllegalArgumentException("Unsupported share action")
        }
        val clip = clips(data)
        require(extras.isEmpty() || clip.isEmpty() || extras == clip)
        val result = validate(extras.ifEmpty { clip })
        require(data.action != Intent.ACTION_SEND || result.size == 1)
        return result
    }

    @Deprecated("Framework activity-result callback; no persistent URI permissions are retained")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST || !awaitingDocument || externalShare) return
        awaitingDocument = false
        if (resultCode != RESULT_OK || !authorized()) { revoke(); return }
        try {
            val selection = requireNotNull(data)
            val clip = clips(selection)
            val uri = selection.data
            require(clip.isEmpty() || uri == null || (clip.size == 1 && clip.single() == uri))
            choosePack(validate(clip.ifEmpty { listOfNotNull(uri) }))
        } catch (_: Exception) { fail() }
    }

    private fun choosePack(sources: List<Uri>) {
        if (!authorized() || importing) { revoke(); return }
        try {
            val packs = LocalCollections.get(this).snapshot()
            val names = listOf(getString(R.string.futox_seq_all)) + packs.map { it.name }
            var index = packs.indexOfFirst { it.id == selectedPack } + 1
            confirmation = AlertDialog.Builder(this).setTitle(R.string.futox_seq_collections)
                .setSingleChoiceItems(names.toTypedArray(), index) { _, i -> index = i }
                .setPositiveButton(android.R.string.ok) { _, _ -> startImport(sources, packs.getOrNull(index - 1)?.id) }
                .setNegativeButton(android.R.string.cancel) { _, _ -> revoke() }
                .setOnCancelListener { revoke() }.show()
        } catch (_: Exception) { fail() }
    }

    private fun startImport(sources: List<Uri>, collection: String?) {
        if (!authorized() || importing) { revoke(); return }
        importing = true
        io.execute {
            var imported = 0; var duplicates = 0; var unconfirmed = 0
            for (uri in sources) {
                if (!authorized() || Thread.currentThread().isInterrupted) break
                try {
                    if (externalShare) require(checkUriPermission(uri, Process.myPid(), Process.myUid(), Intent.FLAG_GRANT_READ_URI_PERMISSION) == PackageManager.PERMISSION_GRANTED)
                    val type = contentResolver.getType(uri)
                    val result = requireNotNull(contentResolver.openInputStream(uri)).use { input ->
                        StickerLibrary.importSticker(this, input, type, ::authorized, collection)
                    }
                    if (result.duplicate) duplicates++ else imported++
                } catch (_: Exception) { unconfirmed++ }
            }
            runOnUiThread {
                if (!authorized() || isFinishing || isDestroyed) { revoke(); return@runOnUiThread }
                // Count only independently acknowledged imports; post-publication errors are uncertain, never retried.
                val report = listOf(
                    "${getString(R.string.language_settings_resource_imported_indicator)}: $imported",
                    "${getString(R.string.futox_seq_duplicate)}: $duplicates",
                    "${getString(R.string.settings_unknown_error_title)}: $unconfirmed",
                    "${getString(android.R.string.cancel)}: ${sources.size - imported - duplicates - unconfirmed}"
                ).joinToString("\n")
                confirmation = AlertDialog.Builder(this).setTitle(R.string.futox_sticker_title).setMessage(report)
                    .setPositiveButton(android.R.string.ok) { _, _ -> finish() }.setOnCancelListener { finish() }.show()
            }
        }
    }

    private fun fail() {
        if (authorized()) Toast.makeText(this, R.string.settings_unknown_error_title, Toast.LENGTH_LONG).show()
        revoke()
    }
    override fun onResume() { super.onResume(); if (!authorized()) revoke() }
    override fun onDestroy() {
        revoked.set(true); confirmation?.dismiss(); confirmation = null
        observer?.close(); observer = null; io.shutdownNow()
        super.onDestroy()
    }

    companion object {
        private const val REQUEST = 571
        private const val MAX_BATCH = 16
        private const val EXTRA_PACK = "sticker_pack"
        fun launch(context: Context, collection: String? = null) {
            check(LocalCollections.unlocked(context))
            context.startActivity(Intent(context, StickerImportActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra(EXTRA_PACK, collection))
        }
    }
}

/** Only image share intents; confirmation is mandatory even for an explicitly addressed intent. */
class StickerShareActivity : StickerImportActivity() {
    override val externalShare = true
}
