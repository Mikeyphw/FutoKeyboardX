"""Regression coverage for iteration modes, immutable APK sharing and download caches."""
import hashlib
import json
import os
import shutil
import sys
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "futox/sync"))
import collection_build as build
import collection_direct as direct
import collection_evidence as evidence
import collection_recovery as recovery
import collection_cache as cache
from collection_instrumentation import EXPECTED

BINDING = {"schema": 1, "source": "a" * 40, "tree": "b" * 40,
           "repository": "Mikeyphw/FutoKeyboardX", "run": "123", "attempt": "1"}


class SharedBuildTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        previous = Path.cwd()
        self.addCleanup(os.chdir, previous)
        os.chdir(self.temp.name)
        self.root = Path("runner")
        self.root.mkdir()
        prepared = self.root / "collection-evidence"
        prepared.mkdir()
        (prepared / "state.txt").write_text("NOT_RUN\n")
        for name in build.PREPARED:
            (prepared / name).write_text("fixture\n")
        lines = ["a" * 64, "a" * 64]
        for folder in ("build/outputs/apk/unstable/debug", "build/outputs/apk/androidTest/unstable/debug"):
            apk = Path(folder) / "fixture.apk"
            apk.parent.mkdir(parents=True)
            apk.write_bytes(folder.encode())
            lines.append(direct.digest(apk) + "  " + str(apk))
        (prepared / "apk-pair.txt").write_text("\n".join(lines) + "\n")
        inputs = {"git_inputs": [{"path": ".", "commit": BINDING["source"], "tree": BINDING["tree"]}],
                  "gradle_wrapper_sha256": "c" * 64, "gradle_properties_sha256": "d" * 64}
        for name in build.INPUTS:
            (self.root / name).write_text(json.dumps(inputs))
        self.addCleanup(patch.stopall)
        patch.object(build, "identity", return_value=BINDING).start()
        patch.object(evidence, "compare_source").start()
        patch.object(evidence, "verify_apks").start()
        self.bundle = Path("shared")
        build.seal(self.root, self.bundle)
        self.sha = direct.digest(self.bundle / build.MANIFEST)
        self.pair = direct.pair(prepared)
        shutil.rmtree("build")
        shutil.rmtree(prepared)

    def test_exact_pair_restored_with_fresh_state_and_replayed_manifest(self):
        build.restore(self.bundle, self.sha, self.root)
        prepared = self.root / "collection-evidence"
        self.assertEqual(direct.pair(prepared), self.pair)
        self.assertEqual((prepared / "state.txt").read_text(), "NOT_RUN\n")
        self.assertFalse((prepared / "direct-execution").exists())
        qualified = Path("qualified")
        shutil.copytree(self.root, qualified)
        shutil.copytree("build", qualified / "build")
        build.verify_binding(qualified, self.sha)
        (qualified / "collection-evidence/assemble.log").write_text("changed\n")
        with self.assertRaises(ValueError):
            build.verify_binding(qualified, self.sha)

    def test_detached_compatibility_evidence_reattaches_only_original_apks(self):
        build.restore(self.bundle, self.sha, self.root)
        qualified = Path("qualified")
        shutil.copytree(self.root, qualified)
        build.attach(qualified, self.bundle, self.sha)
        self.assertEqual(direct.pair(qualified / "collection-evidence", qualified), self.pair)
        with self.assertRaises(ValueError):
            build.attach(qualified, self.bundle, self.sha)

    def test_wrong_manifest_or_changed_apk_refused_before_restore(self):
        with self.assertRaises(ValueError):
            build.restore(self.bundle, "0" * 64, self.root)
        apk = self.bundle / self.pair[direct.APP]["path"]
        apk.write_bytes(b"changed")
        with self.assertRaises(ValueError):
            build.restore(self.bundle, self.sha, self.root)
        self.assertFalse((self.root / "collection-evidence").exists())

    def test_wrong_run_refused(self):
        with patch.object(build, "identity", return_value=dict(BINDING, run="456")):
            with self.assertRaises(ValueError):
                build.restore(self.bundle, self.sha, self.root)


