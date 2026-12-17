"""HF18: exactly one invocation per scenario, with verified reset boundaries."""
import argparse
import json
import re
import subprocess
import time
from pathlib import Path

import collection_direct as direct
from collection_instrumentation import EXPECTED
from collection_profiles import selected as selected_profile
from collection_recovery import plan as recovery_plan
from emulator_admission import healthy, identity, verify as verify_admission

ROSTER = tuple(sorted(EXPECTED))


def roster():
    recovery = recovery_plan()
    if recovery is not None:
        require(selected_profile()[0] == "api35", "Recovery is API 35 only")
        return tuple(recovery["scenarios"])
    return selected_profile()[1].roster
CASE_TIMEOUT = 180
RTL_CASE_TIMEOUT = 300  # Four independent locale/IME sessions in one existing scenario.
CAMPAIGN_TIMEOUT = 7200


def case_timeout(name):
    return RTL_CASE_TIMEOUT if name == "privateSearchRtlDirectionAndQueryIntegrity" else CASE_TIMEOUT

IME_COMPONENT = re.compile(r"[A-Za-z0-9_.$]+/[A-Za-z0-9_.$]+")


def require(condition, message):
    if not condition:
        raise ValueError(message)


def load(path):
    return json.loads(path.read_text())


def enabled_imes(command):
    raw = direct.output(command("shell", "ime", "list", "-s"))
    names = raw.strip().splitlines()
    require(names and len(names) == len(set(names)) and
            all(IME_COMPONENT.fullmatch(name) for name in names), "Invalid enabled IME roster")
    return sorted(names)


def default_ime(command):
    value = direct.output(command("shell", "settings", "get", "secure", "default_input_method")).strip()
    require(IME_COMPONENT.fullmatch(value), "No valid baseline default IME")
    return value


def validate_baseline(baseline):
    names = baseline.get("enabled")
    selected = baseline.get("default")
    require(isinstance(names, list) and names == sorted(set(names)) and
            all(IME_COMPONENT.fullmatch(name) and name.split("/")[0] not in direct.PACKAGES
                for name in names) and selected in names, "Invalid system IME baseline")


def baseline_ime(command):
    result = {"enabled": enabled_imes(command), "default": default_ime(command)}
    validate_baseline(result)
    return result


