package org.futo.inputmethod.latin.uix.stickers

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Binder
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SystemClock
import android.provider.OpenableColumns
import org.futo.inputmethod.latin.uix.collections.LocalCollections
import org.futo.inputmethod.latin.uix.collections.SequenceLockObserver
import java.io.FileNotFoundException

/** Non-exported provider: the framework grants one opaque URI to the captured editor.
 * Neither a library ID nor an arbitrary file path is a valid capability. */
class StickerShareProvider : ContentProvider() {
    private var lockObserver: SequenceLockObserver? = null

    override fun onCreate(): Boolean {
        val app = context?.applicationContext ?: return false
        return try {
            lockObserver = SequenceLockObserver(app) {
                leases.clear().forEach { token -> revokeGrant(app, uri(app, token)) }
            }
            ready = true
            true
        } catch (_: RuntimeException) { ready = false; false }
    }

    private fun requireLease(uri: Uri): StickerLease {
        val app = context ?: throw FileNotFoundException("Sticker unavailable")
        if (!LocalCollections.unlocked(app)) {
            leases.clear().forEach { token -> revokeGrant(app, uri(app, token)) }
            throw FileNotFoundException("Sticker unavailable")
        }
        val token = token(app, uri) ?: throw FileNotFoundException("Invalid sticker capability")
        val uid = Binder.getCallingUid()
        val owner = uid == Process.myUid()
        if (!owner && app.checkUriPermission(uri, Binder.getCallingPid(), uid, Intent.FLAG_GRANT_READ_URI_PERMISSION) != PackageManager.PERMISSION_GRANTED)
            throw SecurityException("Sticker read grant required")
        return leases.lookup(token, uid, if (owner) null else callingPackage, owner)
            ?: throw FileNotFoundException("Sticker capability unavailable")
    }

    override fun getType(uri: Uri): String = requireLease(uri).record.media.format.mime

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?,
                       sortOrder: String?): Cursor {
        val record = requireLease(uri).record
        require(selection == null && selectionArgs == null && sortOrder == null)
        val columns = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        require(columns.size in 1..2 && columns.distinct().size == columns.size && columns.all { it == OpenableColumns.DISPLAY_NAME || it == OpenableColumns.SIZE })
        return MatrixCursor(columns).apply {
            addRow(columns.map { if (it == OpenableColumns.SIZE) record.size else "sticker.${record.media.format.name.lowercase(java.util.Locale.ROOT)}" })
        }
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw FileNotFoundException("Read-only sticker capability")
        val lease = requireLease(uri)
        val app = context ?: throw FileNotFoundException("Sticker unavailable")
        var descriptor: ParcelFileDescriptor? = null
        try {
            LocalStickers.get(app).read(lease.record, { runCatching { requireLease(uri) == lease }.getOrDefault(false) }) { file ->
                check(requireLease(uri) == lease)
                descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            }
            check(requireLease(uri) == lease)
            return requireNotNull(descriptor)
        } catch (_: Exception) {
            runCatching { descriptor?.close() }
            throw FileNotFoundException("Sticker unavailable")
        }
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = throw UnsupportedOperationException("Read-only sticker capability")
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException("Read-only sticker capability")
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException("Read-only sticker capability")

    companion object {
        private val leases = StickerLeaseTable(SystemClock::elapsedRealtime)
        @Volatile private var ready = false
        private fun authority(context: Context) = "${context.packageName}.futox.stickers"
        private fun uri(context: Context, token: String): Uri = Uri.Builder().scheme("content").authority(authority(context)).appendPath("send").appendPath(token).build()
        private fun token(context: Context, uri: Uri): String? {
            if (uri.scheme != "content" || uri.authority != authority(context) || uri.query != null || uri.fragment != null) return null
            val value = uri.lastPathSegment ?: return null
            return value.takeIf { StickerLeaseTable.validToken(it) && uri.encodedPath == "/send/$it" }
        }
        private fun revokeGrant(context: Context, uri: Uri) {
            runCatching { context.revokeUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        }

        /** Called off-main only after an explicit Send tap, then editor identity is rechecked on main. */
        internal fun prepare(context: Context, record: StickerRecord, capability: StickerEditorCapability, authorized: () -> Boolean, native: Boolean = false): Uri {
            val app = context.applicationContext
            check(ready && authorized() && LocalCollections.unlocked(app))
            check(if (native) capability.acceptsNative(record) else capability.accepts(record.media.format.mime, record.media.animated))
            val uid = app.packageManager.getPackageUid(capability.packageName, 0)
            var issued: Uri? = null
            try {
                return LocalStickers.get(app).read(record, authorized) {
                    check(authorized() && LocalCollections.unlocked(app))
                    val lease = leases.issue(record, capability, uid, native)
                    val result = uri(app, lease.token)
                    issued = result
                    check(Handler(Looper.getMainLooper()).postDelayed({ revoke(app, result) }, 120_000))
                    check(authorized())
                    result
                }
            } catch (failure: Exception) {
                issued?.let { revoke(app, it) }
                throw failure
            }
        }
        /** Main-thread send admission; atomically claim the existing route-bound lease exactly once. */
        internal fun preparedMedia(context: Context, uri: Uri, recipient: String, nativeEditorToken: String? = null): StickerMediaInfo? {
            val app = context.applicationContext
            if (!ready || !LocalCollections.unlocked(app)) return null
            val value = token(app, uri) ?: return null
            return try {
                val uid = app.packageManager.getPackageUid(recipient, 0)
                leases.claim(value, uid, recipient, nativeEditorToken)?.record?.media
            } catch (_: PackageManager.NameNotFoundException) { null }
        }
        fun revoke(context: Context, uri: Uri) {
            val value = token(context, uri) ?: return
            leases.revoke(value); revokeGrant(context.applicationContext, uri)
        }
    }
}
