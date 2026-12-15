package org.futo.inputmethod.latin.uix.stickers

fun main() {
    listOf(StickerSourceStagingChecks::exactBytesAndIndependentStaging, StickerSourceStagingChecks::lateReadIsNotWritten,
        StickerSourceStagingChecks::oversizedSourceNeverExceedsBound).forEach { it(); println("PASS ${it.name}") }
}
