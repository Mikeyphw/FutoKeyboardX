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

    fun accepts(packageName: String, api: Int, advertised: List<String>, mime: String, animated: Boolean): Boolean {
        if (packageName.isBlank() || api < 25 || animated || mime !in staticTypes) return false
        return when (profile(packageName)) {
            Profile.STANDARD, Profile.INSTAGRAM_STANDARD_ONLY -> advertised.any {
                it == mime || it == "image/*" || it == "*/*"
            }
        }
    }
}
