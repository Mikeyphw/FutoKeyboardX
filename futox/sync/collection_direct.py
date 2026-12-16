"""Execute the exact prepared APK pair on the admitted disposable emulator."""
import argparse
import hashlib
import json
import os
import re
import subprocess
from pathlib import Path

from collection_instrumentation import CLASS, EXPECTED
from collection_profiles import selected
from emulator_admission import identity, verify as verify_admission, SERIAL

APP = "org.futo.inputmethod.latin.unstable"
TEST = "org.futo.inputmethod.latin.tests"
RUNNER = TEST + "/androidx.test.runner.AndroidJUnitRunner"
PACKAGES = (APP, TEST)
TIMEOUT = 2400
SHA = re.compile(r"[0-9a-f]{64}")


def require(condition, message):
    if not condition:
        raise ValueError(message)


def digest(path):
    require(path.is_file() and not path.is_symlink(), "Missing or unsafe evidence file")
    h = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            h.update(chunk)
    return h.hexdigest()


def write_json(path, value):
    with path.open("x", encoding="utf-8") as stream:
        json.dump(value, stream, sort_keys=True, indent=2)
        stream.write("\n")


def pair(evidence, apk_root=Path('.')):
    result = {}
    paths = [Path("build/outputs/apk/unstable/debug"),
             Path("build/outputs/apk/androidTest/unstable/debug")]
    lines = (evidence / "apk-pair.txt").read_text().splitlines()
    require(len(lines) == 4 and SHA.fullmatch(lines[0].lower()) and
            lines[0].lower() == lines[1].lower(), "Invalid prepared signing receipt")
    for package, directory, line in zip(PACKAGES, paths, lines[2:]):
        files = sorted((apk_root / directory).glob("*.apk"))
        require(len(files) == 1, "Expected one APK per package")
        apk = files[0]
        hash_ = digest(apk)
        relative = apk.relative_to(apk_root).as_posix()
        require(line == hash_ + "  " + relative, "Prepared APK identity mismatch")
        result[package] = {"path": relative, "sha256": hash_, "signer": lines[0].lower()}
    return result


def parse(raw, expected=EXPECTED):
    """Verify actual AndroidJUnitRunner status bundles, in execution order."""
    expected = set(expected)
    require(expected and expected <= EXPECTED, 'Invalid expected roster')
    started, passed, fields = [], [], {}
    active = None
    terminal = False
    final = []
    summaries = []
    for line in raw.splitlines():
        m = re.fullmatch(r"INSTRUMENTATION_STATUS: ([^=]+)=(.*)", line)
        if m:
            require(not terminal and not final and m[1] not in fields, "Unexpected status field")
            fields[m[1]] = m[2]
        elif line.startswith("INSTRUMENTATION_STATUS_CODE:"):
            m = re.fullmatch(r"INSTRUMENTATION_STATUS_CODE: (-?\d+)", line)
            require(m and not terminal and not final, "Invalid status code")
            code = int(m[1])
            name = fields.get("test")
            require(code in (0, 1) and fields.get("class") == CLASS and name in expected,
                    "Failed, skipped or unexpected test")
            require(fields.get("numtests") == str(len(expected)), "Wrong reported test count")
            current = fields.get("current")
            if code == 1:
                require(active is None and name not in started and current == str(len(started) + 1),
                        "Duplicate or out-of-order test start")
                started.append(name)
                active = name
            else:
                require(active == name and name not in passed and current == str(len(started)),
                        "Unmatched test completion")
                passed.append(name)
                active = None
            fields = {}
        elif line.startswith("INSTRUMENTATION_RESULT:"):
            require(not fields and not final and active is None, "Unexpected terminal result")
            require(line.startswith("INSTRUMENTATION_RESULT: stream=") and not terminal,
                    "Unexpected result field")
            terminal = True
        elif line.startswith("INSTRUMENTATION_CODE:"):
            require(terminal and not final and not fields, "Invalid terminal code")
            final.append(line)
        elif re.fullmatch(r"\s*OK \(\d+ tests?\)\s*", line):
            require(terminal and not final, "Summary outside terminal result")
            summaries.append(line.strip())
        elif line.startswith("INSTRUMENTATION_"):
            raise ValueError("Unexpected instrumentation protocol marker")
    require(not fields and active is None and set(started) == set(passed) == expected and
            len(started) == len(passed) == len(expected) and started == passed and
            final == ["INSTRUMENTATION_CODE: -1"] and summaries == [f"OK ({len(expected)} {'test' if len(expected) == 1 else 'tests'})"],
            "Incomplete or inconsistent exact test roster")
    return passed


