# Sticker manager OUI05

The OUI04 grid stays static and bounded. Tapping a sticker opens a private detail screen with a sampled preview (maximum 512 px), format, original dimensions, byte count, frame count, label, tags, favorites and pack membership. Animation is explicit, bounded to one selected preview, and stopped by disposal, screen revocation, background visibility or the existing playback timer. Supported formats use the existing validated decoder; unsupported Android versions retain still previews.

Long press selects an item; use the overflow action to select the visible query result, or clear the selection. Search/filter changes and any refresh clear selection. Selection is never persisted. Batch favorite/unfavorite, add/move/remove membership and new-pack creation validate the selected records against the repository and commit the entire metadata transaction once. Stale state, invalid IDs, unavailable packs and write failures refuse the transaction; mixed emoji/sticker packs retain their unrelated entries and existing order. Moving into an existing destination membership removes the source membership without duplicating the destination. Removing membership or deleting a pack does not delete media.

Original-file deletion is different: after explicit count confirmation, all records are preflighted and then each original and its metadata are deleted in sequence. It is not a multi-file atomic transaction; interruption or failure can leave earlier items deleted. No automatic retry or rollback is attempted. The existing repository cleanup/recovery path remains authoritative.

The collections screen provides a dedicated pack browser with live sticker counts, create/open/manage routes and existing rename, reorder and delete operations. All new state belongs to the secure, non-saveable collection activity. Original bytes, storage schema, Android permissions, and the sending path are unchanged.

## Validation

Hosted JVM test: `StickerBatchTest.atomicOperations`. Standalone Kotlin verification:

```sh
base=java/src/org/futo/inputmethod/latin/uix/collections
kotlinc -Werror "$base/CollectionStore.kt" "$base/SequenceRecord.kt" \
  src/test/java/org/futo/inputmethod/latin/uix/collections/StickerBatchChecks.kt \
  futox/tests/kotlin/StickerBatchChecksMain.kt -include-runtime -d /tmp/sticker-batch.jar
java -jar /tmp/sticker-batch.jar
python3 -m unittest discover -s futox/tests -p 'test_sticker*ui.py' -v
```

These checks establish metadata semantics and source wiring, not device rendering or native playback. Hosted Android Compose compilation, lint, accessibility, light/dark and physical-device testing remain required. Locale coverage follows the existing resource roster, using English fallback where translations are unavailable.
