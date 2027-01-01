#!/usr/bin/env python3
"""Measures Miroir on a device or emulator and writes the numbers as JSON.

    scripts/perf/perf_test.py APK OUT.json [--light] [--port 18100]

Installs the APK (a release build, signed), streams with fixed settings and runs scenarios:
cold start, the page and the first frame, the latency (to a viewer, and drawn in a browser's
page), nobody watching, one and two MJPEG viewers on a still and a moving screen, H.264, paused,
a real browser for a while, and theme switches (leaks).
For each it reads the phone's own counters (MiroirService.dump, through dumpsys), the app's CPU
time and memory, and what the viewers received. scripts/perf/report.py turns it into a report.

Every number is the median of the best quarter of many samples (probe.best): starts and delays are tried 20 times,
and a scenario's window is cut into slices, each a sample of its rates: one second for the
processor and the frames viewers get, five for the app's own counters (each read costs the app
some memory). Threads are read every few seconds, memory three times after the window. Counts of
rare events (garbage collections, connections) and bandwidth are over the whole window: in one
slice they are often zero, so their best would always be zero.

Emulator numbers are noisy: compare runs on the same kind of machine.
"""
import argparse
import json
import os
import re
import select
import shutil
import subprocess
import sys
import tempfile
import time

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import probe  # noqa: E402

ACT = 'com.miroir.MainActivity'
SERVICE = 'com.miroir.MiroirService'
PHONE_PORT = 8080
WINDOW = int(os.environ.get('PERF_WINDOW', '30'))


def adb(*args, check=False, timeout=60):
    try:
        r = subprocess.run(['adb', *args], capture_output=True, text=True, timeout=timeout)
    except subprocess.TimeoutExpired:
        # A slow emulator: one missed step costs a number, not the whole run
        print(f'warning: adb {" ".join(args)} took over {timeout} s', file=sys.stderr)
        if check:
            raise
        return ''
    if check and r.returncode:
        raise RuntimeError(f'adb {" ".join(args)}: {r.stderr.strip()}')
    return r.stdout


def shell(cmd, timeout=60):
    return adb('shell', cmd, timeout=timeout)


