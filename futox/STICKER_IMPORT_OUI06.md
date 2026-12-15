# OUI06 — Modern sticker import and share receiver

Both the private SAF entry and the exported image share receiver now use the shared FUTO Material 3 private activity. The private entry offers an explicit document picker, and the external entry requires a valid action, MIME, content URI list and transient read grants before showing a review. The review displays only the number of selected images and local collection names, never external file names, provider metadata, URI strings or decoded thumbnails. No external stream or MIME lookup occurs before explicit confirmation. The active collection is preselected if still present; if it disappeared the user must explicitly choose another destination or no collection. Search, radio controls, selected destination summary and a count-bearing confirmation button replace the legacy native dialogs.

The one-shot review is consumed before scheduling work. The single worker processes at most sixteen sources, rechecks external grants before MIME lookup and stream opening, and passes the existing authorization guard into the unchanged original-media importer. Progress distinguishes newly imported originals, duplicates, unconfirmed attempts and remaining inputs. Stop and Back during an active import request a stop between attempts; the current attempt is allowed to finish, including any collection update. A blocked provider can delay this boundary; the UI stays in the stopping state until the worker returns. No automatic retry is made. Unconfirmed outcomes can include already-published originals or metadata and must be reconciled by inspecting the library. Rotation/recreation or screen lock revokes access rather than replaying a batch. Screen-lock revocation interrupts the worker, clears all private state and removes the secure composition immediately; no persistent permissions are acquired. Recipient delivery code, storage formats, share manifest and existing media verification remain unchanged by OUI06.

## Validation

```sh
base=java/src/org/futo/inputmethod/latin/uix/stickers
kotlinc -Werror "$base/StickerImportBatch.kt" \
  src/test/java/org/futo/inputmethod/latin/uix/stickers/StickerImportBatchChecks.kt \
  futox/tests/kotlin/StickerImportBatchChecksMain.kt -include-runtime -d "${TMPDIR:-/tmp}/sticker-import.jar"
java -jar "${TMPDIR:-/tmp}/sticker-import.jar"
python3 -m unittest discover -s futox/tests -p 'test_sticker_import_ui.py' -v
```

The hosted JVM wrapper uses the same behavior checks. Source checks and JVM execution establish batch accounting and wiring, not Compose compilation or actual Android grant behavior. Hosted Android builds/lint and device checks (SAF cancel/reselect, external single/multiple share, revoked grant, lock mid-import, stop while provider is slow, rotation, accessibility, landscape, RTL and light/dark) remain required. New strings follow the existing 92-directory roster with English fallback, not newly translated locales.
