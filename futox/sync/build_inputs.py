"""Check out only reviewed HTTPS submodule hosts and fingerprint the exact inputs."""
import argparse
import json
import os
import subprocess
from pathlib import Path, PurePosixPath
from urllib.parse import urlsplit

from android_sdk import native_toolchain, sdk_root
from upstream import Refusal, digest, git, out, require

HOSTS = {"github.com", "gitlab.futo.org", "huggingface.co"}


def validate_url(url):
    value = urlsplit(url)
    require(value.scheme == "https" and value.hostname in HOSTS
            and value.netloc == value.hostname and value.path.startswith("/")
            and len(value.path) > 1 and not value.query and not value.fragment,
            f"Unreviewed submodule URL: {url}")


def modules(root):
    links = {}
    for raw in git("ls-tree", "-rz", "HEAD", cwd=root).stdout.split(b"\0"):
        if not raw:
            continue
        meta, path = raw.split(b"\t", 1)
        mode, kind, oid = meta.decode().split()
        if mode == "160000":
            require(kind == "commit", "Invalid gitlink")
            links[os.fsdecode(path)] = oid
    config = root / ".gitmodules"
    if not config.exists():
        require(not links, "Missing .gitmodules")
        return []
    require(config.is_file() and not config.is_symlink(), "Unsafe .gitmodules")
    require(not git("diff", "HEAD", "--", ".gitmodules", cwd=root).stdout, "Modified .gitmodules")
    cfg = git("config", "--null", "--file", str(config.resolve()), "--get-regexp", r"^submodule\..*\.(path|url)$", cwd=root, check=False)
    require(cfg.returncode in (0, 1), "Cannot read submodule configuration")
    entries = {}
    for entry in cfg.stdout.split(b"\0"):
        if not entry:
            continue
        key, value = entry.decode().split("\n", 1)
        name, field = key.rsplit(".", 1)
        mapping = entries.setdefault(name, {})
        require(field not in mapping, "Duplicate submodule field")
        mapping[field] = value
    rows = []
    for entry in entries.values():
        require(set(entry) == {"path", "url"}, "Incomplete submodule definition")
        path, url = entry["path"], entry["url"]
        parts = PurePosixPath(path)
        require(not parts.is_absolute() and parts.parts and str(parts) == path
                and all(p not in (".", "..", ".git") for p in parts.parts), "Unsafe submodule path")
        require(path in links, "Submodule path does not identify a gitlink")
        validate_url(url)
        rows.append((path, url, links.pop(path)))
    require(not links, "Unmapped gitlinks")
    return sorted(rows)


def inventory(root, initialize, relative="", depth=0):
    require(depth < 16, "Submodule recursion limit")
    require(not out("status", "--porcelain", "--untracked-files=all", "--ignore-submodules=all", cwd=root),
            f"Dirty build input: {relative or '.'}")
    rows = [{"path": relative.rstrip("/") or ".", "commit": out("rev-parse", "HEAD", cwd=root),
             "tree": out("rev-parse", "HEAD^{tree}", cwd=root)}]
    for path, url, pin in modules(root):
        sub = root / path
        require(sub.resolve().is_relative_to(root.resolve()) and not sub.is_symlink(), "Unsafe checkout path")
        if initialize:
            git("-c", "protocol.allow=never", "-c", "protocol.https.allow=always",
                "submodule", "update", "--init", "--checkout", "--", path, cwd=root)
        require(sub.is_dir() and (sub / ".git").exists(), f"Uninitialized submodule: {path}")
        require(out("rev-parse", "HEAD", cwd=sub) == pin, f"Submodule pin mismatch: {path}")
        require(out("remote", "get-url", "origin", cwd=sub) == url, f"Submodule origin mismatch: {path}")
        rows.extend(inventory(sub, initialize, relative + path + "/", depth + 1))
    return rows


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--initialize", action="store_true")
    parser.add_argument("--output", required=True, type=Path)
    args = parser.parse_args()
    root = Path.cwd().resolve()
    rows = inventory(root, args.initialize)
    # Record source and exact SDK-native tool identity; no qualification reuse claim.
    data = {"schema": 1, "git_inputs": rows,
            "gradle_wrapper_sha256": digest(root / "gradle/wrapper/gradle-wrapper.jar"),
            "gradle_properties_sha256": digest(root / "gradle/wrapper/gradle-wrapper.properties"),
            "java_version": subprocess.run(["java", "-version"], check=True, capture_output=True, text=True).stderr,
            "runner_os": os.environ.get("RUNNER_OS"), "runner_arch": os.environ.get("RUNNER_ARCH"),
            "native_toolchain": native_toolchain(sdk_root(os.environ))}
    args.output.write_text(json.dumps(data, sort_keys=True, indent=2) + "\n")


if __name__ == "__main__":
    try:
        main()
    except (Refusal, OSError, ValueError, subprocess.SubprocessError) as error:
        raise SystemExit(f"BUILD INPUT REFUSED: {error}") from error
