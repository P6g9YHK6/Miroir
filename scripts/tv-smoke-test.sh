#!/usr/bin/env bash
# End-to-end check of Miroir on Android TV, on a TV or an Android TV emulator: it's in the TV's
# launcher, everything is reached with the remote, it streams, and a viewer's remote pad drives the TV.
#
#   scripts/tv-smoke-test.sh [path/to/app-full-debug.apk]
#
# Uses whatever device adb picks; set ANDROID_SERIAL to choose one, SMOKE_PORT for the local port
# (18091 by default), and SMOKE_OUT to a directory to keep the log, screenshots and logcat.
# On a TV that's in use, its accessibility services and Miroir's settings are put back afterwards.
set -euo pipefail

APK=${1:-app/build/outputs/apk/full/debug/app-full-debug.apk}
PKG=com.miroir.debug
ACT=com.miroir.MainActivity
PORT=8080
LOCAL=${SMOKE_PORT:-18091}
BASE=http://127.0.0.1:$LOCAL
TMP=$(mktemp -d)
OUT=${SMOKE_OUT:-}
A11Y_BEFORE=

cleanup() {
    [ -n "$OUT" ] && adb logcat -d > "$OUT/logcat.txt" 2>/dev/null || true
    adb shell am start -W -n "$PKG/$ACT" -a com.miroir.STOP_STREAM >/dev/null 2>&1 || true
    if [ -n "$A11Y_BEFORE" ]; then
        if [ "$A11Y_BEFORE" = null ]; then adb shell settings delete secure enabled_accessibility_services >/dev/null 2>&1 || true
        else adb shell settings put secure enabled_accessibility_services "$A11Y_BEFORE" || true; fi
    fi
    adb shell appops set "$PKG" PROJECT_MEDIA default >/dev/null 2>&1 || true
    adb shell input keyevent KEYCODE_HOME >/dev/null 2>&1 || true
    adb forward --remove tcp:$LOCAL >/dev/null 2>&1 || true
    rm -rf "$TMP"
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
key() { for k in "$@"; do adb shell input keyevent "KEYCODE_$k"; sleep 0.7; done; }
action() { adb shell am start -W -n "$PKG/$ACT" -a "com.miroir.$1" "${@:2}" >/dev/null; }
# What has the focus now, by its id, or by its class when it has none
focused() {
    adb shell "rm -f /sdcard/ui.xml; uiautomator dump /sdcard/ui.xml" >/dev/null 2>&1 || true
    adb shell "cat /sdcard/ui.xml 2>/dev/null" | python3 -c '
import re, sys
for n in re.findall(r"<node [^>]*>", sys.stdin.read()):
    if "focused=\"true\"" in n:
        i = re.search(r"resource-id=\"[^\"]*?([^/\"]*)\"", n)
        print(i.group(1) if i and i.group(1) else re.search(r"class=\"([^\"]*)\"", n).group(1)); break'
}
on_screen() {
    adb shell "rm -f /sdcard/ui.xml; uiautomator dump /sdcard/ui.xml" >/dev/null 2>&1 || true
    adb shell "cat /sdcard/ui.xml 2>/dev/null" | grep -q "$1"
}
# Controls the TV like the viewer page does: each further argument is a message, or "sleep N"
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
    s.sendall(b'\x81' + bytes([0x80 | len(d)]) + mask + bytes(c ^ mask[i % 4] for i, c in enumerate(d)))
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

adb shell pm has-feature android.software.leanback | grep -q true || fail "this device isn't a TV"
echo "Installing $APK"
adb install -r -g "$APK" >/dev/null
adb shell pm clear "$PKG" >/dev/null
adb shell pm grant "$PKG" android.permission.RECORD_AUDIO
adb shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS 2>/dev/null || true
adb shell appops set "$PKG" PROJECT_MEDIA allow
adb shell input keyevent KEYCODE_WAKEUP
adb logcat -c

# In the TV's own launcher, with its banner
adb shell cmd package query-activities -a android.intent.action.MAIN -c android.intent.category.LEANBACK_LAUNCHER \
    | grep -q "$PKG/$ACT\|packageName=$PKG" || fail "Miroir isn't in the TV launcher"
adb shell dumpsys package "$PKG" | grep -q 'banner=\|android.intent.category.LEANBACK_LAUNCHER' || fail "no TV launcher entry"
pass "in the TV launcher"

adb shell am start -W -n "$PKG/$ACT" >/dev/null
sleep 2
shot 1-ready
on_screen 'Ready to share the TV' || fail "the words aren't a TV's"
on_screen 'btn_share' && fail "Share is offered on a TV"
pass "the TV's words, and no Share or Copy"

# Start first, Up to the settings, Right into the presets, Left back to Start
f=$(focused); [ "$f" = btn_toggle ] || fail "Start doesn't have the focus at first, $f does"
key DPAD_UP; f=$(focused); [ "$f" = btn_settings ] || fail "Up from Start went to $f"
key DPAD_DOWN DPAD_RIGHT; f=$(focused)
case "$f" in btn_preset_*|row_home_*|btn_*pin*) ;; *) fail "Right from Start went to $f";; esac
key DPAD_LEFT DPAD_LEFT DPAD_LEFT DPAD_LEFT; f=$(focused); [ "$f" = btn_toggle ] || fail "Left didn't get back to Start but to $f"
pass "the remote reaches Start, the settings and the presets, and Left gets back"

