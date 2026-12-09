#!/usr/bin/env bash
# End-to-end check of a debug build on a connected device or emulator: starts a
# stream without any taps (permissions are granted over adb), then talks to the
# built-in HTTP server through an adb port forward.
#
#   scripts/device-smoke-test.sh [path/to/app-debug.apk]
#
# Uses whatever device adb picks; set ANDROID_SERIAL to choose one.
# Set SMOKE_OUT to a directory to keep evidence of the run there: the log,
# phone screenshots, frames pulled from the stream, the viewer page, the SSE
# capture, logcat, and (if Chrome is installed) a browser screenshot.
set -euo pipefail

APK=${1:-app/build/outputs/apk/debug/app-debug.apk}
PKG=com.miroir.debug
ACT=com.miroir.MainActivity
PORT=8080
LOCAL=18080
BASE=http://127.0.0.1:$LOCAL
TMP=$(mktemp -d)
OUT=${SMOKE_OUT:-}

cleanup() {
    [ -n "$OUT" ] && adb logcat -d > "$OUT/logcat.txt" 2>/dev/null || true
    rm -rf "$TMP"
    adb forward --remove tcp:$LOCAL >/dev/null 2>&1 || true
}
trap cleanup EXIT

if [ -n "$OUT" ]; then
    mkdir -p "$OUT"
    exec > >(tee "$OUT/log.txt") 2>&1
fi

fail() { echo "FAIL: $*" >&2; adb logcat -d -s ErrorReporter AndroidRuntime:E | tail -40 >&2; exit 1; }
pass() { echo "ok   $*"; }

# Evidence helpers, no-ops without SMOKE_OUT
shot() { [ -z "$OUT" ] || adb exec-out screencap -p > "$OUT/$1.png" || true; }
keep() { [ -z "$OUT" ] || cp "$1" "$OUT/$2"; }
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

echo "Installing $APK"
adb install -r -g "$APK" >/dev/null
adb shell pm clear "$PKG" >/dev/null
# Fresh data means fresh defaults: auth off, port 8080, audio on
adb shell pm grant "$PKG" android.permission.RECORD_AUDIO
adb shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS 2>/dev/null || true
# Lets the screen capture request through without the consent dialog
adb shell appops set "$PKG" PROJECT_MEDIA allow
adb shell input keyevent KEYCODE_WAKEUP
adb shell wm dismiss-keyguard 2>/dev/null || true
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
keep "$TMP/page.html" viewer.html
pass "viewer page served"

curl -s -m 8 "$BASE/stream" -o "$TMP/stream.bin" || true
frames=$(grep -a -c -- '--frame' "$TMP/stream.bin" || true)
[ "${frames:-0}" -ge 2 ] || fail "expected MJPEG frames in 8s, got ${frames:-0}"
frame=${OUT:+$OUT/frame.jpg}
first_jpeg "$TMP/stream.bin" "${frame:--}" || fail "first MJPEG part is not a JPEG"
pass "MJPEG stream delivers frames ($frames in 8s, kept alive on a static screen)"

curl -s -N -m 7 "$BASE/events" > "$TMP/events.txt" || true
keep "$TMP/events.txt" events.txt
grep -q '"type":"session"' "$TMP/events.txt" || fail "no session event on /events"
grep -q '"type":"ping"' "$TMP/events.txt" || fail "no heartbeat on /events"
pass "SSE sends session and heartbeat"

code=$(curl -s -m 3 -o /dev/null -w '%{http_code}' "$BASE/audio") || true
case "$code" in 200|000|501|503) pass "audio endpoint answers ($code)";; *) fail "audio returned $code";; esac

# What a viewer actually sees; best effort, never fails the run
if [ -n "$OUT" ]; then
    chrome=$(command -v google-chrome || command -v chromium || command -v chromium-browser || true)
    if [ -n "$chrome" ]; then
        # --timeout stops the load after 8s, the stream itself never finishes loading
        timeout 40 "$chrome" --headless=new --no-sandbox --disable-gpu --hide-scrollbars \
            --window-size=1280,800 --timeout=8000 \
            --screenshot="$OUT/browser.png" "$BASE/" >/dev/null 2>&1 || true
        [ -s "$OUT/browser.png" ] && echo "     browser screenshot saved" || echo "     browser screenshot skipped"
    fi
fi

# Leaving the app must not stop the stream
adb shell input keyevent KEYCODE_HOME
sleep 2
shot 2-home-still-streaming
curl -s -m 4 "$BASE/stream" -o "$TMP/stream-home.bin" || true
frames=$(grep -a -c -- '--frame' "$TMP/stream-home.bin" || true)
[ "${frames:-0}" -ge 1 ] || fail "stream stopped after leaving the app"
[ -z "$OUT" ] || first_jpeg "$TMP/stream-home.bin" "$OUT/frame-after-home.jpg" || true
pass "stream survives leaving the app"

adb shell am start -W -n "$PKG/$ACT" -a com.miroir.STOP_STREAM >/dev/null
sleep 2
shot 3-stopped
if curl -s -m 2 -o /dev/null "$BASE/"; then fail "server still up after STOP_STREAM"; fi
pass "STOP_STREAM shuts the server down"

if adb logcat -d -b crash | grep -q "$PKG"; then fail "app crashed during the run"; fi
pass "no crashes"
echo "All device checks passed"
