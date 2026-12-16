# HF21 compatibility and physical-device qualification

## Hosted matrix

The API 35 baseline must pass the entire 30-method roster and HF20 independent
verification before the additional matrix starts. Each matrix case runs on a
fresh AOSP x86_64 emulator, with a separate producer and independent verifier.
Each profile is source-bound, run-bound and included in the manifest.
Neither PR qualification nor upstream publication may pass with a failed or
missing matrix job.

| Profile | API | Display | Density | Font scale | Initial orientation | Methods |
|---|---:|---|---:|---:|---|---:|
| api35 | 35 | 1080x2400 | 420 | 1.0 | portrait | 30 |
| api36 | 36 | 1080x2400 | 420 | 1.0 | portrait | 30 |
| compact-large | 35 | 720x1280 | 320 | 1.5 | portrait | 6 |
| landscape | 36 | 1080x2400 | 420 | 1.0 | landscape | 7 |

The source-authoritative rosters are in futox/sync/collection_profiles.py.
The two geometry profiles deliberately exercise selected scenarios, not all
30 at each configuration. Both include actual RTL IME locale changes
(Arabic, Hebrew, Persian and Urdu) and query-integrity assertions. The
rotation and large-font lifecycle scenarios intentionally change their
configuration during execution. Their initial configuration is verified
before that change; this is not a claim that all steps remain at the
initial configuration. The entire suite is mandatory on both API baselines.

No hosted pass establishes TalkBack behavior, physical-device performance,
OEM keyboard behavior, release qualification, or device attestation.

## Separate physical ARM64 lab acceptance

Status: NOT_RUN until a human operator supplies actual lab evidence.
Use a dedicated disposable API 35 or 36 ARM64 lab device with synthetic data.
Do not run these tests on a user's daily-driver installation or against a
production keyboard database. The test suite changes keyboard selection,
orientation, screen state and other settings. Preserve and restore the
lab device's original configuration; never remove a device credential,
bypass a secure lock, overwrite an existing installation or build on Termux.

1. On a workstation with ADB and Android build-tools 35.0.0, check out the
   exact qualified source SHA. Download the API-baseline qualification
   artifact from its successful run and obtain its manifest SHA-256 from
   the producer job output. Verify the artifact and independent receipt
   before using the debug APK pair. Verify signatures and package names;
   never install a debug artifact over a production installation.
2. With explicit operator approval, select the dedicated device serial,
   install the exact app and instrumentation APKs, and check the installed
   APK hashes. Record these identities. The physical route must not use
   the futoxHostedEmulator or futoxCompatibilityProfile runner arguments.
3. Start every method from the clean lab baseline, restore that baseline
   between methods, and capture actual raw output and the process exit
   status. Use the exact class and method names in collection_instrumentation.py.
   A representative command (with an already selected, verified lab serial):

       adb -s "$LAB_SERIAL" shell am instrument -w -r \
         -e class "org.futo.inputmethod.latin.uix.collections.CollectionReturnNavigationTest#$METHOD" \
         org.futo.inputmethod.latin.tests/androidx.test.runner.AndroidJUnitRunner

   Do not retry a failed method to turn the campaign into a pass. Record
   failures, timeouts and manual observations. An unexecuted method is not a pass.
4. Record before/after package paths using adb shell pm path PACKAGE and
   their SHA-256 digests using adb shell sha256sum PATH. Capture only
   synthetic test data. Do not retain device serial numbers, personal
   screenshots, private text or credentials.
5. Submit the following separate evidence directory. File names are exact.

       lab.json
       device-before.properties
       device-after.properties
       before-PACKAGE.path
       before-PACKAGE.sha256
       after-PACKAGE.path
       after-PACKAGE.sha256
       cases/METHOD/process.json
       cases/METHOD/stdout.txt
       cases/METHOD/stderr.txt
       cases/METHOD/before-PACKAGE.path
       cases/METHOD/before-PACKAGE.sha256
       cases/METHOD/after-PACKAGE.path
       cases/METHOD/after-PACKAGE.sha256

   PACKAGE means each of org.futo.inputmethod.latin.unstable and
   org.futo.inputmethod.latin.tests. METHOD means each of the 30 required
   scenario names. The path and hash files contain raw pm path/sha256sum output.

   The two properties files contain key=value lines, with values actually
   read from getprop, for ro.kernel.qemu, ro.build.version.sdk,
   ro.product.cpu.abi, ro.build.fingerprint and ro.product.model.
   ro.kernel.qemu may be empty or 0 on physical hardware.

   lab.json is a declaration containing schema=1, source, tree,
   manifest_sha256, synthetic_data_only=true, and
   operator_confirmed_disposable_device=true. The source and tree are
   the exact Git identities. Each process.json records name, returncode
   and timed_out (a boolean), based on the actual process outcome.

6. Independently check the recorded evidence from the exact checkout:

       python3 -B futox/sync/collection_physical.py \
         /path/to/qualified-bundle /path/to/physical-lab \
         "$HOSTED_MANIFEST_SHA256" /path/to/new-physical-receipt.json

   This command is read-only with respect to the device. It verifies
   the downloaded artifact, source, APK package/signature and installed
   bytes, device identity consistency and every raw method protocol.
   PHYSICAL_LAB_EVIDENCE_VERIFIED means the submitted records are
   consistent; it does not establish cryptographic device attestation
   or independently prove an operator's claims. Physical lab evidence
   remains separate from the hosted qualification and release decisions.
