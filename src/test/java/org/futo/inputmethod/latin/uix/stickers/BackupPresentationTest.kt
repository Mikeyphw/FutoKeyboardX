package org.futo.inputmethod.latin.uix.stickers

import org.junit.Test

class BackupPresentationTest {
    @Test fun emptyInventory() = BackupPresentationChecks().emptyInventory()
    @Test fun missingReferencesAndUniqueMedia() = BackupPresentationChecks().missingReferencesAndUniqueMedia()
    @Test fun reviewDeduplicatesExisting() = BackupPresentationChecks().reviewDeduplicatesExisting()
    @Test fun staleReviewDetection() = BackupPresentationChecks().staleReviewDetection()
    @Test fun capacityAndTransfer() = BackupPresentationChecks().capacityAndTransfer()
}
