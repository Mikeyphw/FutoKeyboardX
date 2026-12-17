import json
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "sync"))
import emulator_admission as gate

FOCUS = ("  mCurrentFocus=Window{abc u0 com.android.settings/com.android.settings.Settings}\n"
         "  mFocusedApp=ActivityRecord{def u0 com.android.settings/.Settings t7}\n")
ANR = ("  mCurrentFocus=Window{d72fefc u0 Application Not Responding: com.google.android.apps.nexuslauncher}\n"
       "  mFocusedApp=ActivityRecord{990e502 u0 com.google.android.apps.nexuslauncher/.NexusLauncherActivity t7}\n")
POWER = "  mWakefulness=Awake\n"
BINDING = {"source": "a" * 40, "run": "123", "run_attempt": "1",
           "admission_attempt": 1, "serial": "emulator-5554", "api": 35, "image": "default"}


class AdmissionTests(unittest.TestCase):
    def test_actual_hf15_anr_and_missing_focus_refused(self):
        for windows, power in ((ANR, POWER), ("", POWER),
                               (FOCUS, "mWakefulness=Asleep\n"),
                               (FOCUS.replace("mFocusedApp=ActivityRecord{def u0 com.android.settings/.Settings t7}",
                                              "mFocusedApp=null"), POWER),
                               (FOCUS + ANR, POWER),
                               (FOCUS.replace("Window{abc u0", "Window{abc u0 Application Error:"), POWER)):
            with self.subTest(windows=windows, power=power):
                self.assertFalse(gate.healthy(windows, power))
        self.assertTrue(gate.healthy(FOCUS, POWER))

    def command(self, windows, *, launcher="", uid="2000", start="Status: ok\n"):
        samples = iter(windows)
        calls = []
        def invoke(*args, **kwargs):
            calls.append(args)
            static = {
                ("shell", "getprop", "ro.kernel.qemu"): "1",
                ("shell", "getprop", "ro.build.version.sdk"): "35",
                ("shell", "getprop", "ro.product.cpu.abi"): "x86_64",
                ("shell", "id", "-u"): uid,
                ("shell", "pm", "list", "packages", "com.google.android.apps.nexuslauncher"): launcher,
                ("shell", "pm", "list", "packages", "org.futo.inputmethod.latin"): "",
                ("shell", "am", "start", "-W", "-a", "android.settings.SETTINGS"): start,
                ("shell", "dumpsys", "power"): POWER,
            }
            if args == ("shell", "dumpsys", "window"):
                return next(samples)
            return static[args]
        return invoke, calls

    def test_admission_requires_consecutive_samples_and_recomputes_evidence(self):
        with tempfile.TemporaryDirectory() as tmp, patch.object(gate, "identity", return_value=BINDING):
            directory = Path(tmp) / "admission"
            command, calls = self.command([FOCUS, ANR, FOCUS, FOCUS, FOCUS])
            self.assertEqual(gate.admit(directory, 1, command=command, sleep=lambda _: None), 0)
            data = json.loads((directory / "receipt.json").read_text())
            self.assertEqual(data["consecutive"], [3, 4, 5])
            gate.verify(directory, 1)
            (directory / "windows-4.txt").write_text(ANR)
            with self.assertRaises(ValueError):
                gate.verify(directory, 1)

    def test_persistent_anr_blocks_and_never_qualifies(self):
        with tempfile.TemporaryDirectory() as tmp, patch.object(gate, "identity", return_value=BINDING):
            directory = Path(tmp) / "admission"
            command, calls = self.command([ANR] * gate.MAX_POLLS)
            self.assertEqual(gate.admit(directory, 1, command=command, sleep=lambda _: None), gate.BLOCKED)
            self.assertEqual(json.loads((directory / "receipt.json").read_text())["status"],
                             "INFRASTRUCTURE_BLOCKED")
            with self.assertRaises(ValueError):
                gate.verify(directory, 1)

    def test_wrong_device_and_google_launcher_refused_before_launch(self):
        for launcher, uid in (("package:com.google.android.apps.nexuslauncher\n", "2000"), ("", "0")):
            with self.subTest(launcher=launcher, uid=uid), tempfile.TemporaryDirectory() as tmp, \
                    patch.object(gate, "identity", return_value=BINDING):
                command, calls = self.command([], launcher=launcher, uid=uid)
                with self.assertRaises(ValueError):
                    gate.admit(Path(tmp) / "admission", 1, command=command, sleep=lambda _: None)
                self.assertNotIn(("shell", "am", "start", "-W", "-a", "android.settings.SETTINGS"), calls)

    def test_failed_settings_start_and_command_timeout_are_blocked(self):
        for fail in (False, True):
            with self.subTest(timeout=fail), tempfile.TemporaryDirectory() as tmp, \
                    patch.object(gate, "identity", return_value=BINDING):
                directory = Path(tmp) / "admission"
                command, _ = self.command([], start="Status: timeout\n")
                def invoke(*args, **kwargs):
                    if fail and args[:3] == ("shell", "am", "start"):
                        raise subprocess.TimeoutExpired(args, 45)
                    return command(*args, **kwargs)
                self.assertEqual(gate.admit(directory, 1, command=invoke, sleep=lambda _: None), gate.BLOCKED)

    def test_wrong_run_receipt_refused(self):
        with tempfile.TemporaryDirectory() as tmp:
            directory = Path(tmp) / "admission"
            command, _ = self.command([FOCUS] * gate.SAMPLES)
            with patch.object(gate, "identity", return_value=BINDING):
                gate.admit(directory, 1, command=command, sleep=lambda _: None)
            with patch.object(gate, "identity", return_value=dict(BINDING, run="999")):
                with self.assertRaises(ValueError):
                    gate.verify(directory, 1)


if __name__ == "__main__":
    unittest.main()
