"""HF20 cross-runner evidence integrity and replay tests (simulated Android transport)."""
import json
import sys
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "sync"))
import collection_evidence as gate
import collection_direct as direct
import collection_isolated as isolated
import test_collection_isolated as fixtures
import test_collection_direct as previous

BINDING = dict(previous.BINDING, tree="b" * 40, repository="Mikeyphw/FutoKeyboardX",
               workflow="Mikeyphw/FutoKeyboardX/.github/workflows/futox-ci.yml@refs/pull/1/merge",
               workflow_sha="c" * 40, producer=gate.PRODUCER, schema=1)


class ManifestTests(unittest.TestCase):
    def test_inventory_rejects_symlink_hidden_and_oversize(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / "ok.txt").write_text("fixture")
            self.assertEqual(set(gate.files(root)), {"ok.txt"})
            for name in ("bad-link", ".hidden"):
                path = root / name
                if name == "bad-link":
                    path.symlink_to(root / "ok.txt")
                else:
                    path.write_text("hidden")
                with self.assertRaises(ValueError):
                    gate.files(root)
                path.unlink()
            with patch.object(gate, "MAX_BYTES", 1), self.assertRaises(ValueError):
                gate.files(root)

    def test_duplicate_manifest_keys_refused(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "manifest.json"
            path.write_text('{"files": {}, "files": {}}')
            with self.assertRaises(ValueError):
                gate.read_json(path)

    def test_wrong_producer_or_consumer_job_refused(self):
        with patch.dict(gate.os.environ, {"GITHUB_JOB": "wrong"}), self.assertRaises(ValueError):
            gate.binding(1, gate.PRODUCER)

    def test_both_workflows_require_independent_job_and_same_attempt_artifact(self):
        root = Path(__file__).resolve().parents[2]
        for filename, final in (("futox-qualification.yml", "required"), ("futox-upstream.yml", "publish")):
            with self.subTest(filename=filename):
                workflow = (root / ".github/workflows" / filename).read_text()
                producer, consumer = workflow.split("\n  collection-instrumentation:", 1)[1].split(
                    "\n  collection-evidence:", 1)
                consumer, aggregate = consumer.split("\n  " + final + ":", 1)
                name = "collection-qualification-" + "$" + "{{ github.run_id }}-" + "$" + "{{ github.run_attempt }}"
                self.assertIn(name, producer)
                self.assertIn(name, consumer)
                self.assertIn("collection_evidence.py seal", producer)
                self.assertIn("steps.seal_evidence.outputs.manifest_sha256", producer)
                self.assertIn("needs.collection-instrumentation.outputs.manifest_sha256", consumer)
                self.assertIn("collection_evidence.py verify", consumer)
                self.assertIn("collection-evidence, collection-compatibility]", aggregate)
                self.assertNotIn("continue-on-error:", producer + consumer)
                if final == "required":
                    self.assertIn('test "$EVIDENCE_RESULT" = success', aggregate)
                else:
                    self.assertIn("needs.collection-evidence.result == 'success'", aggregate)


class BundleTests(unittest.TestCase):
    def setUp(self):
        fixture = fixtures.IsolationTests("test_all_scenarios_once_with_reset_and_independent_replay")
        self.addCleanup(fixture.doCleanups)
        fixture.setUp()
        self.fixture = fixture
        self.addCleanup(patch.stopall)
        self.temp = Path("producer")
        self.temp.mkdir()
        evidence = self.temp / gate.EVIDENCE
        fixture.evidence.rename(evidence)
        fixture.evidence = evidence
        fixture.fixture.evidence = evidence
        self.evidence = evidence
        self.bundle = Path("download")
        self.receipt = Path("independent.json")
        patch.object(gate, "binding", return_value=BINDING).start()
        patch.object(gate.admission, "verify").start()
        patch.object(gate.admission, "identity", return_value=previous.BINDING).start()
        patch.object(gate, "git", return_value="1").start()
        self.apks = patch.object(gate, "verify_apks").start()
        self.source = patch.object(gate, "compare_source").start()
        fixture.run_campaign()
        (evidence / "state.txt").write_text("PASS_HOSTED_INSTRUMENTATION\n")
        for name in ("admitted-attempt.txt", "test-started.txt"):
            (evidence / name).write_text("1\n")
        (evidence / "version-metadata.txt").write_text(
            "source=" + BINDING["source"] + "\nVERSION_CODE=1\n"
            "VERSION_NAME=0.0.0-futox-ci\nBRANCH_NAME=custom\n")
        for name in ("apk-pair-before.txt", "apk-pair-after.txt", "apk-pair-verified.txt"):
            (evidence / name).write_bytes((evidence / "apk-pair.txt").read_bytes())
        for name in gate.INPUTS:
            (self.temp / name).write_text("{}\n")
        gate.seal(self.temp, self.bundle)
        self.sha = direct.digest(self.bundle / gate.MANIFEST)

    def verify(self):
        gate.verify_bundle(self.bundle, self.sha, self.receipt)

    def reseal_inventory(self):
        path = self.bundle / gate.MANIFEST
        data = gate.read_json(path)
        data["files"] = gate.files(self.bundle, skip_manifest=True)
        path.write_text(json.dumps(data))
        self.sha = direct.digest(path)

    def test_independent_replay_exact_roster_and_downloaded_apk_pair(self):
        self.verify()
        result = gate.read_json(self.receipt)
        self.assertEqual(result["status"], "PASS_INDEPENDENT_EVIDENCE")
        self.assertEqual(result["scenarios"], list(isolated.ROSTER))
        self.assertEqual(result["manifest_sha256"], self.sha)
        self.assertEqual(result["apks"], self.fixture.fixture.expected)
        self.apks.assert_called_once()
        self.assertEqual(self.source.call_args.kwargs, {"initialize": True})

    def test_missing_extra_or_modified_artifact_rejected(self):
        path = self.bundle / gate.EVIDENCE / "state.txt"
        original = path.read_bytes()
        for operation in ("remove", "modify", "extra"):
            with self.subTest(operation=operation):
                extra = self.bundle / "unexpected.txt"
                if operation == "remove":
                    path.unlink()
                elif operation == "modify":
                    path.write_text("NOT_RUN\n")
                else:
                    extra.write_text("extra")
                with self.assertRaises((ValueError, FileNotFoundError)):
                    self.verify()
                path.write_bytes(original)
                extra.unlink(missing_ok=True)
                self.assertFalse(self.receipt.exists())

    def test_modified_manifest_refused_even_if_inventory_matches(self):
        path = self.bundle / gate.MANIFEST
        path.write_text(json.dumps(gate.read_json(path)))
        with self.assertRaises(ValueError):
            self.verify()

    def test_wrong_run_binding_refused(self):
        with patch.object(gate, "binding", return_value=dict(BINDING, run="999")):
            with self.assertRaises(ValueError):
                self.verify()

    def test_resealed_failed_scenario_still_refused(self):
        case = self.bundle / gate.EVIDENCE / "direct-execution/cases" / isolated.ROSTER[0]
        path = case / "stdout.txt"
        path.write_text(path.read_text().replace("INSTRUMENTATION_STATUS_CODE: 0",
                                                "INSTRUMENTATION_STATUS_CODE: -2"))
        record = gate.read_json(case / "process.json")
        record["stdout_sha256"] = direct.digest(path)
        (case / "process.json").write_text(json.dumps(record))
        self.reseal_inventory()
        with self.assertRaises(ValueError):
            self.verify()
        self.assertFalse(self.receipt.exists())

    def test_resealed_wrong_apk_rejected_by_prepared_hashes(self):
        apk = self.bundle / self.fixture.fixture.expected[direct.APP]["path"]
        apk.write_bytes(b"wrong APK")
        self.reseal_inventory()
        with self.assertRaises(ValueError):
            self.verify()

    def test_resealed_cleanup_tampering_rejected(self):
        path = self.bundle / gate.EVIDENCE / "direct-execution/cases" / isolated.ROSTER[-1] / "cleanup.json"
        data = gate.read_json(path)
        data["commands"].pop()
        path.write_text(json.dumps(data))
        self.reseal_inventory()
        with self.assertRaises(ValueError):
            self.verify()


if __name__ == "__main__":
    unittest.main()
