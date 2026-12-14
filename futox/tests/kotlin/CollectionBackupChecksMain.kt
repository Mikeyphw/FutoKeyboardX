package org.futo.inputmethod.latin.uix.stickers

fun main() {
    val cases = listOf(CollectionBackupChecks::roundTripOriginalsAndHistory, CollectionBackupChecks::corruptionVersionAndBounds,
        CollectionBackupChecks::conflictAndCapacityPreflight, CollectionBackupChecks::metadataFailureRetryAndRevocation,
        CollectionBackupChecks::cleanupAndStagingOwnership)
    cases.forEach { it(CollectionBackupChecks()); println("PASS ${it.name}") }
    println("${cases.size} collection backup behavior checks passed")
}
