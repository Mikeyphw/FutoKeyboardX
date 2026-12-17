"""Compare actual strict lint reports against a toolchain-aligned upstream checkout.

No baseline files, detector suppression, severity override or local Gradle.
Only measured upstream translation debt may survive the blocking gate.
"""
import collections
import hashlib
import json
import os
import re
import subprocess
import sys
import threading
import time
import xml.etree.ElementTree as ET
from pathlib import Path, PurePosixPath

from upstream import Refusal, digest, out, require

REPORT = Path('build/reports/lint-results-unstableDebug.xml')
TASK = ':lintUnstableDebug'
SEVERITY = {'hint': 0, 'information': 0, 'warning': 1, 'error': 2, 'fatal': 3}
TRANSLATION_DEBT = {'MissingTranslation', 'ExtraTranslation'}
MODULE = 'voiceinput-shared/build.gradle'
APP_BUILD = 'build.gradle'
OLD_TEST_DEPS = b"    androidTestImplementation 'androidx.test.ext:junit:1.1.5'\n    androidTestImplementation 'androidx.test:rules:1.5.0'\n"
NEW_TEST_DEPS = b"    // HF19: align instrumented Compose with the existing application BOM.\n    androidTestImplementation platform('androidx.compose:compose-bom:2025.06.00')\n    androidTestImplementation 'androidx.compose.ui:ui-test-junit4'\n    androidTestImplementation 'androidx.test:runner:1.6.2'\n    androidTestImplementation 'androidx.test.ext:junit:1.2.1'\n    androidTestImplementation 'androidx.test:rules:1.6.1'\n    androidTestImplementation 'androidx.test.espresso:espresso-core:3.6.1'\n"
WRAPPER = 'gradle/wrapper/gradle-wrapper.properties'
SETTINGS = 'settings.gradle'
CENTRAL_DECLARATION = b"        mavenCentral()\n"
CENTRAL_MIRROR = b"        maven { url = uri('https://maven-central.storage-download.googleapis.com/maven2/') }\n"
WRAPPER_PIN = b'distributionSha256Sum=bd71102213493060956ec229d946beee57158dbd89d0e62b91bca0fa2c5f3531\n'
OLD = b"implementation platform('androidx.compose:compose-bom:2024.06.00')"
NEW = b"implementation platform('androidx.compose:compose-bom:2025.06.00')"
COMMENT = b'    // Keep Compose runtime and lint dependencies aligned with the keyboard module.\n'
REVIEWED_UPSTREAM_POLICY = {'build.gradle': 'c55a9a471dbc0292614959406bc27a9615836737f68dff41831e57f40de3f505', 'voiceinput-shared/build.gradle': '99dcbec94493a448fcf20c375da527fb4c376f5185e0cbe2b183e16c960440d1', 'settings.gradle': '3c2f658357ab5fe1eff3ce2c7467b8043d10e705703ab88db6e04c1517a0e077', 'gradle.properties': '09ac3c71f365251933ef31788ef49e4c086f906f3141402541cf1e185610cb7f', 'gradle/wrapper/gradle-wrapper.properties': '9fabee2bf926fad4dcfecc48c450c9b26a202e2a3861ba5fabc477a3dce6d4a0', 'gradle/wrapper/gradle-wrapper.jar': 'e996d452d2645e70c01c11143ca2d3742734a28da2bf61f25c82bdc288c9e637', 'gradlew': '63135287117a1e6d12c84580f1f49c61d1ba02218ecd28660605e97f976e7d65', 'lint.xml': 'a87d78af69c4b999c0e965261c6ad4ad1c26fa3a0e4859164c9d36ea376b86bc', 'java/lint-baseline.xml': '0d8684c6226265467512bf2fd873969ceae2d2699101643bd5a0a644140d579e'}


def normalize_voice(raw):
    """HF02's sole upstream compatibility adaptation; never modify lint policy."""
    require(raw.count(OLD) + raw.count(NEW) == 1, 'Unreviewed upstream Compose BOM')
    return raw.replace(OLD, NEW)


