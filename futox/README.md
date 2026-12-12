# FutoKeyboardX maintenance

This non-commercial fork retains the upstream FUTO license, notices, payment functionality and original typing engine. It is not an official FUTO build. No upstream pull request is created by our maintenance workflow.

## Branch model and enrollment

`master` remains the original fork branch. `upstream-mirror` is a clean upstream commit, and `custom` is the working/default branch. For initial enrollment create both branches from the reviewed `futox/upstream-base.txt` commit, deliver the O01 source through the normal reviewed native process to `custom`, qualify it, and change the repository default to `custom`. Do not enable scheduled integration before this enrollment and review of the `contents: write` permission on the publish job. Do not change repository protections merely to make the workflow pass.

## Automatic integration

The default branch workflow runs daily and supports manual dispatch. It fetches the exact public fork and official upstream, verifies the stored upstream commit against the clean mirror, refuses rewrites and protected infrastructure/license changes, computes a three-way replay of the cumulative custom delta, and produces a two-parent commit and a source-bound candidate bundle. No change skips the costly build. A conflict or protected change fails before publication; diagnostics are in the workflow run. Candidates are retained as run artifacts when successfully prepared. The read-only Android build job revalidates the candidate, recursively initializes and checks gitlinks and HTTPS origins, runs the fork tests and hosted Gradle unit tests, lint, and debug APK build. It emits source and APK digests; the APKs are debug builds, not production releases. The final write job uses only the original trusted workflow code and recomputes the candidate tree from the current source refs before an atomic compare-and-swap push of the candidate and clean mirror. Both pushes are independently proven fast-forward; exact leases prevent stale publication. No candidate code runs in the write job. A policy refusal, stale refs or branch-protection failure preserves the previous branch heads.

This initial gate does not claim reusable complete build fingerprints, production signing, CI24 or physical-device acceptance. Do not treat the source inventory as a cache key. Hosted-only builds and nested submodule resolution must be observed on the first run. The existing FUTO application IDs are unchanged until a separately reviewed signing/installation decision.

## Required CI and SDK preflight

Devtool's committed `config/delivery-required-ci.json` binds the qualification workflow to the fork's registered workflow ID. Source and Android jobs both remain mandatory; no missing policy or failed hosted job qualifies a release. The scheduled workflow is not a pull-request qualification workflow. Both hosted build routes resolve the SDK command-line manager inside the configured SDK root instead of assuming it is on `PATH`, install only missing reviewed SDK packages, and verify package metadata before proceeding. The SDK helper is not a Termux build route. Conflicting SDK roots, missing tools or package mismatches fail closed.

## Tests

Run `python3 -m unittest discover -s futox/tests -v` from the repository root. Android Gradle execution belongs only to hosted CI. Synchronization cannot silently remove the custom branch or authorize a non-fast-forward update.


### Lint failure evidence

The hosted build first runs the unit-test and strict lint tasks, then requests native APK assembly only if both succeed. A failed lint gate remains a failed qualification. Both hosted workflows upload `android-lint-diagnostics` (the explicit app and voice-input lint XML/HTML/text reports and the build-input identity, when available) separately from `qualified-debug-apks`, even when the build fails. An early setup failure may have no reports; GitHub Actions reports that absence instead of fabricating evidence. Review the full report before considering any source correction or reviewed lint-policy change. No lint baseline, suppression, `abortOnError=false` setting, or automatic acceptance of upstream debt is introduced.
