"""One exact instrumentation APK build per workflow attempt; no test-result reuse."""
import argparse
import os
import re
import shutil
from pathlib import Path

import collection_direct as direct
import collection_evidence as evidence
from build_inputs import inventory

PREPARED = ("apk-pair.txt", "version-metadata.txt", "gradle-version.txt", "assemble.log")
INPUTS = evidence.INPUTS
MANIFEST = "manifest.json"


def require(value, message):
    if not value:
        raise ValueError(message)


def identity():
    require(os.environ.get("GITHUB_ACTIONS") == "true" and os.environ.get("RUNNER_OS") == "Linux"
            and not os.environ.get("TERMUX_VERSION"), "Hosted Linux only")
    source = evidence.git("rev-parse", "HEAD")
    require(source == os.environ["EXPECTED_SHA"], "Wrong build source")
    result = {"schema": 1, "source": source, "tree": evidence.git("rev-parse", "HEAD^{tree}"),
              "repository": os.environ["GITHUB_REPOSITORY"], "run": os.environ["GITHUB_RUN_ID"],
              "attempt": os.environ["GITHUB_RUN_ATTEMPT"]}
    require(all(re.fullmatch(r"[1-9][0-9]*", result[key]) for key in ("run", "attempt")),
            "Invalid run identity")
    return result


def expected_paths(pair):
    return set(INPUTS) | {"collection-evidence/" + name for name in PREPARED} | {
        item["path"] for item in pair.values()}


def check(bundle, sha, *, initialize=False):
    require(re.fullmatch(r"[0-9a-f]{64}", sha) and direct.digest(bundle / MANIFEST) == sha,
            "Shared build manifest digest mismatch")
    manifest = evidence.read_json(bundle / MANIFEST)
    binding = identity()
    require(set(manifest) == {"binding", "files"} and manifest["binding"] == binding,
            "Shared build run/source identity mismatch")
    pair = direct.pair(bundle / "collection-evidence", bundle)
    records = evidence.files(bundle, skip_manifest=True)
    require(records == manifest["files"] and set(records) == expected_paths(pair),
            "Shared build artifact inventory mismatch")
    evidence.compare_source(bundle, binding, initialize=initialize)
    evidence.verify_apks(bundle, pair)
    return manifest, pair


def seal(temp, bundle):
    root = temp / "collection-evidence"
    require((root / "state.txt").read_text() == "NOT_RUN\n", "Build must precede instrumentation")
    binding = identity()
    pair = direct.pair(root)
    require(not bundle.exists(), "Shared build already exists")
    bundle.mkdir()
    (bundle / "collection-evidence").mkdir()
    for name in PREPARED:
        direct.digest(root / name)
        shutil.copyfile(root / name, bundle / "collection-evidence" / name)
    for name in INPUTS:
        direct.digest(temp / name)
        shutil.copyfile(temp / name, bundle / name)
    for item in pair.values():
        destination = bundle / item["path"]
        destination.parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(item["path"], destination)
    records = evidence.files(bundle)
    require(set(records) == expected_paths(pair), "Unexpected build payload")
    direct.write_json(bundle / MANIFEST, {"binding": binding, "files": records})
    sha = direct.digest(bundle / MANIFEST)
    check(bundle, sha)
    print(sha)


def restore(bundle, sha, temp):
    manifest, pair = check(bundle, sha)
    root = temp / "collection-evidence"
    require(not root.exists(), "Stale instrumentation evidence")
    require(not Path("build/outputs/apk").exists(), "Unexpected local APK outputs")
    # Executor has its own before/after input receipts; record builder inputs separately.
    local = evidence.read_json(temp / INPUTS[0])
    builder = evidence.read_json(bundle / INPUTS[0])
    for key in ("git_inputs", "gradle_wrapper_sha256", "gradle_properties_sha256"):
        require(local[key] == builder[key], "Builder/executor source mismatch")
    root.mkdir()
    for name in PREPARED:
        shutil.copyfile(bundle / "collection-evidence" / name, root / name)
    for name in INPUTS:
        shutil.copyfile(bundle / name, root / ("shared-" + name))
    shutil.copyfile(bundle / MANIFEST, root / "shared-build-manifest.json")
    for item in pair.values():
        destination = Path(item["path"])
        destination.parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(bundle / destination, destination)
    require(direct.pair(root) == pair, "Copied APK pair changed")
    (root / "state.txt").write_text("NOT_RUN\n")


def verify_binding(bundle, sha):
    """Replay original shared-build file identities from the profile evidence."""
    root = bundle / "collection-evidence"
    manifest_path = root / "shared-build-manifest.json"
    require(re.fullmatch(r"[0-9a-f]{64}", sha) and direct.digest(manifest_path) == sha,
            "Wrong shared-build digest in qualification")
    manifest = evidence.read_json(manifest_path)
    require(manifest["binding"] == identity(), "Wrong shared-build identity in qualification")
    pair = direct.pair(root, bundle)
    require(set(manifest["files"]) == expected_paths(pair), "Wrong shared-build file roster")
    for path, record in manifest["files"].items():
        actual = root / ("shared-" + path) if path in INPUTS else bundle / path
        require(record == {"size": actual.stat().st_size, "sha256": direct.digest(actual)},
                "Shared-build file changed: " + path)


def attach(qualified, shared, sha):
    """Reconstruct a compatibility evidence bundle from the original APK artifact."""
    manifest, pair = check(shared, sha, initialize=True)
    require(not (qualified / "build").exists(), "Unexpected duplicate APK payload")
    for item in pair.values():
        destination = qualified / item["path"]
        destination.parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(shared / item["path"], destination)
    verify_binding(qualified, sha)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("mode", choices=("seal", "restore", "attach"))
    parser.add_argument("temp", type=Path)
    parser.add_argument("bundle", type=Path)
    parser.add_argument("sha", nargs="?")
    args = parser.parse_args()
    if args.mode == "seal":
        seal(args.temp, args.bundle)
    elif args.mode == "restore":
        restore(args.bundle, args.sha, args.temp)
    else:
        attach(args.temp, args.bundle, args.sha)
