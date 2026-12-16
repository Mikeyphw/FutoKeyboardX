"""HF20: seal producer evidence and independently verify it on another runner.

The manifest is bound to the same workflow run/attempt and its digest is
transferred as a job output, not taken from the downloaded artifact alone.
This is evidence integrity/replay, not a cryptographic attestation of the runner.
"""
import argparse
import json
import os
import re
import shutil
import subprocess
from pathlib import Path

import collection_direct as direct
import collection_isolated as isolated
import emulator_admission as admission
from build_inputs import inventory

MANIFEST = "manifest.json"
EVIDENCE = "collection-evidence"
INPUTS = ("collection-inputs.json", "collection-post-inputs.json")
PRODUCER = "collection-instrumentation"
CONSUMER = "collection-evidence"
MAX_FILES = 4096
MAX_BYTES = 2 * 1024 ** 3
MAX_MANIFEST = 2 * 1024 ** 2
SAFE = re.compile(r"[A-Za-z0-9_.-]+")
HEX = re.compile(r"[0-9a-f]{64}")


def require(condition, message):
    if not condition:
        raise ValueError(message)


def git(*args):
    return subprocess.check_output(["git", *args], text=True, timeout=30).strip()


def read_json(path):
    def unique(pairs):
        result = {}
        for key, value in pairs:
            require(key not in result, "Duplicate JSON key")
            result[key] = value
        return result
    return json.loads(path.read_text(encoding="utf-8"), object_pairs_hook=unique)


def attempt_for(evidence):
    require(os.environ.get("FUTOX_CI_MODE", "full") == "full"
            and not os.environ.get("FUTOX_RECOVERY_PLAN"), "Partial campaign cannot qualify")
    require((evidence / "state.txt").read_text() == "PASS_HOSTED_INSTRUMENTATION\n",
            "Producer did not complete verification")
    raw = (evidence / "admitted-attempt.txt").read_text()
    require(raw in ("1\n", "2\n") and (evidence / "test-started.txt").read_text() == raw,
            "Admission and execution attempt mismatch")
    return int(raw)


def binding(attempt, job):
    require(os.environ.get("GITHUB_JOB") == job, "Wrong workflow job")
    result = admission.identity(attempt)
    repository = os.environ.get("GITHUB_REPOSITORY", "")
    workflow = os.environ.get("GITHUB_WORKFLOW_REF", "")
    workflow_sha = os.environ.get("GITHUB_WORKFLOW_SHA", "")
    require(re.fullmatch(r"[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+", repository)
            and workflow.startswith(repository + "/.github/workflows/futox-")
            and re.fullmatch(r"[0-9a-f]{40}", workflow_sha), "Missing workflow identity")
    tree = git("rev-parse", "HEAD^{tree}")
    require(re.fullmatch(r"[0-9a-f]{40}", tree), "Invalid source tree identity")
    return dict(result, tree=tree, repository=repository, workflow=workflow,
                workflow_sha=workflow_sha, producer=PRODUCER, schema=1)


def files(root, *, skip_manifest=False):
    require(root.is_dir() and not root.is_symlink(), "Unsafe evidence root")
    result = {}
    total = 0
    directories = 0
    for directory, dirs, names in os.walk(root, followlinks=False):
        parent = Path(directory)
        for name in sorted(dirs + names):
            require(SAFE.fullmatch(name) and not name.startswith(".") and name not in (".", ".."),
                    "Unsafe artifact path")
            path = parent / name
            require(not path.is_symlink(), "Symlink in evidence")
            if path.is_dir():
                directories += 1
                require(directories <= MAX_FILES, "Too many artifact directories")
                continue
            require(path.is_file(), "Non-regular artifact file")
            relative = path.relative_to(root).as_posix()
            if skip_manifest and relative == MANIFEST:
                continue
            size = path.stat().st_size
            total += size
            require(len(result) < MAX_FILES and total <= MAX_BYTES, "Evidence size limit exceeded")
            result[relative] = {"size": size, "sha256": direct.digest(path)}
    require(result, "Empty artifact")
    return result