def reset_device(command, baseline, fingerprint, *, sleep=time.sleep):
    """Restore the isolated hosted device, not a physical or shared device."""
    validate_baseline(baseline)
    _, profile = selected_profile()
    size = f"{profile.width}x{profile.height}"
    density, rotation = str(profile.density), str(profile.rotation)
    require(direct.verify_device(command) == fingerprint, "Device identity changed before reset")
    require(direct.output(command("shell", "am", "get-current-user")).strip() == "0",
            "Unexpected Android user")
    # Restore the non-Futo keyboard before stopping or clearing either package.
    current_ime = default_ime(command)
    if current_ime != baseline["default"]:
        require(current_ime.split("/")[0] in direct.PACKAGES, "Unrelated default IME changed")
        direct.output(command("shell", "ime", "set", baseline["default"]))
    for name in enabled_imes(command):
        if name.split("/")[0] in direct.PACKAGES:
            direct.output(command("shell", "ime", "disable", name))
    require(baseline_ime(command) == baseline, "Enabled/default IME baseline not restored")
    for pkg in direct.PACKAGES:
        direct.output(command("shell", "am", "force-stop", "--user", "0", pkg))
        require(direct.output(command("shell", "pm", "clear", "--user", "0", pkg,
                                      timeout=45)).strip() == "Success", "Package data clear refused")
    for pkg in direct.PACKAGES:
        p = command("shell", "pidof", pkg)
        require(p.returncode == 1 and not p.stdout.strip() and not p.stderr.strip(),
                "Package process still present after reset")
    for args in (("input", "keyevent", "KEYCODE_WAKEUP"), ("wm", "dismiss-keyguard"),
                 ("cmd", "statusbar", "collapse"), ("wm", "size", size),
                 ("wm", "density", density), ("wm", "user-rotation", "lock", rotation),
                 ("settings", "put", "system", "font_scale", profile.font),
                 ("settings", "put", "system", "screen_off_timeout", "1800000"),
                 ("svc", "power", "stayon", "true"), ("svc", "wifi", "disable"),
                 ("svc", "data", "disable")):
        direct.output(command("shell", *args))
    for key in ("window_animation_scale", "transition_animation_scale", "animator_duration_scale"):
        direct.output(command("shell", "settings", "put", "global", key, "0"))
        require(direct.output(command("shell", "settings", "get", "global", key)).strip()
                in ("0", "0.0"), "Animation scale reset refused")
    for key, value in (("font_scale", profile.font), ("screen_off_timeout", "1800000"),
                       ("accelerometer_rotation", "0"), ("user_rotation", rotation)):
        require(direct.output(command("shell", "settings", "get", "system", key)).strip() == value,
                "System setting reset refused: " + key)
    for key, value in (("size", size), ("density", density)):
        lines = direct.output(command("shell", "wm", key)).strip().splitlines()
        require(lines and lines[-1] in (f"Physical {key}: {value}", f"Override {key}: {value}"),
                "Display reset refused")
    require(direct.output(command("shell", "settings", "get", "global",
                                  "wifi_on")).strip() == "0", "Wi-Fi reset refused")
    require(direct.output(command("shell", "settings", "get", "global",
                                  "mobile_data")).strip() in ("0", "null"), "Mobile data reset refused")
    require(re.fullmatch(r"[1-9][0-9]*", direct.output(command(
        "shell", "settings", "get", "global", "stay_on_while_plugged_in")).strip()),
        "Stay-on reset refused")
    start = direct.output(command("shell", "am", "start", "-W", "-a",
                                  "android.settings.SETTINGS", timeout=45))
    require(re.search(r"(?m)^\s*Status:\s*ok\s*$", start), "Foreground probe launch refused")
    consecutive = 0
    for index in range(12):
        windows = direct.output(command("shell", "dumpsys", "window"))
        power = direct.output(command("shell", "dumpsys", "power"))
        consecutive = consecutive + 1 if healthy(windows, power) else 0
        if consecutive == 3:
            break
        if index != 11:
            sleep(2)
    require(consecutive == 3, "Foreground reset not healthy")
    require(baseline_ime(command) == baseline, "IME state changed during reset")
    require(direct.verify_device(command) == fingerprint, "Device identity changed after reset")


def record_reset(path, command, baseline, fingerprint, *, sleep=time.sleep):
    trace = []
    def record(*args, **kwargs):
        p = command(*args, **kwargs)
        trace.append({"args": list(args), "kwargs": kwargs, "returncode": p.returncode,
                      "stdout": p.stdout, "stderr": p.stderr})
        return p
    status = "FAIL"
    try:
        reset_device(record, baseline, fingerprint, sleep=sleep)
        status = "PASS"
    finally:
        direct.write_json(path, {"status": status, "commands": trace})


def verify_reset(path, baseline, fingerprint):
    data = load(path)
    require(data.get("status") == "PASS" and isinstance(data.get("commands"), list),
            "Reset evidence is not successful")
    trace = iter(data["commands"])
    def replay(*args, **kwargs):
        entry = next(trace, None)
        require(entry is not None and entry.get("args") == list(args) and
                entry.get("kwargs") == kwargs, "Reset trace command mismatch")
        require(type(entry.get("returncode")) is int and
                isinstance(entry.get("stdout"), str) and isinstance(entry.get("stderr"), str),
                "Invalid reset trace")
        return subprocess.CompletedProcess(args, entry["returncode"], entry["stdout"], entry["stderr"])
    reset_device(replay, baseline, fingerprint, sleep=lambda _: None)
    require(next(trace, None) is None, "Unexpected trailing reset evidence")