class Phone:
    def __init__(self, pkg, port, act=ACT):
        self.pkg, self.port, self.act = pkg, port, act
        # Actions are named after the app's own package: com.miroir, or com.screenstream before it
        self.mover = None
        # Settings wouldn't come forward: what is measured meanwhile is a still screen's
        self.still = False
        self.ticks = int(shell('getconf CLK_TCK').strip() or 100)

    def action(self, name, *extras):
        ns = self.act.rsplit('.', 1)[0]
        shell(f'am start -W -n {self.pkg}/{self.act} -a {ns}.{name} ' + ' '.join(extras))
        # Actions bring Miroir's screen forward: back to the moving one
        if self.mover:
            self.keep_moving()

    def keep_moving(self):
        """Settings in front and scrolling, or the numbers that follow are a still screen's."""
        for attempt in range(4):
            # In a task of its own: reopened, an old one comes back with whatever a stray tap opened
            shell('am start -W -f 0x10008000 -a android.settings.SETTINGS')
            if self.mover.poll() is not None:
                self.mover = self._swipe()
            # Asked of Android, not of Miroir: with nobody watching, Miroir rightly captures nothing.
            # A slow emulator can take seconds to give it the focus
            for _ in range(8):
                time.sleep(1)
                focus = shell('dumpsys window | grep mCurrentFocus').strip()
                if 'com.android.settings' in focus:
                    self.still = False
                    return
            print(f'warning: the screen isn\'t moving (try {attempt + 1}), in front: {focus}', file=sys.stderr)
            # A system dialog (an app not responding, a crash) can sit in front of everything,
            # and a swipe taken as a tap can open Settings' search
            shell('am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS')
            shell('am force-stop com.google.android.settings.intelligence')
            shell('input keyevent KEYCODE_HOME')
        print('warning: the screen is still: what needs it moving is left out', file=sys.stderr)
        self.still = True

    def _swipe(self):
        w, h = (int(x) for x in shell('wm size').strip().split()[-1].split('x'))
        # Clear of the search bar at the top, which a swipe taken as a tap would open
        x, top, bottom = w // 2, h * 2 // 5, h * 3 // 4
        return subprocess.Popen(
            ['adb', 'shell', f'while true; do input swipe {x} {bottom} {x} {top} 300; input swipe {x} {top} {x} {bottom} 300; done'],
            stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)

    def move(self, on):
        """A moving screen: Android's settings scrolled up and down, on the phone itself."""
        if on and not self.mover:
            self.mover = self._swipe()
            self.keep_moving()
        elif not on and self.mover:
            self.mover.kill()
            self.mover = None
            shell('pkill -f "input swipe"')
            # Left open, Android's settings stay listed as a top activity and confuse later tests
            shell('am force-stop com.android.settings')

    def set(self, **values):
        self.action('SET', *[f'--es {k} {v}' for k, v in values.items()])

    def pid(self):
        return shell(f'pidof {self.pkg}').strip().split(' ')[0]

    def counters(self):
        out = shell(f'dumpsys activity service {self.pkg}/{self.act.rsplit(".", 1)[0]}.{SERVICE.rsplit(".", 1)[1]}')
        c = {}
        for k, v in re.findall(r'perf\.(\w+)=(\S+)', out):
            try:
                c[k] = int(v)
            except ValueError:
                c[k] = v
        return c

    def cpu_ticks(self):
        stat = shell(f'cat /proc/{self.pid()}/stat').split(')')[-1].split()
        # utime and stime: fields 14 and 15, 12 and 13 after the name
        return int(stat[11]) + int(stat[12])

    def threads(self):
        return int(shell(f'ls /proc/{self.pid()}/task | wc -l').strip() or 0)

    def pss_mb(self):
        out = shell(f'dumpsys meminfo {self.pkg}')
        m = re.search(r'TOTAL PSS:\s+(\d+)', out) or re.search(r'^\s*TOTAL\s+(\d+)', out, re.M)
        return round(int(m.group(1)) / 1024, 1) if m else None

    def activities(self):
        m = re.search(r'Activities:\s+(\d+)', shell(f'dumpsys meminfo {self.pkg}'))
        return int(m.group(1)) if m else None

    def snapshot(self):
        return {'t': time.monotonic(), 'cpu': self.cpu_ticks(), **self.counters()}

    def tap(self, pattern):
        """Taps the first thing on screen whose text matches: how builds that take no actions over
        adb are started. Scrolls down to find it."""
        for _ in range(6):
            shell('uiautomator dump /data/local/tmp/ui.xml')
            for node in re.findall(r'<node [^>]*>', shell('cat /data/local/tmp/ui.xml')):
                text = re.search(r' text="([^"]*)"', node)
                if text and re.search(pattern, text.group(1), re.I):
                    x1, y1, x2, y2 = map(int, re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', node).groups())
                    shell(f'input tap {(x1 + x2) // 2} {(y1 + y2) // 2}')
                    return True
            shell('input swipe 540 1800 540 500 300')
            time.sleep(1)
        return False

    def rates(self, before, after):
        """The window below without memory and threads, which are read on their own."""
        return self.window(before, after, False)

    def window(self, before, after, mem=True):
        """What happened between two snapshots, per second. Builds older than the counters only
        give processor, threads and memory: the rest is None, not zero."""
        s = max(0.001, after['t'] - before['t'])
        d = lambda k: after.get(k, 0) - before.get(k, 0)
        encoded = d('encoded')
        if 'captured' not in after:
            return {'cpu_pct': round(d('cpu') / self.ticks / s * 100, 1), **({'threads': self.threads(), 'pss_mb': self.pss_mb()} if mem else {})}
        return {
            'cpu_pct': round(d('cpu') / self.ticks / s * 100, 1),
            'captured_fps': round(d('captured') / s, 1),
            'encoded_fps': round(encoded / s, 1),
            'codec_fps': round(d('codec_frames') / s, 1),
            'audio_reads_s': round(d('audio_reads') / s, 1),
            'encode_ms': round(d('encode_ns') / encoded / 1e6, 1) if encoded > 0 else None,
            'alloc_mb_s': round(d('bytes_allocated') / s / 1e6, 2),
            'gc_min': round(d('gc_count') / s * 60, 1),
            'accepted_min': round(d('accepted') / s * 60, 1),
            # What the connections were for, and who was hung up on: per minute
            **{f'{k}_min': round(d(k) / s * 60, 1) for k in after
               if k.startswith('req_') or k in ('hung_up', 'sse_dropped', 'refused')},
            **({'threads': self.threads(), 'pss_mb': self.pss_mb()} if mem else {}),
        }


class Changer:
    """Changes the phone's screen on demand, through a shell kept open: Android's pointer location
    overlay turned on and off. Returns when the setting is written, as seen from the computer."""

    def __init__(self):
        self.p = subprocess.Popen(['adb', 'shell'], stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True, bufsize=1)
        self.on, self.n = False, 0

    def __call__(self):
        self.on, self.n = not self.on, self.n + 1
        self.p.stdin.write(f'settings put system pointer_location {int(self.on)}; echo done{self.n}\n')
        self.p.stdin.flush()
        end = time.monotonic() + 15  # a stalled adb shell once hung a run for 9 hours
        while True:
            if not select.select([self.p.stdout], [], [], max(0, end - time.monotonic()))[0]:
                raise RuntimeError('the adb shell stopped answering')
            line = self.p.stdout.readline()
            if not line:
                raise RuntimeError('the adb shell closed')
            if f'done{self.n}' in line:
                return time.monotonic()

    def close(self):
        try:
            self.p.stdin.write('settings put system pointer_location 0; exit\n')
            self.p.stdin.flush()
            self.p.wait(10)
        except (OSError, subprocess.TimeoutExpired):
            self.p.kill()
            shell('settings put system pointer_location 0')


def page_latency(port, h264=False):
    """What someone watching sees: from the screen changing to the change drawn in the viewer
    page, in a real browser (scripts/perf/browser_latency.mjs). {} without node or Chrome."""
    script = os.path.join(os.path.dirname(os.path.abspath(__file__)), 'browser_latency.mjs')
    if not shutil.which('node'):
        return {}
    try:
        out = subprocess.run(['node', script, str(port), str(probe.TRIES)] + (['--h264'] if h264 else []),
                             capture_output=True, text=True, timeout=300)
        got = json.loads(out.stdout.strip().splitlines()[-1])
    except (subprocess.TimeoutExpired, ValueError, IndexError) as e:
        print(f'warning: no latency from the browser: {e}', file=sys.stderr)
        return {}
    print(f'latency in the page: {got}', file=sys.stderr)
    return {k: (round(probe.best(v['tries'])) if v['tries'] else None) for k, v in got.items()}


# Rates sampled per slice, and the ones where more is better
SLICED = ('captured_fps', 'encoded_fps', 'codec_fps', 'audio_reads_s', 'encode_ms', 'alloc_mb_s')
# Captured beyond what is sent is wasted work: fewer is better there
HIGHER = ('encoded_fps', 'codec_fps', 'viewer_fps')
# Each read of the app's counters costs it about 33 KB of allocations: every few seconds, not each
COUNTERS_EVERY = 5
# Readings that go up and down; the other counters only grow, unless ART resets them
GAUGES = ('t', 'cpu', 'threads', 'heap_used')


def measure(phone, viewers=None, seconds=WINDOW):
    """A scenario's numbers, each from the best quarter of its slices: the processor and what viewers get
    from one-second slices, read from outside the app; the app's own rates from five-second ones.
    Events (garbage collections, connections) and bandwidth over the whole window."""
    if viewers:
        time.sleep(2)
    full = [phone.snapshot()]
    start = full[0]['t']
    cpu, seen, threads = [(start, full[0]['cpu'])], [viewers.sample()] if viewers else [], []
    i = 0
    while cpu[-1][0] - start < seconds:
        i += 1
        time.sleep(max(0.0, start + i - time.monotonic()))
        if i % COUNTERS_EVERY == 0 or i >= seconds:
            full.append(phone.snapshot())
            cpu.append((full[-1]['t'], full[-1]['cpu']))
        else:
            cpu.append((time.monotonic(), phone.cpu_ticks()))
        if viewers:
            seen.append(viewers.sample())
        if i % 4 == 1:
            threads.append(phone.threads())
    # ART's counters go back to zero now and then: a slice where any went down is left out, and
    # the whole window adds up only the steps forward
    pairs = list(zip(full, full[1:]))
    counted = lambda k, v: isinstance(v, int) and k not in GAUGES
    steady = lambda a, b: all(v >= a.get(k, 0) for k, v in b.items() if counted(k, v))
    total = dict(full[0])
    for a, b in pairs:
        for k, v in b.items():
            if counted(k, v):
                total[k] = total.get(k, 0) + max(0, v - a.get(k, 0))
    total['t'], total['cpu'] = full[-1]['t'], full[-1]['cpu']
    got = phone.window(full[0], total, False)
    slices = [phone.rates(a, b) for a, b in pairs if steady(a, b)]
    for k in SLICED:
        if k in got:
            v = probe.best([sl.get(k) for sl in slices], k in HIGHER)
            got[k] = None if v is None else round(v, 2 if k == 'alloc_mb_s' else 1)
    got['cpu_pct'] = round(probe.best([(c2 - c1) / phone.ticks / (t2 - t1) * 100
                                       for (t1, c1), (t2, c2) in zip(cpu, cpu[1:])]), 1)
    got['threads'] = round(probe.best(threads)) if threads else None
    # Memory only once the window is over: dumpsys meminfo makes the app collect its garbage and
    # resets ART's counters, which would count against the window
    pss = probe.best([phone.pss_mb() for _ in range(3)])
    got['pss_mb'] = None if pss is None else round(pss, 1)
    if viewers:
        fps = probe.best([(b[2] - a[2]) / (b[0] - a[0]) / a[3] for a, b in zip(seen, seen[1:])], True)
        got['viewer_fps'] = None if fps is None else round(fps, 1)
        # Bandwidth is an amount, not a performance: over the whole window, as its best second on
        # a still screen is nothing at all
        a, b = seen[0], seen[-1]
        got['viewer_kbps'] = round((b[1] - a[1]) * 8 / 1000 / (b[0] - a[0]) / a[3])
    return got


def wait_up(port, tries=40):
    for _ in range(tries):
        try:
            if probe.page(port)['status'] == 200:
                return True
        except OSError:
            pass
        time.sleep(1)
    return False


def browser_session(port, seconds):
    """A real browser on the viewer page, for what the page itself asks of the phone."""
    chrome = os.environ.get('CHROME') or next(
        (c for c in ('google-chrome', 'chromium', 'chromium-browser') if shutil.which(c)), None)
    if not chrome:
        return None
    profile = tempfile.mkdtemp()
    p = subprocess.Popen([chrome, '--headless=new', '--no-sandbox', '--disable-gpu', '--mute-audio',
                          f'--user-data-dir={profile}', '--remote-debugging-port=0',
                          f'http://127.0.0.1:{port}/'], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    return p, profile


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('apk')
    ap.add_argument('out')
    ap.add_argument('--light', action='store_true')
    ap.add_argument('--port', type=int, default=18100)
    # Old builds: another package or activity (com.screenstream before 2.0)
    ap.add_argument('--pkg')
    ap.add_argument('--activity', default=ACT)
    a = ap.parse_args()
    pkg = a.pkg or ('com.miroir.light' if a.light else 'com.miroir')
    m = {}
    sdk = int(shell('getprop ro.build.version.sdk').strip())
    size = shell('wm size').strip().split()[-1]

    # -d: an old build is measured after a newer one. Signed by another key: out with it first
    try:
        adb('install', '-r', '-d', '-g', a.apk, check=True, timeout=180)
    except RuntimeError as e:
        if 'INSTALL_FAILED_UPDATE_INCOMPATIBLE' not in str(e):
            raise
        adb('uninstall', pkg)
        adb('install', '-g', a.apk, check=True, timeout=180)
    shell(f'pm clear {pkg}')
    for other in ('com.miroir', 'com.miroir.debug', 'com.miroir.light', 'com.miroir.light.debug', 'com.screenstream'):
        if other != pkg:
            shell(f'am force-stop {other}')
    shell(f'pm grant {pkg} android.permission.RECORD_AUDIO')
    shell(f'pm grant {pkg} android.permission.POST_NOTIFICATIONS')
    shell(f'appops set {pkg} PROJECT_MEDIA allow')
    shell('input keyevent KEYCODE_WAKEUP')
    shell('wm dismiss-keyguard')
    shell('settings put system screen_off_timeout 1800000')
    phone = Phone(pkg, a.port, a.activity)

    # Cold start: process killed each time, the screen measured until its first frame
    # TotalTime is Miroir's own first frame. While it asks for a permission on start, a system
    # prompt opens first and only WaitTime comes back: the whole launch, prompt included
    starts = []
    for _ in range(probe.TRIES):
        shell(f'am force-stop {pkg}')
        time.sleep(1)
        out = shell(f'am start -W -n {pkg}/{a.activity}')
        t = re.search(r'TotalTime:\s+(\d+)', out) or re.search(r'WaitTime:\s+(\d+)', out)
        if t:
            starts.append(int(t.group(1)))
        shell('input keyevent KEYCODE_BACK')
    m['start.cold_ms'] = round(probe.best(starts)) if starts else None

    # Fixed settings, so runs compare: MJPEG, the whole screen, 30 fps, quality 70, no auto quality
    phone.set(codec='mjpeg', fps=30, quality=70, percent=100, auto_quality='false')
    phone.action('START_STREAM')
    adb('forward', f'tcp:{a.port}', f'tcp:{PHONE_PORT}')
    # Builds that take no action over adb: their own Start button
    if not wait_up(a.port, 10):
        shell(f'am start -W -n {pkg}/{a.activity}')
        time.sleep(2)
        phone.tap(r'^start')
    if not wait_up(a.port):
        sys.exit('the stream did not come up')
    time.sleep(3)
    counted = 'captured' in phone.counters()
    if not counted:
        print('warning: no counters in this build: processor, threads and memory only', file=sys.stderr)

    pg = probe.page(a.port)
    m['page.wire_kb'] = round(pg['wire'] / 1024, 1)
    m['page.cached'] = pg['cached']
    m['stream.first_frame_ms'] = probe.first_frame_ms(a.port)

    # From the screen changing to the frame showing it at a viewer, on a still screen
    change = Changer()
    try:
        m['latency.mjpeg_ms'], tries = probe.latency_ms(a.port, '/stream', change)
        print(f'latency, MJPEG: {tries}', file=sys.stderr)
        m['latency.page_mjpeg_ms'] = page_latency(a.port).get('page')
        if not a.light and counted:
            phone.action('STOP_STREAM')
            time.sleep(2)
            phone.set(codec='h264')
            phone.action('START_STREAM')
            if wait_up(a.port):
                time.sleep(3)
                m['latency.h264_ms'], tries = probe.latency_ms(a.port, '/video.h264', change)
                print(f'latency, H.264: {tries}', file=sys.stderr)
                # Through WebCodecs (HTTPS, or the same computer), then the media element (plain HTTP)
                page = page_latency(a.port, h264=True)
                m['latency.page_h264_ms'], m['latency.page_h264_http_ms'] = page.get('page'), page.get('page_mse')
            phone.action('STOP_STREAM')
            time.sleep(2)
            phone.set(codec='mjpeg')
            phone.action('START_STREAM')
            wait_up(a.port)
            time.sleep(3)
    except RuntimeError as e:
        # No delay for this build, but the rest is still worth measuring, back on MJPEG
        print(f'warning: no latency: {e}', file=sys.stderr)
        if not a.light and counted:
            phone.action('STOP_STREAM')
            time.sleep(2)
            phone.set(codec='mjpeg')
            phone.action('START_STREAM')
            wait_up(a.port)
            time.sleep(3)
    finally:
        change.close()

    def scenario(name, viewers=None, seconds=WINDOW, picture=True):
        got = measure(phone, viewers, seconds)
        # Numbers from a screen meant to move that didn't would read as the app's fault. The mover
        # is checked at the start; a window where a watched screen made no frame at all stopped
        # moving during it
        stopped = viewers and picture and not (got.get('captured_fps') or got.get('encoded_fps'))
        if phone.mover and (phone.still or stopped):
            if stopped:
                print(f'warning: {name}: the screen stopped moving during the window, no numbers kept', file=sys.stderr)
            got = {k: None for k in got}
        for k, v in got.items():
            m[f'{name}.{k}'] = v

    # One viewer, still screen (the app's own start page): nothing new to send
    v = probe.Viewers(a.port, '/stream', 1)
    scenario('mjpeg1_still', v)
    v.close()

    # From here the screen moves, the costly case: someone using the phone
    phone.move(True)
    try:
        # Nobody watching: ideally nothing runs
        time.sleep(3)
        scenario('idle')

        v = probe.Viewers(a.port, '/stream', 1)
        scenario('mjpeg1', v)
        v.close()
        if not a.light:
            v = probe.Viewers(a.port, '/stream', 2)
            scenario('mjpeg2', v)
            v.close()

            # One viewer on a slow link beside a normal one: the phone must not slow the other or
            # pile up work for it. Read on the phone itself, so TCP pushes back (adb's forward
            # would buffer it all): about 40 KB/s
            slow = subprocess.Popen(['adb', 'shell',
                f"(printf 'GET /stream HTTP/1.1\\r\\nHost: phone\\r\\n\\r\\n'; sleep 3600) | nc 127.0.0.1 {PHONE_PORT}"
                " | while dd bs=4096 count=1 of=/dev/null 2>/dev/null; do sleep 0.1; done"],
                stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
            v = probe.Viewers(a.port, '/stream', 1)
            scenario('slow_viewer', v)
            # What the phone holds for it, not yet sent: the delay it has built up. The other
            # viewer's queue is small, so the largest is the slow one's
            held = []
            for _ in range(5):
                queues = [int(f[4].split(':')[0], 16) for f in
                          (l.split() for l in shell('cat /proc/net/tcp /proc/net/tcp6').splitlines()[1:])
                          if len(f) > 4 and f[1].endswith(f':{PHONE_PORT:04X}') and f[3] == '01']
                held.append(max(queues, default=0) / 1024)
                time.sleep(1)
            m['slow_viewer.backlog_kb'] = round(sorted(held)[len(held) // 2])
            v.close()
            slow.kill()
            shell(f'pkill -x nc')

            if counted:
                # Motion detection with nobody watching: a camera for an NVR, idle
                phone.set(onvif='true', motion='true')
                time.sleep(4)
                scenario('motion')
                phone.set(motion='false', onvif='false')
                time.sleep(2)

                # Sound (on by default) to one listener, as a default install serves it (PCM),
                # nobody on the picture
                v = probe.Viewers(a.port, '/audio', 1)
                scenario('sound', v, picture=False)
                v.close()

            # A browser on the page: what the page asks of the phone, connections included
            before = phone.counters()
            b = browser_session(a.port, WINDOW) if counted else None
            if b:
                # What the page asks for once loaded, not its loading: a slow runner can take
                # many seconds to start the browser
                for _ in range(60):
                    now = phone.counters()
                    if all(now.get(k, 0) > before.get(k, 0) for k in ('req_events', 'req_ping')):
                        break
                    time.sleep(1)
                else:
                    print('warning: the page never connected', file=sys.stderr)
                time.sleep(4)
                scenario('browser')
                b[0].kill()
                shutil.rmtree(b[1], ignore_errors=True)

        # H.264: the same picture through the encoder, nobody watching then one viewer
        if not a.light and counted:
            phone.action('STOP_STREAM')
            time.sleep(2)
            phone.set(codec='h264')
            phone.action('START_STREAM')
            # Once, a restart answered on its port but never streamed and the run read 0 kbps: one more
            # restart, then no numbers rather than false ones. No viewer before the idle measure
            def h264_round():
                if not wait_up(a.port):
                    return False
                time.sleep(3)
                scenario('h264_idle')
                v = probe.Viewers(a.port, '/video.h264', 1)
                scenario('h264_1', v)
                v.close()
                return m.get('h264_1.viewer_kbps') != 0
            if not h264_round():
                print("warning: H.264 didn't stream after the restart, trying once more", file=sys.stderr)
                phone.action('STOP_STREAM')
                time.sleep(2)
                phone.action('START_STREAM')
                if not h264_round():
                    print('warning: no H.264 numbers this run, it never streamed', file=sys.stderr)
                    for k in [k for k in m if k.startswith('h264_')]:
                        m[k] = None
            phone.action('STOP_STREAM')
            time.sleep(2)
            phone.set(codec='mjpeg')
            phone.action('START_STREAM')
            wait_up(a.port)
            time.sleep(3)

        # Paused: ideally nothing runs either. Builds without counters may not take the action
        if counted:
            phone.action('PAUSE_STREAM')
            time.sleep(2)
            scenario('paused', seconds=min(WINDOW, 20))
            phone.action('RESUME_STREAM')
    finally:
        phone.move(False)

    # Leaks: switching themes starts the screen again each time; nothing should keep the old ones
    if not a.light and counted:
        for theme in ('dark', 'light', 'dark', 'light', 'system'):
            phone.set(theme=theme)
            time.sleep(2)
        if sdk >= 29:
            shell(f'am dumpheap -g {pkg} /data/local/tmp/miroir-perf.hprof', timeout=120)
            shell('rm -f /data/local/tmp/miroir-perf.hprof')
        time.sleep(2)
        m['leak.activities'] = phone.activities()

    phone.action('STOP_STREAM')
    adb('forward', '--remove', f'tcp:{a.port}')
    out = {'edition': 'light' if a.light else 'full', 'sdk': sdk, 'screen': size, 'window_s': WINDOW,
           'metrics': m}
    with open(a.out, 'w') as f:
        json.dump(out, f, indent=1)
    # What the app said during the run, for any number that looks wrong
    with open(os.path.splitext(a.out)[0] + '-logcat.txt', 'w') as f:
        f.write(adb('logcat', '-d', '-s', 'ErrorReporter', timeout=60))
    print(json.dumps(out, indent=1))


if __name__ == '__main__':
    main()