def messages(rule, message):
    # Locale order is not stable across resource traversal. Individual missing
    # locales permit genuine improvements while refusing a newly missing locale.
    if rule == 'MissingTranslation':
        match = re.fullmatch(r'("[^"]+" is not translated in )(.+)', message)
        if match:
            tokens = re.findall(r'"[^"]+" \([^)]*\)(?:, |$)', match[2])
            if tokens and ''.join(tokens) == match[2]:
                return [match[1] + token.removesuffix(', ') for token in tokens]
    return [message]


def normalize_app_tests(raw):
    """HF19: admit only the reviewed instrumentation dependency stanza."""
    require(hashlib.sha256(raw).hexdigest() == REVIEWED_UPSTREAM_POLICY[APP_BUILD]
            and raw.count(OLD_TEST_DEPS) == 1 and NEW_TEST_DEPS not in raw,
            'Unreviewed upstream application build policy')
    return raw.replace(OLD_TEST_DEPS, NEW_TEST_DEPS)


def normalize_settings(raw):
    """HF10: replace exactly the two reviewed Central declarations; no new fallback."""
    require(hashlib.sha256(raw).hexdigest() == REVIEWED_UPSTREAM_POLICY[SETTINGS]
            and raw.count(CENTRAL_DECLARATION) == 2 and CENTRAL_MIRROR not in raw,
            'Unreviewed upstream repository settings')
    return raw.replace(CENTRAL_DECLARATION, CENTRAL_MIRROR)


def normalize_wrapper(raw):
    require(b'gradle-8.14.3-bin.zip' in raw and b'distributionSha256Sum=' not in raw,
            'Unreviewed upstream Gradle distribution configuration')
    return raw.rstrip(b'\n') + b'\n' + WRAPPER_PIN


def read_report(path, root):
    require(path.is_file() and not path.is_symlink(), f'Missing lint XML: {path}')
    raw = path.read_bytes()
    require(0 < len(raw) <= 64 * 1024 * 1024, 'Lint XML size outside reviewed bounds')
    require(b'<!DOCTYPE' not in raw.upper() and b'<!ENTITY' not in raw.upper(), 'Unsafe lint XML')
    report = ET.fromstring(raw)
    require(report.tag == 'issues' and report.get('format') == '6' and report.get('by'),
            'Unexpected lint report format')
    root = str(root.resolve()) + '/'
    records = collections.Counter()
    counts = collections.Counter()
    for issue in report:
        require(issue.tag == 'issue', 'Unknown lint report element')
        rule = issue.get('id')
        level = issue.get('severity', '').lower()
        message = issue.get('message')
        require(rule and message and level in SEVERITY and rule not in
                {'LintError', 'LintBaseline', 'LintBaselineFixed', 'LintBaselineMissing'},
                'Invalid or incomplete lint analysis')
        locations = []
        for location in issue.findall('location'):
            name = location.get('file', '')
            name = name.removeprefix(root)
            parts = PurePosixPath(name)
            require(name and not parts.is_absolute() and name == parts.as_posix()
                    and all(p not in ('.', '..') for p in parts.parts) and '\\' not in name,
                    f'Foreign or unsafe lint location: {name}')
            locations.append(name)
        require(locations, 'Unlocated lint issue')
        # Keep duplicate findings and their source context; do not collapse by rule alone.
        for text in messages(rule, message.replace(root, '')):
            fingerprint = json.dumps([rule, text, sorted(locations),
                                      issue.get('errorLine1', '').replace(root, '').strip()],
                                     ensure_ascii=False, separators=(',', ':'))
            records[(fingerprint, SEVERITY[level])] += 1
        counts[(rule, level)] += 1
    return {'engine': report.get('by'), 'sha256': digest(path), 'records': records,
            'counts': counts, 'blocking': sum(n for (_, level), n in counts.items() if SEVERITY[level] >= 2)}


