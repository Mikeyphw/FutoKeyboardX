package org.futo.inputmethod.latin.uix.collections

import android.content.ContentProvider
import android.content.ContentValues
import android.content.res.AssetFileDescriptor
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Test APK only. The provider serves synthetic fixture bytes, not collection records.
 * Explicit release is available even when a platform cannot interrupt a blocked pipe. */
class LifecycleDocumentFixtureProvider : ContentProvider() {
    private class State {
        val opened = AtomicBoolean(false)
        val cancelled = AtomicBoolean(false)
        val release = CountDownLatch(1)
        @Volatile var peer: ParcelFileDescriptor? = null
    }
    private val states = ConcurrentHashMap<String, State>()
    private fun requireFixtureCaller() {
        val caller = callingPackage
        check(caller in setOf("org.futo.inputmethod.latin", "org.futo.inputmethod.latin.unstable",
            "org.futo.inputmethod.latin.playstore", "org.futo.inputmethod.latin.tests"))
    }
    private fun token(uri: Uri): String = requireNotNull(uri.pathSegments.firstOrNull()).also(::validate)
    private fun validate(token: String) { require(token.matches(Regex("[a-f0-9-]{36}"))) }
    private fun file(token: String): File = File(requireNotNull(context).cacheDir, "futox-lifecycle-$token")
    override fun onCreate() = true
    override fun getType(uri: Uri) = "application/octet-stream"
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = throw UnsupportedOperationException()
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException()
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException()

    override fun openAssetFile(uri: Uri, mode: String, signal: CancellationSignal?): AssetFileDescriptor {
        requireFixtureCaller()
        val key = token(uri)
        val state = states.computeIfAbsent(key) { State() }
        val kind = uri.pathSegments[1]
        val descriptor = when (kind) {
            "open-block" -> {
                signal?.setOnCancelListener { state.cancelled.set(true); state.release.countDown() }
                state.opened.set(true)
                check(state.release.await(15, TimeUnit.SECONDS))
                signal?.throwIfCanceled()
                error("Blocked open was released without cancellation")
            }
            "read-block", "write-block" -> {
                val pipe = ParcelFileDescriptor.createPipe()
                val reader = kind == "read-block"
                state.peer = pipe[if (reader) 1 else 0]
                state.opened.set(true)
                pipe[if (reader) 0 else 1]
            }
            "read" -> {
                file(key).writeBytes(FIXTURE)
                ParcelFileDescriptor.open(file(key), ParcelFileDescriptor.MODE_READ_ONLY)
            }
            "write" -> ParcelFileDescriptor.open(file(key), ParcelFileDescriptor.MODE_CREATE or
                ParcelFileDescriptor.MODE_TRUNCATE or ParcelFileDescriptor.MODE_WRITE_ONLY)
            "readback" -> ParcelFileDescriptor.open(file(key), ParcelFileDescriptor.MODE_READ_ONLY)
            else -> error("Unknown fixture mode")
        }
        state.opened.set(true)
        return AssetFileDescriptor(descriptor, 0, AssetFileDescriptor.UNKNOWN_LENGTH)
    }
    override fun openTypedAssetFile(uri: Uri, mimeTypeFilter: String, opts: Bundle?, signal: CancellationSignal?): AssetFileDescriptor =
        openAssetFile(uri, "r", signal)

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        requireFixtureCaller()
        val key = requireNotNull(arg).also(::validate)
        val state = states.computeIfAbsent(key) { State() }
        if (method == "release" || method == "cleanup") {
            state.release.countDown()
            runCatching { state.peer?.close() }; state.peer = null
        }
        if (method == "cleanup") { states.remove(key); file(key).delete() }
        return Bundle().apply { putBoolean("opened", state.opened.get()); putBoolean("cancelled", state.cancelled.get()) }
    }
    companion object {
        const val AUTHORITY = "org.futo.inputmethod.latin.tests.lifecycle-documents"
        val FIXTURE = "Synthetic document fixture\n".toByteArray(Charsets.UTF_8)
    }
}
