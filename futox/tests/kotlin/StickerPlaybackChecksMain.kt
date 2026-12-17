package org.futo.inputmethod.latin.uix.stickers

fun main() {
    listOf(StickerPlaybackChecks::successorAndOwnerIsolation, StickerPlaybackChecks::revocationCallbackCannotConsumeSuccessor,
        StickerPlaybackChecks::decoderCancellationAndStaleReturn, StickerPlaybackChecks::cancellationDuringNativeDecodeRetainsLane).forEach {
        it(StickerPlaybackChecks()); println("PASS ${it.name}")
    }
}