def strict_result(code, log, report):
    """An ordinary strict-lint rejection is data, any other nonzero exit is failure."""
    require(not any(marker in log for marker in ('Unexpected failure during lint analysis',
                'Provided Metadata instance has version', 'Lint infrastructure error')),
            'Lint engine failed; report is not complete')
    failed = re.findall(r'^> Task (\S+) FAILED\s*$', log, re.MULTILINE)
    if code == 0:
        require(not failed and not report['blocking'] and 'BUILD SUCCESSFUL' in log,
                'Lint success contradicts task log or report')
        return
    require(code == 1 and failed == [TASK] and 'BUILD FAILED' in log
            and "Execution failed for task ':lintUnstableDebug'." in log
            and 'Lint found errors in the project; aborting build.' in log,
            'Non-lint Gradle failure; no comparison authorized')
    counts = re.findall(r'Lint found (\d+) errors?, (\d+) warnings?(?:,? (?:and )?(\d+) hints?)?', log)
    warnings = sum(n for (_, level), n in report['counts'].items() if level == 'warning')
    hints = sum(n for (_, level), n in report['counts'].items() if level in ('hint', 'information'))
    require(counts and all((int(n[0]), int(n[1]), int(n[2] or 0)) ==
                           (report['blocking'], warnings, hints) for n in counts)
            and report['blocking'] > 0, 'Strict lint rejection/report count mismatch')


def compare(upstream, candidate):
    require(upstream['engine'] == candidate['engine'], 'Lint engine mismatch')
    a, b = upstream['records'], candidate['records']
    new = []
    # Count at every severity threshold, detecting both new findings and promotions.
    for key in sorted({k for k, _ in b}):
        rule = json.loads(key)[0]
        for threshold in (0, 1, 2, 3):
            old_count = sum(a.get((key, i), 0) for i in range(threshold, 4))
            new_count = sum(b.get((key, i), 0) for i in range(threshold, 4))
            if new_count > old_count or (threshold == 2 and new_count and rule not in TRANSLATION_DEBT):
                new.append({'finding': json.loads(key), 'minimum_severity': threshold,
                            'upstream': old_count, 'candidate': new_count})
                break
    return new


def git_file(root, ref, path):
    return subprocess.check_output(['git', '-C', str(root), 'show', f'{ref}:{path}'], timeout=30)


def policy_files(root, ref):
    paths = out('ls-tree', '-r', '--name-only', ref, cwd=root).splitlines()
    return {p for p in paths if PurePosixPath(p).name in
            {'build.gradle', 'build.gradle.kts', 'settings.gradle', 'settings.gradle.kts',
             'gradle.properties', 'gradle-wrapper.properties', 'gradle-wrapper.jar', 'gradlew', 'lint.xml'}
            or 'lint-baseline' in PurePosixPath(p).name}


def verify_policy(root, upstream, head):
    files = policy_files(root, upstream)
    require(files == policy_files(root, head) == set(REVIEWED_UPSTREAM_POLICY),
            'Lint/build policy inventory changed; review required')
    for path in sorted(files):
        old, new = git_file(root, upstream, path), git_file(root, head, path)
        require(hashlib.sha256(old).hexdigest() == REVIEWED_UPSTREAM_POLICY[path],
                f'Upstream policy bytes changed; review required: {path}')
        if path == APP_BUILD:
            old = normalize_app_tests(old)
        elif path == MODULE:
            old = normalize_voice(old)
            new = new.replace(COMMENT, b'')
        elif path == WRAPPER:
            old = normalize_wrapper(old)
        elif path == SETTINGS:
            old = normalize_settings(old)
        require(old == new, f'Unreviewed build/lint policy drift: {path}')


def stage_baseline(root, directory, upstream):
    """Independent checkout; no mutation of candidate refs or submodule worktrees."""
    require(not directory.exists(), 'Baseline destination already exists')
    subprocess.run(['git', 'clone', '--shared', '--no-checkout', '--', str(root), str(directory)],
                   check=True, timeout=180)
    subprocess.run(['git', '-C', str(directory), 'checkout', '--detach', upstream], check=True, timeout=180)
    require(out('rev-parse', 'HEAD', cwd=directory) == upstream, 'Baseline checkout mismatch')
    changed = []
    for name, normalize in ((APP_BUILD, normalize_app_tests), (MODULE, normalize_voice), (WRAPPER, normalize_wrapper), (SETTINGS, normalize_settings)):
        path = directory / name
        original = path.read_bytes()
        normalized = normalize(original)
        if original != normalized:
            path.write_bytes(normalized)
            changed.append(name)
    if changed:
        subprocess.run(['git', '-C', str(directory), 'add', '--', *changed], check=True, timeout=30)
        subprocess.run(['git', '-C', str(directory), '-c', 'user.name=FutoKeyboardX CI',
                        '-c', 'user.email=ci@example.invalid', '-c', 'commit.gpgsign=false',
                        'commit', '-m', 'CI-only toolchain alignment for upstream lint'], check=True, timeout=30)
        require(out('rev-parse', 'HEAD^', cwd=directory) == upstream
                and set(out('diff', '--name-only', upstream, 'HEAD', cwd=directory).splitlines()) == set(changed),
                'Baseline normalization changed unexpected files')
    return out('rev-parse', 'HEAD', cwd=directory)


