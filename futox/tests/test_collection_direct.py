"""HF17 tests: direct protocol, installed-byte evidence, and fail-closed execution."""
import json
import os
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "sync"))
import collection_direct as direct
from collection_instrumentation import CLASS, EXPECTED

BINDING = {"source": "a" * 40, "run": "123", "run_attempt": "1",
           "admission_attempt": 1, "serial": direct.SERIAL, "api": 35, "image": "default"}
NAMES = sorted(EXPECTED)


def protocol(names=NAMES, terminal="-1", end_code=0):
    lines = []
    for current, name in enumerate(names, 1):
        for code in (1, end_code):
            lines.extend([f"INSTRUMENTATION_STATUS: class={CLASS}",
                          f"INSTRUMENTATION_STATUS: current={current}",
                          "INSTRUMENTATION_STATUS: id=AndroidJUnitRunner",
                          f"INSTRUMENTATION_STATUS: numtests={len(EXPECTED)}",
                          "INSTRUMENTATION_STATUS: stream=",
                          f"INSTRUMENTATION_STATUS: test={name}",
                          f"INSTRUMENTATION_STATUS_CODE: {code}"])
    lines.extend(["INSTRUMENTATION_RESULT: stream=", "",
                  "Time: 42.5", "", f"OK ({len(EXPECTED)} tests)", "",
                  f"INSTRUMENTATION_CODE: {terminal}"])
    return "\n".join(lines) + "\n"


class ProtocolTests(unittest.TestCase):
    def test_complete_campaign(self):
        self.assertEqual(direct.parse(protocol()), NAMES)
        self.assertEqual(direct.parse(protocol(list(reversed(NAMES))).replace("\n", "\r\n")),
                         list(reversed(NAMES)))

    def test_incomplete_duplicate_unexpected_failed_and_skipped(self):
        for raw in (protocol(NAMES[:-1]), protocol(NAMES + NAMES[:1]),
                    protocol(NAMES[:-1] + ["unknown"]),
                    protocol(end_code=-2), protocol(end_code=-3),
                    protocol(terminal="0"), protocol().replace("OK (30 tests)", "OK (29 tests)"),
                    protocol().replace("INSTRUMENTATION_CODE: -1\n", ""),
                    protocol().replace("INSTRUMENTATION_RESULT: stream=", "INSTRUMENTATION_RESULT: shortMsg=Process crashed"),
                    protocol().replace(f"class={CLASS}", "class=Other", 1),
                    protocol().replace("current=1\n", "current=2\n", 1),
                    protocol().replace("numtests=30", "numtests=31", 1),
                    protocol().replace("INSTRUMENTATION_STATUS_CODE: 0", "INSTRUMENTATION_STATUS_CODE: 1", 1)):
            with self.subTest(raw=raw[:120]), self.assertRaises(ValueError):
                direct.parse(raw)

    def test_duplicate_field_and_protocol_after_terminal_refused(self):
        raw = protocol()
        for modified in (raw.replace("INSTRUMENTATION_STATUS: current=1\n",
                                     "INSTRUMENTATION_STATUS: current=1\nINSTRUMENTATION_STATUS: current=1\n", 1),
                         raw + "INSTRUMENTATION_STATUS: test=unexpected\n",
                         raw + "INSTRUMENTATION_CODE: -1\n"):
            with self.assertRaises(ValueError):
                direct.parse(modified)

    def test_installed_path_and_hash_validation(self):
        path = "/data/app/~~abc_123==/org.futo.example-abc==/base.apk"
        self.assertEqual(direct.installed_path("package:" + path + "\n"), path)
        self.assertEqual(direct.installed_hash("a" * 64 + "  " + path + "\n", path), "a" * 64)
        for raw in ("", "package:/sdcard/base.apk\n", "package:/data/app/../base.apk\n",
                    "package:" + path + "\npackage:/data/app/abc/split.apk\n"):
            with self.assertRaises(ValueError):
                direct.installed_path(raw)
        for raw in ("b" * 64 + "  /different.apk\n", "bad  " + path):
            with self.assertRaises(ValueError):
                direct.installed_hash(raw, path)