def outcome(raw, stderr, rc, timed_out, name):
    if timed_out:
        return "TIMEOUT"
    if rc != 0 or stderr.strip():
        return "FAIL_TRANSPORT"
    try:
        direct.parse(raw, {name})
    except ValueError:
        return "FAIL_PROTOCOL"
    return "PASS"


def run_case(directory, name, command):
    args = direct.instrumentation_args(name)
    timed_out = False
    started = time.monotonic_ns()
    try:
        p = command(*args, timeout=case_timeout(name))
        raw, stderr, rc = p.stdout, p.stderr, p.returncode
    except subprocess.TimeoutExpired as exc:
        timed_out = True
        raw, stderr, rc = exc.stdout or "", exc.stderr or "", 124
    raw = raw.decode("utf-8", "replace") if isinstance(raw, bytes) else raw
    stderr = stderr.decode("utf-8", "replace") if isinstance(stderr, bytes) else stderr
    elapsed = time.monotonic_ns() - started
    for filename, text in (("stdout.txt", raw), ("stderr.txt", stderr)):
        with (directory / filename).open("x", encoding="utf-8") as f:
            f.write(text)
    record = {"name": name, "args": list(args), "timeout": case_timeout(name), "timed_out": timed_out,
              "returncode": rc, "elapsed_ns": elapsed, "status": outcome(raw, stderr, rc, timed_out, name),
              "stdout_sha256": direct.digest(directory / "stdout.txt"),
              "stderr_sha256": direct.digest(directory / "stderr.txt")}
    direct.write_json(directory / "process.json", record)
    return record


def verify_case(directory, name):
    record = load(directory / "process.json")
    require(record.get("name") == name and record.get("args") == list(direct.instrumentation_args(name))
            and record.get("timeout") == case_timeout(name) and type(record.get("returncode")) is int
            and type(record.get("timed_out")) is bool and type(record.get("elapsed_ns")) is int
            and record["elapsed_ns"] >= 0, "Invalid per-scenario process receipt")
    for filename, field in (("stdout.txt", "stdout_sha256"), ("stderr.txt", "stderr_sha256")):
        require(direct.digest(directory / filename) == record.get(field), "Raw scenario evidence changed")
    raw, stderr = (directory / "stdout.txt").read_text(), (directory / "stderr.txt").read_text()
    status = outcome(raw, stderr, record["returncode"], record["timed_out"], name)
    require(status == record.get("status") == "PASS", "Scenario did not qualify: " + name)
    return record


