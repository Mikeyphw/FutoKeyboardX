"""Resolve the hosted SDK manager independently of PATH and verify required packages."""
import os
import re
import subprocess
from pathlib import Path

PACKAGES = {
    "platforms;android-35": ("platforms/android-35", "AndroidVersion.ApiLevel", "35"),
    "build-tools;35.0.0": ("build-tools/35.0.0", "Pkg.Revision", "35.0.0"),
    "ndk;28.2.13676358": ("ndk/28.2.13676358", "Pkg.Revision", "28.2.13676358"),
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


def main():
    if os.environ.get("GITHUB_ACTIONS") != "true" or os.environ.get("RUNNER_OS") != "Linux" or os.environ.get("TERMUX_VERSION"):
        raise SystemExit("Hosted Linux Android runner required")
    try:
        ensure(sdk_root(os.environ))
    except (ValueError, OSError, subprocess.SubprocessError) as error:
        raise SystemExit(f"ANDROID SDK REFUSED: {error}") from error


if __name__ == "__main__":
    main()
