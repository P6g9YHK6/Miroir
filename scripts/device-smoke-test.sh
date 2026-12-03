#!/usr/bin/env bash
# End-to-end check of a debug build on a connected device or emulator: starts a
# stream without any taps (permissions are granted over adb), then talks to the
# built-in HTTP server through an adb port forward.
#
#   scripts/device-smoke-test.sh [path/to/app-debug.apk]
#
# Uses whatever device adb picks; set ANDROID_SERIAL to choose one.
set -euo pipefail

APK=${1:-app/build/outputs/apk/debug/app-debug.apk}
PKG=com.miroir.debug
ACT=com.miroir.MainActivity
PORT=8080
LOCAL=18080
BASE=http://127.0.0.1:$LOCAL
TMP=$(mktemp -d)
trap 'rm -rf "$TMP"; adb forward --remove tcp:$LOCAL >/dev/null 2>&1 || true' EXIT

fail() { echo "FAIL: $*" >&2; adb logcat -d -s ErrorReporter AndroidRuntime:E | tail -40 >&2; exit 1; }
pass() { echo "ok   $*"; }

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
code=$(curl -s -m 5 -o "$TMP/page.html" -w '%{http_code}' "$BASE/") || true
[ "$code" = 200 ] || fail "viewer page returned $code"
grep -q "<title>Miroir</title>" "$TMP/page.html" || fail "viewer page has unexpected content"
pass "viewer page served"

curl -s -m 8 "$BASE/stream" -o "$TMP/stream.bin" || true
frames=$(grep -a -c -- '--frame' "$TMP/stream.bin" || true)
[ "${frames:-0}" -ge 2 ] || fail "expected MJPEG frames in 8s, got ${frames:-0}"
python3 - "$TMP/stream.bin" <<'EOF' || fail "first MJPEG part is not a JPEG"
import sys
d = open(sys.argv[1], 'rb').read()
i = d.find(b'\r\n\r\n', d.find(b'--frame'))
assert d[i + 4:i + 6] == b'\xff\xd8', d[i:i + 16]
EOF
pass "MJPEG stream delivers frames ($frames in 8s, kept alive on a static screen)"

curl -s -N -m 7 "$BASE/events" > "$TMP/events.txt" || true
grep -q '"type":"session"' "$TMP/events.txt" || fail "no session event on /events"
grep -q '"type":"ping"' "$TMP/events.txt" || fail "no heartbeat on /events"
pass "SSE sends session and heartbeat"

code=$(curl -s -m 3 -o /dev/null -w '%{http_code}' "$BASE/audio") || true
case "$code" in 200|000|501|503) pass "audio endpoint answers ($code)";; *) fail "audio returned $code";; esac

# Leaving the app must not stop the stream
adb shell input keyevent KEYCODE_HOME
sleep 2
frames=$(curl -s -m 4 "$BASE/stream" | grep -a -c -- '--frame' || true)
[ "${frames:-0}" -ge 1 ] || fail "stream stopped after leaving the app"
pass "stream survives leaving the app"

adb shell am start -W -n "$PKG/$ACT" -a com.miroir.STOP_STREAM >/dev/null
sleep 2
if curl -s -m 2 -o /dev/null "$BASE/"; then fail "server still up after STOP_STREAM"; fi
pass "STOP_STREAM shuts the server down"

if adb logcat -d -b crash | grep -q "$PKG"; then fail "app crashed during the run"; fi
pass "no crashes"
echo "All device checks passed"