class RecoveryTests(unittest.TestCase):
    def test_failed_roster_and_smoke_checks_are_source_bound(self):
        with tempfile.TemporaryDirectory() as temp, patch.dict(os.environ, {
            "EXPECTED_SHA": "a" * 40, "GITHUB_RUN_ID": "123", "GITHUB_RUN_ATTEMPT": "1",
            "FUTOX_CI_MODE": "recovery",
        }), patch.object(recovery.subprocess, "run") as command:
            command.return_value.returncode = 0
            root = Path(temp)
            prior = root / "prior.json"
            failed = sorted(EXPECTED - recovery.SMOKE)[0]
            prior.write_text(json.dumps({"profile": "api35", "status": "FAIL", "source": "b" * 40,
                                         "run": "99", "run_attempt": "1",
                                         "records": [{"name": failed, "status": "FAIL_PROTOCOL"},
                                                     {"name": sorted(recovery.SMOKE)[0], "status": "PASS"}]}))
            target = root / "plan.json"
            recovery.create_plan(prior, "", target)
            with patch.dict(os.environ, {"FUTOX_RECOVERY_PLAN": str(target)}):
                self.assertEqual(set(recovery.plan()["scenarios"]), {failed} | recovery.SMOKE)
                with patch.dict(os.environ, {"FUTOX_CI_MODE": "full"}):
                    with self.assertRaises(ValueError):
                        recovery.plan()
                with patch.dict(os.environ, {"EXPECTED_SHA": "c" * 40}):
                    with self.assertRaises(ValueError):
                        recovery.plan()

    def test_partial_state_cannot_seal_full_qualification(self):
        with tempfile.TemporaryDirectory() as temp, patch.dict(os.environ, {"FUTOX_CI_MODE": "recovery"}):
            path = Path(temp)
            (path / "state.txt").write_text("PASS_HOSTED_INSTRUMENTATION\n")
            with self.assertRaises(ValueError):
                evidence.attempt_for(path)
        for bad in ("unknown", "collectionLocalizedResourceFormatting,collectionLocalizedResourceFormatting"):
            with self.assertRaises(ValueError):
                recovery.requested(bad)


