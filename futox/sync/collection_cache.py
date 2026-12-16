"""Verified caches for downloads only; never cache test state or qualification."""
import hashlib
import json
import os
import re
import shutil
import subprocess
import sys
import urllib.request
from pathlib import Path

from dependency_cache import inventory, metadata_inventory
from android_sdk import PACKAGES, sdk_root, sdkmanager
from collection_profiles import selected
from collection_direct import digest, require


def output(**fields):
    with open(os.environ["GITHUB_OUTPUT"], "a") as stream:
        for key, value in fields.items():
            stream.write(f"{key}={value}\n")


def fingerprint(value):
    return hashlib.sha256(json.dumps(value, sort_keys=True).encode()).hexdigest()


def tree(root):
    require(root.is_dir() and not root.is_symlink(), "Missing cache directory")
    records = {}
    for path in sorted(root.rglob("*")):
        require(not path.is_symlink(), "Symlink in cached files")
        if path.is_dir():
            continue
        require(path.is_file(), "Nonregular cached file")
        records[path.relative_to(root).as_posix()] = digest(path)
    require(records and len(records) <= 100000, "Invalid cache inventory")
    return records


def wrapper(temp, home, action):
    # Cache only the downloaded ZIP, which can be checked against the
    # source-pinned upstream SHA-256 before it is extracted by Gradle.
    properties = Path("gradle/wrapper/gradle-wrapper.properties").read_text()
    url = re.search(r"(?m)^distributionUrl=(.+)$", properties)[1].replace("\\:", ":")
    sha = re.search(r"(?m)^distributionSha256Sum=([0-9a-f]{64})$", properties)[1]
    require(re.fullmatch(r"https://services\.gradle\.org/distributions/gradle-[0-9.]+-bin\.zip", url),
            "Unreviewed wrapper distribution URL")
    cache = temp / "futox-wrapper-zip"
    archive = cache / url.rsplit("/", 1)[1]
    if action == "wrapper-key":
        output(key="futox-wrapper-v1-" + sha)
        return
    cache.mkdir(exist_ok=True)
    if not archive.exists():
        with urllib.request.urlopen(url, timeout=120) as response, archive.open("xb") as stream:
            shutil.copyfileobj(response, stream)
    require(digest(archive) == sha, "Gradle distribution checksum mismatch")
    # Gradle's wrapper uses unsigned MD5(URL) encoded as base36 for this directory.
    n = int(hashlib.md5(url.encode(), usedforsecurity=False).hexdigest(), 16)
    encoded = ""
    while n:
        n, digit = divmod(n, 36)
        encoded = "0123456789abcdefghijklmnopqrstuvwxyz"[digit] + encoded
    dest = home / "wrapper/dists" / archive.stem / (encoded or "0") / archive.name
    dest.parent.mkdir(parents=True, exist_ok=True)
    require(not dest.exists(), "Unexpected preexisting distribution")
    shutil.copyfile(archive, dest)


def dependency_identity(temp, sdk):
    # This is a download cache, not build equivalence. Ignore ordinary app
    # source changes, but key build scripts/config, build logic and gitlinks.
    # Gradle still runs online, resolving any new inputs not found in cache.
    inputs = json.loads((temp / "collection-inputs.json").read_text())
    entries = {}
    raw = subprocess.check_output(["git", "ls-files", "-z"])
    for name in os.fsdecode(raw).split("\0"):
        if not name:
            continue
        path = Path(name)
        if (path.suffix in (".gradle", ".kts", ".toml", ".properties", ".lockfile")
                or path.name in (".gitmodules", "gradle-wrapper.jar")
                or "buildSrc" in path.parts or "build-logic" in path.parts
                or path.parts[0] == "gradle"):
            if path.is_file():
                entries[name] = digest(path)
    return fingerprint({"schema": 1, "policy": entries, "submodules": inputs["git_inputs"][1:],
                        "java": inputs["java_version"], "native": inputs["native_toolchain"],
                        "image": os.environ["ImageVersion"], "os": inputs["runner_os"],
                        "arch": inputs["runner_arch"], "wrapper": inputs["gradle_wrapper_sha256"],
                        "sdk": {name: digest(sdk / row[0] / "source.properties") for name, row in PACKAGES.items()}})


def deps(temp, home, sdk, action):
    identity = dependency_identity(temp, sdk)
    manifest = home / "futox-collection-deps.json"
    prefix = "futox-collection-downloads-v1-" + identity + "-"
    key = prefix + os.environ["GITHUB_RUN_ID"] + "-" + os.environ["GITHUB_RUN_ATTEMPT"]
    if action == "deps-key":
        output(key=key, prefix=prefix)
        return
    if action == "deps-verify":
        match = os.environ.get("CACHE_MATCH", "")
        if not match:
            require(not manifest.exists() and not (home / "caches/modules-2").exists(),
                    "Unbound cached dependency state")
            return
        require(re.fullmatch(re.escape(prefix) + r"[0-9]+-[0-9]+", match),
                "Wrong dependency cache identity")
        saved = json.loads(manifest.read_text())
        require(saved == {"identity": identity, "files": inventory(home),
                          "metadata": metadata_inventory(home)}, "Cached dependencies changed")
        return
    saved = {"identity": identity, "files": inventory(home), "metadata": metadata_inventory(home)}
    old = json.loads(manifest.read_text()) if manifest.exists() else None
    manifest.write_text(json.dumps(saved, sort_keys=True))
    output(save="true" if old != saved else "false")


