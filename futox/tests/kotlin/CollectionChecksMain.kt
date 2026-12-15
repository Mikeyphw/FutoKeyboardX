package org.futo.inputmethod.latin.uix.collections

// Same behavior checks as the hosted JUnit wrappers, without requiring local Gradle.
fun main() {
    val cases = listOf(
        CollectionStoreChecks::revokedMetadataWriteAndNestedScopeIsolation,
        CollectionStoreChecks::revokedBackupAndBatchCannotPublish,
        CollectionStoreChecks::createRenameReorderPersist,
        CollectionStoreChecks::membershipAndMove,
        CollectionStoreChecks::duplicateNamesAndMovesAreAtomic,
        CollectionStoreChecks::failedWriteAndCorruptionPreserveRecord,
        CollectionStoreChecks::invalidIdsNamesAndIndices,
        CollectionStoreChecks::concurrentWritesPreserveMembership,
        CollectionStoreChecks::invalidAndUnsupportedBytesAreNotRewritten,
        CollectionStoreChecks::standardStickerCapabilityPolicy,
        CollectionStoreChecks::animatedEditorCompatibility,
        CollectionStoreChecks::explicitNativeStickerCapabilityPolicy,
    )
    cases.forEach { test ->
        test(CollectionStoreChecks())
        println("PASS ${test.name}")
    }
    println("${cases.size} collection and delivery policy behavior checks passed")
}