class CacheTests(unittest.TestCase):
    def test_verified_wrapper_zip_seeds_only_pinned_bytes(self):
        with tempfile.TemporaryDirectory() as temp:
            old = Path.cwd()
            try:
                os.chdir(temp)
                root = Path(temp)
                props = Path("gradle/wrapper/gradle-wrapper.properties")
                props.parent.mkdir(parents=True)
                archive = root / "futox-wrapper-zip/gradle-8.14.3-bin.zip"
                archive.parent.mkdir()
                archive.write_bytes(b"fixture zip")
                sha = hashlib.sha256(b"fixture zip").hexdigest()
                props.write_text("distributionUrl=https\\://services.gradle.org/distributions/gradle-8.14.3-bin.zip\n"
                                 "distributionSha256Sum=" + sha + "\n")
                home = root / "home"
                cache.wrapper(root, home, "wrapper-restore")
                self.assertEqual([p.read_bytes() for p in home.rglob("*.zip")], [b"fixture zip"])
                archive.write_bytes(b"tampered")
                with self.assertRaises(ValueError):
                    cache.wrapper(root, home, "wrapper-restore")
            finally:
                os.chdir(old)

    def test_task_cache_is_exact_source_and_refuses_modified_bytes(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            home = root / "home"
            directory = home / "caches/build-cache-1"
            directory.mkdir(parents=True)
            (directory / "entry").write_bytes(b"task")
            (root / "collection-inputs.json").write_text("source one")
            outputs = {}
            with patch.object(cache, "dependency_identity", return_value="dep"), \
                    patch.object(cache, "output", side_effect=lambda **kw: outputs.update(kw)):
                cache.tasks(root, home, root, "tasks-key")
                key = outputs["key"]
                cache.tasks(root, home, root, "tasks-snapshot")
                self.assertEqual(outputs["save"], "true")
                with patch.dict(os.environ, {"CACHE_MATCH": key}):
                    cache.tasks(root, home, root, "tasks-verify")
                    (directory / "entry").write_bytes(b"changed")
                    with self.assertRaises(ValueError):
                        cache.tasks(root, home, root, "tasks-verify")
                    (directory / "entry").write_bytes(b"task")
                    (root / "collection-inputs.json").write_text("source two")
                    with self.assertRaises(ValueError):
                        cache.tasks(root, home, root, "tasks-verify")

    def test_cache_inventory_rejects_symlinks(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            (root / "file").write_text("fixture")
            self.assertEqual(cache.tree(root), {"file": direct.digest(root / "file")})
            (root / "link").symlink_to(root / "file")
            with self.assertRaises(ValueError):
                cache.tree(root)


class WorkflowTests(unittest.TestCase):
    def test_only_shared_builder_compiles_and_full_gate_is_mandatory(self):
        workflows = ROOT / ".github/workflows"
        ci = (workflows / "futox-qualification.yml").read_text()
        development = (workflows / "futox-ci.yml").read_text()
        upstream = (workflows / "futox-upstream.yml").read_text()
        reusable = (workflows / "futox-collection-compat.yml").read_text()
        for text in (ci, development, upstream):
            self.assertEqual(text.count("collection-instrumentation.sh prepare"), 1)
            builder, executor = text.split("\n  collection-build:", 1)[1].split("\n  collection-instrumentation:", 1)
            self.assertIn("collection_build.py seal", builder)
            self.assertIn("collection_build.py restore", executor)
            self.assertIn("needs.collection-build.outputs.manifest_sha256", executor)
            self.assertIn("collection_cache.py deps-verify", builder)
            self.assertIn("collection_cache.py wrapper-restore", builder)
            self.assertNotIn("collection-instrumentation.sh prepare", executor)
        full_builder = ci.split("\n  collection-build:\n", 1)[1].split("\n  collection-instrumentation:", 1)[0]
        dev_builder = development.split("\n  collection-build:\n", 1)[1].split("\n  collection-instrumentation:", 1)[0]
        self.assertEqual(full_builder, dev_builder.replace("    name: FutoKeyboardX development collection build\n", "", 1))
        self.assertNotIn("collection-instrumentation.sh prepare", reusable)
        self.assertIn("collection_build.py restore", reusable)
        self.assertIn("inputs.shared_sha", reusable)
        self.assertIn("collection_build.py attach", reusable)
        self.assertIn("collection_cache.py tasks-verify", ci)
        self.assertIn("collection_cache.py tasks-verify", upstream)
        self.assertNotIn("pull_request:", ci)
        self.assertIn("branches: ['qualification/**']", ci)
        self.assertIn("workflow_dispatch:", ci)
        self.assertIn("name: FutoKeyboardX required CI", ci)
        self.assertIn("FUTOX_CI_MODE: full", ci)
        self.assertNotIn("collection_recovery.py", ci)
        self.assertIn('test "$COMPATIBILITY_RESULT" = success', ci)
        self.assertNotIn("name: FutoKeyboardX required CI", development)
        self.assertNotIn("\n  required:", development)
        self.assertNotIn("collection_evidence.py seal", development)
        self.assertIn("options: [fast, recovery]", development)
        self.assertIn("collection_recovery.py", development)
        self.assertIn("fast:skipped|recovery:success) exit 0", development)
        self.assertIn('test "$SOURCE_RESULT" = success && test "$BUILD_RESULT" = success || exit 1', development)
        self.assertIn("needs.collection-build.result == 'success'", upstream)
        self.assertIn("cancel-in-progress: false", ci)
        self.assertIn("github.run_id", development.split("jobs:", 1)[0])
        for text in (ci, development, upstream, reusable):
            self.assertIn("collection_cache.py image-verify", text)
            self.assertIn("-no-snapshot -wipe-data", text)
            self.assertNotIn("continue-on-error:", text)


if __name__ == "__main__":
    unittest.main()
