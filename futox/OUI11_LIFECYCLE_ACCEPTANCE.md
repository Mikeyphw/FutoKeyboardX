# OUI11G lifecycle acceptance — current implementation increment

## Local execution and source wiring

- `PrivateDocumentRequests` owns a one-shot pending payload and a non-recycled process-local 16-bit request code. An unrelated, duplicate or obsolete callback cannot consume a successor. A revoked registry cannot issue another request. Codes are bounded; exhaustion refuses rather than aliases.
- Sequence import/export, sticker selection, and backup import/export use that registry. Payloads are not saved. Process/activity recreation with saved state and replacement intents revoke rather than replay. The sequence manager disables conflicting actions while a picker is pending.
- Six private activity entrypoints handle orientation, screen layout/size, smallest size, keyboard/navigation, density and font scale within the live instance. Compose private saveable-state registry remains disabled. A configuration callback checks device lock before dispatch. Non-handled configuration recreation fails closed.
- Sequence-panel callbacks require both their composition lease and the parent action; disposed children cannot dispatch. Sticker catalog workers check parent and child permission plus device unlock before/after private reads, and obsolete callbacks cannot reopen search or publish catalog/deletion UI changes.
- Collection metadata edits use scoped authorization through encoding and staging. Android AtomicFile rechecks permission immediately before publication; a refused staged write is rolled back. Backup and batch commits have explicit permission. A previously admitted filesystem publication may finish; do not claim rollback of an operation already committed. The repository's deletion reconciliation remains separate from admission of a new delete.
- Active backup jobs are interrupted on revocation; staging cleanup is serialized behind the worker rather than racing its file access. Blocking provider and native calls may ignore interruption until returning; no hard cancellation guarantee is made.

## Connected scenarios added

1. `stickerDocumentPickerRejectsObsoleteResult`: launch the system document picker, cancel through the framework, launch a second picker, explicitly inject an obsolete callback and verify the second pending code survives. Cancel the second picker and verify storage unchanged. Fault injection is separate from actual picker interaction.
2. `sequenceDraftSurvivesLiveRotation`: enter a unique unsaved sequence, rotate, observe the actual changed configuration and identical activity instance, verify the draft remains editable and no sequence was saved.

Run the exact candidate's mandatory connected-test roster on the disposable hosted emulator. A failure, missing test, duplicate, or skipped test fails the required gate. The newly authored scenarios have not been compiled or executed locally.

## Outstanding OUI11G acceptance

- Exercise actual sequence import/export and backup picker return, cancellation, new-intent replacement and process death; verify no replay or stale payload and correct transient grants. Exercise a real provider's blocked read/write and cancellation/uncertain completion. Add/extend connected scenarios for these paths.
- Exercise rotation, split-screen, density, font scale and hardware-keyboard changes across every collection activity and both IME surfaces; confirm visible filter, selected record, draft, scroll and query continuity for safe live transitions, and discard private state when editor identity is invalidated. Full IME composition remount continuity of all browse state has not been established.
- Verify actual Android compilation, private field focus/connection revocation and successor isolation, native decoder behavior, accessibility, and safe worker completion across all affected paths. Do not equate source wiring or JVM fixture behavior with device acceptance.
- Earlier visual, accessibility, localization and performance acceptance remains open. HF07/HF08 and OUI12 have not been completed.
