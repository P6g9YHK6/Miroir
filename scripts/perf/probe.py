"""Viewers for the performance test: what reaches a browser, measured from the computer's side.

Used by scripts/perf/perf_test.py through an adb port forward. Standard library only.
"""
import gzip
import http.client
import math
import os
import socket
import threading
import time

BOUNDARY = b'--frame'


def _connect(port, path, headers=None, timeout=10):
    s = socket.create_connection(('127.0.0.1', port), timeout=timeout)
    lines = [f'GET {path} HTTP/1.1', f'Host: 127.0.0.1:{port}', 'Connection: close']
    lines += [f'{k}: {v}' for k, v in (headers or {}).items()]
    s.sendall(('\r\n'.join(lines) + '\r\n\r\n').encode())
    return s


def page(port):
    """Bytes of the viewer page over the wire, as a browser asking for gzip gets it."""
    c = http.client.HTTPConnection('127.0.0.1', port, timeout=10)
    c.request('GET', '/', headers={'Accept-Encoding': 'gzip'})
    r = c.getresponse()
    body = r.read()
    raw = gzip.decompress(body) if r.getheader('Content-Encoding') == 'gzip' else body
    c.close()
    return {'wire': len(body), 'raw': len(raw), 'status': r.status,
            'cached': 'no-store' not in (r.getheader('Cache-Control') or '')}


# Every measurement is taken many times and keeps the best of them: the share below (a quarter, at
# least three samples), and their median. What a run reports is what the app manages at its best on
# that machine, with the emulator's own hiccups left out, but never a single lucky sample.
SHARE = float(os.environ.get('PERF_BEST', '0.25'))
KEEP_MIN = 3
TRIES = int(os.environ.get('PERF_TRIES', '20'))


def best(samples, higher=False):
    """The median of the best SHARE of the samples: the lowest, or with higher the highest."""
    s = sorted(x for x in samples if x is not None)
    if not s:
        return None
    if higher:
        s.reverse()
    keep = s[:max(KEEP_MIN, math.ceil(len(s) * SHARE))]
    mid = len(keep) // 2
    return keep[mid] if len(keep) % 2 else (keep[mid - 1] + keep[mid]) / 2


def first_frame_ms(port, tries=TRIES):
    """Milliseconds from connecting to /stream to the end of the first JPEG, the best of many tries."""
    times = []
    for _ in range(tries):
        start = time.monotonic()
        s = _connect(port, '/stream')
        data = b''
        try:
            while True:
                chunk = s.recv(65536)
                if not chunk:
                    break
                data += chunk
                # The first frame is whole once the JPEG end marker after the first boundary arrived
                at = data.find(BOUNDARY)
                if at >= 0 and data.find(b'\xff\xd9', at) >= 0:
                    times.append((time.monotonic() - start) * 1000)
                    break
        except socket.timeout:
            pass
        finally:
            s.close()
        time.sleep(0.5)
    return round(best(times)) if times else None


class Watcher(threading.Thread):
    """One viewer reading a stream until stopped, counting bytes and frames.

    MJPEG frames are counted by their boundary. /video.h264 is records (u32 size, u8 flags,
    u64 timestamp, then the frame), so its frames are counted by walking the records.
    """

    def __init__(self, port, path):
        super().__init__(daemon=True)
        self.port, self.path = port, path
        self.bytes = self.frames = 0
        self.stop = threading.Event()

    def run(self):
        try:
            s = _connect(self.port, self.path, timeout=5)
        except OSError:
            return
        tail, h264, head, skip = b'', self.path.startswith('/video.h264'), True, 0
        try:
            while not self.stop.is_set():
                try:
                    chunk = s.recv(65536)
                except socket.timeout:
                    continue
                if not chunk:
                    break
                self.bytes += len(chunk)
                if not h264:
                    # A boundary may straddle two reads: keep the end of the last one
                    both = tail + chunk
                    self.frames += both.count(BOUNDARY) - tail.count(BOUNDARY)
                    tail = both[-len(BOUNDARY):]
                    continue
                buf = tail + chunk
                if head:
                    end = buf.find(b'\r\n\r\n')
                    if end < 0:
                        tail = buf
                        continue
                    buf, head = buf[end + 4:], False
                # Past the rest of a frame already counted, then whole record headers only
                at = min(skip, len(buf))
                skip -= at
                while skip == 0 and len(buf) - at >= 13:
                    size = int.from_bytes(buf[at:at + 4], 'big')
                    self.frames += 1
                    at += 13
                    step = min(size, len(buf) - at)
                    at += step
                    skip = size - step
                tail = buf[at:]
        finally:
            s.close()


