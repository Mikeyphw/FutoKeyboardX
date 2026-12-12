"""Fail-closed upstream integration. Never execute candidate code in the publish job."""
import argparse
import hashlib
import json
import os
import re
import subprocess
import sys
from pathlib import Path

ORIGIN = "https://github.com/Mikeyphw/FutoKeyboardX.git"
UPSTREAM = "https://github.com/futo-org/android-keyboard.git"
BASE = "refs/remotes/origin/custom"
MIRROR = "refs/remotes/origin/upstream-mirror"
NEXT = "refs/futox/upstream"
CANDIDATE = "refs/heads/futox-sync-candidate"
LOCK = "futox/upstream-base.txt"
PROTECTED = ("LICENSE.md", "NOTICE", ".gitmodules", ".github/workflows", "futox",
             "config/delivery-required-ci.json", "lint.xml", "java/lint-baseline.xml",
             "build.gradle", "voiceinput-shared/build.gradle", "settings.gradle",
             "gradle.properties", "gradle", "gradlew", "gradlew.bat")
OID = re.compile(r"[0-9a-f]{40}\Z")


class Refusal(RuntimeError):
    pass


def require(condition, message):
    if not condition:
        raise Refusal(message)


def git(*args, cwd=None, env=None, check=True, data=None):
    result = subprocess.run(
        ["git", *args], cwd=cwd, env=env, input=data,
        capture_output=True, check=False,
    )
    if check and result.returncode:
        raise Refusal(f"git {args[0]} failed ({result.returncode}): "
                      f"{result.stderr.decode(errors='replace').strip()}")
    return result


def out(*args, cwd=None, env=None):
    return git(*args, cwd=cwd, env=env).stdout.decode().strip()


def sha(ref):
    value = out("rev-parse", "--verify", f"{ref}^{{commit}}")
    require(OID.fullmatch(value), "Invalid object identity")
    return value


def tree(ref):
    return out("rev-parse", "--verify", f"{ref}^{{tree}}")


def ancestor(old, new):
    result = git("merge-base", "--is-ancestor", old, new, check=False)
    require(result.returncode in (0, 1), "Ancestry could not be established")
    return result.returncode == 0


def lock(ref):
    value = out("show", f"{ref}:{LOCK}")
    require(OID.fullmatch(value), "Invalid upstream lock")
    return value