def write_json(path, value):
    path.write_text(json.dumps(value, sort_keys=True, indent=2) + '\n', encoding='utf-8')


def snapshot_report(root, directory, code, log_path):
    directory.mkdir(exist_ok=False)
    for suffix in ('xml', 'html', 'txt'):
        path = root / REPORT.with_suffix('.' + suffix)
        if path.is_file():
            (directory / path.name).write_bytes(path.read_bytes())
    data = read_report(directory / REPORT.name, root)
    strict_result(code, log_path.read_text(errors='replace'), data)
    return data


def _run_gradle_once(root, log, env, tasks, timeout=2400):
    """Stream task progress; retain the original combined output and exit status."""
    mode = env.get('FUTOX_GRADLE_OFFLINE', '0')
    require(mode in ('0', '1'), 'Invalid offline selection')
    args = ['./gradlew', '--no-daemon', '--no-parallel', '--no-build-cache',
            '--console=plain', '--stacktrace']
    if mode == '1':
        args.append('--offline')
    args.extend(tasks)
    print(f"Gradle {'offline' if mode == '1' else 'online'}: {' '.join(tasks)}", flush=True)
    done = threading.Event()
    def progress():
        with log.open('r', encoding='utf-8', errors='replace') as stream:
            while not done.is_set():
                for line in stream:
                    if line.startswith('> Task ') or 'BUILD FAILED' in line or 'BUILD SUCCESSFUL' in line:
                        print(line.rstrip(), flush=True)
                done.wait(2)
            for line in stream:
                if line.startswith('> Task ') or 'BUILD FAILED' in line or 'BUILD SUCCESSFUL' in line:
                    print(line.rstrip(), flush=True)
    with log.open('xb') as stream:
        worker = threading.Thread(target=progress, daemon=True)
        worker.start()
        try:
            result = subprocess.run(args, cwd=root, env=env, stdout=stream, stderr=subprocess.STDOUT,
                                    timeout=timeout, check=False)
        finally:
            done.set()
            worker.join()
    return result.returncode


def maven_rate_limited(code, log):
    """Retry only the observed pre-task Maven Central classpath throttling."""
    return (code == 1 and 'BUILD FAILED' in log
            and 'BUILD SUCCESSFUL' not in log
            and 'A problem occurred configuring root project' in log
            and "Could not resolve all artifacts for configuration 'classpath'." in log
            and not re.search(r'^> Task\s', log, re.MULTILINE)
            and re.search(r"Could not (?:GET|HEAD) 'https://repo\.maven\.apache\.org/maven2/[^'\r\n]+'\. Received status code 429 from server:", log) is not None)


def run_gradle(root, log, env, tasks, timeout=2400):
    """Keep one overall timeout, exact arguments, and all failed attempt logs."""
    deadline = time.monotonic() + timeout
    delays = (45, 120)
    for attempt in range(len(delays) + 1):
        remaining = deadline - time.monotonic()
        require(remaining > 0, 'Gradle execution budget exhausted')
        code = _run_gradle_once(root, log, env, tasks, timeout=remaining)
        if code == 0 or env.get('FUTOX_GRADLE_OFFLINE', '0') != '0':
            return code
        if not maven_rate_limited(code, log.read_text(errors='replace')):
            return code
        if attempt == len(delays) or deadline - time.monotonic() <= delays[attempt] + 1:
            print('Maven Central HTTP 429: retry budget exhausted; qualification remains failed', flush=True)
            return code
        previous = log.with_name(f'{log.stem}.retry-{attempt + 1}{log.suffix}')
        require(not previous.exists() and not previous.is_symlink(), 'Retry evidence already exists')
        log.rename(previous)
        print(f'Maven Central HTTP 429 before tasks; retained {previous.name}; retry in {delays[attempt]} seconds', flush=True)
        time.sleep(delays[attempt])
    raise AssertionError('Unreachable Gradle retry state')


