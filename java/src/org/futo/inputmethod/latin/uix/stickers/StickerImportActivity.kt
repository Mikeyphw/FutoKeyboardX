package org.futo.inputmethod.latin.uix.stickers

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.Process
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.futo.inputmethod.latin.R
import org.futo.inputmethod.latin.uix.collections.PrivateDocumentIO
import org.futo.inputmethod.latin.uix.collections.PrivateDocumentRequests
import org.futo.inputmethod.latin.uix.collections.LocalCollections
import org.futo.inputmethod.latin.uix.collections.SequenceLockObserver
import org.futo.inputmethod.latin.uix.collections.ui.PrivateCollectionActivity
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** Explicit SAF selection or a confirmed external share. No persisted grants, media permission or automatic replay. */
open class StickerImportActivity : PrivateCollectionActivity() {
    protected open val externalShare = false
    private val io = Executors.newSingleThreadExecutor()
    private val revoked = AtomicBoolean(false)
    private val documentIO = PrivateDocumentIO()
    private val documents = PrivateDocumentRequests<Unit>()
    @org.futo.inputmethod.latin.uix.DebugOnly
    internal fun debugPendingDocumentCode(): Int? = documents.pendingCode()

    @org.futo.inputmethod.latin.uix.DebugOnly
    internal fun debugDeliverDocumentResult(code: Int, result: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        onActivityResult(code, result, data)
    }

    private val stopAfterCurrent = AtomicBoolean(false)
    private var screen by mutableStateOf<StickerImportScreenState>(StickerImportScreenState.Choose)
    private var sources: List<Uri> = emptyList()
    private var selectedPack: String? = null
    private var observer: SequenceLockObserver? = null

    private fun authorized() = !revoked.get() && LocalCollections.unlocked(this) && !Thread.currentThread().isInterrupted
    private fun available() = authorized() && !isFinishing && !isDestroyed
    private fun clearPrivateState() {
        documents.revoke()
        sources = emptyList(); selectedPack = null; screen = StickerImportScreenState.Choose
    }
    override fun onPrivateConfigurationInvalidated() = revoke()

