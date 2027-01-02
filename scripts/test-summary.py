#!/usr/bin/env python3
"""Turns the unit test and lint results into Markdown for a CI job summary.

    scripts/test-summary.py [test-results dir] [lint xml] [edition] >> "$GITHUB_STEP_SUMMARY"

Missing inputs are reported as such rather than failing, so it can run after
a broken build too.
"""
import collections
import glob
import os
import sys
import xml.etree.ElementTree as ET

results = sys.argv[1] if len(sys.argv) > 1 else 'app/build/test-results/testFullDebugUnitTest'
lint = sys.argv[2] if len(sys.argv) > 2 else 'app/build/reports/lint-results-fullDebug.xml'
edition = f', {sys.argv[3]}' if len(sys.argv) > 3 else ''

print(f'### Unit tests{edition}\n')
suites = sorted(glob.glob(os.path.join(results, 'TEST-*.xml')))
if len(sys.argv) < 2:
    # Miroir's run takes in the modules' own tests
    suites += sorted(glob.glob('core/build/test-results/testDebugUnitTest/TEST-*.xml')
                     + glob.glob('modules/*/build/test-results/testDebugUnitTest/TEST-*.xml')
                     + glob.glob('plugins/*/build/test-results/test*/TEST-*.xml'))
if not suites:
    print(f'No results in `{results}`, the tests did not run.\n')
else:
    print('| | Class | Tests | Failed | Skipped | Time |')
    print('| --- | --- | ---: | ---: | ---: | ---: |')
    totals = collections.Counter()
    failures = []
    for path in suites:
        suite = ET.parse(path).getroot()
        tests = int(suite.get('tests', 0))
        failed = int(suite.get('failures', 0)) + int(suite.get('errors', 0))
        skipped = int(suite.get('skipped', 0))
        time = float(suite.get('time', 0))
        totals.update(tests=tests, failed=failed, skipped=skipped)
        totals['time'] += time
        name = suite.get('name', '').rsplit('.', 1)[-1]
        print(f'| {"❌" if failed else "✅"} | {name} | {tests} | {failed} | {skipped} | {time:.1f}s |')
        for case in suite.iter('testcase'):
            problem = case.find('failure')
            if problem is None:
                problem = case.find('error')
            if problem is not None:
                message = (problem.get('message') or '').splitlines()[0:1]
                failures.append(f'{name}.{case.get("name")}: {message[0] if message else "failed"}')
    print(f'| | **Total** | **{totals["tests"]}** | **{totals["failed"]}** | '
          f'**{totals["skipped"]}** | **{totals["time"]:.1f}s** |\n')
    if failures:
        print('**Failures**\n')
        for line in failures:
            print(f'- `{line}`')
        print()

print(f'### Lint{edition}\n')
if not os.path.exists(lint):
    print(f'No report at `{lint}`, lint did not run.\n')
else:
    issues = ET.parse(lint).getroot().findall('issue')
    if not issues:
        print('No issues.\n')
    else:
        by_severity = collections.Counter(i.get('severity') for i in issues)
        print(', '.join(f'{n} {s.lower()}{"" if n == 1 else "s"}' for s, n in by_severity.most_common()) + '\n')
        print('| Severity | Check | Count |')
        print('| --- | --- | ---: |')
        for (severity, check), n in collections.Counter(
                (i.get('severity'), i.get('id')) for i in issues).most_common():
            print(f'| {severity} | {check} | {n} |')
        print()
