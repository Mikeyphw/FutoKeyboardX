# OUI11 development iteration and cache policy

The required merge check remains FutoKeyboardX required CI. An ordinary PR
push now runs the fast development path. The required check deliberately
reports failure on a partial run, even if the development checks passed.
Do not use a partial result to merge.

## Run modes

| Mode | Work performed |
|---|---|
| fast | Python source regression suite and exact application/test APK compilation |
| recovery | Fast work plus one API 35 emulator campaign targeting previous failures and two smoke checks |
| full | All existing Android/differential lint/offline gates, full API 35 and 36 suites, compact/large-font and landscape checks, independent evidence |

Run from the branch under development using GitHub Actions Run workflow,
or gh:

    gh workflow run futox-ci.yml --ref feature/futox-o01 -f mode=fast
    gh workflow run futox-ci.yml --ref feature/futox-o01 -f mode=recovery
    gh workflow run futox-ci.yml --ref feature/futox-o01 -f mode=recovery -f recovery_run=49720774004
    gh workflow run futox-ci.yml --ref feature/futox-o01 -f mode=recovery -f scenarios=sequenceCreateEntryPoints
    gh workflow run futox-ci.yml --ref feature/futox-o01 -f mode=full

Applying the qualify-full label to the PR also requests full qualification
of that exact head; subsequent synchronize events return to fast mode.
Remove/reapply the label to request another full PR-context run.
Concurrency is keyed by branch, and superseded runs are cancelled.
Scheduled upstream integration always requires full qualification.

Recovery automatically searches recent failed runs on the same branch
for an unexpired baseline diagnostic artifact with a failed scenario
receipt. An explicit run ID or explicit methods can be supplied.
The plan is bound to the current source and attempt, and a prior source
must be an ancestor. Recovery is diagnostic, not an equivalence proof.
Its results cannot produce PASS_HOSTED_INSTRUMENTATION or a full
qualification artifact. Failure recovery does not retry failed tests
within a campaign. All 73 executions remain mandatory in full mode.
Compatibility profiles execute in parallel after the API 35 baseline;
the scenarios within each profile remain sequential and isolated.

## Reuse policy

* A single collection-build job compiles the exact application/test APK
  pair for the workflow attempt. Each emulator job downloads the same
  artifact and verifies its source, run, attempt, inventory, package
  names, signatures and bytes. Each executor initializes fresh test
  state. The independent verifier checks the original build manifest
  digest supplied by the producer job, not just a locally generated receipt.
* The baseline qualification artifact remains self-contained for physical
  lab acceptance. Compatibility evidence omits duplicate APK payloads;
  its independent verifier reconstructs the bundle using the original
  shared-build artifact and checks the complete original manifest.
* Gradle wrapper ZIP reuse is keyed by its source-pinned upstream SHA-256.
  The ZIP is independently verified before extraction.
* Instrumentation dependency download caching uses build policy,
  submodule, SDK, native-toolchain, JDK and runner-image identities.
  Cached dependency content addresses and metadata inventories are
  checked. Gradle still resolves online; dependency reuse is not
  cross-source build equivalence or offline qualification.
* Gradle task outputs use an exact-source, exact-input cache with no
  fallback to other source identities. Gradle still executes the requested
  tasks, making its own cacheability decisions. Oversized task caches are
  not uploaded.
* SDK image caching is limited to the stable revision of the AOSP SDK
  system image, with a file inventory verified before use. Already
  installed images use the normal provisioning checks. If the SDK
  revision lookup is unavailable, normal installation proceeds.
* Emulator snapshots, AVD userdata, installed APKs, test results and
  successful qualification receipts are never restored as caches.
  GitHub cache contents are trusted at the workflow repository boundary;
  these inventory checks are not external cryptographic attestation.

The previous runtime instrumentation defects are not repaired by this
change. Use recovery mode for the affected scenarios, then request full
qualification once the fixes pass. A fast or recovery run does not
establish merge readiness or physical-device qualification.
