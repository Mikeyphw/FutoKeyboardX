package org.futo.inputmethod.latin.uix.stickers

/** Read-only diagnostics, deliberately containing no tokens, package signatures or recipient data. */
internal enum class NativeEditorStatus {
    NOT_INSTAGRAM, API_UNSUPPORTED, NOT_ADVERTISED, INVALID_SESSION, BUILD_NOT_VERIFIED,
    SEARCH_ACTIVE, STALE_SESSION, READY
}

internal enum class NativeMediaStatus { ANIMATED, FORMAT, SIZE, DIMENSIONS, READY }

/** A positive captured advertisement is not a current-session or recipient-delivery guarantee. */
internal fun reviewNativeEditor(captured: NativeEditorStatus, searchActive: Boolean,
                                current: Boolean, matchesNative: Boolean): NativeEditorStatus = when {
    captured == NativeEditorStatus.NOT_INSTAGRAM -> captured
    searchActive -> NativeEditorStatus.SEARCH_ACTIVE
    !current -> NativeEditorStatus.STALE_SESSION
    captured == NativeEditorStatus.READY && !matchesNative -> NativeEditorStatus.STALE_SESSION
    else -> captured
}

internal fun nativeMediaStatus(record: StickerRecord): NativeMediaStatus = when {
    record.media.animated -> NativeMediaStatus.ANIMATED
    record.media.format != StickerFormat.PNG && record.media.format != StickerFormat.WEBP -> NativeMediaStatus.FORMAT
    record.size > StickerDeliveryPolicy.NATIVE_MAX_BYTES -> NativeMediaStatus.SIZE
    record.media.width > StickerDeliveryPolicy.NATIVE_MAX_EDGE || record.media.height > StickerDeliveryPolicy.NATIVE_MAX_EDGE -> NativeMediaStatus.DIMENSIONS
    else -> NativeMediaStatus.READY
}
