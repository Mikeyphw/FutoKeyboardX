"""Source integration guards for the gray-page startup regression."""
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
ACTIVITY = ROOT / 'java/src/org/futo/inputmethod/latin/uix/collections/SequenceManagerActivity.kt'

class SequenceStartupTests(unittest.TestCase):
    def test_startup_snapshot_precedes_attachment(self):
        src = ACTIVITY.read_text()
        body = src.split('override fun onCreate(', 1)[1].split('private fun logFailure(', 1)[0]
        self.assertEqual(body.count('it.library()'), 1)
        self.assertNotIn('store.library()', body)
        self.assertNotIn('showLibrary()', body)
        self.assertIn('MODE_NEW -> edit(null, lib)', body)
        self.assertIn('attach = ::mountLibrary', body)
        self.assertIn('if (failure != null) failStartup(failure.stage.name, failure.cause)', body)
        mount = src.split('private fun mountLibrary()', 1)[1].split('private fun display(', 1)[0]
        self.assertGreater(mount.index('mounted = true'), mount.index('setCollectionContent {'))
        self.assertIn('else if (!mounted) revoke()', src)

    def test_failure_revokes_and_diagnostics_do_not_log_private_values(self):
        src = ACTIVITY.read_text()
        log = src.split('private fun logFailure(', 1)[1].split('private fun failStartup(', 1)[0]
        self.assertIn('failure.javaClass.name', log)
        self.assertIn('origin?.lineNumber', log)
        for unsafe in ('failure.message', 'failure.toString()', 'stackTraceToString', 'printStackTrace', 'Log.e("FutoXSequenceStartup", failure'):
            self.assertNotIn(unsafe, log)
        failure = src.split('private fun failStartup(', 1)[1].split('override fun onNewIntent', 1)[0]
        self.assertIn('finally { revoke() }', failure)
        self.assertNotIn('store.', failure)