class Viewers:
    """{count} viewers reading {path}. mark() starts a measured window, result() ends it."""

    def __init__(self, port, path, count):
        self.ws = [Watcher(port, path) for _ in range(count)]
        for w in self.ws:
            w.start()

    def mark(self):
        self.t0 = time.monotonic()
        self.b0, self.f0 = [w.bytes for w in self.ws], [w.frames for w in self.ws]

    def sample(self):
        """Now, and what all viewers have received so far: for slices of a window."""
        return time.monotonic(), sum(w.bytes for w in self.ws), sum(w.frames for w in self.ws), max(1, len(self.ws))

    def result(self):
        seconds = max(0.001, time.monotonic() - self.t0)
        n = max(1, len(self.ws))
        return {
            'kbps': round(sum(w.bytes - a for w, a in zip(self.ws, self.b0)) * 8 / 1000 / seconds / n),
            'fps': round(sum(w.frames - a for w, a in zip(self.ws, self.f0)) / seconds / n, 1),
        }

    def close(self):
        for w in self.ws:
            w.stop.set()
        for w in self.ws:
            w.join(6)


class Arrivals(threading.Thread):
    """Reads a stream and notes when each frame has fully arrived, and how big it was.

    /stream is MJPEG: a frame is whole at its JPEG end marker, which can't occur inside the
    picture's data. /video.h264 is records: u32 size, u8 flags, u64 timestamp, then the frame.
    """

    def __init__(self, port, path):
        super().__init__(daemon=True)
        self.path = path
        self.frames = []  # (monotonic seconds, bytes)
        self.lock = threading.Lock()
        self.stop = threading.Event()
        self.s = _connect(port, path, timeout=1)

    def run(self):
        buf, h264, head = b'', self.path.startswith('/video.h264'), True
        try:
            while not self.stop.is_set():
                try:
                    chunk = self.s.recv(65536)
                except socket.timeout:
                    continue
                if not chunk:
                    break
                now = time.monotonic()
                buf += chunk
                if head:
                    end = buf.find(b'\r\n\r\n')
                    if end < 0:
                        continue
                    buf, head = buf[end + 4:], False
                got = []
                if h264:
                    while len(buf) >= 13 and len(buf) >= 13 + int.from_bytes(buf[:4], 'big'):
                        size = int.from_bytes(buf[:4], 'big')
                        got.append(size)
                        buf = buf[13 + size:]
                else:
                    while (at := buf.find(b'\xff\xd9')) >= 0:
                        got.append(at)
                        buf = buf[at + 2:]
                with self.lock:
                    self.frames += [(now, n) for n in got]
        finally:
            self.s.close()

    def since(self, t):
        with self.lock:
            return [f for f in self.frames if f[0] > t]


def latency_ms(port, path, change, tries=TRIES):
    """Milliseconds from the screen changing to the frame showing it fully received, the best of
    many tries.

    The screen must be still otherwise: then MJPEG only repeats the same picture now and then, and
    H.264 sends small repeats. The change is the first MJPEG picture of another size, or the first
    big H.264 frame: Android can send a picture that hasn't changed yet first, so not merely the
    next one.
    change() changes the screen and returns the monotonic time it was done; anything Android
    still has to draw after that counts against Miroir, so the figure errs on the high side.
    """
    a = Arrivals(port, path)
    a.start()
    times = []
    try:
        for _ in range(tries):
            # Quiet first: what a viewer joining or the last change caused has gone through
            for _ in range(20):
                time.sleep(0.5)
                recent = a.since(time.monotonic() - 1.0)
                if path == '/stream' and len(recent) <= 1:
                    break
                if path != '/stream' and recent and max(n for _, n in recent) < 4096:
                    break
            quiet = [n for _, n in a.since(time.monotonic() - 1.0)]
            big = max([4096] + [3 * n for n in quiet])
            with a.lock:
                last = a.frames[-1][1] if a.frames else 0
            t = change()
            for _ in range(40):
                time.sleep(0.05)
                new = [f for f in a.since(t)
                       if (abs(f[1] - last) > max(512, last // 100) if path == '/stream' else f[1] > big)]
                if new:
                    times.append((new[0][0] - t) * 1000)
                    break
    finally:
        a.stop.set()
        a.join(3)
    return (round(best(times)) if times else None), [round(x) for x in times]
