"""HF03: provision native build tools before any offline Gradle stage."""
import hashlib
import os
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / 'futox/sync'))
import android_sdk as sdk


class NativeToolchainTests(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name).resolve()
        for directory, key, value in sdk.PACKAGES.values():
            metadata = self.root / directory / 'source.properties'
            metadata.parent.mkdir(parents=True)
            metadata.write_text(f'{key}={value}\n')
        self.package = self.root / 'cmake/3.22.1'
        self.cmake = self.executable('cmake', 'cmake version 3.22.1')
        self.ninja = self.executable('ninja', '1.10.2')

    def executable(self, name, version):
        path = self.package / 'bin' / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(f'#!/bin/sh\nprintf "%s\\n" "{version}"\n')
        path.chmod(0o755)
        return path

    def test_exact_cmake_installed_before_offline_stage(self):
        metadata = self.package / 'source.properties'
        metadata.unlink()
        self.assertEqual(sdk.missing_packages(self.root), ['cmake;3.22.1'])
        manager = self.root / 'cmdline-tools/latest/bin/sdkmanager'
        manager.parent.mkdir(parents=True)
        manager.write_text('#!/bin/sh\n'
                           '[ "$#" = 3 ] && [ "$2" = --install ] && [ "$3" = "cmake;3.22.1" ] || exit 4\n'
                           'root=${1#--sdk_root=}\n'
                           'printf "Pkg.Revision=3.22.1\\n" > "$root/cmake/3.22.1/source.properties"\n')
        manager.chmod(0o755)
        with patch.dict(os.environ, {'PATH': '/nonexistent'}):
            sdk.ensure(self.root)
            result = sdk.native_toolchain(self.root)
        self.assertEqual(result['cmake']['version'], 'cmake version 3.22.1')
        self.assertEqual(result['ninja']['sha256'], hashlib.sha256(self.ninja.read_bytes()).hexdigest())
        self.assertEqual(sdk.missing_packages(self.root), [])

    def test_fingerprint_detects_binary_change_without_version_change(self):
        first = sdk.native_toolchain(self.root)
        with self.cmake.open('a') as stream:
            stream.write('# changed binary\n')
        self.assertNotEqual(first, sdk.native_toolchain(self.root))

    def test_missing_executable_with_valid_metadata_refused(self):
        self.cmake.unlink()
        with self.assertRaisesRegex(ValueError, 'executable missing: cmake'):
            sdk.native_toolchain(self.root)

    def test_wrong_cmake_version_refused(self):
        self.executable('cmake', 'cmake version 3.31.6')
        with self.assertRaisesRegex(ValueError, 'version mismatch'):
            sdk.native_toolchain(self.root)

    def test_wrong_package_revision_refused(self):
        (self.package / 'source.properties').write_text('Pkg.Revision=3.31.6\n')
        with self.assertRaisesRegex(ValueError, 'package identity mismatch'):
            sdk.ensure(self.root)

    def test_non_executable_ninja_refused(self):
        self.ninja.chmod(0o644)
        with self.assertRaisesRegex(ValueError, 'non-executable SDK native tool: ninja'):
            sdk.native_toolchain(self.root)

    def test_external_executable_symlink_refused(self):
        self.cmake.unlink()
        self.cmake.symlink_to('/bin/sh')
        with self.assertRaisesRegex(ValueError, 'Unsafe'):
            sdk.native_toolchain(self.root)

    def test_native_tool_version_command_failure_refused(self):
        self.cmake.write_text('#!/bin/sh\nexit 9\n')
        with self.assertRaises(subprocess.CalledProcessError):
            sdk.native_toolchain(self.root)

    def test_invalid_ninja_version_refused(self):
        self.executable('ninja', 'not a version')
        with self.assertRaisesRegex(ValueError, 'Ninja executable version unavailable'):
            sdk.native_toolchain(self.root)

    def test_preflight_checks_tools_not_only_metadata(self):
        self.ninja.unlink()
        with patch.dict(os.environ, {'GITHUB_ACTIONS': 'true', 'RUNNER_OS': 'Linux',
                                    'ANDROID_HOME': str(self.root), 'ANDROID_SDK_ROOT': str(self.root),
                                    'TERMUX_VERSION': ''}):
            with self.assertRaisesRegex(SystemExit, 'ANDROID SDK REFUSED:.*ninja'):
                sdk.main()