# Into the settings and out again
key DPAD_UP DPAD_CENTER
f=$(focused); case "$f" in header_*|btn_settings_back) ;; *) fail "opening the settings left the focus on $f";; esac
shot 2-settings
on_screen 'header_camera' && ! adb shell pm has-feature android.hardware.camera.any | grep -q true && fail "a TV without a camera offers Camera"
key BACK; f=$(focused); [ "$f" = btn_settings ] || [ "$f" = btn_toggle ] || fail "Back from the settings left the focus on $f"
pass "the settings open with the focus inside, and Back comes out"

# Streaming, started with the remote
key DPAD_DOWN; f=$(focused); [ "$f" = btn_toggle ] || { key DPAD_LEFT; f=$(focused); }
[ "$f" = btn_toggle ] || fail "couldn't get to Start, $f has the focus"
key DPAD_CENTER
adb forward tcp:$LOCAL tcp:$PORT >/dev/null
for _ in $(seq 1 30); do curl -s -m 2 -o /dev/null "$BASE/" && break; sleep 1; done
curl -s -m 4 "$BASE/stream" -o "$TMP/stream.bin" || true
python3 -c 'import sys; d=open(sys.argv[1],"rb").read(); a=d.find(b"\xff\xd8"); sys.exit(0 if a>=0 and d.find(b"\xff\xd9",a)>0 else 1)' "$TMP/stream.bin" \
    || fail "no picture in the stream"
shot 3-live
f=$(focused); [ "$f" = btn_toggle ] || fail "Stop doesn't have the focus once live, $f does"
pass "OK on Start streams the TV, and Stop has the focus" screen
check_sound

# A viewer drives the TV with its remote's keys, through the accessibility service
# Control for anyone, saved the way the app saves it: adb may not loosen protection
adb shell am force-stop "$PKG"
adb shell "run-as $PKG sh -c 'cat > shared_prefs/miroir_settings.xml'" <<'PREFS'
<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map>
    <string name="control">UNLIMITED</string>
</map>
PREFS
# Then the accessibility service, next to any the TV already uses. Stopping the app while it's on
# would leave it marked as crashed until it's turned off and on again.
A11Y_BEFORE=$(adb shell settings get secure enabled_accessibility_services | tr -d '\r')
[ -n "$A11Y_BEFORE" ] || A11Y_BEFORE=null
others=; [ "$A11Y_BEFORE" = null ] || others="$A11Y_BEFORE:"
adb shell settings put secure enabled_accessibility_services "$others$PKG/com.miroir.AccessibilityInput"
action START_STREAM
for _ in $(seq 1 30); do curl -s -m 2 -o /dev/null "$BASE/" && break; sleep 1; done
for _ in $(seq 1 10); do
    answer=$(control /control '{"t":"button","name":"up"}' 2>/dev/null) && break
    sleep 1
done
echo "$answer" | grep -q '"select"' || fail "control doesn't offer the TV's keys: $answer"
echo "$answer" | grep -q '"touch"\|"recents"' && fail "control offers touch or Recents on a TV: $answer"
pass "control offers the remote's keys, not touch or Recents"
# The app opens again with the focus on top, at the settings: Down is Stop, Up goes back
before=$(focused)
control /control '{"t":"button","name":"down"}' "sleep 1" >/dev/null || fail "lost control"
after=$(focused)
[ -n "$after" ] && [ "$after" != "$before" ] || fail "Down from the viewer didn't move the focus ($before)"
control /control '{"t":"button","name":"up"}' "sleep 1" >/dev/null
[ "$(focused)" = "$before" ] || fail "Up didn't bring the focus back to $before"
pass "a viewer's arrows move the TV's focus ($before, $after)" browsers
control /control '{"t":"button","name":"down"}' "sleep 1" '{"t":"button","name":"select"}' "sleep 2" >/dev/null
[ "$after" = btn_toggle ] || fail "Down from $before reached $after, not Stop"
curl -s -m 2 -o /dev/null "$BASE/stream" && fail "OK on Stop from the viewer didn't stop the stream"
pass "and OK presses what has the focus: Stop" browsers
echo "All TV checks passed"
