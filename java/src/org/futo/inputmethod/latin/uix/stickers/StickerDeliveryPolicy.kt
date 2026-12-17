package org.futo.inputmethod.latin.uix.stickers

/** This is an editor capability, not a claim that a recipient received a sticker. */
enum class StickerDeliveryResult {
    ACCEPTED_BY_EDITOR, REJECTED_BY_EDITOR, UNSUPPORTED, STALE_TARGET, LOCKED, INVALID_CONTENT, ERROR
}

/** Standard image delivery and a separately advertised, explicit native route. Never retry or downgrade. */
object StickerDeliveryPolicy {
    const val NATIVE_MIME = "application/vnd.futox.native-sticker"
    const val NATIVE_TOKEN = "org.futo.inputmethod.latin.futox.native_sticker.v1"
    const val NATIVE_REQUEST = "$NATIVE_TOKEN.request"
    const val NATIVE_LABEL = "FutoKeyboardX native sticker v1"
    const val INSTAGRAM_PACKAGE = "com.instagram.android"
    const val INSTAGRAM_VERSION_NAME = "459.0.0.0.54"
    const val INSTAGRAM_VERSION_CODE = 386505943L
    const val INSTAGRAM_APK_SIZE = 258786583L
    const val INSTAGRAM_SIGNER = "3a10c50c18ba937506c2875e9047be74f8fd8b86fae2ff9feaa50a81fcb4c014"
    const val NATIVE_MAX_BYTES = 8L * 1024 * 1024
    const val NATIVE_MAX_EDGE = 2048
    private val nativeTypes = setOf("image/png", "image/webp")
    private val tokenPattern = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
    private val staticTypes = setOf("image/png", "image/webp", "image/jpeg")
    private val animationTypes = setOf("image/gif", "image/webp")

    enum class Profile { STANDARD, INSTAGRAM_STANDARD_ONLY }

    fun profile(packageName: String): Profile = when (packageName) {
        INSTAGRAM_PACKAGE -> Profile.INSTAGRAM_STANDARD_ONLY
        else -> Profile.STANDARD
    }

    fun nativeAvailable(packageName: String, api: Int, advertised: List<String>, token: String?): Boolean =
        packageName == INSTAGRAM_PACKAGE && api >= 33 && advertised.contains(NATIVE_MIME) &&
            token != null && tokenPattern.matches(token)

    fun acceptsNative(packageName: String, api: Int, advertised: List<String>, token: String?, mime: String,
                      animated: Boolean): Boolean =
        !animated && mime in nativeTypes && nativeAvailable(packageName, api, advertised, token)

    /** The keyboard independently checks the installed build metadata. The opt-in HookLab
     * companion additionally verifies the complete APK digest before advertising its token. */
    fun reviewedInstagramBuild(packageName: String, versionCode: Long, versionName: String?,
                               signers: List<String>, split: Boolean, apkSize: Long): Boolean =
        packageName == INSTAGRAM_PACKAGE && versionCode == INSTAGRAM_VERSION_CODE &&
            versionName == INSTAGRAM_VERSION_NAME && signers == listOf(INSTAGRAM_SIGNER) &&
            !split && apkSize == INSTAGRAM_APK_SIZE

    fun nativeMediaWithinLimits(record: StickerRecord): Boolean =
        !record.media.animated && record.media.format.mime in nativeTypes &&
            record.size <= NATIVE_MAX_BYTES && record.media.width <= NATIVE_MAX_EDGE && record.media.height <= NATIVE_MAX_EDGE

    enum class Compatibility {
        SUPPORTED, NO_EDITOR, API_UNSUPPORTED, FORMAT_UNSUPPORTED,
        PROFILE_UNSUPPORTED, EXACT_MIME_REQUIRED, MIME_UNSUPPORTED
    }

    /** Wildcards describe image insertion, not preservation of animation. Unknown editors
     * must advertise the original GIF/WebP MIME explicitly. Instagram animation/native
     * server acceptance is not established and remains outside this standard route. */
    fun compatibility(packageName: String, api: Int, advertised: List<String>, mime: String,
                      animated: Boolean): Compatibility {
        if (packageName.isBlank()) return Compatibility.NO_EDITOR
        if (api < 25) return Compatibility.API_UNSUPPORTED
        if (animated && mime !in animationTypes || !animated && mime !in staticTypes && mime != "image/gif")
            return Compatibility.FORMAT_UNSUPPORTED
        if (profile(packageName) == Profile.INSTAGRAM_STANDARD_ONLY && (animated || mime == "image/gif"))
            return Compatibility.PROFILE_UNSUPPORTED
        if (animated || mime == "image/gif") return if (mime in advertised) Compatibility.SUPPORTED
            else Compatibility.EXACT_MIME_REQUIRED
        return if (advertised.any { it == mime || it == "image/*" || it == "*/*" }) Compatibility.SUPPORTED
            else Compatibility.MIME_UNSUPPORTED
    }

    fun accepts(packageName: String, api: Int, advertised: List<String>, mime: String, animated: Boolean): Boolean =
        compatibility(packageName, api, advertised, mime, animated) == Compatibility.SUPPORTED
}

/** Copy the editor advertisement on the main thread before asynchronous URI preparation. */
internal class StickerEditorCapability(val packageName: String, private val api: Int, advertised: List<String>,
                                       private val nativeToken: String? = null, reviewedInstagram: Boolean = false) {
    private val mimeTypes = advertised.toList()
    val nativeAvailable = reviewedInstagram && StickerDeliveryPolicy.nativeAvailable(packageName, api, mimeTypes, nativeToken)
    val nativeEditorToken: String? get() = nativeToken.takeIf { nativeAvailable }

    /** Presentation only. Does not issue a token, grant access or change the delivery predicate. */
    fun nativeEditorStatus(): NativeEditorStatus = when {
        packageName != StickerDeliveryPolicy.INSTAGRAM_PACKAGE -> NativeEditorStatus.NOT_INSTAGRAM
        api < 33 -> NativeEditorStatus.API_UNSUPPORTED
        StickerDeliveryPolicy.NATIVE_MIME !in mimeTypes -> NativeEditorStatus.NOT_ADVERTISED
        !StickerDeliveryPolicy.nativeAvailable(packageName, api, mimeTypes, nativeToken) -> NativeEditorStatus.INVALID_SESSION
        !nativeAvailable -> NativeEditorStatus.BUILD_NOT_VERIFIED
        else -> NativeEditorStatus.READY
    }
    fun acceptsNative(record: StickerRecord): Boolean = nativeAvailable && StickerDeliveryPolicy.nativeMediaWithinLimits(record)
    fun acceptsNative(mime: String, animated: Boolean): Boolean = nativeAvailable &&
        StickerDeliveryPolicy.acceptsNative(packageName, api, mimeTypes, nativeToken, mime, animated)
    fun compatibility(mime: String, animated: Boolean) =
        StickerDeliveryPolicy.compatibility(packageName, api, mimeTypes, mime, animated)
    fun accepts(mime: String, animated: Boolean) = compatibility(mime, animated) == StickerDeliveryPolicy.Compatibility.SUPPORTED
}
