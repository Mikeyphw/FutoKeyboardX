package org.futo.inputmethod.latin.uix.stickers

import android.app.KeyguardManager
import android.content.ClipDescription
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Looper
import android.os.UserManager
import android.text.InputType
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputContentInfo
import java.io.File
import java.security.MessageDigest
import java.util.UUID

/** Short-lived editor identity. Capture when the user starts choosing a sticker. */
class StickerTarget internal constructor(internal val editor: EditorInfo, internal val connection: InputConnection,
                                         private val epoch: Long, internal val nativeToken: String?, reviewedInstagram: Boolean) {
    val packageName: String = editor.packageName.orEmpty()
    val recordRecent: Boolean = if (Build.VERSION.SDK_INT >= 26)
        editor.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING == 0 else false
    internal val capability = StickerEditorCapability(packageName, Build.VERSION.SDK_INT,
        if (Build.VERSION.SDK_INT >= 25) editor.contentMimeTypes?.toList().orEmpty() else emptyList(), nativeToken, reviewedInstagram)
    val nativeStickerAvailable: Boolean get() = capability.nativeAvailable
    fun compatibility(mime: String, animated: Boolean) = capability.compatibility(mime, animated)
    fun accepts(mime: String, animated: Boolean): Boolean = capability.accepts(mime, animated)
    fun acceptsNative(record: StickerRecord): Boolean = capability.acceptsNative(record)
    fun matchesBase(editor: EditorInfo?, connection: InputConnection?, epoch: Long): Boolean =
        this.epoch == epoch && this.editor === editor && this.connection === connection &&
            packageName == editor?.packageName
    fun matches(latest: StickerTarget): Boolean = matchesBase(latest.editor, latest.connection, latest.epoch)
    fun matchesNative(latest: StickerTarget): Boolean = matches(latest) && nativeStickerAvailable &&
        latest.nativeStickerAvailable && nativeToken == latest.nativeToken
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

    /** A live token is necessary, but only the pinned, single-signer Instagram build is eligible.
     * The independent HookLab receiver verifies its full APK and live DM thread before advertising. */
    private fun reviewedInstagram(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < 33) return false
        return try {
            val info = context.packageManager.getPackageInfo(StickerDeliveryPolicy.INSTAGRAM_PACKAGE,
                PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong()))
            val app = info.applicationInfo ?: return false
            val signing = info.signingInfo ?: return false
            if (signing.hasMultipleSigners()) return false
            val signers = signing.apkContentsSigners ?: return false
            val hashes = signers.map { signature ->
                val bytes = MessageDigest.getInstance("SHA-256").digest(signature.toByteArray())
                val digits = "0123456789abcdef"
                buildString(bytes.size * 2) {
                    for (byte in bytes) { append(digits[(byte.toInt() and 255) ushr 4]); append(digits[byte.toInt() and 15]) }
                }
            }
            StickerDeliveryPolicy.reviewedInstagramBuild(info.packageName, info.longVersionCode, info.versionName,
                hashes, !app.splitSourceDirs.isNullOrEmpty(), File(app.sourceDir).length())
        } catch (_: Exception) { false }
    }

    fun capture(editor: EditorInfo?, connection: InputConnection?, epoch: Long, context: Context? = null): StickerTarget? {
        if (Looper.myLooper() != Looper.getMainLooper() || editor?.packageName.isNullOrBlank() || connection == null) return null
        val candidate = requireNotNull(editor)
        if ((candidate.inputType and InputType.TYPE_MASK_CLASS) != InputType.TYPE_CLASS_TEXT) return null
        if ((candidate.inputType and InputType.TYPE_MASK_VARIATION) in setOf(InputType.TYPE_TEXT_VARIATION_PASSWORD,
                InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD, InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD)) return null
        val token = try { candidate.extras?.getString(StickerDeliveryPolicy.NATIVE_TOKEN) } catch (_: RuntimeException) { null }
        val advertised = if (Build.VERSION.SDK_INT >= 25) candidate.contentMimeTypes?.toList().orEmpty() else emptyList()
        val reviewed = context != null && StickerDeliveryPolicy.nativeAvailable(candidate.packageName.orEmpty(), Build.VERSION.SDK_INT,
            advertised, token) && reviewedInstagram(context)
        return StickerTarget(candidate, connection, epoch, token, reviewed)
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
            return if (native) target.matchesNative(latest) else target.matches(latest)
        }
        if (native && !target.nativeStickerAvailable) return StickerDeliveryResult.UNSUPPORTED
        if (!currentTarget()) return StickerDeliveryResult.STALE_TARGET
        if (uri.scheme != "content" || uri.authority.isNullOrBlank() || uri.fragment != null || uri.query != null ||
            uri.authority != "${context.packageName}.futox.stickers") {
            return StickerDeliveryResult.INVALID_CONTENT
        }
        return try {
            val provider = context.packageManager.resolveContentProvider(uri.authority!!, 0)
            if (provider == null || provider.packageName != context.packageName || provider.exported || !provider.grantUriPermissions) {
                return StickerDeliveryResult.INVALID_CONTENT
            }
            val mime = context.contentResolver.getType(uri) ?: return StickerDeliveryResult.INVALID_CONTENT
            val advertised = target.editor.contentMimeTypes?.toList().orEmpty()
            // Every route requires the exact verified original and one unused, route-bound URI.
            // A standard lease cannot become a native request, nor can a stale native token reuse it.
            val prepared = StickerShareProvider.preparedMedia(context, uri, target.packageName,
                if (native) target.nativeToken else null) ?: return StickerDeliveryResult.INVALID_CONTENT
            if (prepared.format.mime != mime || prepared.animated != animated) return StickerDeliveryResult.INVALID_CONTENT
            val accepted = if (native) target.capability.acceptsNative(mime, animated) &&
                StickerDeliveryPolicy.acceptsNative(target.packageName, Build.VERSION.SDK_INT, advertised, target.nativeToken, mime, animated)
                else target.accepts(mime, animated) && StickerDeliveryPolicy.accepts(target.packageName,
                    Build.VERSION.SDK_INT, advertised, mime, animated)
            if (!accepted) return StickerDeliveryResult.UNSUPPORTED
            if (!unlocked(context)) return StickerDeliveryResult.LOCKED
            val latest = current() ?: return StickerDeliveryResult.STALE_TARGET
            if (if (native) !target.matchesNative(latest) else !target.matches(latest))
                return StickerDeliveryResult.STALE_TARGET
            if (if (native) !latest.capability.acceptsNative(mime, animated) else !latest.accepts(mime, animated)) return StickerDeliveryResult.UNSUPPORTED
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