def adb(*args, timeout=30, serial=True):
    executable = str(Path(os.environ["ANDROID_HOME"]) / "platform-tools/adb")
    return subprocess.run([executable, *(["-s", SERIAL] if serial else []), *args],
                          stdout=subprocess.PIPE, stderr=subprocess.PIPE,
                          text=True, errors="replace", timeout=timeout, check=False)


def output(result):
    require(result.returncode == 0 and not result.stderr.strip(), "ADB command failed")
    return result.stdout.replace("\r", "")


def verify_device(command):
    lines = output(command("devices", serial=False)).strip().splitlines()
    require(lines == ["List of devices attached", SERIAL + "\tdevice"], "Wrong device roster")
    props = {"ro.kernel.qemu": "1", "ro.build.version.sdk": str(selected()[1].api),
             "ro.product.cpu.abi": "x86_64", "sys.boot_completed": "1"}
    for key, value in props.items():
        require(output(command("shell", "getprop", key)).strip() == value, "Wrong device property")
    require(output(command("shell", "id", "-u")).strip() == "2000", "Wrong shell UID")
    fingerprint = output(command("shell", "getprop", "ro.build.fingerprint")).strip()
    require(0 < len(fingerprint) < 512 and "\n" not in fingerprint, "Invalid fingerprint")
    return fingerprint


def installed_path(raw):
    lines = raw.strip().splitlines()
    require(len(lines) == 1 and re.fullmatch(r"package:/data/app/[A-Za-z0-9_./+=~-]+/base\.apk", lines[0]),
            "Missing, split or unexpected installed package path")
    path = lines[0].removeprefix("package:")
    require(".." not in path.split("/"), "Unsafe installed path")
    return path


def installed_hash(raw, path):
    fields = raw.strip().split()
    require(len(fields) == 2 and fields[1] == path and SHA.fullmatch(fields[0]), "Invalid installed hash output")
    return fields[0]


def snapshot(command, directory, phase, expected):
    result = {}
    for package in PACKAGES:
        raw = output(command("shell", "pm", "path", package))
        path = installed_path(raw)
        hashed = output(command("shell", "sha256sum", path, timeout=120))
        with (directory / f"{phase}-{package}.path").open("x") as f:
            f.write(raw)
        with (directory / f"{phase}-{package}.sha256").open("x") as f:
            f.write(hashed)
        hash_ = installed_hash(hashed, path)
        require(hash_ == expected[package]["sha256"], "Installed APK differs from prepared bytes")
        result[package] = {"path": path, "sha256": hash_}
    return result


def replay_snapshot(directory, phase, expected):
    result = {}
    for package in PACKAGES:
        path = installed_path((directory / f"{phase}-{package}.path").read_text())
        hash_ = installed_hash((directory / f"{phase}-{package}.sha256").read_text(), path)
        require(hash_ == expected[package]["sha256"], "Installed hash evidence mismatch")
        result[package] = {"path": path, "sha256": hash_}
    return result


def instrumentation_args(name=None):
    require(name is None or name in EXPECTED, "Unknown scenario")
    selector = CLASS if name is None else CLASS + "#" + name
    return ("shell", "am", "instrument", "-w", "-r", "-e", "class", selector,
            "-e", "futoxHostedEmulator", "true", "-e", "futoxCompatibilityProfile", selected()[0], RUNNER)


