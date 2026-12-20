#!/usr/bin/env python3
"""Checks that the 64-bit native libraries in an APK load on phones with 16 KB memory pages.

    scripts/check-native-libs.py app.apk...
"""
import struct
import sys
import zipfile

PAGE = 16384
bad = 0
for apk in sys.argv[1:]:
    with zipfile.ZipFile(apk) as z, open(apk, 'rb') as raw:
        for info in z.infolist():
            if not (info.filename.endswith('.so') and '64' in info.filename.split('/')[1]):
                continue
            d = z.read(info)
            start, size, count = struct.unpack('<Q', d[32:40])[0], *struct.unpack('<HH', d[54:58])
            headers = [d[start + i * size:start + (i + 1) * size] for i in range(count)]
            aligns = [struct.unpack('<Q', h[48:56])[0] for h in headers if struct.unpack('<I', h[:4])[0] == 1]
            problems = [] if aligns and min(aligns) >= PAGE else ['built for %d byte pages' % min(aligns or [0])]
            # Read straight from the APK when it isn't compressed, so it has to sit on a page there
            if info.compress_type == zipfile.ZIP_STORED:
                raw.seek(info.header_offset + 26)
                name, extra = struct.unpack('<HH', raw.read(4))
                if (info.header_offset + 30 + name + extra) % PAGE:
                    problems.append('not aligned in the APK')
            print(('FAIL ' if problems else 'ok   ') + info.filename, *problems)
            bad += bool(problems)
sys.exit(bad > 0)
