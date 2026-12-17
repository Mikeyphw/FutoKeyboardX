package org.futo.inputmethod.latin.uix.stickers

fun main() {
    val checks = StickerImportBatchChecks()
    val tests = listOf(checks::mixedOutcomes, checks::stopAfterCurrent, checks::revokedBeforeStart,
        checks::revokedDuringAttempt, checks::invalidBatchRefused, checks::destinationReview)
    tests.forEach { it(); println("PASS ${it.name}") }
    println("${tests.size}/${tests.size} sticker import checks passed")
}
