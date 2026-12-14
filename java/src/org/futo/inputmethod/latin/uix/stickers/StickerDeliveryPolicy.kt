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
    private val nativeTypes = setOf("image/png", "image/webp")
    private val tokenPattern = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
    private val staticTypes = setOf("image/png", "image/webp", "image/jpeg")
    private val animationTypes = setOf("image/gif", "image/webp")

    enum class Profile { STANDARD, INSTAGRAM_STANDARD_ONLY }

    fun profile(packageName: String): Profile = when (packageName) {
        "com.instagram.android" -> Profile.INSTAGRAM_STANDARD_ONLY
        else -> Profile.STANDARD
    }

    fun nativeAvailable(packageName: String, api: Int, advertised: List<String>, token: String?): Boolean =
        packageName == "com.instagram.android" && api >= 33 && advertised.contains(NATIVE_MIME) &&
            token != null && tokenPattern.matches(token)

    fun acceptsNative(packageName: String, api: Int, advertised: List<String>, token: String?, mime: String,
                      animated: Boolean): Boolean =
        !animated && mime in nativeTypes && nativeAvailable(packageName, api, advertised, token)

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
internal class StickerEditorCapability(val packageName: String, private val api: Int, advertised: List<String>) {
    private val mimeTypes = advertised.toList()
    fun compatibility(mime: String, animated: Boolean) =
        StickerDeliveryPolicy.compatibility(packageName, api, mimeTypes, mime, animated)
    fun accepts(mime: String, animated: Boolean) = compatibility(mime, animated) == StickerDeliveryPolicy.Compatibility.SUPPORTED
}
