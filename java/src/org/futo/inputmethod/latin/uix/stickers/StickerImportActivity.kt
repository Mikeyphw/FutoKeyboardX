package org.futo.inputmethod.latin.uix.stickers

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import android.widget.TextView
import android.widget.Toast
import org.futo.inputmethod.latin.R
import org.futo.inputmethod.latin.uix.collections.LocalCollections
import org.futo.inputmethod.latin.uix.collections.SequenceLockObserver
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** A single explicit SAF import. No external intent filter, persisted grant or media permission. */
class StickerImportActivity : Activity() {
    private val io = Executors.newSingleThreadExecutor()
    private val revoked = AtomicBoolean(false)
    private var awaitingDocument = false
    private var observer: SequenceLockObserver? = null

    private fun authorized() = !revoked.get() && LocalCollections.unlocked(this)
    private fun revoke() { revoked.set(true); finish() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        if (savedInstanceState != null || !authorized()) { revoke(); return }
        title = getString(R.string.futox_sticker_title)
        setContentView(TextView(this).apply { setText(R.string.resource_importer_import_button); isSaveEnabled = false })
        try {
            observer = SequenceLockObserver(this) { revoke() }
            awaitingDocument = true
            chooseDocument()
        } catch (_: Exception) { fail() }
    }

    // The framework Activity result route is already used by the sequence editor.
    @Suppress("DEPRECATION")
    private fun chooseDocument() {
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
            .setType("image/*").putExtra(Intent.EXTRA_MIME_TYPES, StickerFormat.entries.map { it.mime }.toTypedArray()), REQUEST)
    }

    @Deprecated("Framework activity-result callback; no persistent URI permissions are retained")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST || !awaitingDocument) return
        awaitingDocument = false
        if (resultCode != RESULT_OK || !authorized()) { revoke(); return }
        val uri = data?.data
        if (uri?.scheme != "content" || uri.authority.isNullOrBlank()) { fail(); return }
        io.execute {
            val result = runCatching {
                check(authorized())
                val type = contentResolver.getType(uri)
                requireNotNull(contentResolver.openInputStream(uri)).use { input ->
                    LocalStickers.get(this).importSticker(input, type, ::authorized)
                }
            }
            runOnUiThread {
                if (!authorized() || isFinishing || isDestroyed) { revoke(); return@runOnUiThread }
                result.fold(onSuccess = { imported ->
                    Toast.makeText(this, if (imported.duplicate) R.string.futox_seq_duplicate else R.string.language_settings_resource_imported_indicator, Toast.LENGTH_SHORT).show()
                    finish()
                }, onFailure = { fail() })
            }
        }
    }

    private fun fail() {
        if (authorized()) Toast.makeText(this, R.string.settings_unknown_error_title, Toast.LENGTH_LONG).show()
        revoke()
    }
    override fun onResume() { super.onResume(); if (!authorized()) revoke() }
    override fun onDestroy() {
        revoked.set(true)
        observer?.close(); observer = null
        io.shutdownNow()
        super.onDestroy()
    }

    companion object {
        private const val REQUEST = 571
        fun launch(context: Context) {
            check(LocalCollections.unlocked(context))
            context.startActivity(Intent(context, StickerImportActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }
}
