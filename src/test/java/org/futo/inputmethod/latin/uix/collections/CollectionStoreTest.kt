package org.futo.inputmethod.latin.uix.collections

import org.junit.Test

class CollectionStoreTest {
    @Test fun revokedMetadataWriteAndNestedScopeIsolation() = CollectionStoreChecks().revokedMetadataWriteAndNestedScopeIsolation()
    @Test fun revokedBackupAndBatchCannotPublish() = CollectionStoreChecks().revokedBackupAndBatchCannotPublish()
    @Test fun createRenameReorderPersist() = CollectionStoreChecks().createRenameReorderPersist()
    @Test fun membershipAndMove() = CollectionStoreChecks().membershipAndMove()
    @Test fun duplicateNamesAndMovesAreAtomic() = CollectionStoreChecks().duplicateNamesAndMovesAreAtomic()
    @Test fun failedWriteAndCorruptionPreserveRecord() = CollectionStoreChecks().failedWriteAndCorruptionPreserveRecord()
    @Test fun invalidIdsNamesAndIndices() = CollectionStoreChecks().invalidIdsNamesAndIndices()
    @Test fun concurrentWritesPreserveMembership() = CollectionStoreChecks().concurrentWritesPreserveMembership()
    @Test fun invalidAndUnsupportedBytesAreNotRewritten() = CollectionStoreChecks().invalidAndUnsupportedBytesAreNotRewritten()
    @Test fun explicitNativeStickerCapabilityPolicy() = CollectionStoreChecks().explicitNativeStickerCapabilityPolicy()
    @Test fun animatedEditorCompatibility() = CollectionStoreChecks().animatedEditorCompatibility()
    @Test fun standardStickerCapabilityPolicy() = CollectionStoreChecks().standardStickerCapabilityPolicy()
}
