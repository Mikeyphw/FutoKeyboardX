"""Fail-closed foreground admission for the disposable API 35 emulator."""
import argparse
import json
import os
import re
import subprocess
import time
from pathlib import Path
from collection_profiles import selected, settings
from collection_recovery import plan as recovery_plan
import hashlib

SERIAL = "emulator-5554"
PACKAGE = "com.android.settings"
BLOCKED = 42
SAMPLES = 3
MAX_POLLS = 12
INTERVAL = 2


def require(condition, message):
    if not condition:
        raise ValueError(message)


def healthy(windows, power):
    """Require current focus AND focused activity, not merely a displayed activity."""
    focus = re.findall(r"(?m)^\s*mCurrentFocus=(.+)$", windows)
    app = re.findall(r"(?m)^\s*mFocusedApp=(.+)$", windows)
    focus = [value.strip() for value in focus if value.strip() != "null"]
    app = [value.strip() for value in app if value.strip() != "null"]
    component = re.compile(r"\bcom\.android\.settings/[A-Za-z0-9_.$]+(?:\s|\})")
    obstruction = re.compile(r"Application Not Responding|Application Error|ANR|Keyguard|StatusBar|NotificationShade", re.I)
    return (len(focus) == len(app) == 1
            and component.search(focus[0]) is not None
            and component.search(app[0]) is not None
            and not obstruction.search(focus[0])
            and re.search(r"(?m)^\s*mWakefulness=Awake\s*$", power) is not None)


def identity(attempt):
    source = os.environ.get("EXPECTED_SHA", "")
    run = os.environ.get("GITHUB_RUN_ID", "")
    run_attempt = os.environ.get("GITHUB_RUN_ATTEMPT", "")
    require(os.environ.get("GITHUB_ACTIONS") == "true" and
            os.environ.get("RUNNER_OS") == "Linux" and not os.environ.get("TERMUX_VERSION"),
            "Hosted Linux only")
    require(re.fullmatch(r"[0-9a-f]{40}", source) and
            all(re.fullmatch(r"[1-9][0-9]*", x) for x in (run, run_attempt)),
            "Missing exact source or run identity")
    require(attempt in (1, 2), "Unsupported admission attempt")
    actual = subprocess.check_output(["git", "rev-parse", "HEAD"], text=True, timeout=10).strip()
    require(actual == source, "Source drift")
    binding = dict(settings(), source=source, run=run, run_attempt=run_attempt,
                   admission_attempt=attempt, serial=SERIAL, image="default")
    recovery = recovery_plan()
    if recovery is not None:
        binding["recovery_plan_sha256"] = hashlib.sha256(
            Path(os.environ["FUTOX_RECOVERY_PLAN"]).read_bytes()).hexdigest()
    return binding


def adb(*args, timeout=15):
    return subprocess.run([str(Path(os.environ["ANDROID_HOME"]) / "platform-tools/adb"),
                           "-s", SERIAL, *args], text=True, stdout=subprocess.PIPE,
                          stderr=subprocess.STDOUT, timeout=timeout, check=True).stdout.replace("\r", "")


def save(path, value):
    with path.open("x", encoding="utf-8") as stream:
        stream.write(value)


def receipt(directory, data):
    save(directory / "receipt.json", json.dumps(data, sort_keys=True) + "\n")


def admit(directory, attempt, *, command=adb, sleep=time.sleep):
    binding = identity(attempt)
    directory.mkdir()
    # These checks must precede any mutation. Do not admit a different device
    # or silently fall back to a Google image with the known launcher failure.
    require(command("shell", "getprop", "ro.kernel.qemu").strip() == "1", "Not an emulator")
    require(command("shell", "getprop", "ro.build.version.sdk").strip() == str(selected()[1].api), "Wrong API")
    require(command("shell", "getprop", "ro.product.cpu.abi").strip() == "x86_64", "Wrong ABI")
    require(command("shell", "id", "-u").strip() == "2000", "Wrong shell UID")
    require(not command("shell", "pm", "list", "packages", "com.google.android.apps.nexuslauncher").strip(),
            "Google launcher present on AOSP-only qualification")
    require(not command("shell", "pm", "list", "packages", "org.futo.inputmethod.latin").strip(),
            "Preinstalled FutoKeyboardX package on supposedly fresh emulator")
    data = dict(binding, status="INFRASTRUCTURE_BLOCKED", consecutive=[])
    consecutive = []
    try:
        start = command("shell", "am", "start", "-W", "-a", "android.settings.SETTINGS", timeout=45)
        save(directory / "settings-start.txt", start)
        if re.search(r"(?m)^\s*Status:\s*ok\s*$", start):
            for index in range(1, MAX_POLLS + 1):
                # Use the same dumpsys surface as the retained HF15 diagnostics.
                raw_windows = command("shell", "dumpsys", "window")
                windows = "\n".join(line for line in raw_windows.splitlines()
                                    if re.match(r"\s*m(?:CurrentFocus|FocusedApp)=", line)) + "\n"
                power = command("shell", "dumpsys", "power")
                save(directory / f"windows-{index}.txt", windows)
                save(directory / f"power-{index}.txt", power)
                consecutive = consecutive + [index] if healthy(windows, power) else []
                if len(consecutive) == SAMPLES:
                    data.update(status="ADMITTED", consecutive=consecutive)
                    break
                if index != MAX_POLLS:
                    sleep(INTERVAL)
        else:
            data["reason"] = "Settings foreground probe did not start successfully"
    except (subprocess.CalledProcessError, subprocess.TimeoutExpired) as failure:
        data["reason"] = type(failure).__name__
    if data["status"] != "ADMITTED" and "reason" not in data:
        data["reason"] = "Settings never held stable unobstructed foreground"
    receipt(directory, data)
    print(data["status"], data.get("reason", "three stable foreground samples"))
    return 0 if data["status"] == "ADMITTED" else BLOCKED


def verify(directory, attempt):
    data = json.loads((directory / "receipt.json").read_text())
    require(all(data.get(key) == value for key, value in identity(attempt).items()), "Admission identity mismatch")
    require(data.get("status") == "ADMITTED", "Emulator was not admitted")
    samples = data.get("consecutive")
    require(isinstance(samples, list) and len(samples) == SAMPLES and
            all(type(x) is int and 1 <= x <= MAX_POLLS for x in samples) and
            samples == list(range(samples[0], samples[0] + SAMPLES)), "Invalid admission sample roster")
    require(re.search(r"(?m)^\s*Status:\s*ok\s*$", (directory / "settings-start.txt").read_text()),
            "Invalid Settings launch evidence")
    for index in samples:
        require(healthy((directory / f"windows-{index}.txt").read_text(),
                        (directory / f"power-{index}.txt").read_text()), "Obstructed foreground evidence")
    print("ADMISSION_VERIFIED", attempt)


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("mode", choices=("admit", "verify"))
    parser.add_argument("directory", type=Path)
    parser.add_argument("attempt", type=int)
    args = parser.parse_args()
    if args.mode == "admit":
        raise SystemExit(admit(args.directory, args.attempt))
    verify(args.directory, args.attempt)
