#!/usr/bin/env python3
"""Turns performance measurements into a Markdown report, compared with the last main run and the targets.

    scripts/perf/report.py CURRENT.json... [--previous PREVIOUS.json] [--md OUT.md] [--json OUT.json] [--size-ok WHY]

CURRENT files come from perf_static.py and perf_test.py (one per edition). OUT.json is all of them
merged: keep it, it is next run's PREVIOUS. Exits 1 when a gated metric (perf/targets.json) got
worse than PREVIOUS beyond its tolerance, so CI fails on a real regression; the rest only warns.
--size-ok carries the reason a commit gave for growing the APKs (a "Size:" line in its message):
the size rows then say so instead of failing. Floors and everything else still fail.
"""
import argparse
import fnmatch
import json
import os
import sys

ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), '..', '..')
EDITION_NAMES = {'static': '', 'full': 'Miroir', 'light': 'Miroir Light'}


def flatten(files):
    """edition.metric -> value, plus what each device run was."""
    values, runs = {}, {}
    for path in files:
        d = json.load(open(path))
        ed = d.get('edition', 'static')
        if 'metrics' in d and ed != 'merged':
            for k, v in d['metrics'].items():
                values[f'{ed}.{k}'] = v
            if ed != 'static':
                runs[ed] = {k: d.get(k) for k in ('sdk', 'screen', 'window_s')}
        else:
            values.update(d.get('values', {}))
            runs.update(d.get('runs', {}))
    return values, runs


def spec_for(key, specs):
    if key in specs:
        return specs[key]
    for pattern, spec in specs.items():
        if fnmatch.fnmatchcase(key, pattern):
            return spec
    return None


def fmt(v, unit):
    if v is None:
        return 'n/a'
    if isinstance(v, bool):
        return 'yes' if v else 'no'
    if isinstance(v, float) and v.is_integer():
        v = int(v)
    return f'{v:,}{" " + unit if unit and unit not in ("%",) else unit}'.replace(',', ' ')


def judge(now, prev, spec, accepted=False):
    """(status text, regression that fails CI). accepted: worse, but a commit said why."""
    if now is None or isinstance(now, bool):
        return '', False
    lower = spec.get('better', 'lower') == 'lower'
    marks = []
    failed = False
    if isinstance(prev, (int, float)) and not isinstance(prev, bool):
        diff = now - prev
        worse = diff > 0 if lower else diff < 0
        if 'tol_abs' in spec:
            beyond = abs(diff) > spec['tol_abs']
        else:
            beyond = abs(diff) > abs(prev) * spec.get('tol', 0.15) and abs(diff) > 1e-9
        if beyond and worse and accepted and spec.get('gate'):
            marks.append('⚠️ worse, accepted')
        elif beyond and worse:
            failed = bool(spec.get('gate'))
            marks.append('❌ regression' if failed else '⚠️ worse')
        elif beyond:
            marks.append('🟢 better')
    # A floor, whatever the runner: below it something is broken, not slow
    if 'min' in spec and now < spec['min']:
        marks.insert(0, f'❌ below {spec["min"]:g}')
        failed = True
    target = spec.get('target')
    if target is not None:
        met = now <= target if lower else now >= target
        marks.append('✅ on target' if met else '🎯 not yet')
    return ', '.join(marks), failed


def change(now, prev):
    if not all(isinstance(x, (int, float)) and not isinstance(x, bool) for x in (now, prev)):
        return ''
    if prev == 0:
        return '' if now == 0 else f'+{now:g}'
    pct = (now - prev) / abs(prev) * 100
    return f'{pct:+.0f} %' if abs(pct) >= 0.5 else '='


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('current', nargs='+')
    ap.add_argument('--previous')
    ap.add_argument('--md')
    ap.add_argument('--json')
    ap.add_argument('--title', default='Performance')
    ap.add_argument('--size-ok', action='append', default=[], help='why the APKs may grow this time')
    a = ap.parse_args()

    specs = json.load(open(os.path.join(ROOT, 'perf/targets.json')))['metrics']
    now, runs = flatten(a.current)
    prev = {}
    if a.previous and os.path.exists(a.previous):
        prev, _ = flatten([a.previous])

    # Rows grouped by area, in the order targets.json lists them; unlisted metrics are left out
    areas, failures, seen = {}, [], set()
    for pattern, spec in specs.items():
        for key in sorted(k for k in now if fnmatch.fnmatchcase(k, pattern) and k not in seen):
            seen.add(key)
            ed = key.split('.')[0]
            label = spec['label'] + (f' ({EDITION_NAMES[ed]})' if EDITION_NAMES.get(ed) and pattern.startswith('*') else '')
            status, failed = judge(now[key], prev.get(key), spec, accepted=bool(a.size_ok) and key.startswith('static.size.'))
            if failed:
                was = f'{fmt(prev.get(key), spec["unit"])} → ' if key in prev else ''
                failures.append(f'{label}: {was}{fmt(now[key], spec["unit"])}')
            target = spec.get('target')
            areas.setdefault(spec['area'], []).append(
                f'| {label} | **{fmt(now[key], spec["unit"])}** | {fmt(prev.get(key), spec["unit"]) if key in prev else ""} '
                f'| {change(now[key], prev.get(key))} | {fmt(target, spec["unit"]) if target is not None else ""} | {status} |')

    out = [f'## {a.title}', '']
    if runs:
        out.append('Measured on ' + '; '.join(
            f'{EDITION_NAMES.get(ed, ed)}: Android API {r["sdk"]}, {r["screen"]}, {r["window_s"]} s per scenario'
            for ed, r in sorted(runs.items())) + '. Emulator timings are noisy: only sizes, the page, '
            'idle work and leaks can fail the build.')
        out.append('')
    if not prev:
        out += ['No earlier main run to compare with: this is the baseline.', '']
    if failures:
        out += ['**Regressions that fail the build:**', ''] + [f'- {f}' for f in failures] + ['']
    if a.size_ok:
        out += ['**APK growth accepted:** ' + '; '.join(a.size_ok), '']
    for area, rows in areas.items():
        out += [f'### {area}', '', '| Metric | Now | Last main | Change | Target | |',
                '| --- | ---: | ---: | ---: | ---: | --- |', *rows, '']
    md = '\n'.join(out)
    if a.md:
        open(a.md, 'w').write(md)
    print(md)
    if a.json:
        json.dump({'edition': 'merged', 'values': now, 'runs': runs}, open(a.json, 'w'), indent=1)
    sys.exit(1 if failures else 0)


if __name__ == '__main__':
    main()
