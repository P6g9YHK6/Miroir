#!/usr/bin/env python3
"""Checks that Miroir Light's release build really left out what it strips, not just hid it.

    scripts/check-light-apk.py light.apk light-mapping.txt [full.apk]

R8 renames classes, so its mapping file tells what is still inside. Prints the sizes, and
compares with the full APK when given. Writes them to the GitHub job summary when there is one.
"""
import os
import re
import sys
import zipfile

# Gone entirely, in the app's package or a module's
CLASSES = ['RtspServer', 'RtpPacketizer', 'WsDiscovery', 'Compositor', 'CameraFeed', 'CameraSource',
           'MotionDetector', 'ControlHelper', 'GestureQueue', 'PairingService', 'ControlSetupActivity']
LIBRARIES = ['org.bouncycastle.', 'org.conscrypt.', 'io.github.muntashirakon.']
# Classes R8 keeps a sliver of (an interface, a field's type) whose real work must be gone
METHODS = ['Onvif.handle(', 'UserCertificate.follow(', 'UserCertificate.install(', 'UserCertificate.keyManagers(',
           'MdnsResponder.start(', 'AccessibilityInput.onServiceConnected(', 'MiroirService.serveOnvif(',
           'MiroirService.serveControl(']

apk, mapping = sys.argv[1], sys.argv[2]
full = sys.argv[3] if len(sys.argv) > 3 else None
text = open(mapping, encoding='utf-8').read()
problems = []
for c in CLASSES:
    if re.search(r'^com\.miroir\.(?:[a-z0-9_]+\.)*%s(\$\S*)? -> ' % re.escape(c), text, re.M):
        problems.append('class %s is still in' % c)
for lib in LIBRARIES:
    if re.search(r'^%s\S* -> ' % re.escape(lib), text, re.M):
        problems.append('library %s is still in' % lib.rstrip('.'))
# Every method still in, as Class.name, whether kept under its class or inlined elsewhere
methods, cls = set(), None
for line in text.splitlines():
    if not line.startswith(' '):
        cls = line.split(' -> ')[0].rsplit('.', 1)[-1] if ' -> ' in line else None
        continue
    sig = re.sub(r'^\s*(\d+:\d+:)?', '', line).split(' -> ')[0]
    m = re.match(r'\S+ ([\w.$]+)\(', sig)
    if not m:
        continue
    name = m.group(1)
    # Inlined from elsewhere: com.miroir.access.UserCertificate.follow, or Onvif.deviceAction
    if '.' in name:
        methods.add('.'.join(name.rsplit('.', 2)[-2:]))
    elif cls:
        methods.add(cls + '.' + name)
for m in METHODS:
    if m.rstrip('(') in methods:
        problems.append('%s) is still in' % m)
with zipfile.ZipFile(apk) as z:
    libs = [n for n in z.namelist() if n.endswith('.so')]
    if libs:
        problems.append('native libraries: ' + ', '.join(libs))

size = os.path.getsize(apk)
lines = ['Miroir Light: %.1f MB' % (size / 1e6)]
if full:
    lines.append('Miroir: %.1f MB (Light is %d%% of it)' % (os.path.getsize(full) / 1e6, 100 * size / os.path.getsize(full)))
for p in problems:
    print('FAIL ' + p)
for l in lines:
    print(l)
if os.environ.get('GITHUB_STEP_SUMMARY'):
    with open(os.environ['GITHUB_STEP_SUMMARY'], 'a', encoding='utf-8') as s:
        s.write('### APK sizes\n\n' + ''.join('- %s\n' % l for l in lines))
        if problems:
            s.write('\nMiroir Light still holds stripped code:\n\n' + ''.join('- %s\n' % p for p in problems))
sys.exit(1 if problems else 0)
