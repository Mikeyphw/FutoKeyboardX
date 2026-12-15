# OUI07 — Backup, restoration and storage management

- Secure Material 3 storage overview distinguishes unique original sticker media, repository limits and dangling references from total device storage.
- Export requires an explicit unencrypted-data warning before SAF destination selection. Staging remains private; document progress counts successfully written bytes. A failed provider write may leave an incomplete external document, which is never automatically deleted.
- Restore reads the selected archive once into private staging and performs the existing integrity/conflict/capacity preflight. The dedicated review displays archive contents, new items, deduplicated originals and additional media bytes. Commit requires explicit confirmation and unchanged reviewed local state, then the existing restore engine rechecks preflight under locks.
- Cancel discards private staging. Operations are single-flight; navigation is blocked during active operations, and device lock revokes access. An interrupted restore may leave private ungrouped originals; no destructive rollback is attempted.
- Storage maintenance continues to remove missing references and confined abandoned staging only, with explicit confirmation. Existing sticker and sequence payloads are not deleted.
- FXB format, content-addressed media, storage schema, backup engine, manifest, and document permissions are unchanged. UI values are not persisted. New English text is provided across the existing locale roster pending translation.
- The focused Kotlin tests cover summaries, duplicate accounting, stale review detection and progress boundaries. Android Compose compilation, lint and device rendering remain separate qualification gates.
