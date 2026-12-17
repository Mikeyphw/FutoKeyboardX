package org.futo.inputmethod.latin.uix.stickers

import org.junit.Test

class CollectionBackupTest {
    @Test fun roundTripOriginalsAndHistory() = CollectionBackupChecks().roundTripOriginalsAndHistory()
    @Test fun corruptionVersionAndBounds() = CollectionBackupChecks().corruptionVersionAndBounds()
    @Test fun conflictAndCapacityPreflight() = CollectionBackupChecks().conflictAndCapacityPreflight()
    @Test fun metadataFailureRetryAndRevocation() = CollectionBackupChecks().metadataFailureRetryAndRevocation()
    @Test fun cleanupAndStagingOwnership() = CollectionBackupChecks().cleanupAndStagingOwnership()
}
