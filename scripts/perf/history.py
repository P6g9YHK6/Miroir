#!/usr/bin/env python3
"""Adds a run's measurements to the history the website draws its curves from.

    scripts/perf/history.py HISTORY.jsonl PERF.json --commit SHA --date ISO-DATE

PERF.json is report.py's merged output. Each line of HISTORY.jsonl is one main run: the commit,
its date, the version it builds and the measured values (numbers only). A commit already in the
history is replaced, and lines stay in date order. CI keeps the file on the perf-history branch,
since run artifacts expire after 90 days.
"""
import argparse
import json
import os
import re
import subprocess
import sys

ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), '..', '..')


def version_at(commit):
    try:
        gradle = subprocess.run(['git', '-C', ROOT, 'show', f'{commit}:app/build.gradle'],
                                capture_output=True, text=True, check=True).stdout
    except subprocess.CalledProcessError:
        return None
    m = re.search(r'versionName =? *"([^"]+)"', gradle)
    return m.group(1) if m else None


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('history')
    ap.add_argument('perf')
    ap.add_argument('--commit', required=True)
    ap.add_argument('--date', required=True)
    a = ap.parse_args()
    values = json.load(open(a.perf)).get('values', {})
    values = {k: v for k, v in values.items() if isinstance(v, (int, float)) and not isinstance(v, bool)}
    if not values:
        sys.exit(f'{a.perf} has no values')
    line = {'commit': a.commit, 'date': a.date, 'version': version_at(a.commit), 'values': values}
    lines = []
    if os.path.exists(a.history):
        lines = [json.loads(x) for x in open(a.history) if x.strip()]
    lines = [x for x in lines if x['commit'] != a.commit] + [line]
    lines.sort(key=lambda x: x['date'])
    with open(a.history, 'w') as f:
        for x in lines:
            f.write(json.dumps(x, separators=(',', ':'), sort_keys=True) + '\n')
    print(f'{a.history}: {len(lines)} runs, {line["version"]} {a.commit[:7]} with {len(values)} values')


if __name__ == '__main__':
    main()