def run(evidence, attempt, *, command=direct.adb, sleep=time.sleep):
    binding, expected, directory, fingerprint, initial = direct.prepare_execution(
        evidence, attempt, command=command)
    baseline = baseline_ime(command)
    direct.write_json(directory / "baseline-ime.json", baseline)
    cases = directory / "cases"
    cases.mkdir()
    results = []
    started = time.monotonic()
    record_reset(directory / "initial-reset.json", command, baseline, fingerprint, sleep=sleep)
    for name in roster():
        require(time.monotonic() - started + case_timeout(name) <= CAMPAIGN_TIMEOUT, "Campaign budget exhausted")
        case = cases / name
        case.mkdir()
        require(direct.verify_device(command) == fingerprint, "Device changed before scenario")
        before = direct.snapshot(command, case, "before", expected)
        require(before == initial and direct.pair(evidence) == expected, "Pre-scenario APK continuity failure")
        record = run_case(case, name, command)
        # Keep bounded, structural-only diagnostics per case, including timeouts.
        # The global emulator log can roll over before the campaign finishes.
        try:
            diagnostic = command("shell", "logcat", "-d", "-s",
                                 "FutoXCollectionScenario:I", "FutoXPlayback:I", "*:S", timeout=10)
            if diagnostic.returncode == 0:
                lines = diagnostic.stdout.splitlines()[-200:]
                (case / "phase-log.txt").write_text("\n".join(lines) + ("\n" if lines else ""), encoding="utf-8")
        except (OSError, subprocess.TimeoutExpired):
            pass  # Diagnostic capture never changes the case outcome.
        results.append(record)
        print(name, record["status"], flush=True)
        # Assertion/transport failures do not erase evidence or retry a case.
        # Continue only if bytes, device and cleanup remain verifiably intact.
        require(direct.verify_device(command) == fingerprint, "Device changed after scenario")
        after = direct.snapshot(command, case, "after", expected)
        require(after == before and direct.pair(evidence) == expected, "Post-scenario APK continuity failure")
        record_reset(case / "cleanup.json", command, baseline, fingerprint, sleep=sleep)
    final = direct.snapshot(command, directory, "after", expected)
    require(final == initial and direct.pair(evidence) == expected, "Final APK continuity failure")
    require(direct.verify_device(command) == fingerprint, "Device changed after campaign")
    passed = [record["name"] for record in results if record["status"] == "PASS"]
    data = dict(binding, fingerprint=fingerprint, apks=expected, before=initial, after=final,
                baseline=baseline, records=results, passed=passed,
                status="PASS" if passed == list(roster()) else "FAIL")
    direct.write_json(directory / "receipt.json", data)
    require(data["status"] == "PASS", "One or more isolated scenarios failed")


def verify(evidence, attempt, *, apk_root=Path('.')):
    binding = identity(attempt)
    verify_admission(evidence / f"attempt-{attempt}" / "admission", attempt)
    directory = evidence / "direct-execution"
    data = load(directory / "receipt.json")
    require(all(data.get(k) == v for k, v in binding.items()) and data.get("status") == "PASS",
            "Campaign did not qualify or identity changed")
    fingerprint = (evidence / f"attempt-{attempt}" / "device.txt").read_text().strip()
    require(data.get("fingerprint") == fingerprint, "Device evidence mismatch")
    expected = direct.pair(evidence, apk_root)
    require(data.get("apks") == expected, "Prepared APK evidence mismatch")
    for pkg in direct.PACKAGES:
        require((directory / f"install-{pkg}.txt").read_text().strip().splitlines()[-1:] == ["Success"],
                "Installation evidence missing")
    require((directory / "runner.txt").read_text().strip().splitlines() ==
            [f"instrumentation:{direct.RUNNER} (target={direct.APP})"], "Runner evidence mismatch")
    before = direct.replay_snapshot(directory, "before", expected)
    after = direct.replay_snapshot(directory, "after", expected)
    require(before == after == data.get("before") == data.get("after"), "APK continuity mismatch")
    baseline = load(directory / "baseline-ime.json")
    validate_baseline(baseline)
    require(data.get("baseline") == baseline, "IME baseline evidence mismatch")
    verify_reset(directory / "initial-reset.json", baseline, fingerprint)
    cases = directory / "cases"
    require(sorted(p.name for p in cases.iterdir()) == list(roster()), "Wrong isolated scenario roster")
    results = []
    for name in roster():
        case = cases / name
        require(case.is_dir() and not case.is_symlink(), "Unsafe scenario directory")
        require(direct.replay_snapshot(case, "before", expected) ==
                direct.replay_snapshot(case, "after", expected) == before, "Scenario APK evidence mismatch")
        results.append(verify_case(case, name))
        verify_reset(case / "cleanup.json", baseline, fingerprint)
    require(results == data.get("records") and data.get("passed") == list(roster()),
            "Aggregate scenario receipt mismatch")
    print("ISOLATED_INSTRUMENTATION_VERIFIED", len(results))


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("mode", choices=("run", "verify"))
    parser.add_argument("evidence", type=Path)
    parser.add_argument("attempt", type=int)
    args = parser.parse_args()
    (run if args.mode == "run" else verify)(args.evidence, args.attempt)