    private fun revoke() {
        if (revoked.getAndSet(true)) return
        documentIO.revoke(); io.shutdownNow(); clearPrivateState(); revokeCollectionContent(); finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        if (savedInstanceState != null || !available() || (!externalShare && !consumePrivateLaunch())) { revoke(); return }
        title = getString(R.string.futox_sticker_title)
        try {
            observer = SequenceLockObserver(this) { revoke() }
            setCollectionContent {
                val current = screen
                BackHandler { navigateBack() }
                StickerImportScreen(current, externalShare, ::navigateBack, ::chooseDocument,
                    onDestination = { review, id -> selectDestination(review, id) },
                    onConfirm = ::startImport, onStop = ::requestStop, onDone = ::revoke)
            }
            if (externalShare) {
                val incoming = shareUris(intent)
                // Verify actual transient read grants before asking to import; do not open any stream yet.
                require(intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
                require(incoming.all(::hasReadGrant))
                prepareReview(incoming)
            } else {
                require(intent.action == null)
                selectedPack = intent.getStringExtra(EXTRA_PACK)
            }
        } catch (_: Exception) { fail() }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // Never replace or replay a reviewed batch in an existing activity instance.
        revoke()
    }

    private fun navigateBack() {
        if (screen is StickerImportScreenState.Running) requestStop() else revoke()
    }

    @Suppress("DEPRECATION")
    private fun chooseDocument() {
        if (!available() || externalShare || screen !is StickerImportScreenState.Choose) return
        screen = StickerImportScreenState.Picking
        try {
            val code = documents.begin(Unit)
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("image/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                .putExtra(Intent.EXTRA_MIME_TYPES, StickerFormat.entries.map { it.mime }.toTypedArray()), code)
        } catch (_: Exception) { fail() }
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

    private fun hasReadGrant(uri: Uri): Boolean =
        checkUriPermission(uri, Process.myPid(), Process.myUid(), Intent.FLAG_GRANT_READ_URI_PERMISSION) == PackageManager.PERMISSION_GRANTED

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
        if (documents.take(requestCode) == null) return
        if (screen !is StickerImportScreenState.Picking || externalShare) return
        if (!available()) { revoke(); return }
        if (resultCode != RESULT_OK) { screen = StickerImportScreenState.Choose; return }
        try {
            val selection = requireNotNull(data)
            val clip = clips(selection)
            val uri = selection.data
            require(clip.isEmpty() || uri == null || (clip.size == 1 && clip.single() == uri))
            prepareReview(validate(clip.ifEmpty { listOfNotNull(uri) }))
        } catch (_: Exception) { fail() }
    }

    /** Load only private destination metadata. No provider query, MIME read or image decoding before consent. */
    private fun prepareReview(incoming: List<Uri>) {
        check(available())
        check(screen is StickerImportScreenState.Choose || screen is StickerImportScreenState.Picking)
        sources = validate(incoming).toList()
        val count = sources.size
        val requested = selectedPack
        screen = StickerImportScreenState.Loading
        io.execute {
            val result = runCatching {
                check(authorized())
                LocalCollections.get(this).snapshot().map { StickerImportDestination(it.id, it.name) }
            }
            runOnUiThread {
                if (!available()) { revoke(); return@runOnUiThread }
                if (screen !is StickerImportScreenState.Loading) return@runOnUiThread
                result.fold(onSuccess = { packs ->
                    screen = StickerImportScreenState.Review.create(count, packs, requested)
                }, onFailure = { fail() })
            }
        }
    }

    private fun selectDestination(expected: StickerImportScreenState.Review, id: String?) {
        if (!available() || screen !== expected) return
        if (id != null && expected.packs.none { it.id == id }) return
        screen = expected.choose(id)
    }

    private fun startImport(expected: StickerImportScreenState.Review) {
        if (!available() || screen !== expected || expected.mustChoose) return
        val collection = expected.destination
        if (collection != null && expected.packs.none { it.id == collection }) return
        val batch = sources
        if (batch.size != expected.count) { fail(); return }
        // Consume the review and URI list before scheduling work. Stale clicks cannot dispatch again.
        sources = emptyList(); selectedPack = null
        screen = StickerImportScreenState.Running(StickerImportProgress(batch.size))
        io.execute {
            val report = runStickerImportBatch(batch,
                shouldContinue = { authorized() && !stopAfterCurrent.get() },
                importOne = { uri ->
                    check(authorized())
                    if (externalShare) require(hasReadGrant(uri))
                    val type = contentResolver.getType(uri)
                    check(authorized())
                    if (externalShare) require(hasReadGrant(uri))
                    val mayRead = { authorized() && (!externalShare || hasReadGrant(uri)) }
                    // External reads must not hold the repository/store monitor. The source is
                    // copied unchanged into one bounded private staging file, then closed before
                    // the repository validates and atomically publishes it.
                    BackupStaging.openStickerSource(cacheDir).use { stage ->
                        val source = java.io.File(stage.directory, "media-0")
                        documentIO.read(contentResolver, uri, mayRead) { input ->
                            stageStickerSource(input, source, mayRead)
                        }
                        check(mayRead())
                        source.inputStream().use { input ->
                            StickerLibrary.importSticker(this, input, type, mayRead, collection)
                        }.duplicate
                    }
                }, onProgress = { progress ->
                    runOnUiThread {
                        if (!available()) { revoke(); return@runOnUiThread }
                        val running = screen as? StickerImportScreenState.Running ?: return@runOnUiThread
                        screen = running.copy(progress = progress)
                    }
                })
            runOnUiThread {
                if (!available()) { revoke(); return@runOnUiThread }
                if (screen is StickerImportScreenState.Running) screen = StickerImportScreenState.Result(report)
            }
        }
    }

    private fun requestStop() {
        val current = screen as? StickerImportScreenState.Running ?: return
        if (!available()) { revoke(); return }
        stopAfterCurrent.set(true)
        screen = current.copy(stopping = true)
    }

    private fun fail() {
        if (!available()) { revoke(); return }
        documents.revoke()
        sources = emptyList(); selectedPack = null
        screen = StickerImportScreenState.Error
    }
    override fun onResume() { super.onResume(); if (!available()) revoke() }
    override fun onDestroy() {
        revoked.set(true); documentIO.revoke(); io.shutdownNow(); clearPrivateState()
        observer?.close(); observer = null
        super.onDestroy()
    }

    companion object {
        private const val MAX_BATCH = 16
        private const val EXTRA_PACK = "sticker_pack"
        fun launch(context: Context, collection: String? = null) {
            check(LocalCollections.unlocked(context))
            PrivateCollectionActivity.launchPrivate(context, Intent(context, StickerImportActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra(EXTRA_PACK, collection))
        }
    }
}

/** Only image share intents; confirmation is mandatory even for an explicitly addressed intent. */
class StickerShareActivity : StickerImportActivity() {
    override val externalShare = true
}
