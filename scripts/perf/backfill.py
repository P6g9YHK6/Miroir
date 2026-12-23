#!/usr/bin/env python3
"""Measures old builds, so the website's curves go back to the first release.

    scripts/perf/backfill.py HISTORY.jsonl REF... --keystore KS.jks [--light] [--work DIR]

Each REF (a tag or a commit) is built in a worktree of its own, signed with any key, and measured
like CI measures main: sizes from the APK, then perf_test.py on the connected emulator (Android
14 for Miroir; with --light, Miroir Light on Android 9, for builds that have it). Builds older
than the counters (before 3.0) give no allocations, garbage collections or connections, and
stream with their own default settings, as they took none over adb.

A REF already in HISTORY.jsonl, a main run CI measured, gets its device numbers replaced, so a
curve is measured one way on one machine up to now; its sizes are CI's. The replaced numbers are
listed under "later" in its line. Any other REF gets a line of its own, marked "later": true.
One build per app/ source: refs with the same app/ share it. Already measured builds are kept in
--work, so a run that stops can start again.
"""
import argparse
import gzip
import json
import os
import re
import subprocess
import sys
import zipfile
from datetime import datetime, timezone

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.abspath(os.path.join(HERE, '..', '..'))
sys.path.insert(0, HERE)
import perf_static  # noqa: E402


def git(*args):
    return subprocess.run(['git', '-C', ROOT, *args], capture_output=True, text=True, check=True).stdout.strip()


def sdk_tool(name):
    sdk = os.environ.get('ANDROID_HOME') or os.path.expanduser('~/Android/Sdk')
    tools = sorted(os.listdir(os.path.join(sdk, 'build-tools')), key=lambda v: [int(x) for x in re.findall(r'\d+', v)])
    return os.path.join(sdk, 'build-tools', tools[-1], name), sdk


def build(ref, work, keystore, edition):
    """The release APK of REF, signed: its path. None for Light before there was one."""
    tree = git('rev-parse', f'{ref}:app')[:12]
    out = os.path.join(work, f'{tree}{"-light" if edition == "light" else ""}.apk')
    if os.path.exists(out):
        return out
    gradle = git('show', f'{ref}:app/build.gradle')
    flavored = 'productFlavors' in gradle
    if edition == 'light' and not re.search(r'\blight\b', gradle):
        return None
    wt = os.path.join(work, f'wt-{tree}')
    if not os.path.exists(wt):
        git('worktree', 'add', '-q', '--detach', wt, ref)
    _, sdk = sdk_tool('aapt2')
    with open(os.path.join(wt, 'local.properties'), 'w') as f:
        f.write(f'sdk.dir={sdk}\n')
    task = f'assemble{edition.title()}Release' if flavored else 'assembleRelease'
    env = dict(os.environ, KEYSTORE_PATH=keystore, KEYSTORE_PASSWORD='android', KEY_ALIAS='perf', KEY_PASSWORD='android')
    # No daemon: each old release has its own Gradle, and idle daemons pile up
    subprocess.run(['./gradlew', '-q', '--no-daemon', task], cwd=wt, env=env, check=True)
    folder = os.path.join(wt, 'app', 'build', 'outputs', 'apk', *([edition] if flavored else []), 'release')
    apks = [a for a in os.listdir(folder) if a.endswith('.apk')]
    apk = os.path.join(folder, next((a for a in apks if 'universal' in a), None) or next(a for a in apks if 'arm' not in a and 'x86' not in a))
    # Builds that read no key from the environment leave it unsigned
    signer, _ = sdk_tool('apksigner')
    subprocess.run([signer, 'sign', '--ks', keystore, '--ks-pass', 'pass:android', '--ks-key-alias', 'perf',
                    '--out', out, apk], check=True)
    git('worktree', 'remove', '--force', wt)
    return out


def static(apk, edition):
    m = {}
    perf_static.apk_parts(apk, edition, m)
    if edition == 'light':
        return m
    with zipfile.ZipFile(apk) as z:
        others = sum(i.compress_size for i in z.infolist()
                     if i.filename.startswith('lib/') and not i.filename.startswith('lib/arm64-v8a/'))
        page = next((n for n in ('assets/viewer.html', 'assets/index.html') if n in z.namelist()), None)
        if page:
            raw = z.read(page)
            m['page.viewer_raw_kb'] = perf_static.kb(len(raw))
            m['page.viewer_gzip_kb'] = perf_static.kb(len(gzip.compress(raw, 9)))
    m['size.full_arm64_kb'] = perf_static.kb(os.path.getsize(apk) - others)
    return m


