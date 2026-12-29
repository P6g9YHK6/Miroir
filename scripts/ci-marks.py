#!/usr/bin/env python3
"""What one workflow run proved about each box of the site's module map, as one JSON line.

  ci-marks.py --jobs jobs.json [--units DIR] [--device DIR ...] [--apps apps.json]
              [--job-mark 'JOB NAME=key key ...' ...] --sha SHA --run URL --source NAME

jobs.json is the run's jobs from the GitHub API (name, conclusion, html_url). Sources:
  --units   a folder laid out like the repository: modules/<key>/build/test-results/... (JUnit XML)
  --device  a device test's output: job.txt (job name, then the scripts it ran), marks.tsv (the
            checks that passed, with the modules each exercises, from pass in the scripts) and
            log.txt. A script stops at its first failure: in a failed job, the modules of every
            check that didn't pass are marked failed, with the FAIL line as the reason.
  --apps    apps.json from scripts/apps-test.sh (app, ok, detail, keys)
  --job-mark  a whole job vouches for some boxes, as the viewer page test does for browsers
A box is passed when everything that touched it passed.
"""
import argparse
import glob
import json
import os
import re
import sys
import time
import xml.etree.ElementTree as ET

ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), '..')

# Boxes with no module of their own, vouched for by a test class in the module that holds them
# (that module's box keeps the marks too)
CLASS_BOXES = {'CameraControlsTest': 'camera-control', 'FlvTest': 'flv'}


def tagged_keys(script):
    """How many of the script's checks name each module key after their message."""
    path = os.path.join(ROOT, 'scripts', script if script.endswith('.sh') else script + '.sh')
    keys = {}
    try:
        for line in open(path):
            m = re.search(r'\bpass "(?:[^"\\]|\\.)*"((?:\s+[a-z0-9-]+)+)\s*$', line)
            if m:
                for k in m.group(1).split(): keys[k] = keys.get(k, 0) + 1
    except OSError:
        pass
    return keys


def plural(n, word): return '%d %s%s' % (n, word, '' if n == 1 else 's')


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--jobs', required=True)
    ap.add_argument('--units')
    ap.add_argument('--device', action='append', default=[])
    ap.add_argument('--apps')
    ap.add_argument('--job-mark', action='append', default=[])
    ap.add_argument('--sha', required=True)
    ap.add_argument('--run', required=True)
    ap.add_argument('--source', required=True)
    a = ap.parse_args()

    jobs = {j['name']: j for j in json.load(open(a.jobs))}
    def url(name): return jobs.get(name, {}).get('html_url', a.run)
    def concluded(name): return jobs.get(name, {}).get('conclusion')

    found = {}  # key: [(ok, detail, job url)]
    def add(key, ok, detail, job):
        found.setdefault(key, []).append((ok, detail, job))

    # Each module's own unit tests
    if a.units:
        job = 'Unit tests and lint'
        for d in sorted(glob.glob(os.path.join(a.units, 'modules', '*', 'build', 'test-results', '*'))):
            key = d.split(os.sep)[-4]
            counts = {}  # key: [tests, failed]
            for x in glob.glob(os.path.join(d, '*.xml')):
                try: s = ET.parse(x).getroot()
                except ET.ParseError: continue
                n, f = int(s.get('tests', 0)), int(s.get('failures', 0)) + int(s.get('errors', 0))
                box = CLASS_BOXES.get(s.get('name', '').rsplit('.', 1)[-1])
                for k in [key] + ([box] if box else []):
                    c = counts.setdefault(k, [0, 0])
                    c[0] += n
                    c[1] += f
            for k, (tests, bad) in counts.items():
                if tests:
                    add(k, bad == 0, plural(tests, 'unit test') if not bad else '%d of %d unit tests failed' % (bad, tests), url(job))

    # Device tests: the checks that passed, and in a failed job what they didn't reach
    for d in a.device:
        try: lines = open(os.path.join(d, 'job.txt')).read().split('\n')
        except OSError: continue
        name, scripts = lines[0].strip(), lines[1].split() if len(lines) > 1 else []
        passed = {}
        try:
            for row in open(os.path.join(d, 'marks.tsv')):
                parts = row.rstrip('\n').split('\t')
                if len(parts) == 3:
                    for k in parts[1].split(): passed[k] = passed.get(k, 0) + 1
        except OSError:
            pass
        for k, n in passed.items():
            add(k, True, '%s, %s' % (plural(n, 'device check'), name), url(name))
        if concluded(name) not in ('success', None):
            reason = 'the device test stopped'
            try:
                fails = [l[5:].strip() for l in open(os.path.join(d, 'log.txt'), errors='replace') if l.startswith('FAIL')]
                if fails: reason = fails[-1]
            except OSError:
                pass
            # Modules with checks the run never got through. A script has some checks in
            # alternatives (only one runs), so a module can look short here after a failure.
            expected = {}
            if 'device-smoke-test' in ' '.join(scripts): scripts = scripts + ['sound-check']
            for s in scripts:
                for k, n in tagged_keys(s).items(): expected[k] = expected.get(k, 0) + n
            for k, n in expected.items():
                if passed.get(k, 0) < n:
                    add(k, False, '%s: %s' % (name, reason[:200]), url(name))

    # Apps that play the stream
    if a.apps:
        try: results = json.load(open(a.apps))
        except (OSError, ValueError): results = []
        job = next((n for n in jobs if n.startswith('Apps')), '')
        for r in results:
            for k in r.get('keys', []):
                add(k, bool(r['ok']), '%s: %s' % (r['app'], r['detail']), url(job))

    # Jobs that vouch for boxes as a whole
    for m in a.job_mark:
        name, _, keys = m.partition('=')
        c = concluded(name)
        if c in ('success', 'failure'):
            for k in keys.split():
                add(k, c == 'success', '%s %s' % (name, 'passed' if c == 'success' else 'failed'), url(name))

    marks = {}
    for k, rows in found.items():
        bad = [r for r in rows if not r[0]]
        pick = bad[0] if bad else rows[0]
        detail = pick[1] if bad else '; '.join(dict.fromkeys(r[1] for r in rows))
        marks[k] = {'ok': not bad, 'd': detail[:300], 'job': pick[2]}
    print(json.dumps({'sha': a.sha, 'date': time.strftime('%Y-%m-%dT%H:%M:%SZ', time.gmtime()),
                      'source': a.source, 'run': a.run, 'marks': marks}, separators=(',', ':')))


if __name__ == '__main__':
    sys.exit(main())
