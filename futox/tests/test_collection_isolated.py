"""HF18 coverage: exact single-case protocol, reset replay and campaign isolation."""
import json
import os
import subprocess
import sys
import unittest
from pathlib import Path
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "sync"))
import collection_isolated as isolated
import collection_direct as direct
import collection_profiles as profiles
import test_collection_direct as previous

IME = "com.android.inputmethod.latin/.LatinIME"
TARGET = direct.APP + "/.LatinIME"
FOCUS = ("  mCurrentFocus=Window{abc u0 com.android.settings/com.android.settings.Settings}\n"
         "  mFocusedApp=ActivityRecord{def u0 com.android.settings/.Settings t7}\n")


def single(name):
    return previous.protocol([name]).replace("numtests=30", "numtests=1").replace(
        "OK (30 tests)", "OK (1 test)")


class IsolationTests(unittest.TestCase):
    def setUp(self):
        fixture = previous.ExecutionTests("test_exact_install_execution_and_independent_verification")
        self.addCleanup(fixture.doCleanups)
        fixture.setUp()
        self.fixture = fixture
        self.evidence = fixture.evidence
        self.addCleanup(patch.stopall)
        patch.object(isolated, "identity", return_value=previous.BINDING).start()
        patch.object(isolated, "verify_admission").start()
        self.imes = [IME]
        self.selected = IME
        self.cases = []
        self.clears = []
        self.fail = None
        self.timeout = None
        self.bad_clear = False
        self.display = {"size": "1080x2400", "density": "420"}
        self.system = {"font_scale": "1.0", "screen_off_timeout": "1800000",
                       "accelerometer_rotation": "0", "user_rotation": "0"}

    def command(self, *args, **kwargs):
        text, rc = "", 0
        if args == ("shell", "ime", "list", "-s"):
            text = "\n".join(self.imes) + "\n"
        elif args == ("shell", "settings", "get", "secure", "default_input_method"):
            text = self.selected + "\n"
        elif args[:3] == ("shell", "ime", "set"):
            self.selected = args[3]
        elif args[:3] == ("shell", "ime", "disable"):
            self.imes.remove(args[3])
        elif args == ("shell", "am", "get-current-user"):
            text = "0\n"
        elif args[:3] == ("shell", "pm", "clear"):
            self.clears.append(args[-1])
            text = "Failed\n" if self.bad_clear else "Success\n"
        elif args[:2] == ("shell", "pidof"):
            rc = 1
        elif args == ("shell", "getprop", "ro.build.version.sdk"):
            text = str(profiles.selected()[1].api) + "\n"
        elif args[:4] == ("shell", "settings", "get", "system"):
            text = self.system[args[-1]] + "\n"
        elif args[:4] == ("shell", "settings", "put", "system"):
            self.system[args[-2]] = args[-1]
        elif args[:3] == ("shell", "settings", "get"):
            text = {"wifi_on": "0", "mobile_data": "null",
                    "stay_on_while_plugged_in": "3"}.get(args[-1], "0.0") + "\n"
        elif args[:3] == ("shell", "wm", "user-rotation"):
            assert args[3] == "lock"
            self.system.update(accelerometer_rotation="0", user_rotation=args[4])
        elif args[:2] == ("shell", "wm") and args[2] in self.display:
            if len(args) == 4:
                self.display[args[2]] = args[3]
            else:
                text = f"Override {args[2]}: {self.display[args[2]]}\n"
        elif args == ("shell", "am", "start", "-W", "-a", "android.settings.SETTINGS"):
            text = "Status: ok\n"
        elif args == ("shell", "dumpsys", "window"):
            text = FOCUS
        elif args == ("shell", "dumpsys", "power"):
            text = "  mWakefulness=Awake\n"
        elif args[:3] == ("shell", "am", "instrument"):
            name = args[args.index("class") + 1].split("#", 1)[1]
            assert args == direct.instrumentation_args(name)
            assert kwargs["timeout"] == isolated.case_timeout(name)
            assert self.imes == [IME] and self.selected == IME
            self.cases.append(name)
            self.imes.append(TARGET)
            self.selected = TARGET
            if name == self.timeout:
                raise subprocess.TimeoutExpired(args, isolated.case_timeout(name), output=b"partial")
            text = single(name)
            if name == self.fail:
                text = text.replace("INSTRUMENTATION_STATUS_CODE: 0", "INSTRUMENTATION_STATUS_CODE: -2")
        elif args[:2] == ("shell", "logcat"):
            text = "FutoXCollectionScenario: fixture stage\n"
        elif args[:3] in (("shell", "am", "force-stop"), ("shell", "settings", "put")) or \
                args[:2] in (("shell", "input"), ("shell", "cmd"), ("shell", "wm"), ("shell", "svc")):
            pass
        else:
            return self.fixture.command(*args, **kwargs)
        return subprocess.CompletedProcess(args, rc, text, "")

    def run_campaign(self):
        isolated.run(self.evidence, 1, command=self.command, sleep=lambda _: None)

    def test_only_four_locale_case_has_extended_timeout(self):
        self.assertEqual(isolated.case_timeout("privateSearchRtlDirectionAndQueryIntegrity"), 300)
        self.assertTrue(all(isolated.case_timeout(name) == 180 for name in isolated.ROSTER
                            if name != "privateSearchRtlDirectionAndQueryIntegrity"))

    def test_single_case_parser_and_selector(self):
        first, second = isolated.ROSTER[:2]
        self.assertEqual(direct.parse(single(first), {first}), [first])
        for raw in (single(second), previous.protocol(), single(first).replace("current=1", "current=2")):
            with self.assertRaises(ValueError):
                direct.parse(raw, {first})
        with self.assertRaises(ValueError):
            direct.instrumentation_args("unknown")

    def test_all_scenarios_once_with_reset_and_independent_replay(self):
        self.run_campaign()
        self.assertEqual(self.cases, list(isolated.ROSTER))
        self.assertEqual(self.clears, list(direct.PACKAGES) * (len(isolated.ROSTER) + 1))
        self.assertEqual(self.imes, [IME])
        isolated.verify(self.evidence, 1)
        path = self.evidence / "direct-execution/cases" / isolated.ROSTER[0] / "cleanup.json"
        data = json.loads(path.read_text())
        data["commands"].pop()
        path.write_text(json.dumps(data))
        with self.assertRaises(ValueError):
            isolated.verify(self.evidence, 1)

    def test_assertion_failure_and_timeout_do_not_retry_or_hide_results(self):
        self.fail, self.timeout = isolated.ROSTER[:2]
        with self.assertRaises(ValueError):
            self.run_campaign()
        self.assertEqual(self.cases, list(isolated.ROSTER))
        directory = self.evidence / "direct-execution"
        data = json.loads((directory / "receipt.json").read_text())
        self.assertEqual(data["status"], "FAIL")
        self.assertEqual([r["status"] for r in data["records"][:2]], ["FAIL_PROTOCOL", "TIMEOUT"])
        self.assertEqual(len(data["passed"]), 28)
        self.assertEqual((directory / "cases" / self.timeout / "stdout.txt").read_text(), "partial")
        with self.assertRaises(ValueError):
            isolated.verify(self.evidence, 1)

    def test_failed_reset_stops_before_any_scenario(self):
        self.bad_clear = True
        with self.assertRaises(ValueError):
            self.run_campaign()
        self.assertEqual(self.cases, [])
        directory = self.evidence / "direct-execution"
        self.assertFalse((directory / "receipt.json").exists())
        self.assertEqual(json.loads((directory / "initial-reset.json").read_text())["status"], "FAIL")

    def test_all_profile_resets_execute_and_replay_exact_configuration(self):
        baseline = {"enabled": [IME], "default": IME}
        for name, profile in profiles.PROFILES.items():
            with self.subTest(profile=name), patch.dict(os.environ, {"FUTOX_COMPAT_PROFILE": name}):
                self.selected = TARGET
                self.imes = [IME, TARGET]
                path = self.evidence / (name + "-reset.json")
                isolated.record_reset(path, self.command, baseline, "fixture/fingerprint",
                                      sleep=lambda _: None)
                self.assertEqual(self.selected, IME)
                self.assertEqual(self.imes, [IME])
                self.assertEqual(self.display, {"size": f"{profile.width}x{profile.height}",
                                                "density": str(profile.density)})
                self.assertEqual(self.system["font_scale"], profile.font)
                self.assertEqual(self.system["user_rotation"], str(profile.rotation))
                isolated.verify_reset(path, baseline, "fixture/fingerprint")
                wrong_profile = "api36" if name == "api35" else "api35"
                with patch.dict(os.environ, {"FUTOX_COMPAT_PROFILE": wrong_profile}):
                    with self.assertRaises(ValueError):
                        isolated.verify_reset(path, baseline, "fixture/fingerprint")

    def test_wrong_ime_baseline_refused(self):
        with self.assertRaises(ValueError):
            isolated.validate_baseline({"enabled": [TARGET], "default": TARGET})

    def test_tampered_scenario_raw_result_refused(self):
        self.run_campaign()
        path = self.evidence / "direct-execution/cases" / isolated.ROSTER[-1] / "stdout.txt"
        with path.open("a") as stream:
            stream.write("tampered\n")
        with self.assertRaises(ValueError):
            isolated.verify(self.evidence, 1)


if __name__ == "__main__":
    unittest.main()