def badging(apk):
    aapt2, _ = sdk_tool('aapt2')
    out = subprocess.run([aapt2, 'dump', 'badging', apk], capture_output=True, text=True, check=True).stdout
    return (re.search(r"package: name='([^']+)'", out).group(1), re.search(r"launchable-activity: name='([^']+)'", out).group(1),
            re.search(r"versionName='([^']+)'", out).group(1))


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('history')
    ap.add_argument('refs', nargs='+')
    ap.add_argument('--work', default=os.path.join(ROOT, 'build', 'backfill'))
    ap.add_argument('--keystore', required=True)
    ap.add_argument('--light', action='store_true')
    a = ap.parse_args()
    os.makedirs(a.work, exist_ok=True)
    lines = [json.loads(x) for x in open(a.history) if x.strip()] if os.path.exists(a.history) else []
    edition = 'light' if a.light else 'full'
    for ref in a.refs:
        commit = git('rev-parse', f'{ref}^{{commit}}')
        tree = git('rev-parse', f'{ref}:app')[:12]
        done = os.path.join(a.work, f'{tree}-{edition}.json')
        if os.path.exists(done):
            values = json.load(open(done))
        else:
            print(f'== {ref} {commit[:7]} ({edition}): building', flush=True)
            apk = build(ref, a.work, a.keystore, edition)
            if not apk:
                print(f'{ref}: no {edition} edition yet', flush=True)
                continue
            pkg, act, _ = badging(apk)
            values = {f'static.{k}': v for k, v in static(apk, edition).items()}
            got = os.path.join(a.work, f'{tree}-{edition}-perf.json')
            r = subprocess.run([sys.executable, os.path.join(HERE, 'perf_test.py'), apk, got, '--pkg', pkg, '--activity', act,
                                *(['--light'] if a.light else [])],
                               env=dict(os.environ, PERF_WINDOW=os.environ.get('PERF_WINDOW', '20')))
            if r.returncode == 0:
                values.update({f'{edition}.{k}': v for k, v in json.load(open(got))['metrics'].items()
                               if isinstance(v, (int, float)) and not isinstance(v, bool)})
            else:
                print(f'warning: {ref} could not be measured on the device, sizes only', file=sys.stderr)
            json.dump(values, open(done, 'w'))
        # A tag on a commit CI measured, or with the same app as one: that run, not a second point
        line = next((x for x in lines if x['commit'] == commit), None) or next(
            (x for x in lines if not x.get('later') is True and git('rev-parse', f"{x['commit']}:app")[:12] == tree), None)
        if line:
            # The device numbers all from here, the method and machine the same as the releases';
            # sizes only where CI had none
            measured = {k: v for k, v in values.items() if k.startswith(edition + '.') and v is not None}
            if measured:
                line['values'] = {k: v for k, v in line['values'].items() if not k.startswith(edition + '.')}
            new = {**{k: v for k, v in values.items() if k not in line['values'] and v is not None}, **measured}
            line['values'].update(new)
            if line.get('later') is not True:
                line['later'] = sorted(set(line.get('later', [])) | set(new))
            print(f'{ref}: {len(new)} numbers measured again for the run', flush=True)
        else:
            gradle = git('show', f'{commit}:app/build.gradle')
            version = re.search(r'versionName =? *"([^"]+)"', gradle).group(1)
            when = datetime.fromtimestamp(int(git('show', '-s', '--format=%ct', commit)), timezone.utc).strftime('%Y-%m-%dT%H:%M:%SZ')
            lines.append({'commit': commit, 'date': when, 'version': version,
                          'values': {k: v for k, v in values.items() if v is not None}, 'later': True})
            print(f'{ref}: a line of its own, {version}', flush=True)
        lines.sort(key=lambda x: x['date'])
        with open(a.history, 'w') as f:
            for x in lines:
                f.write(json.dumps(x, separators=(',', ':'), sort_keys=True) + '\n')


if __name__ == '__main__':
    main()
