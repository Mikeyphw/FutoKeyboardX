package org.futo.inputmethod.latin.uix.stickers

class InstagramRouteChecks {
    private val policy = StickerDeliveryPolicy
    private val token = "00000000-0000-4000-8000-000000000001"
    private val advert = listOf(policy.NATIVE_MIME)
    private fun cap(packageName: String = policy.INSTAGRAM_PACKAGE, api: Int = 33,
                    advertised: List<String> = advert, session: String? = token, verified: Boolean = true) =
        StickerEditorCapability(packageName, api, advertised, session, verified)
    private fun record(format: StickerFormat = StickerFormat.PNG, size: Long = 100, width: Int = 32,
                       height: Int = 32, frames: Int = 1) =
        StickerRecord("a".repeat(64), size, StickerMediaInfo(format, width, height, frames))

    fun editorReasons() {
        check(cap(packageName = "other").nativeEditorStatus() == NativeEditorStatus.NOT_INSTAGRAM)
        check(cap(api = 32).nativeEditorStatus() == NativeEditorStatus.API_UNSUPPORTED)
        check(cap(advertised = listOf("image/*", "*/*")).nativeEditorStatus() == NativeEditorStatus.NOT_ADVERTISED)
        check(cap(session = null).nativeEditorStatus() == NativeEditorStatus.INVALID_SESSION)
        check(cap(session = "invalid").nativeEditorStatus() == NativeEditorStatus.INVALID_SESSION)
        check(cap(verified = false).nativeEditorStatus() == NativeEditorStatus.BUILD_NOT_VERIFIED)
        check(cap().nativeEditorStatus() == NativeEditorStatus.READY)
    }
    fun diagnosticMatchesActualGate() {
        for (pkg in listOf("other", policy.INSTAGRAM_PACKAGE))
            for (api in listOf(25, 32, 33, 36))
                for (types in listOf(emptyList(), listOf("*/*"), advert))
                    for (session in listOf(null, "invalid", token))
                        for (verified in listOf(false, true)) {
                            val c = cap(pkg, api, types, session, verified)
                            check((c.nativeEditorStatus() == NativeEditorStatus.READY) == c.nativeAvailable)
                        }
    }
    fun liveSessionReview() {
        for (status in NativeEditorStatus.entries) {
            if (status == NativeEditorStatus.NOT_INSTAGRAM) continue
            check(reviewNativeEditor(status, true, true, true) == NativeEditorStatus.SEARCH_ACTIVE)
            check(reviewNativeEditor(status, false, false, true) == NativeEditorStatus.STALE_SESSION)
        }
        check(reviewNativeEditor(NativeEditorStatus.READY, false, true, false) == NativeEditorStatus.STALE_SESSION)
        check(reviewNativeEditor(NativeEditorStatus.READY, false, true, true) == NativeEditorStatus.READY)
        check(reviewNativeEditor(NativeEditorStatus.NOT_ADVERTISED, false, true, false) == NativeEditorStatus.NOT_ADVERTISED)
        check(reviewNativeEditor(NativeEditorStatus.NOT_INSTAGRAM, true, false, false) == NativeEditorStatus.NOT_INSTAGRAM)
    }
    fun mediaReasonsAndBoundaries() {
        check(nativeMediaStatus(record(StickerFormat.WEBP, frames = 2)) == NativeMediaStatus.ANIMATED)
        check(nativeMediaStatus(record(StickerFormat.JPEG)) == NativeMediaStatus.FORMAT)
        check(nativeMediaStatus(record(StickerFormat.GIF)) == NativeMediaStatus.FORMAT)
        check(nativeMediaStatus(record(size = policy.NATIVE_MAX_BYTES + 1)) == NativeMediaStatus.SIZE)
        check(nativeMediaStatus(record(width = 2049)) == NativeMediaStatus.DIMENSIONS)
        check(nativeMediaStatus(record(height = 2049)) == NativeMediaStatus.DIMENSIONS)
        check(nativeMediaStatus(record(size = policy.NATIVE_MAX_BYTES, width = 2048, height = 2048)) == NativeMediaStatus.READY)
    }
    fun mediaMatchesActualGate() {
        for (format in StickerFormat.entries)
            for (size in listOf(100L, policy.NATIVE_MAX_BYTES, policy.NATIVE_MAX_BYTES + 1))
                for (edge in listOf(32, 2048, 2049))
                    for (frames in listOf(1, 2)) {
                        val original = record(format, size, edge, 32, frames)
                        val diagnostic = nativeMediaStatus(original) == NativeMediaStatus.READY
                        check(diagnostic == policy.nativeMediaWithinLimits(original))
                        check(diagnostic == cap().acceptsNative(original))
                        check(!cap(verified = false).acceptsNative(original))
                    }
    }
    fun independentStandardRoute() {
        val standard = cap(advertised = listOf("image/*"), session = null, verified = false)
        check(standard.accepts("image/png", false))
        check(!standard.acceptsNative(record()))
        val native = cap()
        check(native.acceptsNative(record()))
        check(!native.accepts("image/png", false))
        check(!native.acceptsNative(record(StickerFormat.WEBP, frames = 2)))
        check(!native.accepts("image/webp", true))
    }
}
