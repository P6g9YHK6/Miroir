"""Viewers for the performance test: what reaches a browser, measured from the computer's side.

Used by scripts/perf/perf_test.py through an adb port forward. Standard library only.
"""
import gzip
import http.client
import socket
import statistics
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


def first_frame_ms(port, tries=5):
    """Milliseconds from connecting to /stream to the end of the first JPEG, median of a few tries."""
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
    return round(statistics.median(times)) if times else None


class Watcher(threading.Thread):
    """One viewer reading a stream until stopped, counting bytes and (for MJPEG) frames."""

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
        tail = b''
        try:
            while not self.stop.is_set():
                try:
                    chunk = s.recv(65536)
                except socket.timeout:
                    continue
                if not chunk:
                    break
                self.bytes += len(chunk)
                # A boundary may straddle two reads: keep the end of the last one
                both = tail + chunk
                self.frames += both.count(BOUNDARY) - tail.count(BOUNDARY)
                tail = both[-len(BOUNDARY):]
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