def run_lint(root, directory, env):
    require(not (root / REPORT).exists(), 'Stale lint report before execution')
    log = directory.parent / (directory.name + '.log')
    code = run_gradle(root, log, env, [TASK])
    require(not maven_rate_limited(code, log.read_text(errors='replace')),
            'Maven Central HTTP 429 during classpath resolution; no lint comparison authorized')
    data = snapshot_report(root, directory, code, log)
    data['exit'] = code
    data['log_sha256'] = digest(log)
    return data


def inventory(root, path, initialize=False):
    script = Path(__file__).with_name('build_inputs.py').resolve()
    args = [sys.executable, '-B', str(script), '--output', str(path)]
    if initialize:
        args.append('--initialize')
    subprocess.run(args, cwd=root, check=True, timeout=1200)


def qualify(root, temp):
    require(os.environ.get('GITHUB_ACTIONS') == 'true' and os.environ.get('RUNNER_OS') == 'Linux'
            and not os.environ.get('TERMUX_VERSION'), 'Hosted Linux Android runner required')
    head = out('rev-parse', 'HEAD', cwd=root)
    upstream = git_file(root, head, 'futox/upstream-base.txt').decode().strip()
    require(re.fullmatch(r'[0-9a-f]{40}', upstream) and
            subprocess.run(['git', '-C', str(root), 'merge-base', '--is-ancestor', upstream, head],
                           timeout=30, check=False).returncode == 0, 'Upstream lock is not an ancestor')
    verify_policy(root, upstream, head)
    evidence = temp / 'futox-lint'
    evidence.mkdir(exist_ok=False)
    baseline = temp / 'futox-lint-upstream'
    plan = {'schema': 1, 'candidate': head, 'upstream': upstream,
            'upstream_tree': out('rev-parse', upstream + '^{tree}', cwd=root),
            'candidate_tree': out('rev-parse', 'HEAD^{tree}', cwd=root),
            'run_id': os.environ['GITHUB_RUN_ID'], 'attempt': os.environ['GITHUB_RUN_ATTEMPT'],
            'status': 'NOT_QUALIFIED', 'offline': os.environ.get('FUTOX_GRADLE_OFFLINE', '0') == '1'}
    write_json(evidence / 'plan.json', plan)
    normalized = stage_baseline(root, baseline, upstream)
    plan['normalized_upstream'] = normalized
    plan['normalized_tree'] = out('rev-parse', 'HEAD^{tree}', cwd=baseline)
    write_json(evidence / 'plan.json', plan)
    inventory(baseline, evidence / 'upstream-inputs.json', initialize=True)
    # Same SDK, JDK, wrapper, environment, resolved dependency home and version metadata.
    env = dict(os.environ, VERSION_CODE=out('rev-list', '--first-parent', '--count', 'HEAD', cwd=root),
               VERSION_NAME='0.0.0-futox-ci', BRANCH_NAME='custom')
    before = json.loads((temp / 'build-inputs.json').read_text())
    upstream_inputs = json.loads((evidence / 'upstream-inputs.json').read_text())
    for field in ('java_version', 'gradle_wrapper_sha256', 'gradle_properties_sha256', 'runner_os', 'runner_arch'):
        require(before[field] == upstream_inputs[field], f'Baseline build input differs: {field}')
    old = run_lint(baseline, evidence / 'upstream', env)
    new = run_lint(root, evidence / 'candidate', env)
    inventory(baseline, evidence / 'upstream-post-inputs.json')
    inventory(root, evidence / 'candidate-post-inputs.json')
    require((evidence / 'upstream-inputs.json').read_bytes() == (evidence / 'upstream-post-inputs.json').read_bytes()
            and (temp / 'build-inputs.json').read_bytes() == (evidence / 'candidate-post-inputs.json').read_bytes(),
            'Source/toolchain identity drift during lint')
    added = compare(old, new)
    receipt = {**plan, 'status': 'REJECTED' if added else 'PASS_DIFFERENTIAL_LINT',
               'engine': new['engine'], 'new_or_worsened': added,
               'upstream_exit': old['exit'], 'candidate_exit': new['exit'],
               'upstream_log_sha256': old['log_sha256'], 'candidate_log_sha256': new['log_sha256'],
               'upstream_report_sha256': old['sha256'], 'candidate_report_sha256': new['sha256'],
               'upstream_counts': {f'{k}:{v}': n for (k, v), n in old['counts'].items()},
               'candidate_counts': {f'{k}:{v}': n for (k, v), n in new['counts'].items()},
               'candidate_inputs_sha256': digest(temp / 'build-inputs.json'),
               'upstream_inputs_sha256': digest(evidence / 'upstream-inputs.json'),
               'release_qualified': False, 'reuse_eligible': False}
    write_json(evidence / 'receipt.json', receipt)
    print(f"Differential lint: {receipt['status']}; upstream blocking={old['blocking']}, "
          f"candidate blocking={new['blocking']}, new/worsened={len(added)}", flush=True)
    require(not added, 'New, worsened or unapproved lint findings; see retained receipt')


