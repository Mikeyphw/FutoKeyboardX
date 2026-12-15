package org.futo.inputmethod.latin.uix.stickers

fun main() {
    val checks = BackupPresentationChecks()
    val tests = listOf(checks::emptyInventory, checks::missingReferencesAndUniqueMedia,
        checks::reviewDeduplicatesExisting, checks::staleReviewDetection, checks::capacityAndTransfer)
    tests.forEach { it(); println("PASS ${it.name}") }
    println("${tests.size}/${tests.size} backup presentation checks passed")
}