def check_roots(records, pair):
    require(all(name in records for name in INPUTS), "Missing build input receipt")
    apk_paths = {entry["path"] for entry in pair.values()}
    require(all(path in records for path in apk_paths), "Missing exact APK pair")
    require(all(path in apk_paths or path in INPUTS or path.startswith(EVIDENCE + "/")
                for path in records), "Unexpected artifact payload")


def compare_source(bundle, expected, *, initialize):
    before, after = (bundle / name for name in INPUTS)
    require(before.read_bytes() == after.read_bytes(), "Build inputs changed during execution")
    data = read_json(before)
    rows = data.get("git_inputs")
    require(data.get("schema") == 1 and isinstance(rows, list) and rows
            and rows[0] == {"path": ".", "commit": expected["source"], "tree": expected["tree"]},
            "Build input root identity mismatch")
    require(rows == inventory(Path.cwd().resolve(), initialize), "Source/submodule inventory mismatch")
    require(data.get("gradle_wrapper_sha256") == direct.digest(Path("gradle/wrapper/gradle-wrapper.jar"))
            and data.get("gradle_properties_sha256") == direct.digest(Path("gradle/wrapper/gradle-wrapper.properties")),
            "Gradle wrapper identity mismatch")
    require(data.get("runner_os") == "Linux" and data.get("runner_arch") == "X64"
            and isinstance(data.get("java_version"), str) and data["java_version"]
            and isinstance(data.get("native_toolchain"), dict) and data["native_toolchain"],
            "Missing producer toolchain identity")
    return data


def verify_apks(bundle, pair):
    tools = Path(os.environ["ANDROID_HOME"]) / "build-tools/35.0.0"
    require("Pkg.Revision=35.0.0" in (tools / "source.properties").read_text().splitlines(),
            "Wrong Android build-tools version")
    for package, entry in pair.items():
        apk = bundle / entry["path"]
        badging = subprocess.check_output([str(tools / "aapt"), "dump", "badging", str(apk)],
                                          text=True, timeout=90)
        names = re.findall(r"(?m)^package: name='([^']+)'", badging)
        require(names == [package], "APK package identity mismatch")
        certs = subprocess.check_output([str(tools / "apksigner"), "verify", "--print-certs", str(apk)],
                                        text=True, timeout=120)
        signers = re.findall(r"(?m)^Signer #[0-9]+ certificate SHA-256 digest: ([0-9a-fA-F]{64})$", certs)
        require([value.lower() for value in signers] == [entry["signer"]], "APK signer mismatch")


def verify_attempts(evidence, attempt):
    names = sorted(path.name for path in evidence.glob("attempt-*"))
    require(names == [f"attempt-{index}" for index in range(1, attempt + 1)],
            "Unexpected admission attempt roster")
    if attempt == 2:
        failed = read_json(evidence / "attempt-1/admission/receipt.json")
        require(all(failed.get(key) == value for key, value in admission.identity(1).items())
                and failed.get("status") == "INFRASTRUCTURE_BLOCKED"
                and failed.get("consecutive") == [] and bool(failed.get("reason")),
                "First attempt was not a recorded blocked admission")
        prior = evidence / "attempt-1/admission"
        consecutive = 0
        for index in range(1, admission.MAX_POLLS + 1):
            windows, power = prior / f"windows-{index}.txt", prior / f"power-{index}.txt"
            require(windows.exists() == power.exists(), "Incomplete first-attempt observation")
            if not windows.exists():
                require(not any((prior / f"windows-{later}.txt").exists()
                                for later in range(index + 1, admission.MAX_POLLS + 1)),
                        "Non-contiguous first-attempt evidence")
                break
            consecutive = consecutive + 1 if admission.healthy(windows.read_text(), power.read_text()) else 0
            require(consecutive < admission.SAMPLES, "First attempt actually had healthy admission")
    admission.verify(evidence / f"attempt-{attempt}/admission", attempt)


