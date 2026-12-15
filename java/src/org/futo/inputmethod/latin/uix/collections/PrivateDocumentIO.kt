package org.futo.inputmethod.latin.uix.collections

import android.content.ContentResolver
import android.net.Uri
import android.os.CancellationSignal
import java.io.InputStream
import java.io.OutputStream

/** Keep transient URI grants and descriptors within the owning activity's live transfer. */
internal class PrivateDocumentIO {
    private val scope = PrivateTransferScope()
    fun revoke() = scope.revoke()

    fun <T> read(resolver: ContentResolver, uri: Uri, authorized: () -> Boolean, work: (InputStream) -> T): T {
        val signal = CancellationSignal()
        return scope.use(signal::cancel, {
            check(authorized())
            val descriptor = requireNotNull(resolver.openAssetFileDescriptor(uri, "r", signal))
            try { descriptor.createInputStream() }
            catch (failure: Throwable) { runCatching { descriptor.close() }; throw failure }
        }) { stream -> check(authorized()); work(stream).also { check(authorized()) } }
    }

    fun <T> write(resolver: ContentResolver, uri: Uri, authorized: () -> Boolean, work: (OutputStream) -> T): T {
        val signal = CancellationSignal()
        return scope.use(signal::cancel, {
            check(authorized())
            val descriptor = requireNotNull(resolver.openAssetFileDescriptor(uri, "wt", signal))
            try { descriptor.createOutputStream() }
            catch (failure: Throwable) { runCatching { descriptor.close() }; throw failure }
        }) { stream -> check(authorized()); work(stream).also { check(authorized()) } }
    }
}
