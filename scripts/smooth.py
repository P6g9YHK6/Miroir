#!/usr/bin/env python3
"""How smooth a stream is, as a viewer sees it: the frames that differ from the one before.

  smooth.py URL SECONDS [--min-fps N] [--max-gap MS] [--whole] [--out FILE]

MJPEG (/stream) is timed as the JPEGs arrive; MP4, Annex B and RTSP by the frames' own times.
Repeats of the same picture don't count, so a stall shows even when the encoder keeps repeating.
--whole: the connection must last the whole time (a reconnect is a cut). Prints one line, and
exits 1 when the stream is below --min-fps distinct frames a second or holds a picture longer
than --max-gap.
"""
import argparse, hashlib, subprocess, sys, time, urllib.request

a = argparse.ArgumentParser()
a.add_argument('url'); a.add_argument('seconds', type=float)
a.add_argument('--min-fps', type=float, default=0); a.add_argument('--max-gap', type=float, default=0)
a.add_argument('--whole', action='store_true'); a.add_argument('--out')
o = a.parse_args()


def mjpeg():
    times, hashes, buf, ended = [], [], b'', None
    start = time.monotonic()
    try:
        with urllib.request.urlopen(o.url, timeout=5) as r:
            while time.monotonic() - start < o.seconds:
                chunk = r.read1(65536)
                if not chunk:
                    ended = time.monotonic() - start
                    break
                buf += chunk
                while True:
                    s = buf.find(b'\xff\xd8')
                    e = buf.find(b'\xff\xd9', s + 2) if s >= 0 else -1
                    if e < 0:
                        break
                    times.append(time.monotonic() - start)
                    hashes.append(hashlib.md5(buf[s:e]).digest())
                    buf = buf[e + 2:]
    except Exception:
        ended = time.monotonic() - start
    return times, hashes, ended


def decoded():
    start = time.monotonic()
    src = ['-rtsp_transport', 'tcp'] if o.url.startswith('rtsp') else ['-rw_timeout', '5000000']
    p = subprocess.run(['ffmpeg', '-v', 'error'] + src + ['-t', str(o.seconds), '-i', o.url, '-an',
                       '-vf', 'scale=96:-2', '-f', 'framemd5', '-'], capture_output=True, text=True,
                       timeout=o.seconds + 25)
    took = time.monotonic() - start
    times, hashes = [], []
    for line in p.stdout.splitlines():
        if line.startswith('#'):
            continue
        f = [x.strip() for x in line.split(',')]
        if len(f) >= 6:
            times.append(float(f[2]))
            hashes.append(f[5])
    tb = 1 / 90000
    for line in p.stdout.splitlines():
        if line.startswith('#tb 0:'):
            n, d = line.split(':', 1)[1].strip().split('/')
            tb = int(n) / int(d)
    times = [t * tb for t in times]
    # Over before its time: the server closed it
    ended = took if times and (times[-1] - times[0]) < o.seconds - 1.5 else None
    return times, hashes, ended


times, hashes, ended = mjpeg() if '/stream' in o.url.split('?')[0][-8:] else decoded()
if o.out:
    with open(o.out, 'w') as f:
        f.write('\n'.join('%.3f %s' % (t, h if isinstance(h, str) else h.hex()) for t, h in zip(times, hashes)))
fresh = [t for i, t in enumerate(times) if i == 0 or hashes[i] != hashes[i - 1]]
span = (fresh[-1] - fresh[0]) if len(fresh) > 1 else 0
gaps = sorted(round((b - a) * 1000) for a, b in zip(fresh, fresh[1:]))
fps = (len(fresh) - 1) / span if span > 0 else 0
med = gaps[len(gaps) // 2] if gaps else 0
p90 = gaps[len(gaps) * 9 // 10] if gaps else 0
top = gaps[-1] if gaps else 0
bad = []
if o.min_fps and fps < o.min_fps:
    bad.append('%.1f new frames a second, under %g' % (fps, o.min_fps))
if o.max_gap and (not gaps or top > o.max_gap):
    bad.append('a picture held %d ms, over %g' % (top, o.max_gap))
if o.whole and ended is not None:
    bad.append('the connection ended after %.1f s' % ended)
print('%.1f new frames a second (%d of %d), gaps median %d, p90 %d, longest %d ms%s%s' % (
    fps, len(fresh), len(times), med, p90, top, '' if ended is None else ', ended at %.1f s' % ended,
    ': ' + '; '.join(bad) if bad else ''))
sys.exit(1 if bad else 0)
