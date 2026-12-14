package org.futo.inputmethod.latin.uix.stickers

import android.app.KeyguardManager
import android.content.ClipDescription
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Looper
import android.os.UserManager
import android.text.InputType
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputContentInfo
import java.util.UUID

/** Short-lived editor identity. Capture when the user starts choosing a sticker. */
class StickerTarget internal constructor(internal val editor: EditorInfo, internal val connection: InputConnection, private val epoch: Long) {
    val packageName: String = editor.packageName.orEmpty()
    internal val nativeToken: String? = try { editor.extras?.getString(StickerDeliveryPolicy.NATIVE_TOKEN) } catch (_: RuntimeException) { null }
    val nativeStickerAvailable: Boolean = StickerDeliveryPolicy.nativeAvailable(packageName, Build.VERSION.SDK_INT,
        if (Build.VERSION.SDK_INT >= 25) editor.contentMimeTypes?.toList().orEmpty() else emptyList(), nativeToken)
    val recordRecent: Boolean = if (Build.VERSION.SDK_INT >= 26)
        editor.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING == 0 else false
    internal val capability = StickerEditorCapability(packageName, Build.VERSION.SDK_INT,
        if (Build.VERSION.SDK_INT >= 25) editor.contentMimeTypes?.toList().orEmpty() else emptyList())
    fun compatibility(mime: String, animated: Boolean) = capability.compatibility(mime, animated)
    fun accepts(mime: String, animated: Boolean): Boolean = capability.accepts(mime, animated)
    fun matches(latest: StickerTarget): Boolean = epoch == latest.epoch && editor === latest.editor &&
        connection === latest.connection && packageName == latest.packageName
    private var consumed = false
    internal fun consume(): Boolean {
        if (consumed) return false
        consumed = true
        return true
    }
}

/** Sends only user-selected, app-owned content through the public Android IME interface. */
object StickerDelivery {
    private fun unlocked(context: Context): Boolean {
        val users = context.getSystemService(UserManager::class.java) ?: return false
        val keyguard = context.getSystemService(KeyguardManager::class.java) ?: return false
        return users.isUserUnlocked && !keyguard.isDeviceLocked && !keyguard.isKeyguardLocked
    }

    fun capture(editor: EditorInfo?, connection: InputConnection?, epoch: Long): StickerTarget? {
        if (Looper.myLooper() != Looper.getMainLooper() || editor?.packageName.isNullOrBlank() || connection == null) return null
        val candidate = requireNotNull(editor)
        if ((candidate.inputType and InputType.TYPE_MASK_CLASS) != InputType.TYPE_CLASS_TEXT) return null
        if ((candidate.inputType and InputType.TYPE_MASK_VARIATION) in setOf(InputType.TYPE_TEXT_VARIATION_PASSWORD,
                InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD, InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD)) return null
        return StickerTarget(candidate, connection, epoch)
    }

    fun send(context: Context, target: StickerTarget, current: () -> StickerTarget?, uri: Uri,
             animated: Boolean): StickerDeliveryResult = sendSelected(context, target, current, uri, animated, false)

    /** Only call for an explicit native-sticker selection in the current picker/editor.
     * Native admission is separate from ordinary image acceptance. No fallback on refusal.
     */
    fun sendNative(context: Context, target: StickerTarget, current: () -> StickerTarget?, uri: Uri,
                   animated: Boolean): StickerDeliveryResult = sendSelected(context, target, current, uri, animated, true)

    private fun sendSelected(context: Context, target: StickerTarget, current: () -> StickerTarget?, uri: Uri,
                             animated: Boolean, native: Boolean): StickerDeliveryResult {
        if (Looper.myLooper() != Looper.getMainLooper()) return StickerDeliveryResult.ERROR
        if (!target.consume()) return StickerDeliveryResult.STALE_TARGET
        if (!unlocked(context)) return StickerDeliveryResult.LOCKED
        if (Build.VERSION.SDK_INT < 25 || (native && animated)) return StickerDeliveryResult.UNSUPPORTED
        fun currentTarget(): Boolean {
            val latest = current() ?: return false
            return target.matches(latest) &&
                (!native || (target.nativeStickerAvailable && latest.nativeStickerAvailable && latest.nativeToken == target.nativeToken))
        }
        if (native && !target.nativeStickerAvailable) return StickerDeliveryResult.UNSUPPORTED
        if (!currentTarget()) return StickerDeliveryResult.STALE_TARGET
        if (uri.scheme != "content" || uri.authority.isNullOrBlank() || uri.fragment != null || uri.query != null ||
            (!native && uri.authority != "${context.packageName}.futox.stickers")) {
            return StickerDeliveryResult.INVALID_CONTENT
        }
        return try {
            val provider = context.packageManager.resolveContentProvider(uri.authority!!, 0)
            if (provider == null || provider.packageName != context.packageName || provider.exported || !provider.grantUriPermissions) {
                return StickerDeliveryResult.INVALID_CONTENT
            }
            val mime = context.contentResolver.getType(uri) ?: return StickerDeliveryResult.INVALID_CONTENT
            val advertised = target.editor.contentMimeTypes?.toList().orEmpty()
            // Do not trust the caller's animation flag: the lease binds the actual verified original.
            if (!native) {
                val prepared = StickerShareProvider.preparedMedia(context, uri, target.packageName)
                    ?: return StickerDeliveryResult.INVALID_CONTENT
                if (prepared.format.mime != mime || prepared.animated != animated) return StickerDeliveryResult.INVALID_CONTENT
            }
            val accepted = if (native) StickerDeliveryPolicy.acceptsNative(target.packageName, Build.VERSION.SDK_INT,
                advertised, target.nativeToken, mime, animated) else target.accepts(mime, animated) && StickerDeliveryPolicy.accepts(target.packageName,
                Build.VERSION.SDK_INT, advertised, mime, animated)
            if (!accepted) return StickerDeliveryResult.UNSUPPORTED
            if (!unlocked(context)) return StickerDeliveryResult.LOCKED
            val latest = current() ?: return StickerDeliveryResult.STALE_TARGET
            if (!target.matches(latest) || (native && (!latest.nativeStickerAvailable || latest.nativeToken != target.nativeToken)))
                return StickerDeliveryResult.STALE_TARGET
            if (!native && !latest.accepts(mime, animated)) return StickerDeliveryResult.UNSUPPORTED
            // Framework-scoped grant: no broad manual permission or automatic retry/native fallback.
            val description = if (native) ClipDescription(StickerDeliveryPolicy.NATIVE_LABEL, arrayOf(StickerDeliveryPolicy.NATIVE_MIME))
                else ClipDescription("", arrayOf(mime))
            val options = if (native) Bundle().apply {
                putString(StickerDeliveryPolicy.NATIVE_TOKEN, target.nativeToken)
                putString(StickerDeliveryPolicy.NATIVE_REQUEST, UUID.randomUUID().toString())
            } else null
            val info = InputContentInfo(uri, description, null)
            if (target.connection.commitContent(info, InputConnection.INPUT_CONTENT_GRANT_READ_URI_PERMISSION, options)) {
                StickerDeliveryResult.ACCEPTED_BY_EDITOR
            } else StickerDeliveryResult.REJECTED_BY_EDITOR
        } catch (_: RuntimeException) {
            // Don't log URIs, editor contents, or recipient identifiers.
            StickerDeliveryResult.ERROR
        }
    }
}
