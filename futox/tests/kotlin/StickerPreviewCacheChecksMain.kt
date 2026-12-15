package org.futo.inputmethod.latin.uix.stickers

fun main() {
    listOf(StickerPreviewCacheChecks::entryAndByteBudgets, StickerPreviewCacheChecks::lruAndPreviewSizeIdentity,
        StickerPreviewCacheChecks::deletionAndRevocationTickets, StickerPreviewCacheChecks::outstandingBoundAndRaces,
        StickerPreviewCacheChecks::originalVerificationAndDeleteFailure, StickerPreviewCacheChecks::realLoaderSharesVerifiedDecode,
        StickerPreviewCacheChecks::realLoaderCancellationAndInvalidation).forEach {
        it(StickerPreviewCacheChecks()); println("PASS ${it.name}")
    }
}
