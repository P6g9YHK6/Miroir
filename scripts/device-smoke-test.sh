#!/usr/bin/env bash
# End-to-end check of a debug build on a connected device or emulator: starts a
# stream without any taps (permissions are granted over adb), then talks to the
# built-in HTTP server through an adb port forward. It also rotates the screen and
# changes its size to stand in for a foldable, and checks the stream follows.
#
#   scripts/device-smoke-test.sh [path/to/app-full-debug.apk]
#
# Uses whatever device adb picks; set ANDROID_SERIAL to choose one, and SMOKE_PORT to
# test two at once (local port, 18080 by default). The rotation and screen size are put
# back when the test ends, even if it fails.
# Set SMOKE_OUT to a directory to keep evidence of the run there: the log,
# phone screenshots, frames pulled from the stream, the viewer page, the SSE
# capture, logcat, and (if Chrome is installed) a browser screenshot.
set -euo pipefail

APK=${1:-app/build/outputs/apk/full/debug/app-full-debug.apk}
PKG=com.miroir.debug
ACT=com.miroir.MainActivity
PORT=8080
LOCAL=${SMOKE_PORT:-18080}
BASE=http://127.0.0.1:$LOCAL
TMP=$(mktemp -d)
OUT=${SMOKE_OUT:-}

ORIG_ACCEL=
TILE=
STUCK=
PREFS_SAVED=
A11Y_BEFORE=
RTMP_SERVER=
RTMP_PORT=
MTX_PID=
cleanup() {
    [ -z "$RTMP_SERVER" ] || kill "$RTMP_SERVER" 2>/dev/null || true
    [ -z "$RTMP_PORT" ] || adb reverse --remove tcp:$RTMP_PORT >/dev/null 2>&1 || true
    if [ -n "$MTX_PID" ]; then
        kill "$MTX_PID" 2>/dev/null || true
        adb reverse --remove tcp:18889 >/dev/null 2>&1 || true
    fi
    [ -z "$STUCK" ] || kill "$STUCK" 2>/dev/null || true
    # Give the debug build its own settings back after the codec session
    if [ -n "$PREFS_SAVED" ]; then
        adb shell am force-stop "$PKG" >/dev/null 2>&1 || true
        if [ -s "$TMP/prefs.xml" ]; then
            adb shell "run-as $PKG sh -c 'cat > shared_prefs/miroir_settings.xml'" < "$TMP/prefs.xml" || true
        else
            adb shell run-as "$PKG" rm -f shared_prefs/miroir_settings.xml || true
        fi
    fi
    if [ -n "$A11Y_BEFORE" ]; then
        if [ "$A11Y_BEFORE" = null ]; then adb shell settings delete secure enabled_accessibility_services >/dev/null 2>&1 || true
        else adb shell settings put secure enabled_accessibility_services "$A11Y_BEFORE" || true; fi
    fi
    [ -z "$TILE" ] || adb shell cmd statusbar remove-tile "$TILE" >/dev/null 2>&1 || true
    [ -n "$OUT" ] && adb logcat -d > "$OUT/logcat.txt" 2>/dev/null || true
    # Put the screen back the way it was if the rotation and fold checks ran
    if [ -n "$ORIG_ACCEL" ]; then
        adb shell wm size reset >/dev/null 2>&1 || true
        adb shell wm user-rotation free >/dev/null 2>&1 || true
        adb shell settings put system user_rotation 0 >/dev/null 2>&1 || true
        adb shell settings put system accelerometer_rotation "$ORIG_ACCEL" >/dev/null 2>&1 || true
    fi
    rm -rf "$TMP"
    adb forward --remove tcp:$LOCAL >/dev/null 2>&1 || true
}
trap cleanup EXIT

if [ -n "$OUT" ]; then
    mkdir -p "$OUT"
    exec > >(tee "$OUT/log.txt") 2>&1
fi

fail() { echo "FAIL: $*" >&2; shot failed; adb logcat -d -s ErrorReporter AndroidRuntime:E | tail -40 >&2; exit 1; }
# A check that passed, and after its message the modules it exercises, kept in marks.tsv for
# the site's map
pass() {
    echo "ok   $1"
    [ -z "${OUT:-}" ] || printf '%s\t%s\t%s\n' "$(basename "$0" .sh)" "${*:2}" "$1" >> "$OUT/marks.tsv"
}

# Evidence helpers, no-ops without SMOKE_OUT
# The screen as a PNG in $1: on a phone with two screens (a Fold), the one in use
screen_png() {
    local d
    d=$(adb shell dumpsys display | grep -m1 -oE 'mPrimaryDisplayDevice=[^(]*\(local:[0-9]+' | grep -oE '[0-9]+$')
    if [ -n "$d" ] && adb exec-out screencap -d "$d" -p > "$1" 2>/dev/null && head -c 4 "$1" | grep -q PNG; then return 0; fi
    adb exec-out screencap -p > "$1"
}
shot() { [ -z "$OUT" ] || screen_png "$OUT/$1.png" || true; }

# Smoothness, as a viewer sees it: the debug build's test pattern moves on screen, and the stream
# must bring fresh frames often and never hold a picture long (scripts/smooth.py). Limits fit a
# real phone, looser on an emulator; SMOOTH_FPS, SMOOTH_GAP and SMOOTH_CUT (ms) set them.
if [ "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" = 1 ] || adb shell getprop ro.product.model | grep -q sdk_gphone; then
    # An emulator shares a busy machine: only real stalls fail it
    SMOOTH_FPS=${SMOOTH_FPS:-5}; SMOOTH_GAP=${SMOOTH_GAP:-700}
else
    SMOOTH_FPS=${SMOOTH_FPS:-15}; SMOOTH_GAP=${SMOOTH_GAP:-250}
fi
SMOOTH_CUT=${SMOOTH_CUT:-1500}
pattern() { adb shell am start -W -n "$PKG/com.miroir.TestPattern" >/dev/null; sleep 2; }
pattern_off() { adb shell input keyevent KEYCODE_BACK; sleep 1; }
# smooth NAME URL MARKS...
smooth() {
    local name=$1 url=$2 out
    shift 2
    pattern
    out=$(python3 "$(dirname "$0")/smooth.py" "$url" 6 --min-fps "$SMOOTH_FPS" --max-gap "$SMOOTH_GAP") || { pattern_off; fail "$name isn't smooth: $out"; }
    pattern_off
    pass "$name stays smooth: $out" "$@"
}
# smooth_across NAME URL CHANGE MARKS...: CHANGE runs 2 s in; one connection must last it all
smooth_across() {
    local name=$1 url=$2 change=$3 out cp
    shift 3
    pattern
    ( sleep 2; eval "$change" ) &
    cp=$!
    out=$(python3 "$(dirname "$0")/smooth.py" "$url" 10 --whole --max-gap "$SMOOTH_CUT") || { wait $cp; pattern_off; fail "$name cuts the stream: $out"; }
    wait $cp
    pattern_off
    pass "$name without a cut: $out" "$@"
}
keep() { [ -z "$OUT" ] || cp "$1" "$OUT/$2"; }
. "$(dirname "$0")/sound-check.sh"
# Writes the first JPEG of an MJPEG capture to $2, exits non-zero if there is none
first_jpeg() {
    python3 - "$1" "$2" <<'EOF'
import sys
d = open(sys.argv[1], 'rb').read()
i = d.find(b'\r\n\r\n', d.find(b'--frame')) + 4
assert d[i:i + 2] == b'\xff\xd8', d[i - 4:i + 12]
j = d.find(b'\xff\xd9', i)
assert j > 0, 'truncated JPEG'
if sys.argv[2] != '-':
    open(sys.argv[2], 'wb').write(d[i:j + 2])
EOF
}
# Prints "width height" of a JPEG file
jpeg_dims() {
    python3 - "$1" <<'EOF'
import struct, sys
d = open(sys.argv[1], 'rb').read()
i = 2
while i < len(d):
    marker, length = d[i + 1], struct.unpack('>H', d[i + 2:i + 4])[0]
    if marker in (0xC0, 0xC1, 0xC2):
        h, w = struct.unpack('>HH', d[i + 5:i + 9])
        print(w, h)
        break
    i += 2 + length
EOF
}
# What a viewer actually sees; best effort, never fails the run
browser_shot() {
    [ -n "$OUT" ] || return 0
    local chrome
    chrome=$(command -v google-chrome || command -v chromium || command -v chromium-browser || true)
    [ -n "$chrome" ] || return 0
    # --timeout stops the load after 8s, the stream itself never finishes loading
    timeout 40 "$chrome" --headless=new --no-sandbox --disable-gpu --hide-scrollbars \
        --window-size=1280,800 --timeout=8000 \
        --screenshot="$OUT/$1.png" "$BASE/" >/dev/null 2>&1 || true
    [ -s "$OUT/$1.png" ] && echo "     $1 screenshot saved" || echo "     $1 screenshot skipped"
}

# Stream shapes: landscape, portrait (phone-like, taller than 3:2) or unfolded
# (portrait but close to square, like an open foldable)
is_shape() {
    case $1 in
        landscape) [ "$2" -gt "$3" ] ;;
        portrait)  [ "$2" -lt "$3" ] && [ $(($2 * 3)) -lt $(($3 * 2)) ] ;;
        unfolded)  [ "$2" -le "$3" ] && [ $(($2 * 3)) -gt $(($3 * 2)) ] ;;
        # Taller than wide, whatever the screen: a cropped tablet picture (800x1024) is still upright
        upright)   [ "$2" -lt "$3" ] ;;
    esac
}
stream_size() { curl -s -N -m 3 "$BASE/events" | grep -o '"w":[0-9]*,"h":[0-9]*' | head -1 | tr -c '0-9\n' ' '; }
# Waits up to 10s for the size the server reports to take the shape $1
wait_shape() {
    local w= h=
    for _ in $(seq 1 10); do
        read -r w h <<<"$(stream_size)"
        [ -n "$h" ] && is_shape "$1" "$w" "$h" && return 0
        sleep 1
    done
    echo "     stream is ${w:-?}x${h:-?}, expected $1"
    return 1
}
# Pulls a live frame, keeps it as evidence ($1.jpg) and checks the picture itself has shape $2.
# A slow emulator can still send a frame from before the change, or none yet, so it tries for 10s
check_frame() {
    local w= h= got=
    for _ in $(seq 1 5); do
        curl -s -m 3 "$BASE/stream" -o "$TMP/shape.bin" || true
        if first_jpeg "$TMP/shape.bin" "$TMP/shape.jpg"; then
            got=1
            read -r w h <<<"$(jpeg_dims "$TMP/shape.jpg")"
            is_shape "$2" "$w" "$h" && break
        fi
        sleep 1
    done
    [ -n "$got" ] || fail "no frame in the $2 stream"
    keep "$TMP/shape.jpg" "$1.jpg"
    is_shape "$2" "$w" "$h" || fail "the $2 stream sends ${w}x${h} frames"
}
# Taps one of the app's views, found by its resource id
tap_id() {
    local b x1 y1 x2 y2
    # A slow emulator can take a moment to show it
    for _ in 1 2 3 4 5; do
        adb shell "rm -f /sdcard/ui.xml; uiautomator dump /sdcard/ui.xml" >/dev/null 2>&1 || true
        b=$(adb shell "cat /sdcard/ui.xml 2>/dev/null" | grep -o "resource-id=\"$PKG:id/$1\"[^>]*bounds=\"[^\"]*\"" \
            | grep -o '\[[0-9,]*\]\[[0-9,]*\]' | head -1) || true
        [ -z "$b" ] || break
        sleep 1
    done
    [ -n "$b" ] || fail "$1 isn't on screen"
    read -r x1 y1 x2 y2 <<<"$(echo "$b" | tr -c '0-9' ' ')"
    adb shell input tap $(( (x1 + x2) / 2 )) $(( (y1 + y2) / 2 ))
}
# The settings list: behind a button on a phone, beside the rest on a wide screen (two panes)
open_settings() {
    local b
    for _ in 1 2 3; do
        adb shell "rm -f /sdcard/ui.xml; uiautomator dump /sdcard/ui.xml" >/dev/null 2>&1 || true
        b=$(adb shell "cat /sdcard/ui.xml 2>/dev/null") || true
        grep -q "resource-id=\"$PKG:id/btn_settings\"" <<<"$b" && { tap_id btn_settings; return; }
        # Two panes: the list shows already
        grep -q "resource-id=\"$PKG:id/header_about\"\|text=\"Network\"" <<<"$b" && return
        sleep 1
    done
    fail "neither btn_settings nor the settings list is on screen"
}
pause_state() { curl -s -N -m 3 "$BASE/events${1:-}" | grep -o '"type":"pause","on":[a-z]*' | head -1 | sed 's/.*://'; }