class ExecutionTests(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        old_cwd = Path.cwd()
        self.addCleanup(os.chdir, old_cwd)
        os.chdir(self.tmp.name)
        self.evidence = Path("evidence")
        attempt = self.evidence / "attempt-1"
        attempt.mkdir(parents=True)
        (attempt / "device.txt").write_text("fixture/fingerprint\n")
        self.addCleanup(patch.stopall)
        patch.object(direct, "identity", return_value=BINDING).start()
        patch.object(direct, "verify_admission").start()
        directories = ("build/outputs/apk/unstable/debug", "build/outputs/apk/androidTest/unstable/debug")
        lines = ["a" * 64, "a" * 64]
        for pkg, folder in zip(direct.PACKAGES, directories):
            path = Path(folder) / "fixture.apk"
            path.parent.mkdir(parents=True)
            path.write_bytes(pkg.encode())
            lines.append(direct.digest(path) + "  " + str(path))
        (self.evidence / "apk-pair.txt").write_text("\n".join(lines) + "\n")
        self.expected = direct.pair(self.evidence)
        self.calls = []
        self.installed = set()
        self.mismatch = None
        self.changed_after = False
        self.ran = False
        self.bad_runner = False
        self.raw = protocol()
        self.rc = 0
        self.timeout = False

    def command(self, *args, **kwargs):
        self.calls.append(args)
        text = ""
        rc = 0
        if args == ("devices",):
            text = "List of devices attached\nemulator-5554\tdevice\n"
        elif args[:2] == ("shell", "getprop"):
            text = {"ro.kernel.qemu": "1", "ro.build.version.sdk": "35",
                    "ro.product.cpu.abi": "x86_64", "sys.boot_completed": "1",
                    "ro.build.fingerprint": "fixture/fingerprint"}[args[2]] + "\n"
        elif args == ("shell", "id", "-u"):
            text = "2000\n"
        elif args[:4] == ("shell", "pm", "list", "packages"):
            if args[4] in self.installed:
                text = "package:" + args[4] + "\n"
        elif args[:2] == ("install", "-t"):
            pkg = next(pkg for pkg in direct.PACKAGES if self.expected[pkg]["path"] == args[2])
            self.installed.add(pkg)
            text = "Performing Streamed Install\nSuccess\n"
        elif args == ("shell", "pm", "list", "instrumentation", direct.APP):
            text = f"instrumentation:{direct.RUNNER} (target={direct.APP if not self.bad_runner else 'other'})\n"
        elif args[:3] == ("shell", "pm", "path"):
            text = f"package:/data/app/{args[3]}/base.apk\n"
        elif args[:2] == ("shell", "sha256sum"):
            pkg = args[2].split("/")[-2]
            h = self.expected[pkg]["sha256"]
            if pkg == self.mismatch or (self.ran and self.changed_after and pkg == direct.TEST):
                h = "0" * 64
            text = h + "  " + args[2] + "\n"
        elif args == direct.instrumentation_args():
            self.ran = True
            if self.timeout:
                raise subprocess.TimeoutExpired(args, direct.TIMEOUT, output=b"partial\n")
            text = self.raw
            rc = self.rc
        else:
            raise AssertionError(args)
        return subprocess.CompletedProcess(args, rc, text, "")

    def run_direct(self):
        direct.run(self.evidence, 1, command=self.command)

    def test_exact_install_execution_and_independent_verification(self):
        self.run_direct()
        self.assertEqual(self.calls.count(direct.instrumentation_args()), 1)
        self.assertEqual(self.installed, set(direct.PACKAGES))
        direct.verify(self.evidence, 1)
        directory = self.evidence / "direct-execution"
        (directory / f"after-{direct.TEST}.sha256").write_text("0" * 64 + "  /data/app/" + direct.TEST + "/base.apk\n")
        with self.assertRaises(ValueError):
            direct.verify(self.evidence, 1)

    def test_wrong_installed_test_bytes_prevent_execution(self):
        self.mismatch = direct.TEST
        with self.assertRaises(ValueError):
            self.run_direct()
        self.assertFalse(self.ran)
        self.assertFalse((self.evidence / "direct-execution/receipt.json").exists())

    def test_wrong_runner_prevents_execution(self):
        self.bad_runner = True
        with self.assertRaises(ValueError):
            self.run_direct()
        self.assertFalse(self.ran)

    def test_preexisting_app_refused_before_install(self):
        self.installed.add(direct.APP)
        with self.assertRaises(ValueError):
            self.run_direct()
        self.assertFalse(any(args[0] == "install" for args in self.calls))

    def test_post_execution_byte_change_refuses_qualification(self):
        self.changed_after = True
        with self.assertRaises(ValueError):
            self.run_direct()
        self.assertTrue(self.ran)
        self.assertFalse((self.evidence / "direct-execution/receipt.json").exists())

    def test_failure_result_never_qualifies_even_on_zero_exit(self):
        self.raw = protocol(end_code=-2)
        with self.assertRaises(ValueError):
            self.run_direct()
        self.assertFalse((self.evidence / "direct-execution/receipt.json").exists())

    def test_timeout_retains_partial_output_without_receipt(self):
        self.timeout = True
        with self.assertRaises(subprocess.TimeoutExpired):
            self.run_direct()
        self.assertEqual((self.evidence / "direct-execution/stdout.txt").read_bytes(), b"partial\n")
        self.assertFalse((self.evidence / "direct-execution/receipt.json").exists())

    def test_raw_result_and_run_identity_tamper_refused(self):
        self.run_direct()
        directory = self.evidence / "direct-execution"
        with patch.object(direct, "identity", return_value=dict(BINDING, run="999")):
            with self.assertRaises(ValueError):
                direct.verify(self.evidence, 1)
        with (directory / "stdout.txt").open("a") as f:
            f.write("altered\n")
        with self.assertRaises(ValueError):
            direct.verify(self.evidence, 1)


if __name__ == "__main__":
    unittest.main()
