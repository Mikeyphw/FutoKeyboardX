package org.futo.inputmethod.latin.uix.stickers

fun main() {
    val cases = listOf(
        StickerChecks::allFormats,
        StickerChecks::animatedOriginalFidelity,
        StickerChecks::animationPreviewBounds,
        StickerChecks::invalidContainersAndMime,
        StickerChecks::exactBytesAndDedup,
        StickerChecks::decoderAndSyncFailure,
        StickerChecks::boundedCopyAndQuotas,
        StickerChecks::lockedAndRevoked,
        StickerChecks::corruptionAndAtomicDelete,
        StickerChecks::recoverStagingAndRejectSymlink,
        StickerChecks::concurrentDedup,
        StickerChecks::uncertainPublicationIsNotReplayed,
    )
    cases.forEach { it(StickerChecks()); println("PASS ${it.name}") }
    println("${cases.size} sticker behavior checks passed")
}
