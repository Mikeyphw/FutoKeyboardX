"""Verify separately collected physical-device lab evidence without mutating a device.

A successful check validates the recorded evidence only. It cannot attest
that the reported device is genuine or that a human observed the run.
"""
import argparse
import re
import subprocess
from pathlib import Path

import collection_direct as direct
from collection_evidence import read_json, files, verify_apks
from collection_profiles import FULL


def require(condition, message):
    if not condition:
        raise ValueError(message)


def properties(path):
    result = {}
    for line in path.read_text().splitlines():
        key, separator, value = line.partition("=")
        require(separator and key not in result, "Malformed device properties")
        result[key] = value
    require(set(result) == {"ro.kernel.qemu", "ro.build.version.sdk", "ro.product.cpu.abi",
                           "ro.build.fingerprint", "ro.product.model"},
            "Missing or unexpected device identity fields")
    require(result["ro.kernel.qemu"] in ("", "0")
            and result["ro.build.version.sdk"] in ("35", "36")
            and result["ro.product.cpu.abi"] == "arm64-v8a"
            and bool(result["ro.build.fingerprint"]) and bool(result["ro.product.model"]),
            "Recorded device is not an eligible physical ARM64 API 35/36 device")
    return result


def verify(bundle, lab, manifest_sha, output):
    require(re.fullmatch(r"[0-9a-f]{64}", manifest_sha), "Missing trusted hosted manifest digest")
    manifest_path = bundle / "manifest.json"
    require(direct.digest(manifest_path) == manifest_sha, "Hosted APK bundle manifest mismatch")
    manifest = read_json(manifest_path)
    require(files(bundle, skip_manifest=True) == manifest["files"], "Hosted artifact inventory mismatch")
    binding = manifest["binding"]
    source = subprocess.check_output(["git", "rev-parse", "HEAD"], text=True, timeout=10).strip()
    tree = subprocess.check_output(["git", "rev-parse", "HEAD^{tree}"], text=True, timeout=10).strip()
    require(binding["source"] == source and binding["tree"] == tree, "Wrong source checkout")
    record = read_json(lab / "lab.json")
    require(record == {"schema": 1, "source": source, "tree": tree,
                       "manifest_sha256": manifest_sha, "synthetic_data_only": True,
                       "operator_confirmed_disposable_device": True},
            "Incomplete physical lab declaration")
    device = properties(lab / "device-before.properties")
    require(device == properties(lab / "device-after.properties"), "Recorded device changed")
    pair = direct.pair(bundle / "collection-evidence", bundle)
    verify_apks(bundle, pair)
    cases = lab / "cases"
    require(sorted(p.name for p in cases.iterdir()) == list(FULL), "Missing or extra physical scenario")
    inventory_before = files(lab)
    initial = direct.replay_snapshot(lab, "before", pair)
    for name in FULL:
        case = cases / name
        require(case.is_dir() and not case.is_symlink(), "Unsafe scenario directory")
        process = read_json(case / "process.json")
        require(process == {"name": name, "returncode": 0, "timed_out": False},
                "Failed or missing physical process result")
        require(not (case / "stderr.txt").read_text().strip(), "Physical transport failure")
        require(direct.parse((case / "stdout.txt").read_text(), {name}) == [name],
                "Wrong physical scenario result")
        require(direct.replay_snapshot(case, "before", pair) == initial
                and direct.replay_snapshot(case, "after", pair) == initial,
                "Physical installed APK continuity mismatch")
    require(direct.replay_snapshot(lab, "after", pair) == initial, "Final physical APK continuity mismatch")
    require(files(lab) == inventory_before, "Physical evidence changed while verifying")
    direct.write_json(output, {"schema": 1, "source": source, "tree": tree,
                               "manifest_sha256": manifest_sha, "device": device,
                               "scenarios": list(FULL), "files": inventory_before,
                               "status": "PHYSICAL_LAB_EVIDENCE_VERIFIED",
                               "physical_device_attestation": False,
                               "release_qualified": False})
    print("PHYSICAL_LAB_EVIDENCE_VERIFIED", len(FULL))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("bundle", type=Path)
    parser.add_argument("lab", type=Path)
    parser.add_argument("manifest_sha")
    parser.add_argument("receipt", type=Path)
    args = parser.parse_args()
    verify(args.bundle, args.lab, args.manifest_sha, args.receipt)