def task_inventory(root):
    records = {}
    require(root.is_dir() and not root.is_symlink(), "Missing Gradle task cache")
    total = 0
    for path in sorted(root.rglob("*")):
        require(not path.is_symlink(), "Unsafe task cache path")
        if path.is_dir() or path.name.endswith(".lock") or path.name == "gc.properties":
            continue
        require(path.is_file(), "Invalid Gradle task cache file")
        total += path.stat().st_size
        records[path.relative_to(root).as_posix()] = digest(path)
    require(len(records) <= 100000, "Too many Gradle task cache files")
    return records, total


def tasks(temp, home, sdk, action):
    # Exact-source cache only: no fallback key and no APK or qualification reuse.
    identity = fingerprint({"schema": 1, "dependencies": dependency_identity(temp, sdk),
                            "inputs": digest(temp / "collection-inputs.json")})
    key = "futox-collection-tasks-v1-" + identity
    root = home / "caches/build-cache-1"
    manifest = home / "futox-collection-tasks.json"
    if action == "tasks-key":
        output(key=key)
        return
    if action == "tasks-verify":
        match = os.environ.get("CACHE_MATCH", "")
        if not match:
            require(not root.exists() and not manifest.exists(), "Unbound restored task cache")
            return
        require(match == key, "Wrong task cache key")
        records, total = task_inventory(root)
        require(json.loads(manifest.read_text()) == {"identity": identity, "files": records},
                "Task cache integrity mismatch")
        return
    if not root.exists():
        output(save="false")
        return
    records, total = task_inventory(root)
    if not records or total > 1536 * 1024 ** 2:
        output(save="false")
        return
    manifest.write_text(json.dumps({"identity": identity, "files": records}, sort_keys=True))
    output(save="true")


def image(temp, sdk, action):
    api = selected()[1].api
    directory = sdk / f"system-images/android-{api}/default/x86_64"
    manifest = temp / "futox-system-image.json"
    revision_file = temp / "futox-system-image-revision.txt"
    if action == "image-key":
        # Query SDK metadata for the current stable revision; never reuse AVDs.
        if directory.exists():
            # Runner already has the package; no archive download is needed.
            print("SDK image already present; cache not needed")
            return
        try:
            listing = subprocess.check_output([str(sdkmanager(sdk)), "--list", "--channel=0"],
                                              text=True, timeout=90)
        except (subprocess.SubprocessError, OSError, ValueError):
            print("SDK revision lookup unavailable; use normal installation")
            return
        package = f"system-images;android-{api};default;x86_64"
        revisions = []
        for line in listing.splitlines():
            fields = [x.strip() for x in line.split("|")]
            if len(fields) >= 2 and fields[0] == package and re.fullmatch(r"\d+(?:\.\d+)*", fields[1]):
                revisions.append(fields[1])
        if not revisions:
            print("SDK image revision unavailable; use normal installation")
            return
        revision = max(revisions, key=lambda s: tuple(map(int, s.split("."))))
        revision_file.write_text(revision)
        output(key=f"futox-sdk-image-v1-linux-x64-{api}-default-{revision}",
               path=str(directory), manifest=str(manifest))
        return
    revision = revision_file.read_text()
    if action == "image-verify" and not os.environ.get("CACHE_MATCH"):
        require(not manifest.exists(), "Unexpected image manifest")
        return
    props = (directory / "source.properties").read_text()
    require(re.search(r"(?m)^Pkg.Revision\s*=\s*" + re.escape(revision) + r"\s*$", props),
            "SDK image revision mismatch")
    require(re.search(r"(?m)^AndroidVersion.ApiLevel\s*=\s*" + str(api) + r"\s*$", props)
            and re.search(r"(?m)^SystemImage.TagId\s*=\s*default\s*$", props)
            and re.search(r"(?m)^SystemImage.Abi\s*=\s*x86_64\s*$", props), "Wrong SDK image")
    saved = {"api": api, "revision": revision, "files": tree(directory)}
    if action == "image-verify":
        require(json.loads(manifest.read_text()) == saved, "Cached SDK image changed")
    else:
        manifest.write_text(json.dumps(saved, sort_keys=True))


def main(action):
    require(os.environ.get("GITHUB_ACTIONS") == "true" and os.environ.get("RUNNER_OS") == "Linux"
            and not os.environ.get("TERMUX_VERSION"), "Hosted Linux only")
    temp = Path(os.environ["RUNNER_TEMP"]).resolve()
    home = temp / "futox-collection-gradle"
    if action.startswith("wrapper-"):
        wrapper(temp, home, action)
    elif action.startswith("deps-"):
        deps(temp, home, sdk_root(os.environ), action)
    elif action.startswith("tasks-"):
        tasks(temp, home, sdk_root(os.environ), action)
    elif action.startswith("image-"):
        image(temp, sdk_root(os.environ), action)
    else:
        raise ValueError("Unknown cache action")


if __name__ == "__main__":
    main(sys.argv[1])
