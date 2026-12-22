#!/usr/bin/env python3
"""The performance numbers that need no device: APK sizes and their parts, the viewer page, test times.

    scripts/perf/perf_static.py OUT.json [--full APK] [--light APK]

Without --full/--light, takes the release APKs Gradle left in app/build/outputs/apk.
"""
import argparse
import glob
import gzip
import json
import os
import xml.etree.ElementTree as ET
import zipfile

ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), '..', '..')


def kb(n):
    return round(n / 1024, 1)


def find(flavor):
    apks = sorted(glob.glob(os.path.join(ROOT, f'app/build/outputs/apk/{flavor}/release/*.apk')))
    # The universal one when there are several (per-ABI splits)
    universal = [a for a in apks if 'universal' in a]
    return (universal or apks or [None])[0]


def apk_parts(apk, name, m):
    m[f'size.{name}_kb'] = kb(os.path.getsize(apk))
    parts = {'dex': 0, 'native': 0, 'arsc': 0, 'res': 0, 'assets': 0}
    with zipfile.ZipFile(apk) as z:
        for i in z.infolist():
            n = i.filename
            part = ('dex' if n.endswith('.dex') else 'native' if n.startswith('lib/') else
                    'arsc' if n == 'resources.arsc' else 'res' if n.startswith('res/') else
                    'assets' if n.startswith('assets/') else None)
            if part:
                parts[part] += i.compress_size
    for part, size in parts.items():
        m[f'size.{name}_{part}_kb'] = kb(size)


def test_seconds(task):
    total, found = 0.0, False
    for p in glob.glob(os.path.join(ROOT, f'app/build/test-results/{task}/TEST-*.xml')):
        total += float(ET.parse(p).getroot().get('time', 0))
        found = True
    return round(total, 1) if found else None


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('out')
    ap.add_argument('--full')
    ap.add_argument('--light')
    a = ap.parse_args()
    m = {}
    for name, apk in (('full', a.full or find('full')), ('light', a.light or find('light'))):
        if apk and os.path.exists(apk):
            apk_parts(apk, name, m)
    # The per-processor APK almost every phone takes. Built only for releases, so worked out
    # from the universal one: the same APK without the other processors' native code
    arm64 = glob.glob(os.path.join(ROOT, 'app/build/outputs/apk/full/release/*arm64*.apk'))
    full = a.full or find('full')
    if arm64:
        m['size.full_arm64_kb'] = kb(os.path.getsize(arm64[0]))
    elif full and os.path.exists(full):
        with zipfile.ZipFile(full) as z:
            others = sum(i.compress_size + 30 + len(i.filename) + 46 + len(i.filename)
                         for i in z.infolist()
                         if i.filename.startswith('lib/') and not i.filename.startswith('lib/arm64-v8a/'))
        m['size.full_arm64_kb'] = kb(os.path.getsize(full) - others)
    page = open(os.path.join(ROOT, 'app/src/main/assets/viewer.html'), 'rb').read()
    m['page.viewer_raw_kb'] = kb(len(page))
    m['page.viewer_gzip_kb'] = kb(len(gzip.compress(page, 9)))
    for name, task in (('full', 'testFullDebugUnitTest'), ('light', 'testLightDebugUnitTest')):
        s = test_seconds(task)
        if s is not None:
            m[f'tests.{name}_s'] = s
    with open(a.out, 'w') as f:
        json.dump({'edition': 'static', 'metrics': m}, f, indent=1)
    print(json.dumps(m, indent=1))


if __name__ == '__main__':
    main()