def prepare_execution(evidence, attempt, *, command=adb):
    binding = identity(attempt)
    verify_admission(evidence / f"attempt-{attempt}" / "admission", attempt)
    expected = pair(evidence)
    directory = evidence / "direct-execution"
    directory.mkdir()
    fingerprint = verify_device(command)
    require(fingerprint == (evidence / f"attempt-{attempt}" / "device.txt").read_text().strip(),
            "Admitted device fingerprint changed")
    for package in PACKAGES:
        listing = output(command("shell", "pm", "list", "packages", package))
        require(not listing.strip(), "Unexpected preinstalled test package")
    for package in PACKAGES:
        result = command("install", "-t", expected[package]["path"], timeout=180)
        with (directory / f"install-{package}.txt").open("x") as f:
            f.write(result.stdout + result.stderr)
        # adb may report the transfer mode before Success.
        require(output(result).strip().splitlines()[-1:] == ["Success"], "APK installation failed")
    runners = output(command("shell", "pm", "list", "instrumentation", APP))
    with (directory / "runner.txt").open("x") as f:
        f.write(runners)
    require(runners.strip().splitlines() == [f"instrumentation:{RUNNER} (target={APP})"],
            "Unexpected instrumentation target or runner")
    before = snapshot(command, directory, "before", expected)
    require(pair(evidence) == expected, "Host APK bytes changed before execution")
    return binding, expected, directory, fingerprint, before


def run(evidence, attempt, *, command=adb):
    binding, expected, directory, fingerprint, before = prepare_execution(evidence, attempt, command=command)
    args = instrumentation_args()
    try:
        result = command(*args, timeout=TIMEOUT)
    except subprocess.TimeoutExpired as exc:
        # Retain partial protocol evidence, but never authorize a timed-out campaign.
        for filename, value in (("stdout.txt", exc.stdout), ("stderr.txt", exc.stderr)):
            with (directory / filename).open("xb") as f:
                f.write(value if isinstance(value, bytes) else (value or "").encode())
        raise
    with (directory / "stdout.txt").open("x", encoding="utf-8") as f:
        f.write(result.stdout)
    with (directory / "stderr.txt").open("x", encoding="utf-8") as f:
        f.write(result.stderr)
    write_json(directory / "process.json", {"args": list(args), "returncode": result.returncode})
    after = snapshot(command, directory, "after", expected)
    require(before == after and pair(evidence) == expected, "APK continuity failure")
    require(verify_device(command) == fingerprint, "Device changed during execution")
    require(result.returncode == 0 and not result.stderr.strip(), "Instrumentation command failed")
    passed = parse(result.stdout)
    data = dict(binding, fingerprint=fingerprint, apks=expected, before=before, after=after,
                passed=passed, raw_sha256=digest(directory / "stdout.txt"))
    write_json(directory / "receipt.json", data)
    print("DIRECT_INSTRUMENTATION_EXECUTED", len(passed))


def verify(evidence, attempt):
    binding = identity(attempt)
    verify_admission(evidence / f"attempt-{attempt}" / "admission", attempt)
    directory = evidence / "direct-execution"
    data = json.loads((directory / "receipt.json").read_text())
    require(all(data.get(k) == v for k, v in binding.items()), "Wrong execution identity")
    require(data.get("fingerprint") == (evidence / f"attempt-{attempt}" / "device.txt").read_text().strip(),
            "Fingerprint evidence mismatch")
    expected = pair(evidence)
    require(data.get("apks") == expected, "APK evidence mismatch")
    for package in PACKAGES:
        require((directory / f"install-{package}.txt").read_text().strip().splitlines()[-1:] == ["Success"],
                "Installation evidence missing")
    require((directory / "runner.txt").read_text().strip().splitlines() ==
            [f"instrumentation:{RUNNER} (target={APP})"], "Invalid runner evidence")
    before = replay_snapshot(directory, "before", expected)
    after = replay_snapshot(directory, "after", expected)
    require(before == after == data.get("before") == data.get("after"), "Installed continuity evidence mismatch")
    process = json.loads((directory / "process.json").read_text())
    require(process == {"args": list(instrumentation_args()), "returncode": 0}, "Invalid process receipt")
    require(not (directory / "stderr.txt").read_text().strip(), "Unexpected instrumentation stderr")
    require(digest(directory / "stdout.txt") == data.get("raw_sha256"), "Raw instrumentation evidence changed")
    passed = parse((directory / "stdout.txt").read_text())
    require(passed == data.get("passed"), "Roster receipt mismatch")
    print("DIRECT_INSTRUMENTATION_VERIFIED", len(passed))


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("mode", choices=("run", "verify"))
    parser.add_argument("evidence", type=Path)
    parser.add_argument("attempt", type=int)
    args = parser.parse_args()
    (run if args.mode == "run" else verify)(args.evidence, args.attempt)
