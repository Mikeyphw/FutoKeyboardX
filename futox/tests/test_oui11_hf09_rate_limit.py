"""HF09: transient hosted dependency recovery, without weakening qualification."""
import os
import sys
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / 'sync'))
import lint_gate as lint

RATE = ("A problem occurred configuring root project 'futox-lint-upstream'.\n"
        "Could not resolve all artifacts for configuration 'classpath'.\n"
        "Could not GET 'https://repo.maven.apache.org/maven2/a/b.pom'. Received status code 429 from server: Too Many Requests\n"
        "BUILD FAILED in 2m 51s\n")
SUCCESS = '> Task :lintUnstableDebug\nBUILD SUCCESSFUL\n'

class HostedRateLimitTests(unittest.TestCase):
    def execute(self, results, mode='0', timeout=2400, stale=False):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            log = root / 'upstream.log'
            if stale:
                (root / 'upstream.retry-1.log').write_text('old evidence')
            env = dict(os.environ, FUTOX_GRADLE_OFFLINE=mode)
            tasks = [lint.TASK]
            def once(actual_root, actual_log, actual_env, actual_tasks, timeout):
                self.assertEqual((actual_root, actual_log, actual_env, actual_tasks), (root, log, env, tasks))
                self.assertGreater(timeout, 0)
                code, output = next(results_iter)
                with actual_log.open('x') as stream:
                    stream.write(output)
                return code
            results_iter = iter(results)
            with patch.object(lint, '_run_gradle_once', side_effect=once) as run, patch.object(lint.time, 'sleep') as sleep:
                if stale:
                    with self.assertRaises(lint.Refusal):
                        lint.run_gradle(root, log, env, tasks, timeout=timeout)
                    self.assertEqual((root / 'upstream.retry-1.log').read_text(), 'old evidence')
                    self.assertEqual(log.read_text(), RATE)
                    return
                code = lint.run_gradle(root, log, env, tasks, timeout=timeout)
                evidence = {p.name: p.read_text() for p in root.glob('*.log')}
                return code, run.call_count, [c.args[0] for c in sleep.call_args_list], evidence

    def test_rate_limit_recovers_with_original_final_log(self):
        code, calls, sleeps, logs = self.execute([(1, RATE), (0, SUCCESS)])
        self.assertEqual((code, calls, sleeps), (0, 2, [45]))
        self.assertEqual(logs, {'upstream.retry-1.log': RATE, 'upstream.log': SUCCESS})

    def test_exhaustion_fails_closed(self):
        code, calls, sleeps, logs = self.execute([(1, RATE)] * 3)
        self.assertEqual((code, calls, sleeps), (1, 3, [45, 120]))
        self.assertEqual(logs, dict.fromkeys(['upstream.log', 'upstream.retry-1.log', 'upstream.retry-2.log'], RATE))

    def test_offline_never_retries(self):
        self.assertEqual(self.execute([(1, RATE)], mode='1')[:3], (1, 1, []))

    def test_non_rate_limit_and_task_failures_are_not_retried(self):
        for log in (RATE.replace('429', '404'), RATE.replace('repo.maven.apache.org', 'unknown.example'),
                    RATE + '> Task :compileUnstableDebugKotlin FAILED\n',
                    'BUILD FAILED\n> Task :lintUnstableDebug FAILED\n', RATE.replace('classpath', 'other')):
            with self.subTest(log=log):
                self.assertEqual(self.execute([(1, log)])[:3], (1, 1, []))

    def test_success_never_retries(self):
        self.assertEqual(self.execute([(0, SUCCESS)])[:3], (0, 1, []))

    def test_budget_refuses_further_attempt(self):
        self.assertEqual(self.execute([(1, RATE)], timeout=10)[:3], (1, 1, []))

    def test_existing_attempt_evidence_is_never_overwritten(self):
        self.execute([(1, RATE)], stale=True)

    def test_rate_limit_does_not_authorize_lint_result(self):
        with self.assertRaises(lint.Refusal):
            lint.strict_result(1, RATE, {'blocking': 0, 'counts': {}})
