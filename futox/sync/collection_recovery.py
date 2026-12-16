"""Recovery is a diagnostic subset only; it can never authorize merging."""
import argparse
import hashlib
import json
import os
import re
import subprocess
from pathlib import Path

from collection_instrumentation import EXPECTED

SMOKE = {"collectionLocalizedResourceFormatting", "privateDocumentProviderTransfersAndRevocation"}


def require(value, message):
    if not value:
        raise ValueError(message)


def requested(raw):
    values = [v for v in re.split(r"[\s,]+", raw.strip()) if v]
    require(len(values) == len(set(values)) and set(values) <= EXPECTED, "Unknown or duplicate scenario")
    return set(values)


def run_info():
    return os.environ["GITHUB_RUN_ID"], os.environ["GITHUB_RUN_ATTEMPT"]


def create_plan(receipt, extras, path):
    names = requested(extras)
    previous = None
    if receipt is not None:
        data = json.loads(receipt.read_text())
        require(data.get("profile", "api35") == "api35" and data.get("status") == "FAIL",
                "Previous receipt is not a failed API 35 campaign")
        records = data.get("records")
        require(isinstance(records, list) and records, "No prior scenario results")
        prior = data.get("source", "")
        require(re.fullmatch(r"[0-9a-f]{40}", prior)
                and subprocess.run(["git", "merge-base", "--is-ancestor", prior, "HEAD"],
                                   timeout=15).returncode == 0,
                "Previous source is not an ancestor")
        observed = {}
        for record in records:
            name, status = record.get("name"), record.get("status")
            require(name in EXPECTED and name not in observed
                    and status in ("PASS", "FAIL_PROTOCOL", "FAIL_TRANSPORT", "TIMEOUT"),
                    "Invalid previous scenario roster")
            observed[name] = status
        failed = {name for name, status in observed.items() if status != "PASS"}
        require(failed or names, "Previous receipt has no failed scenarios")
        # Missing scenarios are not declared passed, but full mode alone runs
        # the mandatory roster. Recovery prioritizes observed failures.
        names |= failed
        previous = {"source": prior, "run": data.get("run"), "attempt": data.get("run_attempt"),
                    "sha256": hashlib.sha256(receipt.read_bytes()).hexdigest()}
    require(names, "Supply a previous failed receipt or explicit scenario names")
    run, attempt = run_info()
    plan = {"schema": 1, "mode": "recovery", "source": os.environ["EXPECTED_SHA"],
            "run": run, "attempt": attempt, "prior": previous, "scenarios": sorted(names | SMOKE)}
    with path.open("x") as stream:
        json.dump(plan, stream, sort_keys=True, indent=2)
        stream.write("\n")
    print("RECOVERY_ONLY", len(plan["scenarios"]), *plan["scenarios"], sep="\n")


def plan():
    mode = os.environ.get("FUTOX_CI_MODE", "full")
    require(mode in ("full", "recovery"), "Invalid instrumentation mode")
    if mode == "full":
        require(not os.environ.get("FUTOX_RECOVERY_PLAN"), "Recovery plan forbidden in full mode")
        return None
    path = Path(os.environ["FUTOX_RECOVERY_PLAN"])
    require(path.is_file() and not path.is_symlink(), "Missing recovery plan")
    value = json.loads(path.read_text())
    run, attempt = run_info()
    require(value.get("schema") == 1 and value.get("mode") == "recovery"
            and value.get("source") == os.environ["EXPECTED_SHA"] and value.get("run") == run
            and value.get("attempt") == attempt, "Wrong recovery identity")
    names = value.get("scenarios")
    require(isinstance(names, list) and names == sorted(set(names))
            and SMOKE <= set(names) <= EXPECTED, "Wrong recovery roster")
    return value


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("output", type=Path)
    parser.add_argument("--previous", type=Path)
    parser.add_argument("--scenarios", default="")
    args = parser.parse_args()
    create_plan(args.previous, args.scenarios, args.output)
