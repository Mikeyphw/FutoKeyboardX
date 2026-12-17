"""Verify actual connected-test reports, never infer execution from Gradle exit status."""
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

CLASS = 'org.futo.inputmethod.latin.uix.collections.CollectionReturnNavigationTest'
EXPECTED = {'collectionLocalizedResourceFormatting', 'privateSearchRtlDirectionAndQueryIntegrity', 'stickerManagerAnimationLifecycle', 'stickerImeAnimationLifecycle', 'sharedStickerPreviewCacheAcrossSurfaces', 'sharedStickerPreviewCacheIntegrityAndRevocation', 'collectionEditorSelectionAndDisabledSave', 'privateSearchAppliedSelectionPalette', 'collectionFilterSelectionSemantics', 'sequenceEditorReturnAfterReorderAndDeletion', 'stickerDetailsReturnAndIndependentActions',
            'sequenceImePrivateSearchAndRecipientContinuity', 'stickerImePrivateSearchAndPreviewReturn',
            'privateSearchReleaseRejectsStaleConnections', 'privateSearchConfigurationAndScreenOff', 'privateSearchHardwareKeysAndNavigation',
            'privateSearchLargeFontConfiguration', 'stickerImeAutomaticAccessibilityFocusReturn',
            'sequenceManagerHardwareNavigationAfterReturn', 'sequenceManagerAutomaticAccessibilityFocusReturn',
            'stickerManagerAutomaticAccessibilityFocusReturn', 'stickerDocumentPickerRejectsObsoleteResult', 'sequenceDraftSurvivesLiveRotation', 'sequenceDocumentPickerCancellationAndStaleResults', 'backupDocumentPickerCancellationAndStaleResults', 'sequenceImeRemountRetainsFilterAndQuery', 'stickerImeRemountRetainsFilterAndPreview', 'privateDocumentProviderTransfersAndRevocation', 'privateActivityRecreationDiscardsDraft', 'sequenceCreateEntryPoints'}


def verify(directory):
    seen = set()
    for path in sorted(directory.rglob('*.xml')):
        for case in ET.parse(path).iter('testcase'):
            name = case.get('name')
            if case.get('classname') != CLASS or name not in EXPECTED or name in seen:
                raise ValueError(f'Unexpected or duplicate instrumentation test: {case.attrib}')
            if any(case.find(tag) is not None for tag in ('failure', 'error', 'skipped')):
                raise ValueError(f'Instrumentation test did not pass: {name}')
            seen.add(name)
    if seen != EXPECTED:
        raise ValueError(f'Missing instrumentation tests: {sorted(EXPECTED - seen)}')
    return seen


if __name__ == '__main__':
    print('Executed collection instrumentation:', ', '.join(sorted(verify(Path(sys.argv[1])))))
