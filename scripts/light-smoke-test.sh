#!/usr/bin/env bash
# End-to-end check of Miroir Light's debug build on a device or emulator: it streams like Miroir,
# and what Light leaves out stays out, over the web and over adb.
#
#   scripts/light-smoke-test.sh [path/to/app-light-debug.apk]
#
# Uses whatever device adb picks; set ANDROID_SERIAL to choose one, SMOKE_PORT for the local port
# (18090 by default), and SMOKE_OUT to a directory to keep the log, screenshots and logcat.
set -euo pipefail

APK=${1:-app/build/outputs/apk/light/debug/app-light-debug.apk}
PKG=com.miroir.light.debug
ACT=com.miroir.MainActivity
PORT=8080
LOCAL=${SMOKE_PORT:-18090}
BASE=http://127.0.0.1:$LOCAL
TMP=$(mktemp -d)
OUT=${SMOKE_OUT:-}

cleanup() {
    [ -n "$OUT" ] && adb logcat -d > "$OUT/logcat.txt" 2>/dev/null || true
    adb shell am start -W -n "$PKG/$ACT" -a com.miroir.STOP_STREAM >/dev/null 2>&1 || true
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
shot() { [ -z "$OUT" ] || adb exec-out screencap -p > "$OUT/$1.png" || true; }
. "$(dirname "$0")/sound-check.sh"
pref() { adb shell "run-as $PKG cat shared_prefs/miroir_settings.xml" | grep -o "name=\"$1\"[^/]*" | head -1; }

echo "Installing $APK"
adb install -r -g "$APK" >/dev/null
adb shell pm clear "$PKG" >/dev/null
adb shell pm grant "$PKG" android.permission.RECORD_AUDIO
adb shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS 2>/dev/null || true
adb shell appops set "$PKG" PROJECT_MEDIA allow
adb shell input keyevent KEYCODE_WAKEUP
adb shell wm dismiss-keyguard 2>/dev/null || true
# Both editions default to port 8080: Miroir can't be streaming meanwhile
for other in com.miroir com.miroir.debug; do adb shell am force-stop "$other" 2>/dev/null || true; done
adb logcat -c

# Light doesn't even ask for what it left out
adb shell dumpsys package "$PKG" > "$TMP/package.txt"
for gone in AccessibilityInput PairingService ControlSetupActivity android.permission.CAMERA WRITE_SECURE_SETTINGS; do
    grep -q "$gone" "$TMP/package.txt" && fail "Light still declares $gone"
done
pass "no camera, accessibility service or wireless debugging in the package"

adb shell am start -W -n "$PKG/$ACT" -a com.miroir.START_STREAM >/dev/null
adb forward tcp:$LOCAL tcp:$PORT >/dev/null
for _ in $(seq 1 30); do
    curl -s -m 2 -o /dev/null "$BASE/" && break
    sleep 1
done
shot 1-streaming

code=$(curl -s -m 5 -o "$TMP/page.html" -w '%{http_code}' "$BASE/") || true
[ "$code" = 200 ] || fail "viewer page returned $code"
! grep -q "{{" "$TMP/page.html" || fail "viewer page has unfilled placeholders"
pass "viewer page served" browsers

curl -s -m 6 "$BASE/stream" -o "$TMP/stream.bin" || true
frames=$(grep -a -c -- '--frame' "$TMP/stream.bin" || true)
[ "${frames:-0}" -ge 2 ] || fail "expected MJPEG frames in 6s, got ${frames:-0}"
pass "MJPEG stream delivers frames ($frames in 6s)" screen mjpeg jpeg browsers

curl -s -m 5 "$BASE/snapshot.jpg" -o "$TMP/snap.jpg" || true
[ "$(head -c 2 "$TMP/snap.jpg" | od -An -tx1 | tr -d ' ')" = ffd8 ] || fail "/snapshot.jpg isn't a JPEG"
pass "/snapshot.jpg works" mjpeg jpeg
check_sound

curl -s -N -m 5 "$BASE/events" > "$TMP/events.txt" || true
grep -q '"type":"session"' "$TMP/events.txt" || fail "no session event on /events"
grep -q '"type":"control","on":false' "$TMP/events.txt" || fail "remote control isn't announced as off"
grep -q '"type":"camera"[^}]*"on":true' "$TMP/events.txt" && fail "a camera is announced"
pass "SSE works, with remote control and the camera off" browsers

# Left out over the web: these get the viewer page, never what Miroir would answer
code=$(curl -s -m 3 -o "$TMP/control.html" -w '%{http_code}' -H 'Connection: Upgrade' -H 'Upgrade: websocket' \
    -H 'Sec-WebSocket-Version: 13' -H 'Sec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==' "$BASE/control") || true
[ "$code" = 200 ] || fail "/control returned $code, expected the viewer page"
code=$(curl -s -m 3 -o "$TMP/onvif.xml" -w '%{http_code}' -X POST -H 'Content-Type: application/soap+xml' \
    --data '<s:Envelope xmlns:s="http://www.w3.org/2003/05/soap-envelope"><s:Body><GetSystemDateAndTime xmlns="http://www.onvif.org/ver10/device/wsdl"/></s:Body></s:Envelope>' \
    "$BASE/onvif/device_service") || true
grep -q 'Envelope' "$TMP/onvif.xml" && fail "/onvif/device_service answered ONVIF"
exec 3<>"/dev/tcp/127.0.0.1/$LOCAL"
printf 'OPTIONS rtsp://127.0.0.1/live RTSP/1.0\r\nCSeq: 1\r\n\r\n' >&3
reply=$(timeout 3 head -c 12 <&3 || true)
exec 3<&- 3>&-
case "$reply" in RTSP/*) fail "RTSP answered on the web port";; esac
pass "no remote control, ONVIF or RTSP on the web port" browsers

adb shell am start -W -n "$PKG/$ACT" -a com.miroir.STOP_STREAM >/dev/null
sleep 2

# Left out over adb: settings and actions Light doesn't have are refused, the rest still work
adb shell am start -W -n "$PKG/$ACT" -a com.miroir.SET --ei fps 12 --es camera instead --ez rtsp true \
    --ez onvif true --ez https true --es control anyone >/dev/null
sleep 1
pref fps | grep -q '"12"' || fail "SET didn't change the frame rate: $(pref fps)"
for key in rtsp onvif https_enabled; do
    pref "$key" | grep -q true && fail "SET turned on $key"
done
adb logcat -d -s ErrorReporter | grep -q 'Not set over adb: .*camera=instead' || fail "SET didn't refuse the camera"
pass "SET changes what Light has, and refuses the rest"

adb shell am start -W -n "$PKG/$ACT" -a com.miroir.CAMERA_INSTEAD >/dev/null
sleep 2
adb shell dumpsys media.camera 2>/dev/null | grep -q "$PKG" && fail "CAMERA_INSTEAD opened the camera"
pass "CAMERA_INSTEAD does nothing"
shot 2-after-adb

if adb logcat -d -b crash | grep -q "$PKG"; then fail "app crashed during the run"; fi
pass "no crashes"
echo "All Light device checks passed"
