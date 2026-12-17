"""HF21 compatibility policy tests. No emulator is needed for these tests."""
import os
import sys
import unittest
from pathlib import Path
from unittest.mock import patch

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "futox/sync"))
import collection_profiles as profiles
import collection_direct as direct
import collection_isolated as isolated
from collection_instrumentation import EXPECTED


class CompatibilityTests(unittest.TestCase):
    def test_full_baselines_and_explicit_compatibility_subsets(self):
        self.assertEqual(set(profiles.PROFILES), {"api35", "api36", "compact-large", "landscape"})
        for name in ("api35", "api36"):
            self.assertEqual(set(profiles.PROFILES[name].roster), EXPECTED)
        for name in ("compact-large", "landscape"):
            roster = profiles.PROFILES[name].roster
            self.assertEqual(len(roster), len(set(roster)))
            self.assertTrue(set(roster) < EXPECTED)
            self.assertIn("privateSearchRtlDirectionAndQueryIntegrity", roster)
        self.assertEqual(len(profiles.PROFILES["compact-large"].roster), 6)
        self.assertEqual(len(profiles.PROFILES["landscape"].roster), 7)

    def test_profile_controls_reset_roster_and_instrumentation_selector(self):
        for name, profile in profiles.PROFILES.items():
            with self.subTest(name=name), patch.dict(os.environ, {"FUTOX_COMPAT_PROFILE": name}):
                self.assertEqual(profiles.selected(), (name, profile))
                self.assertEqual(isolated.roster(), profile.roster)
                self.assertEqual(profiles.settings()["profile"], name)
                args = direct.instrumentation_args(profile.roster[0])
                self.assertIn("futoxCompatibilityProfile", args)
                self.assertEqual(args[args.index("futoxCompatibilityProfile") + 1], name)
                self.assertEqual(profiles.settings()["api"], profile.api)

    def test_unknown_profile_is_not_a_baseline_or_empty_subset(self):
        for name in ("", "api37", "all", "../api35"):
            with self.subTest(name=name), patch.dict(os.environ, {"FUTOX_COMPAT_PROFILE": name}):
                with self.assertRaises(ValueError):
                    profiles.selected()

    def test_reset_and_android_observation_are_profile_bound(self):
        shell = (ROOT / "futox/sync/collection-instrumentation.sh").read_text()
        isolated_source = (ROOT / "futox/sync/collection_isolated.py").read_text()
        test = (ROOT / "tests/src/org/futo/inputmethod/latin/uix/collections/CollectionReturnNavigationTest.kt").read_text()
        for token in ('system-images;android-$api;default;x86_64',
                      'shell wm size "$size"', 'shell wm density "$density"',
                      'shell wm user-rotation lock "$rotation"', 'settings put system font_scale "$font"'):
            self.assertIn(token, shell)
        for token in ('profile.font', 'str(profile.rotation)', 'profile.width', 'profile.height',
                      'for name in roster():', 'list(roster())'):
            self.assertIn(token, isolated_source)
        for token in ('futoxCompatibilityProfile', 'config.orientation == expectedOrientation',
                      'config.densityDpi', 'observed.fontScale', 'observed.smallestScreenWidthDp',
                      'android.os.Build.VERSION.SDK_INT == api'):
            self.assertIn(token, test)
        self.assertIn("privateSearchRtlDirectionAndQueryIntegrity", test)
        self.assertIn("manager.updateLocale(locale)", test)

    def test_both_routes_require_all_compatibility_jobs(self):
        workflows = ROOT / ".github/workflows"
        for filename, final in (("futox-qualification.yml", "required"), ("futox-upstream.yml", "publish")):
            body = (workflows / filename).read_text()
            matrix, aggregate = body.split("\n  collection-compatibility:", 1)[1].split("\n  " + final + ":", 1)
            for name in profiles.EXTRA:
                self.assertIn("- profile: " + name, matrix)
            self.assertIn("fail-fast: false", matrix)
            self.assertIn("collection-evidence", matrix)
            self.assertIn("uses: ./.github/workflows/futox-collection-compat.yml", matrix)
            self.assertIn("collection-compatibility]", aggregate)
            if final == "required":
                self.assertIn('test "$COMPATIBILITY_RESULT" = success', aggregate)
            else:
                self.assertIn("needs.collection-compatibility.result == 'success'", aggregate)
        reusable = (workflows / "futox-collection-compat.yml").read_text()
        self.assertIn("workflow_call:", reusable)
        self.assertIn("FUTOX_COMPAT_PROFILE:", reusable)
        self.assertEqual(reusable.count("api-level: " + "$" + "{{ inputs.api }}"), 2)
        self.assertIn("collection_evidence.py seal", reusable)
        self.assertIn("collection_evidence.py verify", reusable)
        self.assertIn("needs.collection-instrumentation.outputs.manifest_sha256", reusable)
        self.assertIn("if: inputs.upstream", reusable)
        self.assertNotIn("continue-on-error:", reusable)


if __name__ == "__main__":
    unittest.main()