def digest(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def check_base(base, mirror, upstream):
    require(out("rev-parse", "--is-shallow-repository") == "false", "Full history required")
    require(lock(base) == mirror, "Mirror does not match custom's recorded upstream")
    require(ancestor(mirror, base), "Custom does not contain the recorded upstream")
    require(ancestor(mirror, upstream), "Upstream history rewrite; review required")
    changes = git("diff", "--name-only", "-z", mirror, upstream, "--").stdout.split(b"\0")
    for raw in filter(None, changes):
        path = os.fsdecode(raw)
        require(not any(path == p or path.startswith(p + "/") for p in PROTECTED),
                f"Protected upstream change requires review: {path}")
    return upstream != mirror


def refresh():
    # actions/checkout uses the canonical URL without the optional .git suffix.
    allowed = {ORIGIN, ORIGIN.removesuffix(".git")}
    require(out("remote", "get-url", "origin") in allowed, "Wrong fetch origin")
    require(out("remote", "get-url", "--push", "origin") in allowed, "Wrong push origin")
    # '+' is only for disposable local tracking refs; no remote force push.
    git("fetch", "--no-tags", "origin", "+refs/heads/custom:" + BASE,
        "+refs/heads/upstream-mirror:" + MIRROR)
    git("fetch", "--no-tags", UPSTREAM, "+refs/heads/master:" + NEXT)
    return sha(BASE), sha(MIRROR), sha(NEXT)


def expected_tree(base, upstream):
    """Compute the merge in a private index, replacing only the upstream lock."""
    import tempfile
    result = git("merge-tree", "--write-tree", base, upstream, check=False)
    if result.returncode:
        raise Refusal("Upstream replay conflict:\n" + result.stdout.decode(errors="replace"))
    merged = result.stdout.decode().splitlines()[0]
    with tempfile.TemporaryDirectory(prefix="futox-index-") as tmp:
        env = dict(os.environ, GIT_INDEX_FILE=str(Path(tmp) / "index"))
        git("read-tree", merged, env=env)
        blob = git("hash-object", "-w", "--stdin", data=(upstream + "\n").encode()).stdout.decode().strip()
        git("update-index", "--cacheinfo", f"100644,{blob},{LOCK}", env=env)
        return out("write-tree", env=env)


def prepare(base, mirror, upstream, dest):
    require(not dest.exists(), "Candidate output already exists")
    if not check_base(base, mirror, upstream):
        return None
    # merge-tree uses Git's three-way replay of the cumulative custom delta.
    merged = expected_tree(base, upstream)
    env = dict(os.environ, GIT_AUTHOR_NAME="FutoKeyboardX sync", GIT_AUTHOR_EMAIL="41898282+github-actions[bot]@users.noreply.github.com",
               GIT_COMMITTER_NAME="FutoKeyboardX sync", GIT_COMMITTER_EMAIL="41898282+github-actions[bot]@users.noreply.github.com")
    candidate = git("commit-tree", merged, "-p", base, "-p", upstream,
                    data=f"sync: integrate upstream {upstream}\n".encode(), env=env).stdout.decode().strip()
    dest.mkdir(parents=True)
    git("update-ref", CANDIDATE, candidate, "0" * 40)
    try:
        bundle = dest / "candidate.bundle"
        git("bundle", "create", str(bundle.resolve()), CANDIDATE, "^" + base)
        receipt = {"schema": 1, "base": base, "mirror": mirror, "upstream": upstream,
                   "candidate": candidate, "tree": merged, "bundle_sha256": digest(bundle)}
        (dest / "candidate.json").write_text(json.dumps(receipt, sort_keys=True) + "\n")
        return receipt
    finally:
        git("update-ref", "-d", CANDIDATE, candidate)


def import_candidate(dest, base, mirror, upstream):
    receipt = json.loads((dest / "candidate.json").read_text())
    require(set(receipt) == {"schema", "base", "mirror", "upstream", "candidate", "tree", "bundle_sha256"}
            and receipt["schema"] == 1, "Invalid candidate receipt")
    require(all(OID.fullmatch(receipt[k]) for k in ("base", "mirror", "upstream", "candidate", "tree")), "Invalid receipt object")
    require((receipt["base"], receipt["mirror"], receipt["upstream"]) == (base, mirror, upstream),
            "Source refs changed; candidate stale")
    bundle = dest / "candidate.bundle"
    require(digest(bundle) == receipt["bundle_sha256"], "Candidate bundle digest mismatch")
    require(check_base(base, mirror, upstream), "No upstream change")
    git("bundle", "verify", str(bundle.resolve()))
    heads = out("bundle", "list-heads", str(bundle.resolve())).splitlines()
    require(heads == [f"{receipt['candidate']} {CANDIDATE}"], "Unexpected bundle refs")
    require(git("show-ref", "--verify", "--quiet", CANDIDATE, check=False).returncode == 1,
            "Candidate ref already present; use a fresh qualification checkout")
    git("fetch", "--no-tags", str(bundle.resolve()), CANDIDATE + ":" + CANDIDATE)
    candidate = sha(CANDIDATE)
    try:
        require(candidate == receipt["candidate"], "Candidate commit mismatch")
        require(out("rev-list", "--parents", "-n", "1", candidate).split() == [candidate, base, upstream], "Candidate ancestry mismatch")
        require(tree(candidate) == receipt["tree"] == expected_tree(base, upstream), "Candidate tree replay mismatch")
        require(lock(candidate) == upstream, "Candidate upstream lock mismatch")
        return receipt
    finally:
        git("update-ref", "-d", CANDIDATE, candidate)


def publish(receipt, *, remote="origin", env=None):
    # Exact compare-and-swap, with independently proven fast-forward ancestry.
    # The lease cannot authorize a history rewrite: both updates are descendants.
    require(ancestor(receipt["base"], receipt["candidate"])
            and ancestor(receipt["mirror"], receipt["upstream"]), "Non-fast-forward publication")
    git("push", "--atomic",
        f"--force-with-lease=refs/heads/custom:{receipt['base']}",
        f"--force-with-lease=refs/heads/upstream-mirror:{receipt['mirror']}", remote,
        f"{receipt['candidate']}:refs/heads/custom", f"{receipt['upstream']}:refs/heads/upstream-mirror", env=env)


def context():
    require(os.environ.get("GITHUB_ACTIONS") == "true", "Hosted workflow required")
    require(os.environ.get("GITHUB_REPOSITORY") == "Mikeyphw/FutoKeyboardX"
            and os.environ.get("GITHUB_REPOSITORY_ID") == "1493278358", "Wrong workflow repository")
    require(os.environ.get("GITHUB_REF") == "refs/heads/custom", "Wrong sync branch")
    require(os.environ.get("GITHUB_EVENT_NAME") in ("schedule", "workflow_dispatch"), "Wrong sync event")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("action", choices=["prepare", "import", "publish"])
    parser.add_argument("directory", type=Path)
    parser.add_argument("--expected-candidate")
    args = parser.parse_args()
    context()
    base, mirror, upstream = refresh()
    require(base == os.environ.get("GITHUB_SHA"), "Workflow base advanced; rerun from current custom")
    if args.action == "prepare":
        receipt = prepare(base, mirror, upstream, args.directory)
        with open(os.environ["GITHUB_OUTPUT"], "a", encoding="utf-8") as stream:
            stream.write(f"changed={'true' if receipt else 'false'}\n")
            if receipt:
                stream.write(f"candidate={receipt['candidate']}\n")
        print(json.dumps(receipt or {"status": "UP_TO_DATE", "upstream": upstream}, sort_keys=True))
        return
    receipt = import_candidate(args.directory, base, mirror, upstream)
    require(args.expected_candidate == receipt["candidate"], "Workflow candidate mismatch")
    if args.action == "import":
        print(json.dumps(receipt, sort_keys=True))
        return
    token = os.environ.pop("FUTOX_PUSH_TOKEN", "")
    require(token, "Missing authorized workflow token")
    import base64
    header = base64.b64encode(("x-access-token:" + token).encode()).decode()
    # Credential is scoped to this one native Git invocation and never written to disk.
    env = dict(os.environ, GIT_CONFIG_COUNT="1", GIT_CONFIG_KEY_0="http.https://github.com/.extraheader",
               GIT_CONFIG_VALUE_0="AUTHORIZATION: basic " + header)
    publish(receipt, env=env)
    print(json.dumps({"status": "INTEGRATED", **receipt}, sort_keys=True))


if __name__ == "__main__":
    try:
        main()
    except (Refusal, OSError, ValueError, KeyError, TypeError) as error:
        print(f"SYNC REFUSED: {error}", file=sys.stderr)
        sys.exit(1)
