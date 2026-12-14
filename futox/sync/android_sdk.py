"""Resolve the hosted SDK manager independently of PATH and verify required packages."""
import hashlib
import os
import re
import subprocess
from pathlib import Path

CMAKE_VERSION = "3.22.1"
CMAKE_DIRECTORY = f"cmake/{CMAKE_VERSION}"

PACKAGES = {
    "platforms;android-35": ("platforms/android-35", "AndroidVersion.ApiLevel", "35"),
    "build-tools;35.0.0": ("build-tools/35.0.0", "Pkg.Revision", "35.0.0"),
    "ndk;28.2.13676358": ("ndk/28.2.13676358", "Pkg.Revision", "28.2.13676358"),
    f"cmake;{CMAKE_VERSION}": (CMAKE_DIRECTORY, "Pkg.Revision", CMAKE_VERSION),
}


def sdk_root(env):
    value = env.get("ANDROID_HOME") or env.get("ANDROID_SDK_ROOT")
    if not value:
        raise ValueError("Android SDK root missing")
    root = Path(value).resolve(strict=True)
    if not root.is_dir():
        raise ValueError("Android SDK root is not a directory")
    if (env.get("ANDROID_HOME") and env.get("ANDROID_SDK_ROOT")
            and Path(env["ANDROID_SDK_ROOT"]).resolve(strict=True) != root):
        raise ValueError("Conflicting Android SDK roots")
    return root


def sdkmanager(root):
    tools = root / "cmdline-tools"
    candidates = [tools / "latest" / "bin" / "sdkmanager"]
    if tools.is_dir():
        versions = [p for p in tools.iterdir() if re.fullmatch(r"[0-9]+(?:\.[0-9]+)*", p.name)]
        versions.sort(key=lambda p: tuple(map(int, p.name.split("."))), reverse=True)
        candidates.extend(p / "bin" / "sdkmanager" for p in versions)
    for candidate in candidates:
        if not candidate.is_file():
            continue
        resolved = candidate.resolve(strict=True)
        if not resolved.is_relative_to(root) or not os.access(resolved, os.X_OK):
            raise ValueError(f"Unsafe or non-executable SDK manager: {candidate}")
        return resolved
    raise ValueError(f"No SDK manager in {tools}; verify hosted command-line tools installation")


def missing_packages(root):
    missing = []
    for name, (directory, key, value) in PACKAGES.items():
        properties = root / directory / "source.properties"
        if not properties.is_file():
            missing.append(name)
            continue
        if not properties.resolve(strict=True).is_relative_to(root):
            raise ValueError(f"SDK package escapes root: {name}")
        fields = {}
        for line in properties.read_text(encoding="utf-8").splitlines():
            k, sep, v = line.partition("=")
            if sep:
                k = k.strip()
                if k in fields:
                    raise ValueError(f"Duplicate SDK property: {k}")
                fields[k] = v.strip()
        if fields.get(key) != value:
            raise ValueError(f"SDK package identity mismatch: {name}")
    return missing


def ensure(root):
    missing = missing_packages(root)
    if missing:
        manager = sdkmanager(root)
        print(f"Android SDK manager: {manager}", flush=True)
        subprocess.run([str(manager), f"--sdk_root={root}", "--install", *missing],
                       check=True, timeout=1200)
    if missing_packages(root):
        raise ValueError("Required SDK packages still missing after installation")
    print("Required Android SDK package identities verified", flush=True)


def native_toolchain(root):
    """Verify and fingerprint the exact SDK-native tools, never PATH fallbacks."""
    root = root.resolve(strict=True)
    missing = missing_packages(root)
    if missing:
        raise ValueError(f"SDK package identity incomplete: {', '.join(missing)}")
    package = (root / CMAKE_DIRECTORY).resolve(strict=True)
    if not package.is_relative_to(root):
        raise ValueError("CMake package escapes SDK root")
    evidence = {}
    for name in ("cmake", "ninja"):
        path = package / "bin" / name
        if not path.is_file():
            raise ValueError(f"Required SDK native executable missing: {name}")
        resolved = path.resolve(strict=True)
        if not resolved.is_relative_to(package) or not os.access(resolved, os.X_OK):
            raise ValueError(f"Unsafe or non-executable SDK native tool: {name}")
        output = subprocess.run([str(resolved), "--version"], check=True,
                                capture_output=True, text=True, timeout=30).stdout.splitlines()
        version = output[0].strip() if output else ""
        # SDK builds may append their source revision (e.g. -gc5272a5).
        # Compare the complete numeric release, not a string prefix. Preserve
        # the raw banner and executable digest for exact cross-run identity.
        if name == "cmake" and not re.fullmatch(
                rf"cmake version {re.escape(CMAKE_VERSION)}(?:-g[0-9a-fA-F]{{7,40}}(?:-dirty)?)?", version):
            raise ValueError(f"CMake executable version mismatch: expected {CMAKE_VERSION}; "
                             f"observed {ascii(version[:160])}")
        if name == "ninja" and not re.fullmatch(r"[0-9]+(?:\.[0-9]+)+(?:[A-Za-z0-9.+_-]*)", version):
            raise ValueError("Ninja executable version unavailable")
        with resolved.open("rb") as stream:
            evidence[name] = {"version": version, "sha256": hashlib.file_digest(stream, "sha256").hexdigest()}
    return evidence


def main():
    if os.environ.get("GITHUB_ACTIONS") != "true" or os.environ.get("RUNNER_OS") != "Linux" or os.environ.get("TERMUX_VERSION"):
        raise SystemExit("Hosted Linux Android runner required")
    try:
        root = sdk_root(os.environ)
        ensure(root)
        evidence = native_toolchain(root)
        print("Pinned SDK CMake and Ninja executables verified: "
              f"{evidence['cmake']['version']}; ninja {evidence['ninja']['version']}", flush=True)
    except (ValueError, OSError, subprocess.SubprocessError) as error:
        raise SystemExit(f"ANDROID SDK REFUSED: {error}") from error


if __name__ == "__main__":
    main()