def replay(bundle, expected, *, initialize):
    evidence = bundle / EVIDENCE
    attempt = attempt_for(evidence)
    require(attempt == expected["admission_attempt"], "Wrong admission attempt")
    verify_attempts(evidence, attempt)
    compare_source(bundle, expected, initialize=initialize)
    version = git("rev-list", "--first-parent", "--count", "HEAD")
    require(re.fullmatch(r"[1-9][0-9]*", version) and int(version) <= 2100000000,
            "Invalid version metadata")
    metadata = (f"source={expected['source']}\nVERSION_CODE={version}\n"
                "VERSION_NAME=0.0.0-futox-ci\nBRANCH_NAME=custom\n")
    require((evidence / "version-metadata.txt").read_text() == metadata, "Version metadata mismatch")
    original = (evidence / "apk-pair.txt").read_bytes()
    for name in ("apk-pair-before.txt", "apk-pair-after.txt", "apk-pair-verified.txt"):
        require((evidence / name).read_bytes() == original, "Host APK continuity evidence mismatch")
    pair = direct.pair(evidence, bundle)
    check_roots(files(bundle, skip_manifest=True), pair)
    verify_apks(bundle, pair)
    if os.environ.get("SHARED_BUILD_SHA"):
        from collection_build import verify_binding
        verify_binding(bundle, os.environ["SHARED_BUILD_SHA"])
    isolated.verify(evidence, attempt, apk_root=bundle)
    return pair


def seal(temp, bundle):
    evidence = temp / EVIDENCE
    attempt = attempt_for(evidence)
    expected = binding(attempt, PRODUCER)
    require(not bundle.exists(), "Evidence destination already exists")
    pair = direct.pair(evidence)
    # Refuse symlinks and oversize input before copying anything.
    files(evidence)
    bundle.mkdir()
    shutil.copytree(evidence, bundle / EVIDENCE)
    for name in INPUTS:
        source = temp / name
        direct.digest(source)
        shutil.copyfile(source, bundle / name)
    for entry in pair.values():
        source = Path(entry["path"])
        require(direct.digest(source) == entry["sha256"], "Producer APK changed")
        destination = bundle / source
        destination.parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(source, destination)
    records = files(bundle)
    check_roots(records, pair)
    require(direct.pair(bundle / EVIDENCE, bundle) == pair, "Copied APK pair changed")
    compare_source(bundle, expected, initialize=False)
    manifest = {"binding": expected, "files": records}
    direct.write_json(bundle / MANIFEST, manifest)
    require((bundle / MANIFEST).stat().st_size <= MAX_MANIFEST, "Manifest size limit exceeded")
    print(direct.digest(bundle / MANIFEST))


def verify_bundle(bundle, manifest_sha, receipt):
    require(HEX.fullmatch(manifest_sha), "Invalid producer manifest digest")
    path = bundle / MANIFEST
    require(path.is_file() and not path.is_symlink() and path.stat().st_size <= MAX_MANIFEST,
            "Unsafe manifest")
    require(direct.digest(path) == manifest_sha, "Manifest differs from producer job output")
    manifest = read_json(path)
    require(set(manifest) == {"binding", "files"}, "Unknown manifest schema")
    attempt = attempt_for(bundle / EVIDENCE)
    expected = binding(attempt, CONSUMER)
    require(manifest["binding"] == expected, "Artifact source/run/workflow binding mismatch")
    records = files(bundle, skip_manifest=True)
    require(records == manifest["files"], "Artifact inventory or file digest mismatch")
    pair = replay(bundle, expected, initialize=True)
    require(files(bundle, skip_manifest=True) == records and direct.digest(path) == manifest_sha,
            "Artifact changed during independent verification")
    direct.write_json(receipt, {"schema": 1, "binding": expected, "manifest_sha256": manifest_sha,
                               "apks": pair, "scenarios": list(isolated.roster()),
                               "status": "PASS_INDEPENDENT_EVIDENCE"})
    print("PASS_INDEPENDENT_EVIDENCE", len(isolated.roster()))


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    modes = parser.add_subparsers(dest="mode", required=True)
    producer = modes.add_parser("seal")
    producer.add_argument("temp", type=Path)
    producer.add_argument("bundle", type=Path)
    consumer = modes.add_parser("verify")
    consumer.add_argument("bundle", type=Path)
    consumer.add_argument("manifest_sha")
    consumer.add_argument("receipt", type=Path)
    args = parser.parse_args()
    if args.mode == "seal":
        seal(args.temp, args.bundle)
    else:
        verify_bundle(args.bundle, args.manifest_sha, args.receipt)
