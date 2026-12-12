"""Source/attempt-bound hosted test and assembly stages; never execute on Termux."""
import json
import os
import re
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

from lint_gate import run_gradle, verify_receipt, write_json
from upstream import Refusal, digest, out, require


def test_inventory(root, log):
    require('BUILD SUCCESSFUL' in log, 'Unit-test execution did not complete')
    reports = sorted(root.glob('build/test-results/testUnstableDebugUnitTest/TEST-*.xml'))
    if re.search(r'^> Task :testUnstableDebugUnitTest NO-SOURCE\s*$', log, re.MULTILINE):
        require(not reports and not any(root.glob('src/test*/**/*.java'))
                and not any(root.glob('src/test*/**/*.kt')),
                'NO-SOURCE contradicts unit-test inventory')
        return {'state': 'NOT_APPLICABLE_NO_SOURCE', 'tests': 0, 'skipped': 0, 'reports': {}}
    require(re.search(r'^> Task :testUnstableDebugUnitTest\s*$', log, re.MULTILINE)
            and reports, 'No actual unit-test execution evidence')
    total = skipped = 0
    pins = {}
    for report in reports:
        raw = report.read_bytes()
        require(not report.is_symlink() and 0 < len(raw) <= 16 * 1024 * 1024
                and b'<!DOCTYPE' not in raw.upper() and b'<!ENTITY' not in raw.upper(), 'Unsafe JUnit report')
        data = ET.fromstring(raw)
        require(data.tag == 'testsuite' and int(data.get('errors', '-1')) == 0
                and int(data.get('failures', '-1')) == 0, 'Failed or invalid JUnit suite')
        tests = data.findall('testcase')
        count = int(data.get('tests', '-1'))
        skip = int(data.get('skipped', '-1'))
        require(count == len(tests) and 0 <= skip <= count
                and not any(t.find('failure') is not None or t.find('error') is not None for t in tests)
                and skip == sum(t.find('skipped') is not None for t in tests), 'Contradictory JUnit roster')
        total += count
        skipped += skip
        pins[report.relative_to(root).as_posix()] = digest(report)
    require(total > skipped, 'No executed unit test')
    return {'state': 'PASS', 'tests': total, 'skipped': skipped, 'reports': pins}


def execute(action, root, temp):
    require(os.environ.get('GITHUB_ACTIONS') == 'true' and os.environ.get('RUNNER_OS') == 'Linux'
            and not os.environ.get('TERMUX_VERSION'), 'Hosted Linux Android runner required')
    lint = verify_receipt(root, temp)
    stages = temp / 'futox-stages'
    stages.mkdir(exist_ok=True)
    binding = {'schema': 1, 'source': out('rev-parse', 'HEAD', cwd=root),
               'tree': out('rev-parse', 'HEAD^{tree}', cwd=root),
               'run_id': os.environ['GITHUB_RUN_ID'], 'attempt': os.environ['GITHUB_RUN_ATTEMPT'],
               'offline': lint['offline'], 'lint_sha256': digest(temp / 'futox-lint/receipt.json')}
    env = dict(os.environ, VERSION_CODE=out('rev-list', '--first-parent', '--count', 'HEAD', cwd=root),
               VERSION_NAME='0.0.0-futox-ci', BRANCH_NAME='custom')
    if action == 'test':
        require(not (stages / 'test.json').exists()
                and not any(root.glob('build/test-results/testUnstableDebugUnitTest/TEST-*.xml')),
                'Stale test evidence')
        log = stages / 'test.log'
        require(run_gradle(root, log, env, [':testUnstableDebugUnitTest']) == 0, 'Unit test task failed')
        result = test_inventory(root, log.read_text(errors='replace'))
        write_json(stages / 'test.json', {**binding, **result, 'log_sha256': digest(log)})
        print(f"Unit test status: {result['state']} ({result['tests']} discovered)", flush=True)
    elif action == 'assemble':
        test = json.loads((stages / 'test.json').read_text())
        require(all(test[k] == v for k, v in binding.items())
                and test['log_sha256'] == digest(stages / 'test.log'), 'Test receipt identity mismatch')
        verified = test_inventory(root, (stages / 'test.log').read_text(errors='replace'))
        require(all(test[k] == v for k, v in verified.items()), 'Test receipt roster mismatch')
        log = stages / 'assemble.log'
        require(run_gradle(root, log, env, [':assembleUnstableDebug']) == 0, 'APK assembly failed')
        require('BUILD SUCCESSFUL' in log.read_text(errors='replace'), 'APK assembly did not complete')
        write_json(stages / 'assemble.json', {**binding, 'state': 'PASS', 'log_sha256': digest(log)})
    else:
        raise ValueError('Unknown hosted stage')


if __name__ == '__main__':
    try:
        execute(sys.argv[1], Path.cwd().resolve(), Path(os.environ['RUNNER_TEMP']).resolve())
    except (Refusal, ValueError, OSError, KeyError, ET.ParseError) as error:
        raise SystemExit(f'HOSTED STAGE REFUSED: {error}') from error
