package org.futo.inputmethod.latin.uix.actions

import org.futo.inputmethod.latin.R
import org.futo.inputmethod.latin.uix.stickers.NativeEditorStatus
import org.futo.inputmethod.latin.uix.stickers.NativeMediaStatus
import org.futo.inputmethod.latin.uix.stickers.StickerDeliveryPolicy.Compatibility
import org.futo.inputmethod.latin.uix.stickers.StickerDeliveryResult

internal fun NativeEditorStatus.label(): Int = when (this) {
    NativeEditorStatus.NOT_INSTAGRAM -> R.string.futox_ig_status_not_instagram
    NativeEditorStatus.API_UNSUPPORTED -> R.string.futox_ig_status_api
    NativeEditorStatus.NOT_ADVERTISED -> R.string.futox_ig_status_not_advertised
    NativeEditorStatus.INVALID_SESSION -> R.string.futox_ig_status_invalid_session
    NativeEditorStatus.BUILD_NOT_VERIFIED -> R.string.futox_ig_status_build
    NativeEditorStatus.SEARCH_ACTIVE -> R.string.futox_sticker_panel_finish_search
    NativeEditorStatus.STALE_SESSION -> R.string.futox_ig_status_stale
    NativeEditorStatus.READY -> R.string.futox_ig_status_ready
}

internal fun NativeMediaStatus.label(): Int = when (this) {
    NativeMediaStatus.ANIMATED -> R.string.futox_ig_status_media_animated
    NativeMediaStatus.FORMAT -> R.string.futox_ig_status_media_format
    NativeMediaStatus.SIZE -> R.string.futox_ig_status_media_size
    NativeMediaStatus.DIMENSIONS -> R.string.futox_ig_status_media_dimensions
    NativeMediaStatus.READY -> R.string.futox_ig_status_media_ready
}

internal fun standardCompatibilityLabel(status: Compatibility?): Int = when (status) {
    null, Compatibility.NO_EDITOR -> R.string.futox_ig_status_standard_editor
    Compatibility.API_UNSUPPORTED -> R.string.futox_ig_status_standard_api
    Compatibility.FORMAT_UNSUPPORTED -> R.string.futox_ig_status_standard_format
    Compatibility.PROFILE_UNSUPPORTED -> R.string.futox_ig_status_standard_profile
    Compatibility.EXACT_MIME_REQUIRED -> R.string.futox_ig_status_standard_exact
    Compatibility.MIME_UNSUPPORTED -> R.string.futox_ig_status_standard_mime
    Compatibility.SUPPORTED -> R.string.futox_sticker_panel_standard_ready
}

internal fun deliveryFeedback(result: StickerDeliveryResult, native: Boolean): Int = when (result) {
    StickerDeliveryResult.ACCEPTED_BY_EDITOR -> if (native) R.string.futox_ig_status_result_native_accepted else R.string.futox_sticker_editor_accepted
    StickerDeliveryResult.REJECTED_BY_EDITOR -> R.string.futox_ig_status_result_rejected
    StickerDeliveryResult.UNSUPPORTED -> R.string.futox_ig_status_result_unsupported
    StickerDeliveryResult.STALE_TARGET -> R.string.futox_ig_status_stale
    StickerDeliveryResult.LOCKED -> R.string.action_clipboard_manager_error_device_locked_title
    StickerDeliveryResult.INVALID_CONTENT -> R.string.futox_ig_status_result_invalid
    StickerDeliveryResult.ERROR -> R.string.futox_ig_status_result_error
}