# Presses a button of the stream's notification, unfolding it first where Android folds it up
press_in_notification() {
    adb shell cmd statusbar expand-notifications
    local spot before=
    for _ in $(seq 1 12); do
        sleep 1
        adb shell "rm -f /sdcard/ui.xml; uiautomator dump /sdcard/ui.xml" >/dev/null 2>&1 || continue
        spot=$(adb shell "cat /sdcard/ui.xml 2>/dev/null" | python3 -c '
import re, sys
def middle(n):
    a = [int(i) for i in re.search(r"bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"", n).groups()]
    return "%d %d" % ((a[0] + a[2]) / 2, (a[1] + a[3]) / 2)
nodes = [n for n in re.findall("<node[^>]*>", sys.stdin.read()) if "com.android.systemui" in n or "package=\"android\"" in n]
for n in nodes:
    if re.search("text=\"%s\"" % sys.argv[1], n, re.I): sys.exit(print("press", middle(n)))
# Not shown yet: our notification, or the arrow that unfolds it
ours = [i for i, n in enumerate(nodes) if re.search("text=\"[^\"]*(Miroir|:%s|Port %s)" % (sys.argv[2], sys.argv[2]), n)]
arrows = [i for i, n in enumerate(nodes) if "expand_button" in n]
if ours and arrows: print("unfold", middle(nodes[min(arrows, key=lambda i: abs(i - ours[0]))]))
' "$1" "$PORT") || true
        # Still sliding into place: a press would miss it
        if [ -z "$spot" ] || [ "$spot" != "$before" ]; then before=$spot; continue; fi
        before=
        # shellcheck disable=SC2086 # two numbers
        adb shell input tap ${spot#* }
        case "$spot" in press*) return 0;; esac
    done
    fail "no $1 button in the notification"
}

# Prints the centre of a view as fractions of the screen, "x y"
spot_of() {
    local size
    # Not inside the pipeline, where adb would read what's meant for Python
    size=$(adb shell wm size | tail -1 | grep -o '[0-9]*x[0-9]*')
    adb shell "rm -f /sdcard/ui.xml; uiautomator dump /sdcard/ui.xml" >/dev/null 2>&1 || true
    adb shell "cat /sdcard/ui.xml 2>/dev/null" | python3 -c '
import re, sys
d = sys.stdin.read()
v = re.search(sys.argv[1] + r"[^>]*?bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"", d)
if not v: sys.exit("not on screen: " + sys.argv[1])
x1, y1, x2, y2 = map(int, v.groups())
w, h = map(int, sys.argv[2].split("x"))
print((x1 + x2) / 2 / w, (y1 + y2) / 2 / h)' "$1" "$size"
}
# Controls the phone like the viewer page does. Each further argument is a message to send, or
# "sleep N". Prints what the phone answered; fails if it doesn't hand over control.
control() {
    python3 - "$LOCAL" "$@" <<'EOF'
import base64, json, os, socket, struct, sys, time
port, path = int(sys.argv[1]), sys.argv[2]
host = '127.0.0.1:%d' % port
s = socket.create_connection(('127.0.0.1', port), 5)
s.sendall(('GET %s HTTP/1.1\r\nHost: %s\r\nOrigin: http://%s\r\nConnection: Upgrade\r\nUpgrade: websocket\r\n'
           'Sec-WebSocket-Version: 13\r\nSec-WebSocket-Key: %s\r\n\r\n'
           % (path, host, host, base64.b64encode(os.urandom(16)).decode())).encode())
f = s.makefile('rb')
status = f.readline().decode()
if ' 101 ' not in status: sys.exit('refused: ' + status.strip())
while f.readline().strip(): pass
def send(text):
    d, mask = text.encode(), os.urandom(4)
    size = bytes([0x80 | len(d)]) if len(d) < 126 else b'\xfe' + struct.pack('>H', len(d))
    s.sendall(b'\x81' + size + mask + bytes(c ^ mask[i % 4] for i, c in enumerate(d)))
send('{"t":"start"}')
n = f.read(2)[1]
if n == 126: n = struct.unpack('>H', f.read(2))[0]
answer = json.loads(f.read(n))
print(json.dumps(answer))
if answer['state'] != 'on': sys.exit('no control')
for m in sys.argv[3:]:
    if m.startswith('sleep '): time.sleep(float(m[6:]))
    else: send(m)
time.sleep(.5)
EOF
}

# Swipes up then down at the middle of the screen, whatever its size: something for the stream to send
scroll_around() {
    local w h
    read -r w h <<<"$(adb shell wm size | tail -1 | grep -o '[0-9]*x[0-9]*' | tr x ' ')"
    adb shell "input swipe $((w / 2)) $((h * 4 / 5)) $((w / 2)) $((h / 5)) 200; input swipe $((w / 2)) $((h / 5)) $((w / 2)) $((h * 4 / 5)) 200"
}
# Scrolls a list to its end
scroll_down() {
    local w h
    read -r w h <<<"$(adb shell wm size | tail -1 | grep -o '[0-9]*x[0-9]*' | tr x ' ')"
    adb shell "input swipe $((w / 2)) $((h * 4 / 5)) $((w / 2)) $((h / 8)) 150"
}

# 0 = portrait, 1 = landscape. The settings work on Android 9, wm on 10 and later.
rotate() {
    adb shell settings put system accelerometer_rotation 0
    adb shell settings put system user_rotation "$1"
    adb shell wm user-rotation lock "$1" >/dev/null 2>&1 || true
}

echo "Installing $APK"
# Over Wi-Fi adb an install may hang: give it time once more, then stop. A timed-out one would
# still go on in the adb server and land later, mid-test: reconnecting a network device ends it
install_once() {
    timeout 300 adb install -r -g "$APK" >/dev/null && return
    local s=${ANDROID_SERIAL:-}
    if [[ $s == *:* ]]; then adb disconnect "$s" >/dev/null; sleep 2; adb connect "$s" >/dev/null; sleep 2; fi
    return 1
}
install_once || install_once || fail "couldn't install $APK"
adb shell pm clear "$PKG" >/dev/null
# Fresh data means fresh defaults: auth off, port 8080, audio on
adb shell pm grant "$PKG" android.permission.RECORD_AUDIO
adb shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS 2>/dev/null || true
# Lets the screen capture request through without the consent dialog
adb shell appops set "$PKG" PROJECT_MEDIA allow
adb shell input keyevent KEYCODE_WAKEUP
adb shell wm dismiss-keyguard 2>/dev/null || true
# Room for the whole run's log
adb logcat -G 16M >/dev/null 2>&1 || true
adb logcat -c

adb shell am start -W -n "$PKG/$ACT" -a com.miroir.START_STREAM >/dev/null
adb forward tcp:$LOCAL tcp:$PORT >/dev/null

for _ in $(seq 1 30); do
    curl -s -m 2 -o /dev/null "$BASE/" && break
    sleep 1
done
shot 1-streaming
code=$(curl -s -m 5 -o "$TMP/page.html" -w '%{http_code}' "$BASE/") || true
[ "$code" = 200 ] || fail "viewer page returned $code"
grep -q "<title>Miroir</title>" "$TMP/page.html" || fail "viewer page has unexpected content"
! grep -q "{{" "$TMP/page.html" || fail "viewer page has unfilled placeholders"
keep "$TMP/page.html" viewer.html
pass "viewer page served" browsers

curl -s -m 8 -D "$TMP/stream.hdr" "$BASE/stream" -o "$TMP/stream.bin" || true
# Each part starts with "--" and the declared boundary (RFC 2046), as careful readers like Fluidd expect
boundary=$(tr -d '\r' < "$TMP/stream.hdr" | sed -n 's/^Content-Type: multipart\/x-mixed-replace; *boundary=//Ip')
[ -n "$boundary" ] || fail "the MJPEG stream declares no boundary"
frames=$(grep -a -c -- "^--$boundary"$'\r'"\$" "$TMP/stream.bin" || true)
[ "${frames:-0}" -ge 2 ] || fail "expected MJPEG parts starting with --$boundary in 8s, got ${frames:-0}"
frame=${OUT:+$OUT/frame.jpg}
first_jpeg "$TMP/stream.bin" "${frame:--}" || fail "first MJPEG part is not a JPEG"
pass "MJPEG stream delivers frames ($frames in 8s, kept alive on a static screen)" screen mjpeg jpeg browsers
smooth "MJPEG" "$BASE/stream" screen mjpeg jpeg

curl -s -N -m 7 "$BASE/events" > "$TMP/events.txt" || true
keep "$TMP/events.txt" events.txt
grep -q '"type":"session"' "$TMP/events.txt" || fail "no session event on /events"
grep -q '"type":"ping"' "$TMP/events.txt" || fail "no heartbeat on /events"
pass "SSE sends session and heartbeat" browsers
grep -q '"type":"ping".*"kbps":[0-9]' "$TMP/events.txt" || fail "the heartbeat has no data rate for the diagnostics"
grep -q '"phone":' "$TMP/events.txt" && fail "the phone's battery and Wi-Fi went out without being shared"
pass "the heartbeat carries the diagnostics, and keeps the phone's own state to itself" browsers


check_sound
check_sound_mods
check_sound_place

# None as a source: the picture's None is sound only; the sound's None can't join it
none_set() { adb shell am start -W -n "$PKG/$ACT" -a com.miroir.SET "$@" >/dev/null; sleep 3; }
pref() { adb shell "run-as $PKG sh -c 'cat shared_prefs/miroir_settings.xml'" | grep "name=\"$1\"" | grep -o 'value="[a-z]*"'; }
if [ "$(adb shell getprop ro.build.version.sdk | tr -d '\r')" -ge 29 ]; then
    # With the sound's None, the picture's would be refused: sound on first
    none_set --es audio true
    none_set --es sound_only true
    # The session starts again without the picture: give it time
    for _ in 1 2 3 4 5; do
        session=$(curl -s -N -m 2 "$BASE/events" | grep -o '"type":"session"[^}]*' | head -1 || true)
        case $session in *'"video":"none"'*) break;; esac
    done
    case $session in *'"video":"none"'*) ;; *) fail "Picture None still sends a picture: $session, $(pref sound_only) $(pref audio_enabled)";; esac
    code=$(curl -s -m 3 -o /dev/null -w '%{http_code}' "$BASE/stream") || true
    [ "$code" = 503 ] || fail "/stream answered $code with Picture None, expected 503"
    none_set --es audio false
    [ "$(pref audio_enabled)" != 'value="false"' ] || fail "the sound's None was taken with the picture's None"
    pass "Picture None sends no picture; the sound's None is refused beside it" sound
    none_set --es sound_only false
    curl -s -N -m 3 "$BASE/events" | grep -q '"video":"none"' && fail "Screen again, still no picture"
    pass "Screen again brings the picture back" sound
fi

# The new codecs are opt-in: a default session is MJPEG and PCM
grep -q '"video":"mjpeg"' "$TMP/events.txt" || fail "default session isn't MJPEG"
code=$(curl -s -m 3 -o /dev/null -w '%{http_code}' "$BASE/video.mp4") || true
[ "$code" = 503 ] || fail "/video.mp4 returned $code in MJPEG mode, expected 503"
pass "default session stays MJPEG (/video.mp4 is off)" mjpeg

# Remote control is opt-in too
grep -q '"type":"control","on":false,"why":"disabled"' "$TMP/events.txt" || fail "control isn't announced as off"
if control /control >/dev/null 2>"$TMP/control.txt"; then fail "control was given without rights"; fi
grep -q ' 403 ' "$TMP/control.txt" || fail "control without rights: $(cat "$TMP/control.txt")"
pass "remote control is off by default" browsers

browser_shot browser

# Rotating must turn the stream around, both ways
ORIG_ACCEL=$(adb shell settings get system accelerometer_rotation | tr -dc '0-9')
ORIG_ACCEL=${ORIG_ACCEL:-0}
rotate 1
wait_shape landscape || fail "stream did not follow the rotation to landscape"
shot 2-landscape
check_frame frame-landscape landscape
browser_shot browser-landscape
pass "stream follows rotation to landscape" screen
rotate 0
wait_shape portrait || fail "stream did not follow the rotation back to portrait"
pass "and back to portrait" screen
smooth_across "MJPEG, turned and back," "$BASE/stream" 'rotate 1; sleep 3; rotate 0' screen mjpeg
wait_shape portrait || fail "stream did not come back to portrait after the smoothness check"

# Unfolding is a display size change; a near-square screen stands in for an open foldable
read -r phys_w phys_h <<<"$(adb shell wm size | grep -o 'Physical size: [0-9]*x[0-9]*' | tr -c '0-9\n' ' ')"
adb shell wm size "$(( phys_h * 5 / 6 / 2 * 2 ))x$phys_h"
wait_shape unfolded || fail "stream did not follow the screen when unfolded"
shot 3-unfolded
check_frame frame-unfolded unfolded
pass "stream follows unfolding (${phys_w}x$phys_h to $(( phys_h * 5 / 6 / 2 * 2 ))x$phys_h)" screen
adb shell wm size reset
wait_shape portrait || fail "stream did not follow the screen when folded again"
pass "and back when folded" screen

# Leaving the app must not stop the stream
adb shell input keyevent KEYCODE_HOME
sleep 2
shot 4-home-still-streaming
curl -s -m 4 "$BASE/stream" -o "$TMP/stream-home.bin" || true
frames=$(grep -a -c -- '--frame' "$TMP/stream-home.bin" || true)
[ "${frames:-0}" -ge 1 ] || fail "stream stopped after leaving the app"
[ -z "$OUT" ] || first_jpeg "$TMP/stream-home.bin" "$OUT/frame-after-home.jpg" || true
pass "stream survives leaving the app" screen

# Pause: viewers keep a valid stream (the "Paused" card), and it resumes
adb shell am start -W -n "$PKG/$ACT" >/dev/null
sleep 1
tap_id btn_pause
sleep 1
[ "$(pause_state)" = true ] || fail "pause button didn't pause the stream"
curl -s -m 3 "$BASE/stream" -o "$TMP/stream-paused.bin" || true
paused_frame=${OUT:+$OUT/frame-paused.jpg}
first_jpeg "$TMP/stream-paused.bin" "${paused_frame:--}" || fail "no frame while paused"
shot 4b-paused
pass "pause shows viewers the pause card" browsers
tap_id btn_pause
sleep 1
[ "$(pause_state)" = false ] || fail "resume button didn't resume the stream"
pass "and resumes" browsers

# Settings changed during the stream, sent the way the app sends them
# (through the debug build's TestSettings: run-as can't start am on Android 11 and older)
change() {
    adb shell am broadcast -n "$PKG/com.miroir.TestSettings" --ei EXTRA_PORT $PORT --es EXTRA_PIN 123456 "$@" >/dev/null
    sleep 0.5
}

# Shared, the heartbeat lists who watches, by what they are
change --ez EXTRA_SHARE_DIAGNOSTICS true
curl -s -N -m 8 "$BASE/stream" -o /dev/null &
WATCHER=$!
sleep 1
curl -s -N -m 5 "$BASE/events" > "$TMP/shared.txt" || true
wait $WATCHER 2>/dev/null || true
grep -q '"watching":\[[^]]*"device":"curl"' "$TMP/shared.txt" || fail "a viewer isn't listed with diagnostics shared"
change --ez EXTRA_SHARE_DIAGNOSTICS false
pass "with diagnostics shared, the heartbeat lists who watches" browsers
# In H.264 a turn goes on in the same connections: a /video.h264 and a /live.mp4 opened before
# turning to landscape and back are still open at the end, with frames of both shapes in them and
# no gap over 1.5 s. curl's 28 is its own time limit: the phone never ended the stream
h264_turn() {
    local raw live raw_end=0 live_end=0
    # A moving picture: on a still one, an encoder may send nothing for seconds, with nothing lost
    adb shell am start -W -n "$PKG/com.miroir.TestPattern" >/dev/null
    sleep 1
    curl -s -N -m 20 "$BASE/video.h264" -o "$TMP/turn.h264raw" & raw=$!
    curl -s -N -m 20 "$BASE/live.mp4" -o "$TMP/turn.mp4" & live=$!
    sleep 3
    rotate 1
    wait_shape landscape || fail "H.264: the stream did not follow the rotation to landscape"
    sleep 3
    rotate 0
    wait_shape portrait || fail "H.264: the stream did not follow the rotation back to portrait"
    wait $raw || raw_end=$?
    wait $live || live_end=$?
    adb shell input keyevent KEYCODE_BACK
    keep "$TMP/turn.h264raw" turn.h264raw
    keep "$TMP/turn.mp4" turn.mp4
    [ "$raw_end" = 28 ] || fail "H.264: /video.h264 ended during the turn (curl $raw_end)"
    [ "$live_end" = 28 ] || fail "H.264: /live.mp4 ended during the turn (curl $live_end)"
    # The raw records as plain Annex B, each frame's time apart
    python3 - "$TMP/turn.h264raw" "$TMP/turn.h264" > "$TMP/turn-raw-times.txt" <<'PY' || fail "H.264: the raw stream is malformed after a turn"
import struct, sys
d = open(sys.argv[1], 'rb').read()
out = open(sys.argv[2], 'wb')
i = 0
while i + 13 <= len(d):
    size, flags, pts = struct.unpack('>IBQ', d[i:i + 13])
    if i + 13 + size > len(d): break
    out.write(d[i + 13:i + 13 + size])
    print(pts / 1e6)
    i += 13 + size
PY
    turn_sizes() { { ffprobe -v error -select_streams v -show_entries frame=width,height -of csv=p=0 "$@" 2>/dev/null || true; } | sort -u | tr '\n' ' '; }
    biggest_gap() { awk 'NR > 1 && $1 - p > g { g = $1 - p } { p = $1 } END { printf "%.2f", g }'; }
    local s gap
    s=$(turn_sizes -f h264 "$TMP/turn.h264")
    gap=$(biggest_gap < "$TMP/turn-raw-times.txt")
    [ "$(wc -w <<<"$s")" -ge 2 ] || fail "H.264: /video.h264 has frames of one size only ($s)"
    awk -v g="$gap" 'BEGIN { exit !(g < 1.5) }' || fail "H.264: /video.h264 has a gap of $gap s"
    pass "H.264: /video.h264 goes on through a turn, one connection ($s, longest gap $gap s)" screen h264 annexb
    s=$(turn_sizes "$TMP/turn.mp4")
    gap=$({ ffprobe -v error -select_streams v -show_entries frame=pts_time -of csv=p=0 "$TMP/turn.mp4" 2>/dev/null || true; } | biggest_gap)
    [ "$(wc -w <<<"$s")" -ge 2 ] || fail "H.264: /live.mp4 has frames of one size only ($s)"
    awk -v g="$gap" 'BEGIN { exit !(g < 1.5) }' || fail "H.264: /live.mp4 has a gap of $gap s"
    pass "H.264: /live.mp4 goes on through a turn, one connection ($s, longest gap $gap s)" screen h264 mp4
}

# Waits up to 10s for the event stream to contain $1
wait_event() {
    for _ in $(seq 1 10); do
        # Not a pipe: curl always ends by timing out here, which would count as a failure
        curl -s -N -m 1 "$BASE/events" > "$TMP/wait.txt" || true
        grep -q "$1" "$TMP/wait.txt" && return 0
        sleep .5
    done
    return 1
}
change --ez EXTRA_SIZE_PX true --ei EXTRA_MAX_WIDTH 640 --ei EXTRA_MAX_HEIGHT 360
# Fitted in 640x360 whatever the screen's shape: its short side 360 or its long side 640
wait_event '"w":360,\|"h":360,\|"w":640,\|"h":640,' || fail "the resolution didn't change during the stream"
change --es EXTRA_VIDEO_CODEC h264
if wait_event '"video":"h264"'; then
    code=$(curl -s -m 4 -o /dev/null -w '%{http_code}' "$BASE/video.mp4") || true
    [ "$code" = 200 ] || fail "/video.mp4 returned $code after switching to H.264"
    h264_turn
fi
change --es EXTRA_VIDEO_CODEC mjpeg
wait_event '"video":"mjpeg"' || fail "the codec didn't change back during the stream"
curl -s -m 3 "$BASE/stream" -o "$TMP/live.bin" || true
first_jpeg "$TMP/live.bin" - || fail "no frame after changing codecs"
change --es EXTRA_AUTH_MODE PIN
sleep 2
code=$(curl -s -m 3 -o /dev/null -w '%{http_code}' "$BASE/ping") || true
[ "$code" = 403 ] || fail "a PIN turned on during the stream isn't asked for ($code)"
change
sleep 2
code=$(curl -s -m 3 -o /dev/null -w '%{http_code}' "$BASE/ping") || true
[ "$code" = 204 ] || fail "the PIN is still asked for after turning it off ($code)"
# A password: browsers get the prompt, but a page that looks whether it can come back in doesn't,
# or the prompt would pop up every few seconds. That page reloads once the password is off
change --es EXTRA_AUTH_MODE BASIC --es EXTRA_BASIC_USER smoke --es EXTRA_BASIC_PASS test
sleep 2
curl -s -m 3 -D "$TMP/basic.txt" -o "$TMP/basic.html" "$BASE/" || true
grep -q '^HTTP/1.1 401' "$TMP/basic.txt" || fail "a password turned on during the stream isn't asked for"
grep -qi '^WWW-Authenticate: Basic' "$TMP/basic.txt" || fail "browsers aren't asked for the password"
grep -q 'X-Miroir-Probe' "$TMP/basic.html" || fail "the page left by a cancelled prompt doesn't look for a way back"
curl -s -m 3 -D "$TMP/probe.txt" -o /dev/null -H 'X-Miroir-Probe: 1' "$BASE/ping" || true
grep -q '^HTTP/1.1 401' "$TMP/probe.txt" || fail "a page's check got in without the password"
if grep -qi '^WWW-Authenticate' "$TMP/probe.txt"; then fail "a page's check would bring up the password prompt"; fi
code=$(curl -s -m 3 -o /dev/null -w '%{http_code}' -u smoke:test "$BASE/ping") || true
[ "$code" = 204 ] || fail "the right password isn't let in ($code)"
change
sleep 2
code=$(curl -s -m 3 -o /dev/null -w '%{http_code}' -H 'X-Miroir-Probe: 1' "$BASE/ping") || true
[ "$code" = 204 ] || fail "the password is still asked for after turning it off ($code)"
pass "settings change during the stream" screen

# RTSP, as an NVR or VLC reads it: H.264, and the sound of what plays as PCM (the pcm module)
command -v ffmpeg >/dev/null || fail "ffmpeg is needed to read RTSP"
change --ez EXTRA_RTSP true
wait_event '"video":"h264"' || fail "turning RTSP on didn't switch the stream to H.264"
sdk=$(adb shell getprop ro.build.version.sdk | tr -d '\r')
( sleep 3; adb shell am broadcast -n "$PKG/com.miroir.TestTone" --ei seconds 5 >/dev/null ) &
TONE=$!
timeout 40 ffmpeg -hide_banner -nostats -rtsp_transport tcp -i "rtsp://127.0.0.1:$LOCAL/live" -t 9 \
    -af volumedetect -f null - > "$TMP/rtsp.txt" 2>&1 || true
wait $TONE 2>/dev/null || true
keep "$TMP/rtsp.txt" rtsp.txt
grep -q 'Video: h264' "$TMP/rtsp.txt" || fail "RTSP sent no H.264 picture"
grep -q 'Audio: pcm_s16be' "$TMP/rtsp.txt" || fail "RTSP sent no PCM sound"
frames=$(grep -o 'frame= *[0-9]*' "$TMP/rtsp.txt" | tail -1 | grep -o '[0-9]*$' || true)
[ "${frames:-0}" -ge 10 ] || fail "RTSP decoded only ${frames:-0} frames in 9 s"
peak=$(sed -n 's/.*max_volume: \(-*[0-9.]*\) dB.*/\1/p' "$TMP/rtsp.txt" | tail -1)
if [ "$sdk" -ge 29 ]; then
    python3 -c "import sys; sys.exit(0 if float('${peak:--99}') > -30 else 1)" \
        || fail "the tone didn't come through RTSP's PCM (peak ${peak:-none} dB)"
    pass "RTSP plays: $frames H.264 frames, and the tone as PCM (peak $peak dB)" rtsp rtp h264 pcm sound
else
    pass "RTSP plays: $frames H.264 frames, with PCM sound (API $sdk can't record what plays)" rtsp rtp h264 pcm
fi
smooth "RTSP" "rtsp://127.0.0.1:$LOCAL/live" rtsp rtp h264
smooth "H.264 in fragmented MP4" "$BASE/live.mp4" h264 mp4
change
wait_event '"video":"mjpeg"' || fail "the stream didn't go back to MJPEG with RTSP off"

# WHIP: the phone pushes H.264 and Opus to a MediaMTX on this computer ($MEDIAMTX or mediamtx in
# the PATH). The HTTP goes through adb reverse; UDP can't, so the media goes to the emulator's
# alias of this computer, 10.0.2.2 (WHIP_HOST for a real phone: this computer's address on its
# network). MediaMTX offers only that address; the phone's checks reach it, it answers their
# source (a peer-reflexive candidate), and ICE works through the emulator's NAT.
MTX=${MEDIAMTX:-$(command -v mediamtx || true)}
if [ -n "$MTX" ] && [ -x "$MTX" ]; then
    printf '%s\n' 'logLevel: info' 'rtspAddress: :18554' 'rtspTransports: [tcp]' 'rtmp: no' 'hls: no' 'srt: no' 'moq: no' \
        'webrtcAddress: :18889' 'webrtcLocalUDPAddress: :18189' 'webrtcIPsFromInterfaces: no' \
        "webrtcAdditionalHosts: [${WHIP_HOST:-10.0.2.2}]" 'paths:' '  all_others:' > "$TMP/mediamtx.yml"
    "$MTX" "$TMP/mediamtx.yml" > "$TMP/mediamtx.log" 2>&1 &
    MTX_PID=$!
    adb reverse tcp:18889 tcp:18889 >/dev/null
    sleep 1
    change --ez EXTRA_WHIP true --es EXTRA_WHIP_URL http://127.0.0.1:18889/miroir/whip --es EXTRA_WHIP_TOKEN smoke-token \
        --es EXTRA_AUDIO_CODEC opus
    for _ in $(seq 1 30); do grep -q "is publishing to path 'miroir'" "$TMP/mediamtx.log" && break; sleep 1; done
    grep -q "is publishing to path 'miroir'" "$TMP/mediamtx.log" || { keep "$TMP/mediamtx.log" mediamtx.log; fail "WHIP didn't publish to MediaMTX in 30 s"; }
    # A moving picture, or the frame count only measures the still-screen nudges
    pattern
    ( sleep 3; adb shell am broadcast -n "$PKG/com.miroir.TestTone" --ei seconds 5 >/dev/null ) &
    TONE=$!
    timeout 40 ffmpeg -hide_banner -nostats -rtsp_transport tcp -i rtsp://127.0.0.1:18554/miroir -t 9 \
        -af volumedetect -f null - > "$TMP/whip.txt" 2>&1 || true
    wait $TONE 2>/dev/null || true
    adb shell input keyevent KEYCODE_BACK
    keep "$TMP/whip.txt" whip.txt
    grep -q 'Video: h264' "$TMP/whip.txt" || fail "MediaMTX got no H.264 over WHIP"
    # Below Android 10 there's no Opus encoder: WHIP goes out without sound, and says so
    whip_sdk=$(adb shell getprop ro.build.version.sdk | tr -d '\r')
    if [ "$whip_sdk" -ge 29 ]; then
        grep -q 'Audio: opus' "$TMP/whip.txt" || fail "MediaMTX got no Opus over WHIP"
    else
        if grep -q 'Audio: opus' "$TMP/whip.txt"; then fail "Opus over WHIP on API $whip_sdk, which has no Opus encoder"; fi
    fi
    frames=$(grep -o 'frame= *[0-9]*' "$TMP/whip.txt" | tail -1 | grep -o '[0-9]*$' || true)
    [ "${frames:-0}" -ge 10 ] || fail "WHIP's picture decoded only ${frames:-0} frames in 9 s"
    peak=$(sed -n 's/.*max_volume: \(-*[0-9.]*\) dB.*/\1/p' "$TMP/whip.txt" | tail -1)
    if [ "$sdk" -ge 29 ]; then
        python3 -c "import sys; sys.exit(0 if float('${peak:--99}') > -30 else 1)" \
            || fail "the tone didn't come through WHIP's Opus (peak ${peak:-none} dB)"
        pass "WHIP publishes to MediaMTX: $frames H.264 frames, and the tone in Opus (peak $peak dB)" whip rtp h264 opus sound
    else
        pass "WHIP publishes to MediaMTX: $frames H.264 frames, without sound (no Opus encoder before API 29)" whip rtp h264
    fi
    # The token never reaches the phone's log (adbd, which logs the test's own commands on some
    # phones, left out)
    if adb logcat -d | grep -v ' adbd *:' | grep -q 'smoke-token'; then fail "the WHIP token shows in the log"; fi
    # Off: the session is ended with DELETE, not left to time out
    change
    for _ in $(seq 1 10); do grep -q 'closed: terminated' "$TMP/mediamtx.log" && break; sleep 1; done
    keep "$TMP/mediamtx.log" mediamtx.log
    grep -q 'closed: terminated' "$TMP/mediamtx.log" || fail "turning WHIP off didn't end its session"
    pass "WHIP off ends its session with DELETE" whip
    kill "$MTX_PID" 2>/dev/null || true
    MTX_PID=
    adb reverse --remove tcp:18889 >/dev/null 2>&1 || true
    wait_event '"video":"mjpeg"' || fail "the stream didn't go back to MJPEG with WHIP off"
else
    echo "skip WHIP: no MediaMTX (set MEDIAMTX)"
fi

# A size of its own: exactly that many pixels, whatever the phone's shape
change --ez EXTRA_SIZE_PX true --ez EXTRA_EXACT_SIZE true --ei EXTRA_MAX_WIDTH 640 --ei EXTRA_MAX_HEIGHT 360
wait_event '"w":640,"h":360,"sw":[0-9]*,"sh":[0-9]' || fail "an exact size isn't used"
sleep 1
curl -s -m 3 "$BASE/stream" -o "$TMP/exact.bin" || true
first_jpeg "$TMP/exact.bin" "$TMP/exact.jpg" || fail "no frame at an exact size"
[ "$(jpeg_dims "$TMP/exact.jpg")" = "640 360" ] || fail "an exact size of 640x360 sends $(jpeg_dims "$TMP/exact.jpg")"
pass "an exact size is streamed as is" screen

# A share of the screen: half of it here, whatever the screen's size. The phone's own size is the default
change --ei EXTRA_SIZE_PERCENT 50
half_w=$(( (phys_w * 50 + 50) / 100 / 2 * 2 )); half_h=$(( (phys_h * 50 + 50) / 100 / 2 * 2 ))
[ "$half_w" -lt 144 ] && half_w=144; [ "$half_h" -lt 144 ] && half_h=144
wait_event "\"w\":$half_w,\"h\":$half_h" || fail "50% of a ${phys_w}x$phys_h screen isn't ${half_w}x$half_h"
change
wait_event "\"w\":$phys_w,\"h\":$phys_h" || fail "the phone's own size isn't the default"
pass "a share of the screen (${half_w}x$half_h at 50%)" screen

# HTTPS and back on the same port, which Android can keep busy for a moment, then to another port
answers() {
    for _ in $(seq 1 20); do
        [ "$(curl -sk -m 3 -o /dev/null -w '%{http_code}' "$1/ping")" = 204 ] && return 0
        sleep .5
    done
    return 1
}
for _ in 1 2 3; do
    change --ez EXTRA_HTTPS true
    answers "https://127.0.0.1:$LOCAL" || fail "no HTTPS after turning it on during the stream"
    change
    answers "$BASE" || fail "no HTTP after turning HTTPS off during the stream"
done
change --ei EXTRA_PORT $((PORT + 1))
adb forward tcp:$((LOCAL + 1)) tcp:$((PORT + 1)) >/dev/null
answers "http://127.0.0.1:$((LOCAL + 1))" || fail "the stream didn't move to another port"
adb forward --remove tcp:$((LOCAL + 1)) >/dev/null 2>&1 || true
# The old port can stay busy for a moment after a move. Holding it makes sure it does (not on Android 9)
sleep 1
adb shell '(timeout 1.2 nc -l -p '$PORT' >/dev/null 2>&1 </dev/null &)'
change
# Longer than that, so that only a stream that came back answers
sleep 3
answers "$BASE" || fail "the stream didn't move back to its port"
pass "HTTPS and the port change during the stream" browsers

# What launcher shortcuts and adb can start
action() { adb shell am start -W -n "$PKG/$ACT" -a "com.miroir.$1" "${@:2}" >/dev/null; }
# Marked by the phone's clock: counting lines breaks once the log wraps, as Android 9's small one does
LOG_MARK=
mark_log() { LOG_MARK=$(adb shell date +%m-%d\\ %H:%M:%S.000 | tr -d '\r'); }
since_mark() { adb logcat -d -T "$LOG_MARK" -s ErrorReporter; }
# Waits up to $2 (15) seconds for an app log line matching $1, among those since the mark
wait_log() {
    for _ in $(seq 1 "${2:-15}"); do
        since_mark | grep -q "$1" && return 0
        sleep 1
    done
    return 1
}
action PAUSE_STREAM
sleep 1
[ "$(pause_state)" = true ] || fail "PAUSE_STREAM didn't pause"
action RESUME_STREAM
sleep 1
[ "$(pause_state)" = false ] || fail "RESUME_STREAM didn't resume"
action TOGGLE_PAUSE
sleep 1
[ "$(pause_state)" = true ] || fail "TOGGLE_PAUSE didn't pause"
action TOGGLE_PAUSE
sleep 1
[ "$(pause_state)" = false ] || fail "TOGGLE_PAUSE didn't resume"
pass "pause and resume from adb"

# Auto quality: a viewer that can't keep up brings the quality down, then the size (or, with the
# phone too busy, the frame rate then the size). The settings list is long enough to scroll on any
# screen, which gives the stream new pictures to send
mark_log
action AUTO_QUALITY
open_settings
# The app sends its own settings as well: let those land first
sleep 3
# At 100% of the screen, since a step above left it at 50% and auto never goes below that
AUTO="--ez EXTRA_AUTO_QUALITY true --ei EXTRA_QUALITY 40 --ei EXTRA_FPS 60 --ez EXTRA_SIZE_PX false --ei EXTRA_SIZE_PERCENT 100"
change $AUTO
sleep 2
# Miroir hangs up on a viewer whose write stalls 10 s, at times just before the size step: it comes
# back then. The adb forward still holds data for curl after the hang-up, so the log says when
# (only the lines since that connection, every 2 s: reading the whole log every second slowed adb)
( end=$(( $(date +%s) + 75 )); while [ "$(date +%s)" -lt "$end" ]; do
    since=$(adb shell date +%m-%d\\ %H:%M:%S.000 | tr -d '\r')
    curl -s -N --limit-rate 30k -m $(( end - $(date +%s) )) "$BASE/stream" -o /dev/null & c=$!
    while kill -0 $c 2>/dev/null; do
        sleep 2
        adb logcat -d -T "$since" -s ErrorReporter | grep -q 'Hung up on' && kill $c 2>/dev/null
    done; wait $c 2>/dev/null; done ) &
SLOW=$!
( for _ in $(seq 1 60); do scroll_around; done ) >/dev/null 2>&1 &
MOVING=$!
wait_log 'Auto quality [0-9]*%, size [0-9]*%, [0-9]* fps (slowest viewer' 30 || fail "a slow viewer didn't bring the quality down"
pass "auto quality follows a slow viewer ($(adb logcat -d -s ErrorReporter | grep -o 'Auto quality [0-9]*%' | tail -1))" mjpeg jpeg
wait_log 'size 75%' 60 || fail "a viewer still behind at the lowest quality didn't bring the size down"
three_q=$(( (phys_w * 75 + 50) / 100 / 2 * 2 ))
wait_event "\"w\":$three_q," || fail "the stream didn't get smaller with the size auto quality picked"
pass "and then the size (${three_q} wide at 75%)" mjpeg jpeg
# Locked, the size goes back to the setting and stays there
change $AUTO --ei EXTRA_AUTO_LOCKS 2
wait_event "\"w\":$phys_w,\"h\":$phys_h" || fail "a locked size didn't go back to the setting"
mark_log
sleep 10
if since_mark | grep -q 'size [1-9][0-9]\?%,'; then
    fail "a locked size still moved: $(adb logcat -d -s ErrorReporter | grep -o 'size [0-9]*%' | tail -1)"
fi
pkill -P $SLOW curl 2>/dev/null || true
kill $SLOW $MOVING 2>/dev/null || true
wait $SLOW $MOVING 2>/dev/null || true
adb shell input keyevent KEYCODE_BACK
pass "a locked size stays as set" screen
action AUTO_QUALITY --ez on false
change
smooth "MJPEG after auto quality" "$BASE/stream" screen mjpeg

# A slow RTSP viewer brings auto quality down too: it reads 20 KB/s, under the PCM sound alone, so
# its queue overflows. It sends Receiver Reports in the connection as VLC and GStreamer do (ffmpeg
# sends them over UDP only, which adb forward can't carry)
mark_log
action AUTO_QUALITY
open_settings
sleep 3
change $AUTO --ez EXTRA_RTSP true
wait_event '"video":"h264"' || fail "turning RTSP on didn't switch the stream to H.264"
# Straight to the phone's Wi-Fi address when this computer reaches it: adb forward queues what the
# phone sends (more than 15 MB on Android 16, over USB or Wi-Fi), so a slow reader behind it never
# holds the phone back. Emulators have no such address and keep adb forward
slow_host=127.0.0.1 slow_port=$LOCAL
wifi_ip=$(adb shell ip -o -4 addr show wlan0 2>/dev/null | sed -n 's/.* inet \([0-9.]*\)\/.*/\1/p' | head -1)
if [ -n "$wifi_ip" ] && timeout 3 bash -c "exec 3<>/dev/tcp/$wifi_ip/$PORT" 2>/dev/null; then
    slow_host=$wifi_ip slow_port=$PORT
fi
python3 - "$slow_host" "$slow_port" 80 20000 > "$TMP/rtsp-slow.txt" 2>&1 <<'PY' &
import re, socket, struct, sys, time
host, port, seconds, rate = sys.argv[1], int(sys.argv[2]), float(sys.argv[3]), int(sys.argv[4])
url = 'rtsp://%s:%d/live' % (host, port)
s = socket.socket()
s.setsockopt(socket.SOL_SOCKET, socket.SO_RCVBUF, 4096)
s.connect((host, port))
s.settimeout(10)
f = s.makefile('rb', buffering=0)
cseq = 0
def ask(line, headers=''):
    global cseq
    cseq += 1
    s.sendall(('%s RTSP/1.0\r\nCSeq: %d\r\n%s\r\n' % (line, cseq, headers)).encode())
    head = b''
    while not head.endswith(b'\r\n\r\n'):
        b = f.read(1)
        if not b: sys.exit('closed')
        head += b
    n = re.search(rb'Content-Length: (\d+)', head)
    body = f.read(int(n.group(1))) if n else b''
    if not head.startswith(b'RTSP/1.0 200'): sys.exit(head.decode())
    return (head + body).decode()
sdp = ask('DESCRIBE ' + url, 'Accept: application/sdp\r\n')
session, ssrcs = '', {}
for track in sorted(set(int(t) for t in re.findall(r'a=control:trackID=(\d+)', sdp))):
    r = ask('SETUP %s/trackID=%d' % (url, track),
            'Transport: RTP/AVP/TCP;unicast;interleaved=%d-%d\r\n%s' % (2 * track, 2 * track + 1, session))
    session = 'Session: %s\r\n' % re.search(r'Session: (\w+)', r).group(1)
    ssrcs[2 * track + 1] = int(re.search(r'ssrc=([0-9A-Fa-f]+)', r).group(1), 16)
ask('PLAY ' + url, session)
print('playing', len(ssrcs), 'tracks', flush=True)
# Reads only rate bytes a second, and sends a Receiver Report on each track's RTCP channel every second, as players do over TCP
s.settimeout(0.1)
end, report = time.time() + seconds, 0
got = 0
while time.time() < end:
    if time.time() >= report:
        report = time.time() + 1
        for ch, ssrc in ssrcs.items():
            rr = struct.pack('>BBHII', 0x81, 201, 7, 0x51040e, ssrc) + bytes(20)
            s.sendall(b'$' + bytes([ch]) + struct.pack('>H', len(rr)) + rr)
    try:
        got += len(s.recv(rate // 10))
    except socket.timeout:
        pass
    time.sleep(0.1)
print('read', got, 'bytes', flush=True)
PY
STUCK=$!
( for _ in $(seq 1 60); do scroll_around; done ) >/dev/null 2>&1 &
MOVING=$!
wait_log 'RTSP client reports back (TCP)' 15 || fail "a viewer's Receiver Reports didn't reach RTP: $(cat "$TMP/rtsp-slow.txt")"
pass "a viewer's Receiver Reports over TCP reach RTP" rtsp rtp
# Quality under the 40% set: only a viewer falling behind lowers it in H.264
wait_log 'Auto quality [1-3]\?[0-9]%,' 60 || fail "a slow RTSP viewer didn't bring the quality down: $(cat "$TMP/rtsp-slow.txt")"
dropped=$(since_mark | grep -o 'Auto quality [0-9]*%, size [0-9]*%, [0-9]* fps (slowest viewer got [0-9]*%' | tail -1)
kill $STUCK $MOVING 2>/dev/null || true
wait $STUCK $MOVING 2>/dev/null || true
STUCK=
keep "$TMP/rtsp-slow.txt" rtsp-slow.txt
adb shell input keyevent KEYCODE_BACK
action AUTO_QUALITY --ez on false
change
wait_event '"video":"mjpeg"' || fail "the stream didn't go back to MJPEG with RTSP off"
pass "auto quality follows a slow RTSP viewer ($dropped)" rtsp rtp

# The picture mods, on the app's own screen (still, with colour): grayscale takes the colour out,
# a horizontal flip mirrors the picture, and the date stamp writes in the bottom left corner
set_mod() { adb shell am start -W -n "$PKG/$ACT" -a com.miroir.SET "$@" >/dev/null; sleep 2; }
# The frame as 24x40 RGB pixels, one "r g b" per pixel
frame_rgb() { ffmpeg -v error -i "$1" -vf "scale=24:40,format=rgb24" -f rawvideo - | od -An -tu1 -v | tr -s ' \n' ' '; }
mods_measure() {
    python3 - "$@" <<'EOF'
import sys
what, *frames = sys.argv[1:]
px = [list(map(int, f.split())) for f in frames]
rgb = [[p[i:i + 3] for i in range(0, len(p) - 2, 3)] for p in px]
# The colour of the most colourful pixels (the top 2%): the app's screen is mostly neutral, with
# a few coloured parts, like its buttons
def colour(a): return sorted(max(c) - min(c) for c in a)[-max(1, len(a) // 50)]
def grey(a): return [sum(c) / 3 for c in a]
def dist(a, b): return round(sum(abs(x - y) for x, y in zip(a, b)) / len(a), 1)
def mirror(a): return [v for row in range(40) for v in a[row * 24:(row + 1) * 24][::-1]]
def band(a): return a[34 * 24:40 * 24]  # the bottom sixth, where the stamp goes
if what == 'colour': print(colour(rgb[0]))
elif what == 'flip':
    base, flipped = grey(rgb[0]), grey(rgb[1])
    print(dist(base, flipped), dist(mirror(base), flipped))
elif what == 'stamp': print(dist(band(grey(rgb[0])), band(grey(rgb[1]))), dist(grey(rgb[0])[:24 * 30], grey(rgb[1])[:24 * 30]))
elif what == 'sides':
    # How much the bottom band changed in its left half, then its right half
    a, b = band(grey(rgb[0])), band(grey(rgb[1]))
    half = lambda v, right: [x for i, x in enumerate(v) if (i % 24 >= 12) == right]
    print(dist(half(a, False), half(b, False)), dist(half(a, True), half(b, True)))
EOF
}
set_mod --ez grayscale false --es flip none --ez timestamp false
check_frame frame-mods-off portrait
cp "$TMP/shape.jpg" "$TMP/mods-off.jpg"
base_rgb=$(frame_rgb "$TMP/mods-off.jpg")
base_colour=$(mods_measure colour "$base_rgb")

set_mod --ez grayscale true
check_frame frame-grayscale portrait
grey_colour=$(mods_measure colour "$(frame_rgb "$TMP/shape.jpg")")
python3 -c "import sys; b, g = map(float, sys.argv[1:]); sys.exit(0 if b >= 15 and g <= 6 else 1)" "$base_colour" "$grey_colour" \
    || fail "grayscale took the colour from $base_colour to $grey_colour"
pass "grayscale takes the colour out ($base_colour to $grey_colour)" gray
set_mod --ez grayscale false

# The screen may have changed since: the frame to compare with comes right after
set_mod --es flip horizontal
check_frame frame-flipped portrait
flipped_rgb=$(frame_rgb "$TMP/shape.jpg")
set_mod --es flip none
check_frame frame-unflipped portrait
read -r as_is mirrored <<<"$(mods_measure flip "$(frame_rgb "$TMP/shape.jpg")" "$flipped_rgb")"
python3 -c "import sys; a, m = map(float, sys.argv[1:]); sys.exit(0 if a >= 4 and m * 2 <= a else 1)" "$as_is" "$mirrored" \
    || fail "the horizontal flip didn't mirror the picture (off by $as_is as is, $mirrored mirrored)"
pass "a horizontal flip mirrors the picture (off by $mirrored mirrored, $as_is as is)" flip

# How much the stamp at least changes the bottom band: less on a big screen (the tablet), where it's a
# smaller part, and in the dark theme, where only its letters stand out (2.4 on the Pixel Fold); with
# none, the band changes by about 0
STAMP_MIN=1.5
set_mod --ez timestamp true
check_frame frame-stamp portrait
stamped_rgb=$(frame_rgb "$TMP/shape.jpg")
set_mod --ez timestamp false
check_frame frame-unstamped portrait
read -r corner rest <<<"$(mods_measure stamp "$(frame_rgb "$TMP/shape.jpg")" "$stamped_rgb")"
python3 -c "import sys; c, r = map(float, sys.argv[1:3]); sys.exit(0 if c >= float(sys.argv[3]) and c >= 3 * r else 1)" "$corner" "$rest" "$STAMP_MIN" \
    || fail "the date stamp isn't at the bottom (changed by $corner there, $rest elsewhere)"
pass "the date stamp writes at the bottom (changed by $corner there, $rest elsewhere)" stamp

# The video composer runs its chain in order: a stamp before a flip is mirrored with the picture,
# into the bottom right; after it, it stays in the bottom left. Both against the flip alone, and a
# long stamp reaches past the middle: the side it starts from changes more
chain() { set_mod --es video_mods "'$1'"; }
chain '[{"kind":"flip","set":"horizontal"}]'
check_frame frame-flip-alone portrait
flip_rgb=$(frame_rgb "$TMP/shape.jpg")
chain '[{"kind":"stamp","set":"bl"},{"kind":"flip","set":"horizontal"}]'
check_frame frame-stamp-then-flip portrait
read -r before_left before_right <<<"$(mods_measure sides "$flip_rgb" "$(frame_rgb "$TMP/shape.jpg")")"
chain '[{"kind":"flip","set":"horizontal"},{"kind":"stamp","set":"bl"}]'
check_frame frame-flip-then-stamp portrait
read -r after_left after_right <<<"$(mods_measure sides "$flip_rgb" "$(frame_rgb "$TMP/shape.jpg")")"
chain '[]'
python3 -c "import sys; bl, br, al, ar = map(float, sys.argv[1:]); sys.exit(0 if br - bl >= 3 and al - ar >= 3 else 1)" \
    "$before_left" "$before_right" "$after_left" "$after_right" \
    || fail "the chain's order didn't move the stamp (before the flip: $before_left left, $before_right right; after: $after_left left, $after_right right)"
pass "the chain runs in order: flipped after the stamp, the stamp moves to the right ($before_right right, $after_left left after)" stamp

# The source is a step too: a stamp above it is covered by the screen, below it shows
chain '[]'
check_frame frame-source-alone portrait
plain_rgb=$(frame_rgb "$TMP/shape.jpg")
chain '[{"kind":"stamp","set":"bl"},{"kind":"source"}]'
check_frame frame-stamp-then-source portrait
read -r covered covered_rest <<<"$(mods_measure stamp "$plain_rgb" "$(frame_rgb "$TMP/shape.jpg")")"
chain '[{"kind":"source"},{"kind":"stamp","set":"bl"}]'
check_frame frame-source-then-stamp portrait
read -r shown shown_rest <<<"$(mods_measure stamp "$plain_rgb" "$(frame_rgb "$TMP/shape.jpg")")"
chain '[]'
python3 -c "import sys; c, s = map(float, sys.argv[1:3]); sys.exit(0 if s >= float(sys.argv[3]) and c * 3 <= s else 1)" "$covered" "$shown" "$STAMP_MIN" \
    || fail "the source's place didn't matter to the stamp (above it: $covered at the bottom; below it: $shown)"
pass "the source covers what's above it: a stamp above it is gone ($covered), below it shows ($shown)" stamp

# Free text: its words at the bottom, nothing elsewhere
chain '[]'
check_frame frame-no-text portrait
plain_rgb=$(frame_rgb "$TMP/shape.jpg")
chain '[{"kind":"text","set":"bl large MIROIR TEST"}]'
check_frame frame-text portrait
read -r corner rest <<<"$(mods_measure stamp "$(frame_rgb "$TMP/shape.jpg")" "$plain_rgb")"
chain '[]'
python3 -c "import sys; c, r = map(float, sys.argv[1:3]); sys.exit(0 if c >= float(sys.argv[3]) and c >= 3 * r else 1)" "$corner" "$rest" "$STAMP_MIN" \
    || fail "the text mod isn't at the bottom (changed by $corner there, $rest elsewhere)"
pass "the text mod writes its words at the bottom (changed by $corner there, $rest elsewhere)" text

# Crop: a step that cuts what's above it. Alone, a right half off halves the stream's width
chain '[]'
sleep 2
read -r full_w full_h <<<"$(stream_size)"
chain '[{"kind":"crop","set":"0,0,50,0"}]'
half_w=
for _ in $(seq 1 10); do
    read -r half_w half_h <<<"$(stream_size)"
    [ -n "$half_w" ] && [ $((half_w * 10)) -le $((full_w * 6)) ] && break
    sleep 1
done
chain '[]'
[ -n "$half_w" ] && [ $((half_w * 10)) -le $((full_w * 6)) ] && [ $((half_w * 10)) -ge $((full_w * 4)) ] \
    || fail "cropping the right half left the stream ${half_w:-?} wide (from $full_w)"
pass "a crop of the right half halves the stream ($full_w to $half_w wide)" crop
# In order: a stamp above a crop of the bottom is cut away with it; below it, the stamp stays.
# A fifth off keeps the picture upright (320x640 to 320x512, 800x1280 to 800x1024)
chain '[{"kind":"crop","set":"0,0,0,20"}]'
check_frame frame-crop-alone upright
crop_rgb=$(frame_rgb "$TMP/shape.jpg")
chain '[{"kind":"stamp","set":"bl"},{"kind":"crop","set":"0,0,0,20"}]'
check_frame frame-stamp-then-crop upright
read -r cut_corner cut_rest <<<"$(mods_measure stamp "$crop_rgb" "$(frame_rgb "$TMP/shape.jpg")")"
chain '[{"kind":"crop","set":"0,0,0,20"},{"kind":"stamp","set":"bl"}]'
check_frame frame-crop-then-stamp upright
read -r kept_corner kept_rest <<<"$(mods_measure stamp "$crop_rgb" "$(frame_rgb "$TMP/shape.jpg")")"
chain '[]'
python3 -c "import sys; c, k = map(float, sys.argv[1:3]); sys.exit(0 if k >= float(sys.argv[3]) and k >= 2 * c else 1)" "$cut_corner" "$kept_corner" "$STAMP_MIN" \
    || fail "the crop's place didn't matter to the stamp (above it: $cut_corner at the bottom; below it: $kept_corner)"
pass "a crop cuts what's above it: a stamp above it goes ($cut_corner), below it stays ($kept_corner)" crop stamp
# The compositor's whole path: something drawn, a crop after it (a pass of its own), a look
chain '[{"kind":"stamp","set":"tl"},{"kind":"crop","set":"0,0,20,0"},{"kind":"gray"}]'
smooth "MJPEG with stamp, crop and gray" "$BASE/stream" crop stamp gray
chain '[]'

# Turn: a quarter swaps the snapshot's width and height, a half keeps them
snap_dims() { curl -s -m 5 "$BASE/snapshot.jpg" -o "$TMP/snap.jpg" && jpeg_dims "$TMP/snap.jpg"; }
near() { [ -n "$1" ] && [ -n "$2" ] && [ $(( $1 > $2 ? $1 - $2 : $2 - $1 )) -le 16 ]; }
chain '[]'
sleep 2
read -r up_w up_h <<<"$(snap_dims)"
chain '[{"kind":"turn","set":"90"}]'
turned_w=
for _ in $(seq 1 10); do
    read -r turned_w turned_h <<<"$(snap_dims)"
    [ -n "$turned_h" ] && [ "$turned_w" -gt "$turned_h" ] && break
    sleep 1
done
keep "$TMP/snap.jpg" frame-turn-90.jpg
near "$turned_w" "$up_h" && near "$turned_h" "$up_w" \
    || { chain '[]'; fail "a quarter turn left the snapshot ${turned_w:-?}x${turned_h:-?} (from ${up_w:-?}x${up_h:-?})"; }
chain '[{"kind":"turn","set":"180"}]'
half_w=
for _ in $(seq 1 10); do
    read -r half_w half_h <<<"$(snap_dims)"
    [ -n "$half_h" ] && [ "$half_w" -lt "$half_h" ] && break
    sleep 1
done
chain '[]'
near "$half_w" "$up_w" && near "$half_h" "$up_h" \
    || fail "a half turn left the snapshot ${half_w:-?}x${half_h:-?} (from ${up_w:-?}x${up_h:-?})"
pass "a quarter turn swaps the snapshot's sides (${up_w}x${up_h} to ${turned_w}x${turned_h}), a half keeps them" turn

# An NVR setting the clock is only noted: the phone keeps its own time, and the mods are the app's alone
chain '[{"kind":"stamp","set":"tl"}]'
set_mod --ez onvif true --ez nvr_control true
before=$(adb shell run-as "$PKG" cat shared_prefs/miroir_settings.xml | grep -o 'video_mods">[^<]*')
curl -s -m 5 -H 'Content-Type: application/soap+xml' "$BASE/onvif/device_service" -o "$TMP/clock.xml" \
    --data '<s:Envelope xmlns:s="http://www.w3.org/2003/05/soap-envelope"><s:Body><SetSystemDateAndTime xmlns="http://www.onvif.org/ver10/device/wsdl"><DateTimeType>Manual</DateTimeType><DaylightSavings>false</DaylightSavings></SetSystemDateAndTime></s:Body></s:Envelope>'
sleep 1
after=$(adb shell run-as "$PKG" cat shared_prefs/miroir_settings.xml | grep -o 'video_mods">[^<]*')
set_mod --ez nvr_control false --ez onvif false
chain '[]'
grep -q SetSystemDateAndTimeResponse "$TMP/clock.xml" || fail "ONVIF's SetSystemDateAndTime wasn't answered: $(head -c 300 "$TMP/clock.xml")"
adb logcat -d | grep -q 'Clock synced by an NVR at' || fail "an NVR's clock sync isn't noted in Diagnostics"
[ "$before" = "$after" ] || fail "an NVR's clock sync changed the video chain ($before, then $after)"
pass "an NVR's clock sync is noted in Diagnostics and leaves the mods alone" onvif


# The camera, where the emulator has one
if adb shell dumpsys media.camera 2>/dev/null | grep -q 'Number of camera devices: [1-9]'; then
    adb shell pm grant "$PKG" android.permission.CAMERA
    # The top left of the picture, where a large bubble lands, as 64 grey levels
    bubble_area() { ffmpeg -v error -i "$1" -vf "crop=iw*0.28:ih*0.18:iw*0.08:ih*0.04,scale=8:8,format=gray" -f rawvideo - | od -An -tu1 -v; }
    check_frame frame-before-camera portrait
    before=$(bubble_area "$TMP/shape.jpg")
    mark_log
    action CAMERA_OVER --es corner top_left --es size large
    wait_log 'Camera picture in the stream' || fail "CAMERA_OVER didn't put the camera in the stream"
    sleep 1
    check_frame frame-camera-over portrait
    after=$(bubble_area "$TMP/shape.jpg")
    # The bubble module draws the camera there: the area must look clearly different
    changed=$(python3 -c "import sys; a=[int(x) for x in sys.argv[1].split()]; b=[int(x) for x in sys.argv[2].split()]; print(round(sum(abs(x-y) for x,y in zip(a,b))/max(1,len(a))))" "$before" "$after")
    [ "${changed:-0}" -ge 8 ] || fail "the camera's bubble isn't in the top left (changed by ${changed:-0} grey levels)"
    shot 4d-camera-over
    pass "camera on top of the screen, from adb, in its bubble (changed by $changed grey levels)" camera bubble
    smooth "MJPEG with the camera's bubble" "$BASE/stream" camera bubble
    # Turning the phone rebuilds the stream under the camera, which must let go of it at once
    mark_log
    rotate 1
    wait_shape landscape || fail "the stream didn't turn with the camera on"
    check_frame frame-camera-landscape landscape
    rotate 0
    wait_shape portrait || fail "the stream didn't turn back with the camera on"
    if since_mark | grep -q 'Compositor busy'; then
        fail "the camera held up turning the phone"
    fi
    pass "and it turns with the phone" camera bubble
    mark_log
    action CAMERA_INSTEAD --es lens back
    wait_log 'Camera instead of the screen' || fail "CAMERA_INSTEAD didn't take the screen's place"
    sleep 1
    curl -s -m 3 "$BASE/stream" -o "$TMP/instead.bin" || true
    first_jpeg "$TMP/instead.bin" "$TMP/instead.jpg" || fail "no frame with the camera instead of the screen"
    keep "$TMP/instead.jpg" frame-camera-instead.jpg
    pass "camera instead of the screen" camera
    # Upright phone, picture left as the camera hands it over: turning it by the lens's angle again
    # put it on its side
    adb logcat -d -s ErrorReporter | grep -q 'Camera turned to 0° with the phone at 0°' \
        || fail "the camera's picture is turned with the phone upright"
    # Both cameras at once, where the emulator has a front and a back one: the second from a bubble
    if [ "$(adb shell dumpsys media.camera 2>/dev/null | grep -c 'Facing: ')" -ge 2 ]; then
        mark_log
        chain '[{"kind":"bubble","set":"tr large second"}]'
        if wait_log 'Second camera picture in the stream' 20; then
            sleep 1
            curl -s -m 3 "$BASE/stream" -o "$TMP/two.bin" || true
            first_jpeg "$TMP/two.bin" "$TMP/two.jpg" || fail "no frame with two cameras"
            keep "$TMP/two.jpg" frame-two-cameras.jpg
            pass "two cameras, the second in a bubble" camera bubble
            mark_log
            action SET --es camera_swap true
            wait_log 'Second camera picture in the stream' 20 || fail "the cameras didn't come back after a swap"
            pass "and they swap" camera
        else
            # A phone that can't run both must still stream the main camera, and say so
            since_mark | grep -q "can't run both cameras" || fail "the second camera neither showed nor said why"
            curl -s -m 3 "$BASE/stream" -o "$TMP/one.bin" || true
            first_jpeg "$TMP/one.bin" - || fail "the main camera stopped when the second failed"
            pass "this emulator can't run two cameras: the main one carries on and says so" camera
        fi
        chain '[]'
        action SET --es camera_swap true
        mark_log
    fi
    mark_log
    action CAMERA_OFF
    wait_log 'Camera off' || fail "CAMERA_OFF left the camera on"
    curl -s -m 3 "$BASE/stream" -o "$TMP/after-camera.bin" || true
    first_jpeg "$TMP/after-camera.bin" - || fail "no frame after the camera went off"
    pass "and off again" camera
else
    echo "     no camera on this emulator, camera not tested"
fi

# Seven quick taps on the version bring the mist; Back lets it go
# By the lake's pale blue sky at the top of the screen, or by the view where the screenshot can't
# tell. The sky first: the mist leaves after 12 s untouched, and on a Fold dumpsys takes 10 s
# (it dumps other apps' stale screens first, and may leave Miroir's out)
misted() {
    local rgb r g b
    if screen_png "$TMP/mist.png"; then
        rgb=$(ffmpeg -v error -i "$TMP/mist.png" -vf 'crop=iw/2:ih*5/24:iw/4:ih/8,scale=1:1' -f rawvideo -pix_fmt rgb24 - | od -An -tu1)
        read -r r g b <<<"$rgb"
        [ "${r:-0}" -gt 170 ] && [ "${g:-0}" -gt 170 ] && [ "${b:-0}" -gt 170 ] && [ $(( ${b:-0} - ${r:-0} )) -gt 20 ] && return 0
    fi
    adb shell dumpsys activity top | grep -q 'com.miroir.egg.Mist'
}
adb shell am start -W -n "$PKG/$ACT" >/dev/null
# The version that hides it is on About, opened from the settings list
open_settings
sleep 1
scroll_down
scroll_down
tap_id header_about
sleep 1
for _ in 1 2 3; do
    read -r vx vy <<<"$(spot_of "$PKG:id/tv_version")"
    # A slow emulator may still be scrolling: look again after the next swipes
    [ -n "$vy" ] || continue
    size=$(adb shell wm size | tail -1 | grep -o '[0-9]*x[0-9]*')
    read -r px py <<<"$(python3 -c 'import sys; x, y, s = sys.argv[1:]; w, h = map(int, s.split("x")); print(int(float(x) * w), int(float(y) * h))' "$vx" "$vy" "$size")"
    # Each input tap takes about 1 s to start on a slow device (the tablet), past the egg's 600 ms
    # between taps: started 300 ms apart in parallel, they land that far apart
    adb shell "for i in 1 2 3 4 5 6 7; do input tap $px $py & sleep 0.3; done; wait"
    sleep 1
    misted && break
    # Too slow for a quick tap on this emulator: let the count reset and try again
    sleep 1
done
misted || fail "seven taps on the version brought no mist"
shot 4e-mist
adb shell input keyevent KEYCODE_BACK
sleep 1
misted && fail "Back didn't let the mist go"
adb shell dumpsys window | grep mCurrentFocus | grep -q "$PKG" || fail "Back left the app instead of the mist"
pass "the egg: mist on seven taps, gone on Back"

# The notification's own buttons
press_in_notification Pause
sleep 1
[ "$(pause_state)" = true ] || fail "Pause in the notification did nothing"
press_in_notification Resume
sleep 1
[ "$(pause_state)" = false ] || fail "Resume in the notification did nothing"
pass "Pause and Resume work from the notification"

# Viewers whose connection is stuck must not hold up Stop, nor take the app down with it
change --ez EXTRA_SIZE_PX true --ei EXTRA_MAX_WIDTH 1920 --ei EXTRA_MAX_HEIGHT 1080 --ei EXTRA_QUALITY 100 --ei EXTRA_FPS 60
python3 - "$LOCAL" <<'PY' &
import socket, sys, time
stuck = []
for path in ('/stream', '/stream', '/audio', '/events'):
    s = socket.socket()
    s.setsockopt(socket.SOL_SOCKET, socket.SO_RCVBUF, 4096)
    s.connect(('127.0.0.1', int(sys.argv[1])))
    s.sendall(b'GET %s HTTP/1.1\r\nHost: x\r\n\r\n' % path.encode())
    stuck.append(s)
time.sleep(90)
PY
STUCK=$!
# Something to send
for _ in $(seq 1 20); do
    scroll_around
done
press_in_notification Stop
gone=
for _ in $(seq 1 16); do
    adb shell dumpsys activity services "$PKG" | grep -q '\* ServiceRecord.*MiroirService' || { gone=1; break; }
    sleep .5
done
shot 4c-stopped-from-notification
[ -n "$gone" ] || fail "Stop in the notification didn't stop a stream with stuck viewers"
if adb logcat -d | grep -q "ANR in $PKG"; then fail "the app froze when stopping with stuck viewers"; fi
if adb logcat -d -b crash | grep -q "$PKG"; then fail "the app crashed when stopping with stuck viewers"; fi
kill $STUCK 2>/dev/null || true
wait $STUCK 2>/dev/null || true
STUCK=
adb shell cmd statusbar collapse >/dev/null 2>&1 || true
pass "Stop works from the notification, also with stuck viewers"

# In a fresh task, like a shortcut: the same command as before would only bring the app forward
adb shell am start -W -f 0x10008000 -n "$PKG/$ACT" -a com.miroir.START_STREAM >/dev/null
answers "$BASE" || fail "the stream didn't start again"

adb shell am start -W -n "$PKG/$ACT" -a com.miroir.STOP_STREAM >/dev/null
sleep 2
shot 5-stopped
if curl -s -m 2 -o /dev/null "$BASE/"; then fail "server still up after STOP_STREAM"; fi
pass "STOP_STREAM shuts the server down"

# Quick Settings tile: starts a stopped stream, stops a running one
if adb shell cmd statusbar add-tile "$PKG/com.miroir.MiroirTileService" >/dev/null 2>&1; then
    TILE="$PKG/com.miroir.MiroirTileService"
    # SystemUI drops a click that lands before it has bound the new tile, so
    # give it a moment and click again if nothing came up
    sleep 2
    up=
    for _ in 1 2 3; do
        adb shell cmd statusbar click-tile "$TILE" >/dev/null
        for _ in $(seq 1 10); do
            curl -s -m 2 -o /dev/null "$BASE/" && { up=1; break; }
            sleep 1
        done
        [ -z "$up" ] || break
    done
    [ -n "$up" ] || fail "the tile didn't start the stream"
    pass "tile starts the stream"
    adb shell cmd statusbar click-tile "$TILE" >/dev/null
    sleep 2
    if curl -s -m 2 -o /dev/null "$BASE/"; then fail "the tile didn't stop the stream"; fi
    pass "and stops it"
    adb shell cmd statusbar remove-tile "$TILE" >/dev/null 2>&1 || true
    TILE=
    adb shell cmd statusbar collapse >/dev/null 2>&1 || true
else
    echo "     no 'cmd statusbar' on this Android, tile not tested"
fi

# Second session with the opt-in codecs and a PIN, saved the way the app saves them
adb shell am force-stop "$PKG"
adb shell "run-as $PKG sh -c 'cat shared_prefs/miroir_settings.xml 2>/dev/null'" > "$TMP/prefs.xml" || true
PREFS_SAVED=1
adb shell "run-as $PKG sh -c 'mkdir -p shared_prefs && cat > shared_prefs/miroir_settings.xml'" <<'PREFS'
<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map>
    <string name="video_codec">h264</string>
    <string name="audio_codec">opus</string>
    <string name="auth_mode">PIN</string>
    <string name="pin">123456</string>
    <string name="control">UNLIMITED</string>
</map>
PREFS
adb shell am start -W -n "$PKG/$ACT" -a com.miroir.START_STREAM >/dev/null
for _ in $(seq 1 30); do
    curl -s -m 2 -o /dev/null "$BASE/" && break
    sleep 1
done
code=$(curl -s -m 5 -o "$TMP/login.html" -w '%{http_code}' "$BASE/") || true
[ "$code" = 403 ] || fail "page without the PIN returned $code, expected 403"
grep -q 'name="pin"' "$TMP/login.html" || fail "no PIN form on the page"
! grep -q "{{" "$TMP/login.html" || fail "PIN page has unfilled placeholders"
keep "$TMP/login.html" login.html
code=$(curl -s -m 5 -o /dev/null -w '%{http_code}' "$BASE/?pin=123456") || true
[ "$code" = 200 ] || fail "page with the right PIN returned $code"
pass "PIN page asks for the PIN and the right one opens the stream" browsers
curl -s -N -m 4 "$BASE/events?pin=123456" > "$TMP/events-h264.txt" || true
if grep -q '"video":"h264"' "$TMP/events-h264.txt"; then
    curl -s -m 6 "$BASE/video.mp4?pin=123456" -o "$TMP/video.mp4" || true
    keep "$TMP/video.mp4" video.mp4
    boxes=$(python3 - "$TMP/video.mp4" <<'PY'
import struct, sys
d = open(sys.argv[1], 'rb').read()
i, types = 0, []
while i + 8 <= len(d) and len(types) < 4:
    size = struct.unpack('>I', d[i:i + 4])[0]
    types.append(d[i + 4:i + 8].decode('latin-1'))
    if size < 8: break
    i += size
print(' '.join(types))
PY
)
    [[ "$boxes" == "ftyp moov moof mdat"* ]] || fail "H.264 stream starts with '$boxes', expected ftyp moov moof mdat"
    curl -s -m 6 "$BASE/video.h264?pin=123456" -o "$TMP/video.h264raw" || true
    keep "$TMP/video.h264raw" video.h264raw
    records=$(python3 - "$TMP/video.h264raw" <<'PY'
import struct, sys
d = open(sys.argv[1], 'rb').read()
i, n, last = 0, 0, -1
while i + 13 <= len(d):
    size, flags, pts = struct.unpack('>IBQ', d[i:i + 13])
    if i + 13 + size > len(d): break
    nal = d[i + 13:i + 13 + size].lstrip(b'\0')
    if n == 0 and not (flags == 1 and nal[0] == 1 and nal[1] & 0x1f == 7): sys.exit('first frame is not a keyframe with SPS')
    if pts <= last: sys.exit('timestamps go back')
    last, n, i = pts, n + 1, i + 13 + size
print(n)
PY
) || fail "raw H.264 stream is malformed"
    [ "${records:-0}" -ge 2 ] || fail "raw H.264 stream sent ${records:-0} frames, expected at least 2"
    pass "raw H.264 starts with a keyframe ($records frames)" h264 annexb
    if [ "$PKG" = "${PKG%.light*}" ]; then
        # HLS: a playlist of short fMP4 segments; the first comes after a keyframe or two
        seg=
        # The playlist holds its answer until the first segment is cut (up to 8 s)
        for _ in $(seq 1 4); do
            : > "$TMP/live.m3u8"
            curl -s -m 12 "$BASE/live.m3u8?pin=123456" -o "$TMP/live.m3u8" || true
            seg=$(grep -v '^#' "$TMP/live.m3u8" | grep . | head -1 || true)
            [ -n "$seg" ] && break
            sleep 1
        done
        keep "$TMP/live.m3u8" live.m3u8
        grep -q '^#EXTM3U' "$TMP/live.m3u8" || fail "/live.m3u8 isn't a playlist: $(head -c 200 "$TMP/live.m3u8")"
        [ -n "$seg" ] || fail "the HLS playlist got no segment in four tries"
        init=$(grep -o 'EXT-X-MAP:URI="[^"]*"' "$TMP/live.m3u8" | head -1 | sed 's/.*URI="//; s/"$//')
        curl -s -m 4 "$BASE/${init#/}" -o "$TMP/hls-init.mp4" || true
        curl -s -m 4 "$BASE/${seg#/}" -o "$TMP/hls-seg.m4s" || true
        cat "$TMP/hls-init.mp4" "$TMP/hls-seg.m4s" > "$TMP/hls.mp4"
        keep "$TMP/hls.mp4" hls.mp4
        hls_frames=$(ffprobe -v error -select_streams v -count_frames -show_entries stream=codec_name,nb_read_frames -of csv=p=0 "$TMP/hls.mp4" 2>/dev/null | head -1)
        [[ "$hls_frames" == h264,* ]] && [ "${hls_frames#h264,}" -ge 2 ] \
            || fail "the HLS segment doesn't play as H.264 (${hls_frames:-nothing})"
        pass "HLS: a playlist, and its segment plays (${hls_frames#h264,} H.264 frames)" hls h264
    fi
    code=$(curl -s -m 3 -o /dev/null -w '%{http_code}' "$BASE/stream?pin=123456") || true
    [ "$code" = 503 ] || fail "/stream returned $code in H.264 mode, expected 503"
    pass "H.264 session sends fragmented MP4 ($boxes)" h264 mp4
    smooth "H.264 behind a PIN" "$BASE/live.mp4?pin=123456" h264 mp4
else
    # The phone's encoder refused: the session must have fallen back to MJPEG
    grep -q '"video":"mjpeg"' "$TMP/events-h264.txt" || fail "no session after asking for H.264"
    echo "     no H.264 encoder on this device, fell back to MJPEG"
fi
if grep -q '"audio":"opus"' "$TMP/events-h264.txt"; then
    curl -s -m 3 "$BASE/audio.webm?pin=123456" -o "$TMP/audio.webm" || true
    [ "$(head -c 4 "$TMP/audio.webm" | od -An -tx1 | tr -d ' ')" = 1a45dfa3 ] || fail "Opus stream isn't WebM"
    pass "Opus session sends WebM" opus webm sound
else
    echo "     Opus not active (no encoder or no audio capture on this device)"
fi
# The wireless debugging helper: started over this adb connection instead of the phone's own, it must
# say what it can do, and end when the connection does
if [ "$(adb shell getprop ro.build.version.sdk | tr -d '\r')" -ge 30 ]; then
    apk=$(adb shell pm path "$PKG" | tr -d '\r' | sed 's/^package://')
    sleep 3 | adb shell -T "CLASSPATH=$apk app_process /system/bin com.miroir.control.ControlHelper 2>/dev/null" > "$TMP/helper.txt" || true
    grep -aq MIROIR-HELPER "$TMP/helper.txt" || fail "the control helper didn't start"
    grep -aq 'touch,text,keys' "$TMP/helper.txt" || fail "the control helper can't control"
    if adb shell ps -A -o ARGS | grep -q '[C]ontrolHelper'; then fail "the control helper is still running"; fi
    pass "control helper starts, and ends with its connection" browsers
fi

# Found first: Android 9 can't list what's on screen while an accessibility service is on
for _ in 1 2 3 4 5; do
    read -r x y <<<"$(spot_of "$PKG:id/btn_pause")"
    [ -z "$y" ] || break
    sleep 1
done
[ -n "$y" ] || fail "no Pause button to tap"

# Remote control, with the accessibility service turned on next to any the phone already uses
A11Y_BEFORE=$(adb shell settings get secure enabled_accessibility_services | tr -d '\r')
[ -n "$A11Y_BEFORE" ] || A11Y_BEFORE=null
others=; [ "$A11Y_BEFORE" = null ] || others="$A11Y_BEFORE:"
adb shell settings put secure enabled_accessibility_services "$others$PKG/com.miroir.AccessibilityInput"
# Reading the screen with uiautomator turns accessibility services off for a moment
wait_control() {
    for _ in $(seq 1 10); do
        curl -s -N -m 2 "$BASE/events?pin=123456" > "$TMP/control.txt" || true
        grep -q '"type":"control","on":true' "$TMP/control.txt" && return 0
    done
    fail "control never became available"
}
tap_at() { echo "{\"t\":\"touch\",\"a\":0,\"p\":1,\"x\":$1,\"y\":$2}" "{\"t\":\"touch\",\"a\":1,\"p\":1,\"x\":$1,\"y\":$2}"; }
wait_control
read -r down up <<<"$(tap_at "$x" "$y")"
control "/control?pin=123456" "$down" "$up" "sleep 1" >"$TMP/control.txt" || fail "no control: $(cat "$TMP/control.txt")"
[ "$(pause_state '?pin=123456')" = true ] || fail "a remote tap on Pause did nothing"
pass "a remote tap reaches the phone" browsers
# Ignored while paused, as the viewer can't see what it would hit
control "/control?pin=123456" "$down" "$up" "sleep 1" >/dev/null || fail "lost control while paused"
[ "$(pause_state '?pin=123456')" = true ] || fail "remote input got through while paused"
pass "and is ignored while paused" browsers
size=$(adb shell wm size | tail -1 | grep -o '[0-9]*x[0-9]*')
# shellcheck disable=SC2046 # two numbers
adb shell input tap $(python3 -c 'import sys; x, y, s = sys.argv[1:]; w, h = map(int, s.split("x")); print(int(float(x) * w), int(float(y) * h))' "$x" "$y" "$size")
wait_control
control "/control?pin=123456" '{"t":"button","name":"home"}' "sleep 1" >/dev/null || fail "no control for the Home button"
if adb shell dumpsys window displays | grep mCurrentFocus | grep -q "$PKG"; then fail "the remote Home button did nothing"; fi
pass "remote Home button works" browsers
# Last, as it locks this computer out of the session
for i in 0 1 2 3 4 5 6 7 8 9; do
    code=$(curl -s -m 5 -o /dev/null -w '%{http_code}' "$BASE/ping?pin=00000$i") || true
done
[ "$code" = 429 ] || fail "10th wrong PIN returned $code, expected 429"
code=$(curl -s -m 5 -o /dev/null -w '%{http_code}' "$BASE/?pin=123456") || true
[ "$code" = 429 ] || fail "right PIN returned $code while blocked, expected 429"
pass "ten wrong PINs block further tries" browsers
adb shell am start -W -n "$PKG/$ACT" -a com.miroir.STOP_STREAM >/dev/null
sleep 2

# RTMP (full Miroir, with H.264): the stream pushed to FFmpeg listening on this computer, which
# the phone reaches through adb reverse; ffprobe then reads what FFmpeg kept
if [ "$PKG" = "${PKG%.light*}" ] && grep -q '"video":"h264"' "$TMP/events-h264.txt" && command -v ffmpeg >/dev/null; then
    RTMP_PORT=${SMOKE_RTMP_PORT:-19350}
    adb reverse tcp:$RTMP_PORT tcp:$RTMP_PORT >/dev/null || fail "no adb reverse for RTMP"
    timeout 90 ffmpeg -nostdin -v error -listen 1 -i "rtmp://127.0.0.1:$RTMP_PORT/live/smoke" -c copy -t 8 -y "$TMP/rtmp.flv" \
        > "$TMP/rtmp-server.txt" 2>&1 &
    RTMP_SERVER=$!
    sleep 1
    adb shell am force-stop "$PKG"
    adb shell "run-as $PKG sh -c 'cat > shared_prefs/miroir_settings.xml'" <<PREFS
<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map>
    <string name="video_codec">h264</string>
    <boolean name="rtmp" value="true" />
    <string name="rtmp_url">rtmp://127.0.0.1:$RTMP_PORT/live</string>
    <string name="rtmp_key">smoke</string>
</map>
PREFS
    adb shell am start -W -n "$PKG/$ACT" -a com.miroir.START_STREAM >/dev/null
    # The test tone while it pushes, for the sound check below
    ( sleep 4; adb shell am broadcast -n "$PKG/com.miroir.TestTone" --ei seconds 6 >/dev/null ) &
    for _ in $(seq 1 60); do
        kill -0 "$RTMP_SERVER" 2>/dev/null || break
        sleep 1
    done
    kill "$RTMP_SERVER" 2>/dev/null || true
    RTMP_SERVER=
    adb shell am start -W -n "$PKG/$ACT" -a com.miroir.STOP_STREAM >/dev/null
    adb reverse --remove tcp:$RTMP_PORT >/dev/null 2>&1 || true
    RTMP_PORT=
    keep "$TMP/rtmp-server.txt" rtmp-server.txt
    [ -s "$TMP/rtmp.flv" ] || fail "FFmpeg got no RTMP stream: $(head -c 300 "$TMP/rtmp-server.txt")"
    keep "$TMP/rtmp.flv" rtmp.flv
    rtmp_v=$(ffprobe -v error -select_streams v -count_frames -show_entries stream=codec_name,nb_read_frames -of csv=p=0 "$TMP/rtmp.flv" 2>/dev/null | head -1)
    [[ "$rtmp_v" == h264,* ]] && [ "${rtmp_v#h264,}" -ge 10 ] || fail "the RTMP stream doesn't play as H.264 (${rtmp_v:-nothing})"
    pass "RTMP: the pushed stream plays (${rtmp_v#h264,} H.264 frames)" rtmp flv h264
    # Sound needs Android 10 to record what plays
    if [ "$(adb shell getprop ro.build.version.sdk | tr -d '\r')" -ge 29 ]; then
        rtmp_a=$(ffprobe -v error -select_streams a -count_frames -show_entries stream=codec_name,nb_read_frames -of csv=p=0 "$TMP/rtmp.flv" 2>/dev/null | head -1)
        [[ "$rtmp_a" == aac,* ]] && [ "${rtmp_a#aac,}" -ge 10 ] || fail "the RTMP stream has no AAC sound (${rtmp_a:-nothing})"
        peak=$(ffmpeg -nostdin -v info -i "$TMP/rtmp.flv" -vn -af volumedetect -f null - 2>&1 | grep -o 'max_volume: [-0-9.]*' | grep -o '[-0-9.]*$')
        python3 -c 'import sys; sys.exit(0 if float(sys.argv[1]) > -40 else 1)' "${peak:--99}" \
            || fail "the RTMP stream's sound is silent (peak ${peak:-none} dB), the test tone didn't reach it"
        pass "and carries the test tone in AAC (${rtmp_a#aac,} frames, peak $peak dB)" rtmp flv aac sound
    fi
fi

# Settings over adb: the picture changes, the PIN waits for the app's own switch
pref() { adb shell "run-as $PKG cat shared_prefs/miroir_settings.xml" | grep -o "name=\"$1\"[^/]*" | head -1; }
adb shell am start -W -n "$PKG/$ACT" -a com.miroir.SET --ei fps 12 --es codec h264 --es pin 654321 >/dev/null
sleep 1
pref fps | grep -q '"12"' || fail "SET didn't change the frame rate: $(pref fps)"
pref video_codec | grep -q h264 || fail "SET didn't change the codec: $(pref video_codec)"
pref pin | grep -q 654321 && fail "SET changed the PIN with protection locked"
pass "SET changes settings, and leaves the PIN to the app"

if adb logcat -d -b crash | grep -q "$PKG"; then fail "app crashed during the run"; fi
pass "no crashes"
echo "All device checks passed"