def verify_receipt(root, temp):
    """Recompute the gate from original XML and actual Gradle logs, not a PASS label."""
    evidence = temp / 'futox-lint'
    receipt = json.loads((evidence / 'receipt.json').read_text())
    head = out('rev-parse', 'HEAD', cwd=root)
    upstream = git_file(root, head, 'futox/upstream-base.txt').decode().strip()
    require(receipt['status'] == 'PASS_DIFFERENTIAL_LINT' and not receipt['new_or_worsened']
            and receipt['candidate'] == head and receipt['candidate_tree'] == out('rev-parse', 'HEAD^{tree}', cwd=root)
            and receipt['upstream'] == upstream
            and receipt['upstream_tree'] == out('rev-parse', upstream + '^{tree}', cwd=root)
            and receipt['run_id'] == os.environ['GITHUB_RUN_ID']
            and receipt['attempt'] == os.environ['GITHUB_RUN_ATTEMPT']
            and receipt['offline'] == (os.environ.get('FUTOX_GRADLE_OFFLINE', '0') == '1')
            and receipt['candidate_inputs_sha256'] == digest(temp / 'build-inputs.json')
            and receipt['upstream_inputs_sha256'] == digest(evidence / 'upstream-inputs.json'),
            'Differential lint identity drift')
    verify_policy(root, upstream, head)
    baseline = temp / 'futox-lint-upstream'
    require(receipt['normalized_upstream'] == out('rev-parse', 'HEAD', cwd=baseline)
            and receipt['normalized_tree'] == out('rev-parse', 'HEAD^{tree}', cwd=baseline),
            'Normalized upstream identity drift')
    expected = {}
    for name, normalize in ((APP_BUILD, normalize_app_tests), (MODULE, normalize_voice), (WRAPPER, normalize_wrapper), (SETTINGS, normalize_settings)):
        original = git_file(root, upstream, name)
        replacement = normalize(original)
        if original != replacement:
            expected[name] = replacement
    require(out('rev-parse', 'HEAD^', cwd=baseline) == upstream
            and set(out('diff', '--name-only', upstream, 'HEAD', cwd=baseline).splitlines()) == set(expected)
            and all(git_file(baseline, 'HEAD', p) == data for p, data in expected.items()),
            'Upstream compatibility adaptation does not match reviewed bytes')
    reports = []
    for side, checkout in [('upstream', baseline), ('candidate', root)]:
        data = read_report(evidence / side / REPORT.name, checkout)
        log = evidence / (side + '.log')
        require(data['sha256'] == receipt[side + '_report_sha256']
                and digest(log) == receipt[side + '_log_sha256'], 'Lint evidence digest mismatch')
        strict_result(receipt[side + '_exit'], log.read_text(errors='replace'), data)
        reports.append(data)
    require(not compare(*reports), 'Independent differential lint recomputation failed')
    return receipt


if __name__ == '__main__':
    try:
        root, temp = Path.cwd().resolve(), Path(os.environ['RUNNER_TEMP']).resolve()
        require(len(sys.argv) <= 2, 'Unexpected lint arguments')
        if sys.argv[1:] == ['verify']:
            verify_receipt(root, temp)
        else:
            require(not sys.argv[1:], 'Unknown lint action')
            qualify(root, temp)
    except (Refusal, ValueError, OSError, KeyError, ET.ParseError, subprocess.SubprocessError) as error:
        raise SystemExit(f'DIFFERENTIAL LINT REFUSED: {error}') from error
