#!/usr/bin/env bash
# The plugins on a connected device or emulator: packs each with the test key, installs it
# through the debug build's TestPlugin (the same checks as any install), restarts, and checks
# what each one does from outside: Hello's words on the picture, the voice changer's pitch, where
# a pixelated area lands, an SRT push to FFmpeg on this computer, and H.265 where the phone can
# encode it. Everything is uninstalled at the end and the app's settings put back.
#
#   scripts/plugin-device-test.sh [path/to/app-full-debug.apk]
#
# ANDROID_SERIAL picks the device, SMOKE_PORT the local port (18080). PLUGIN_REPO: a test
# repository already packed (pluginhost/build/test-repo by default, made with Gradle).
# SRT is UDP, which adb reverse can't carry: the phone sends to SRT_HOST (10.0.2.2 from an
# emulator, else this computer's address on the phone's network), port SRT_PORT (19000).
# HEVC_ENCODER (none, software or hardware) overrides what the phone's codec lists say; one
# that can't take 1280x720 counts as none, as the app counts it.
# SMOKE_OUT: a directory for the evidence (log, snapshots, recordings, logcat).
set -eEuo pipefail

APK=${1:-app/build/outputs/apk/full/debug/app-full-debug.apk}
PKG=com.miroir.debug
ACT=com.miroir.MainActivity
PORT=8080
LOCAL=${SMOKE_PORT:-18080}
BASE=http://127.0.0.1:$LOCAL
TMP=$(mktemp -d)
OUT=${SMOKE_OUT:-}
REPO=${PLUGIN_REPO:-}
PLUGINS="hello voice pixelate srt hevc"
DIR=/data/data/$PKG/cache/test-plugins

SRT_SERVER=
WATCHER=
PREFS_SAVED=
STAY_ON=
cleanup() {
    # The phone's own "stay awake" setting back as it was
    [ -z "$STAY_ON" ] || adb shell settings put global stay_on_while_plugged_in "$STAY_ON" >/dev/null 2>&1 || true
    [ -z "$SRT_SERVER" ] || kill "$SRT_SERVER" 2>/dev/null || true
    [ -z "$WATCHER" ] || kill "$WATCHER" 2>/dev/null || true
    if [ -n "$PREFS_SAVED" ]; then
        adb shell am broadcast -n "$PKG/com.miroir.TestPlugin" --es uninstall all --ez allow false >/dev/null 2>&1 || true
        adb shell run-as "$PKG" rm -rf "$DIR" >/dev/null 2>&1 || true
        adb shell am force-stop "$PKG" >/dev/null 2>&1 || true
        if [ -s "$TMP/prefs.xml" ]; then
            adb shell "run-as $PKG sh -c 'cat > shared_prefs/miroir_settings.xml'" < "$TMP/prefs.xml" || true
        else
            adb shell run-as "$PKG" rm -f shared_prefs/miroir_settings.xml || true
        fi
    fi
    [ -z "$OUT" ] || adb logcat -d > "$OUT/logcat.txt" 2>/dev/null || true
    adb forward --remove tcp:$LOCAL >/dev/null 2>&1 || true
    rm -rf "$TMP"
}
trap cleanup EXIT

if [ -n "$OUT" ]; then
    mkdir -p "$OUT"
    exec > >(tee "$OUT/log.txt") 2>&1
fi

fail() { echo "FAIL: $*" >&2; adb logcat -d -s ErrorReporter Plugins AndroidRuntime:E | tail -40 >&2 || true; exit 1; }
# set -e would end the run on a failed adb call without a word: say which (once, from the main shell)
trap 'e=$?; [ "$BASH_SUBSHELL" -gt 0 ] || echo "FAIL: line $LINENO: \"$BASH_COMMAND\" exited $e" >&2' ERR
pass() {
    echo "ok   $1"
    [ -z "$OUT" ] || printf '%s\t%s\t%s\n' "$(basename "$0" .sh)" "${*:2}" "$1" >> "$OUT/marks.tsv"
}
keep() { [ -z "$OUT" ] || cp "$1" "$OUT/$2"; }
for tool in ffmpeg ffprobe python3 curl; do command -v $tool >/dev/null || fail "$tool is needed"; done

sdk=$(adb shell getprop ro.build.version.sdk | tr -d '\r')
emulator=
if [ "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" = 1 ] || adb shell getprop ro.product.model | grep -q sdk_gphone; then emulator=1; fi

# ---- The packages, signed with the test key -------------------------------------------------
if [ -z "$REPO" ]; then
    REPO=pluginhost/build/test-repo
    ./gradlew -q :pluginhost:testRepo || fail "couldn't pack the plugins"
fi
[ -s "$REPO/index.json" ] || fail "no index.json in $REPO"
for p in $PLUGINS; do
    [ -s "$REPO/com.miroir.plugin.$p-1.miroir" ] || fail "no $p package in $REPO"
done

# ---- The app, on fresh settings (put back at the end) ---------------------------------------
install_once() {
    timeout 300 adb install -r -g "$APK" >/dev/null && return
    local s=${ANDROID_SERIAL:-}
    if [[ $s == *:* ]]; then adb disconnect "$s" >/dev/null; sleep 2; adb connect "$s" >/dev/null; sleep 2; fi
    return 1
}
install_once || install_once || fail "couldn't install $APK"
adb shell "run-as $PKG sh -c 'cat shared_prefs/miroir_settings.xml 2>/dev/null'" > "$TMP/prefs.xml" || true
PREFS_SAVED=1
adb shell pm clear "$PKG" >/dev/null
adb shell pm grant "$PKG" android.permission.RECORD_AUDIO
adb shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS 2>/dev/null || true
adb shell appops set "$PKG" PROJECT_MEDIA allow
adb shell input keyevent KEYCODE_WAKEUP
adb shell wm dismiss-keyguard 2>/dev/null || true
sleep 1
# A phone locked with a PIN shows nothing of the test pattern: it has to be unlocked by hand
if adb shell dumpsys window | grep -q 'isKeyguardShowing=true'; then
    fail "the phone is locked: unlock it, then run again"
fi
# Awake for the whole run, whatever its screen timeout: its own setting is saved and put back
STAY_ON=$(adb shell settings get global stay_on_while_plugged_in | tr -d '\r')
case $STAY_ON in ''|null) STAY_ON=0;; esac
adb shell svc power stayon true
adb logcat -G 16M >/dev/null 2>&1 || true

start_stream() {
    adb shell am start -W -n "$PKG/$ACT" -a com.miroir.START_STREAM >/dev/null
    adb forward tcp:$LOCAL tcp:$PORT >/dev/null
    for _ in $(seq 1 30); do
        curl -s -m 2 -o /dev/null "$BASE/" && return 0
        sleep 1
    done
    fail "the stream didn't start"
}
# A restart, as plugins need: the process ends, its settings stay
restart() {
    adb shell am force-stop "$PKG"
    sleep 1
    start_stream
}
set_mod() { adb shell am start -W -n "$PKG/$ACT" -a com.miroir.SET "$@" >/dev/null; sleep 2; }
pref() { adb shell "run-as $PKG sh -c 'cat shared_prefs/miroir_settings.xml'" | grep "name=\"$1\"" || true; }
wait_event() {
    for _ in $(seq 1 20); do
        curl -s -N -m 1 "$BASE/events" > "$TMP/wait.txt" || true
        grep -q "$1" "$TMP/wait.txt" && return 0
        sleep .5
    done
    return 1
}
plugin() {
    local said
    said=$(adb shell am broadcast -n "$PKG/com.miroir.TestPlugin" "$@" | tr -d '\r')
    grep -q 'result=0, data="ok"' <<<"$said" || fail "TestPlugin $*: $(sed -n 's/.*data="\(.*\)".*/\1/p' <<<"$said" | head -1)${said:+ ($said)}"
}

start_stream
# Before: the app's composer doesn't know Hello's kind, so it leaves the step out
set_mod --es video_mods "'[{\"kind\":\"hello\"}]'"
case $(pref video_mods) in *hello*) fail "the Video composer kept a hello step with no Hello plugin";; esac

# ---- Installed through the normal checks, loaded at the next start ---------------------------
adb shell run-as "$PKG" mkdir -p "$DIR"
for f in "$REPO"/index.json "$REPO"/*.miroir; do
    adb shell "run-as $PKG sh -c 'cat > $DIR/${f##*/}'" < "$f"
done
plugin --ez allow true
for p in $PLUGINS; do plugin --es path "$DIR/com.miroir.plugin.$p-1.miroir"; done
pass "the five plugins install through the checks: signature, test key, package and listing" plugins
adb logcat -c
restart
for p in $PLUGINS; do
    adb logcat -d -s Plugins | grep -q "Loaded com.miroir.plugin.$p " || fail "$p didn't load after the restart: $(adb logcat -d -s Plugins | grep "plugin.$p" | tail -1)"
done
pass "and load at the next start" plugins

# ---- Pictures: the debug build's checkerboard, fine detail everywhere -----------------------
# In front, and checked: SET brings the app's own screen up
checks() {
    local i
    for i in 1 2 3 4 5; do
        adb shell am start -W -n "$PKG/com.miroir.TestPattern" --ez detail true >/dev/null
        sleep 1
        adb shell dumpsys activity activities | grep -q 'ResumedActivity.*com.miroir.TestPattern' && { sleep 1; return 0; }
    done
    fail "the test pattern won't stay in front: $(adb shell dumpsys activity activities | grep -m1 ResumedActivity)"
}
# A JPEG, not an error page: ffprobe takes plain text for a picture too
is_jpeg() { [ "$(head -c 3 "$1" | od -An -tx1 | tr -d ' \n')" = ffd8ff ]; }
snap() {
    local i
    for i in 1 2 3; do
        curl -s -m 5 "$BASE/snapshot.jpg" -o "$TMP/$1.jpg" && is_jpeg "$TMP/$1.jpg" && { keep "$TMP/$1.jpg" "$1.jpg"; return 0; }
        sleep 1
    done
    fail "no snapshot for $1"
}
# A snapshot of the pattern: tries a few times, and fails when what the stream shows isn't it
snap_checks() {
    local i got
    for i in 1 2 3 4 5; do
        checks
        snap "$1"
        got=$(measure pattern "$TMP/$1.jpg") && return 0
        sleep 1
    done
    fail "$1: the snapshot isn't the test pattern (detail $got), see $1.jpg"
}
# measure WHAT FILES... (see below); prints its numbers, exits 1 when the check fails
measure() {
    python3 - "$@" <<'PY'
import subprocess, sys
what, *files = sys.argv[1:]

def grey(path):
    w, h = map(int, subprocess.check_output(['ffprobe', '-v', 'error', '-select_streams', 'v', '-show_entries',
        'stream=width,height', '-of', 'csv=p=0', path]).decode().split(',')[:2])
    px = subprocess.check_output(['ffmpeg', '-v', 'error', '-i', path, '-f', 'rawvideo', '-pix_fmt', 'gray', '-'])
    return w, h, px

def box(w, h, r, shrink=0.02):
    # A rectangle in fractions, a little inside
    x0, y0, x1, y1 = r
    return (int(w * (x0 + shrink)), int(h * (y0 + shrink)), int(w * (x1 - shrink)), int(h * (y1 - shrink)))

def detail(img, r):
    # How much neighbours differ: high on the checkerboard, low in flat blocks
    w, h, px = img
    x0, y0, x1, y1 = box(w, h, r)
    total = n = 0
    # Every pixel: stepping over some lets small squares' edges fall between the samples
    for y in range(y0, y1 - 1):
        row, below = y * w, (y + 1) * w
        for x in range(x0, x1 - 1):
            p = px[row + x]
            total += abs(p - px[row + x + 1]) + abs(p - px[below + x])
            n += 1
    return total / max(1, n)

def mean(img, r):
    w, h, px = img
    x0, y0, x1, y1 = box(w, h, r)
    vals = [px[y * w + x] for y in range(y0, y1, 2) for x in range(x0, x1, 2)]
    return sum(vals) / max(1, len(vals))

def change(a, b, r):
    w, h, pa = a
    _, _, pb = b
    x0, y0, x1, y1 = box(w, h, r, 0)
    total = n = 0
    for y in range(y0, y1, 2):
        for x in range(x0, x1, 2):
            total += abs(pa[y * w + x] - pb[y * w + x]); n += 1
    return total / max(1, n)

if what == 'pattern':
    # The checkerboard, at any size: across the middle about half dark, nearly all near black or
    # white, and some detail. Miroir's own screen is mostly light, so it fails
    img = grey(files[0])
    w, h, px = img
    x0, y0, x1, y1 = box(w, h, (.12, .5, .88, .88))
    dark = ends = n = 0
    for y in range(y0, y1, 2):
        for x in range(x0, x1, 2):
            p = px[y * w + x]
            dark += p < 128
            ends += p < 60 or p > 195
            n += 1
    d = detail(img, (.12, .5, .88, .88))
    print(f"{d:.1f}, {100 * dark / n:.0f} % dark, {100 * ends / n:.0f} % near black or white")
    sys.exit(0 if d >= 3 and .3 <= dark / n <= .7 and ends / n >= .7 else 1)

if what == 'hello':
    # Before, with Hello, without again: its words at the top left (3 % in, 5 % of the short side high)
    before, on, after = (grey(f) for f in files)
    w, h, _ = before
    s = min(w, h)
    corner = (0, 0, min(1, .22 * s / w), min(1, .14 * s / h))
    rest = (.1, .3, .9, .85)
    c, r, back = change(before, on, corner), change(before, on, rest), change(before, after, corner)
    print(f"{c:.1f} {r:.1f} {back:.1f}")
    sys.exit(0 if c >= 6 and c >= 4 * r and back * 3 <= c else 1)

if what == 'area':
    # The pixelated area where the math puts it: its detail gone, the same area elsewhere (where it
    # would be if the math were wrong) still detailed, as is the whole middle in the plain picture
    plain, img = grey(files[0]), grey(files[1])
    want = tuple(map(float, files[2].split(',')))
    other = tuple(map(float, files[3].split(',')))
    base = detail(plain, (.12, .12, .88, .88))
    inside, elsewhere = detail(img, want), detail(img, other)
    # And the area keeps the picture's colours: blocks of white and black, not all black
    light, plain_light = mean(img, want), mean(plain, want)
    print(f"{inside:.1f} {elsewhere:.1f} {base:.1f} {light:.0f} {plain_light:.0f}")
    sys.exit(0 if base >= 3 and inside <= .35 * elsewhere and elsewhere >= .6 * base and light >= .3 * plain_light else 1)
PY
}

# Hello: a kind in the Video composer, and its words drawn
# A viewer all along: with nobody watching, the capture rests and a snapshot can be an old picture
curl -s -N "$BASE/stream" -o /dev/null &
WATCHER=$!
set_mod --es video_mods "'[]'"
snap_checks hello-off
set_mod --es video_mods "'[{\"kind\":\"hello\"}]'"
case $(pref video_mods) in *hello*) ;; *) fail "the Video composer left the hello step out: $(pref video_mods)";; esac
snap_checks hello-on
set_mod --es video_mods "'[]'"
snap_checks hello-gone
got=$(measure hello "$TMP/hello-off.jpg" "$TMP/hello-on.jpg" "$TMP/hello-gone.jpg") \
    || fail "Hello's words aren't at the top left (changed by: there, elsewhere, once off: $got)"
read -r corner rest back <<<"$got"
pass "Hello: a Video composer kind, its words at the top left (changed by $corner there, $rest elsewhere)" plugins hello

# Pixelate: an area of 15-45 % across, 20-45 % down, in blocks of 10 % of the short side
A=15,20,55,55,10
area() {
    local name=$1 chain=$2 want=$3 other=$4 got d1 d2 d3 l1 l2
    set_mod --es video_mods "'$chain'"
    snap_checks "pixelate-$name"
    got=$(measure area "$TMP/plain.jpg" "$TMP/pixelate-$name.jpg" "$want" "$other") \
        || fail "Pixelate $name: the area isn't pixelated where the math says (detail there, where it isn't, plain: $got; then its lightness, plain)"
    read -r d1 d2 d3 l1 l2 <<<"$got"
    pass "Pixelate $name: the area lands at $want (detail $d1 there, $d2 where it isn't, lightness $l1 of $l2)" plugins pixelate
}
set_mod --es video_mods "'[]'"
snap_checks plain
px='{"kind":"pixelate","set":"'$A'"}'
# Fractions: x0,y0,x1,y1. Mirrored across: 1-x; down: 1-y; turned 90 clockwise: (x,y) to (1-y,x)
AT=.15,.20,.45,.45; MIRROR_H=.55,.20,.85,.45; MIRROR_V=.15,.55,.45,.80; TURNED=.55,.15,.80,.45
area alone "[$px]" $AT $MIRROR_H
area "after a flip across" "[{\"kind\":\"flip\",\"set\":\"horizontal\"},$px]" $AT $MIRROR_H
area "before a flip across" "[$px,{\"kind\":\"flip\",\"set\":\"horizontal\"}]" $MIRROR_H $AT
area "after a flip down" "[{\"kind\":\"flip\",\"set\":\"vertical\"},$px]" $AT $MIRROR_V
area "before a flip down" "[$px,{\"kind\":\"flip\",\"set\":\"vertical\"}]" $MIRROR_V $AT
area "after a quarter turn" "[{\"kind\":\"turn\",\"set\":\"90\"},$px]" $AT $TURNED
area "before a quarter turn" "[$px,{\"kind\":\"turn\",\"set\":\"90\"}]" $TURNED $AT
set_mod --es video_mods "'[]'"
kill "$WATCHER" 2>/dev/null || true
WATCHER=

# ---- Voice changer: an octave up doubles the test tone's 440 Hz ------------------------------
# The tone's pitch in Hz, from /audio while the debug TestTone plays
pitch() {
    local hdr rate ch bits
    hdr=$(curl -s -m 2 -D - -o /dev/null "$BASE/audio" | tr -d '\r') || true
    rate=$(printf '%s\n' "$hdr" | sed -n 's/^X-Audio-SampleRate: //Ip')
    ch=$(printf '%s\n' "$hdr" | sed -n 's/^X-Audio-Channels: //Ip')
    bits=$(printf '%s\n' "$hdr" | sed -n 's/^X-Audio-Bits: //Ip')
    [ -n "$rate" ] || fail "/audio sent no format headers"
    rm -f "$TMP/pitch.raw"
    timeout 9 curl -s -N "$BASE/audio" -o "$TMP/pitch.raw" &
    local cpid=$!
    sleep 1
    adb shell am broadcast -n "$PKG/com.miroir.TestTone" --ei seconds 5 >/dev/null
    wait $cpid || true
    keep "$TMP/pitch.raw" "sound-$1.raw"
    # A step too slow for the sound sends only part of it: no pitch to trust in that
    local secs
    secs=$(python3 -c 'import os, sys; print(f"{os.path.getsize(sys.argv[1]) / (int(sys.argv[2]) * int(sys.argv[3]) * int(sys.argv[4]) / 8):.1f}")' \
        "$TMP/pitch.raw" "$rate" "$ch" "$bits")
    if python3 -c 'import sys; sys.exit(0 if float(sys.argv[1]) < 6 else 1)' "$secs"; then
        echo "$1: /audio sent $secs s of sound in 9 s" > "$TMP/slow"
        return 1
    fi
    python3 - "$TMP/pitch.raw" "$rate" "$ch" "$bits" <<'PY'
import array, math, sys
path, rate, ch, bits = sys.argv[1], int(sys.argv[2]), int(sys.argv[3]), int(sys.argv[4])
data = open(path, 'rb').read()
if bits == 16: a = array.array('h', data[:len(data) // 2 * 2])
elif bits == 32: a = array.array('f', data[:len(data) // 4 * 4])
else: a = array.array('h', [(x - 128) * 256 for x in data])
mono = [sum(a[i:i + ch]) / ch for i in range(0, len(a) - ch + 1, ch)]
# A quarter of the rate: plenty for a tone under 2 kHz, and four times quicker to scan
step = 4 if rate >= 32000 else 1
s = [sum(mono[i:i + step]) / step for i in range(0, len(mono) - step + 1, step)]
r = rate / step
win = int(r * .2)
def power(x, f):
    w = 2 * math.pi * f / r; c = 2 * math.cos(w); p = q = 0.0
    for v in x: p, q = v + c * p - q, p
    return p * p + q * q - c * p * q
# The loudest fifths of a second, each one's strongest frequency between 100 Hz and 2 kHz
blocks = sorted(range(0, len(s) - win, win // 2), key=lambda i: -max(abs(v) for v in s[i:i + win]))[:4]
found = []
for i in blocks:
    x = s[i:i + win]
    if max(abs(v) for v in x) < (3000 if bits != 32 else .1): continue
    best = max(range(100, 2000, 4), key=lambda f: power(x, f))
    best = max((best + d / 4 for d in range(-16, 17)), key=lambda f: power(x, f))
    found.append(best)
if not found: sys.exit(1)
found.sort()
print(f"{found[len(found) // 2]:.1f}")
PY
}
if [ "$sdk" -ge 29 ]; then
    rm -f "$TMP/slow"
    set_mod --es audio_mods "'[]'"
    base=$(pitch plain) || base=$(pitch plain) || fail "$(cat "$TMP/slow" 2>/dev/null || echo "no test tone on /audio to measure")"
    set_mod --es audio_mods "'[{\"kind\":\"voice\",\"set\":\"12\"}]'"
    case $(pref audio_mods) in *voice*) ;; *) fail "the Sound composer left the voice step out: $(pref audio_mods)";; esac
    up=
    for _ in 1 2 3; do
        up=$(pitch octave-up) || { [ -f "$TMP/slow" ] && fail "voice changer: $(cat "$TMP/slow")"; continue; }
        python3 -c 'import sys; b, u = map(float, sys.argv[1:]); sys.exit(0 if abs(u / b - 2) <= .06 else 1)' "$base" "$up" && break
    done
    set_mod --es audio_mods "'[]'"
    python3 -c 'import sys; b, u = map(float, sys.argv[1:]); sys.exit(0 if abs(u / b - 2) <= .06 else 1)' "$base" "${up:-0}" \
        || fail "the voice changer at +12 took the tone from $base Hz to ${up:-nothing} Hz, not twice"
    pass "Voice changer: an octave up takes the tone from $base to $up Hz" plugins voice sound
else
    pass "Voice changer: not measured, API $sdk can't record what plays" plugins voice
fi

# ---- What the phone can encode in H.265 -------------------------------------------------------
hevc_encoder() {
    [ -z "${HEVC_ENCODER:-}" ] || { echo "$HEVC_ENCODER"; return; }
    adb shell 'cat /apex/com.android.media.swcodec/etc/media_codecs*.xml /system/etc/media_codecs*.xml /vendor/etc/media_codecs*.xml /odm/etc/media_codecs*.xml 2>/dev/null; true' \
        | python3 -c '
import re, sys
xml = re.sub(r"<!--.*?-->", "", sys.stdin.read(), flags=re.S)
# By name: a later file updates an encoder (update="true") without repeating its size limit
hevc, sizes = set(), {}
for block in re.findall(r"<Encoders>(.*?)</Encoders>", xml, re.S):
    for name, attrs, body in re.findall(r"<MediaCodec\s+name=\"([^\"]+)\"([^>]*?)(?:/>|>(.*?)</MediaCodec>)", block, re.S):
        types = re.findall(r"type=\"([^\"]+)\"", attrs) + re.findall(r"<Type\s+name=\"([^\"]+)\"", body or "")
        if "video/hevc" in types: hevc.add(name)
        m = re.search(r"<Limit\s+name=\"size\"[^>]*max=\"(\d+)x(\d+)\"", body or "")
        if m: sizes[name] = (int(m.group(1)), int(m.group(2)))
kinds = set()
for name in hevc:
    # As the app counts them: one that takes 1280x720 either way round (Android own software one stops at 512x512)
    w, h = sizes.get(name, (4096, 4096))
    if not ((w >= 1280 and h >= 720) or (w >= 720 and h >= 1280)): continue
    kinds.add("software" if re.match(r"(c2\.android|OMX\.google)\.", name) else "hardware")
print("hardware" if "hardware" in kinds else "software" if kinds else "none")'
}
encoder=$(hevc_encoder)
echo "     H.265 encoder: $encoder"
# The H.265 button's visibility in the app's views: V, I or G
# The id's place on screen from uiautomator ("x y" of its middle), or nothing
place() {
    adb shell "rm -f /sdcard/ui.xml; uiautomator dump /sdcard/ui.xml" >/dev/null 2>&1 || true
    adb shell "cat /sdcard/ui.xml 2>/dev/null" | grep -o "resource-id=\"$PKG:id/$1\"[^>]*bounds=\"[^\"]*\"" \
        | grep -o '\[[0-9,]*\]\[[0-9,]*\]' | head -1 | tr -c '0-9' ' ' | awk 'NF==4 {print int(($1+$3)/2), int(($2+$4)/2)}'
}
# H.265's button on the Picture page, opened by its own ids (the H.264 button proves the page is
# open, so "not found" can't pass for "hidden")
h265_button() {
    local at w h
    # Swipes in proportion: the CI emulator's screen is 320x640
    read -r w h <<<"$(adb shell wm size | tail -1 | grep -o '[0-9]*x[0-9]*' | tr x ' ')"
    adb shell am start -W -n "$PKG/$ACT" >/dev/null
    sleep 1
    at=$(place btn_settings)
    [ -z "$at" ] || { adb shell input tap $at; sleep 1.5; }
    for _ in 1 2 3 4 5 6; do
        at=$(place header_picture)
        [ -n "$at" ] && break
        adb shell input swipe $((w / 2)) $((h * 4 / 5)) $((w / 2)) $((h / 3)) 300
        sleep 0.5
    done
    [ -n "$at" ] || fail "the Picture row isn't on the settings page"
    adb shell input tap $at
    sleep 1.5
    # uiautomator lists only what shows (dumpsys activity top leaves the app's views out on some
    # phones with two screens): scrolled to the formats, H.264 there proves the page is open
    for _ in 1 2 3 4 5 6; do
        [ -n "$(place btn_codec_h264)" ] && break
        adb shell input swipe $((w / 2)) $((h * 4 / 5)) $((w / 2)) $((h * 2 / 5)) 300
        sleep 0.5
    done
    [ -n "$(place btn_codec_h264)" ] || fail "the Picture page didn't open: its H.264 button isn't showing"
    if [ -n "$(place btn_codec_h265)" ]; then echo V; else echo G; fi
}

# ---- SRT: pushed to FFmpeg listening on this computer -----------------------------------------
SRT_PORT=${SRT_PORT:-19000}
if [ -z "${SRT_HOST:-}" ]; then
    if [ -n "$emulator" ]; then SRT_HOST=10.0.2.2
    else
        phone=$(adb shell ip route get 1.1.1.1 2>/dev/null | tr -d '\r' | grep -o 'src [0-9.]*' | cut -d' ' -f2) || true
        [ -n "$phone" ] || fail "the phone has no network address for SRT; set SRT_HOST"
        SRT_HOST=$(ip route get "$phone" | grep -o 'src [0-9.]*' | cut -d' ' -f2)
    fi
fi
# What FFmpeg got, as "codec,frames", in SRT_GOT
srt_push() {
    local codec=$1
    rm -f "$TMP/srt-$codec.ts"
    timeout 90 ffmpeg -nostdin -v error -i "srt://0.0.0.0:$SRT_PORT?mode=listener" -c copy -t 8 -f mpegts -y "$TMP/srt-$codec.ts" \
        > "$TMP/srt-$codec.txt" 2>&1 &
    SRT_SERVER=$!
    sleep 1
    adb shell am force-stop "$PKG"
    adb shell "run-as $PKG sh -c 'cat > shared_prefs/miroir_settings.xml'" <<PREFS
<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map>
    <string name="video_codec">$codec</string>
    <boolean name="push_srt" value="true" />
    <string name="push_srt_url">srt://$SRT_HOST:$SRT_PORT</string>
</map>
PREFS
    start_stream
    adb shell am start -W -n "$PKG/com.miroir.TestPattern" >/dev/null
    for _ in $(seq 1 60); do
        kill -0 "$SRT_SERVER" 2>/dev/null || break
        sleep 1
    done
    kill "$SRT_SERVER" 2>/dev/null || true
    SRT_SERVER=
    adb shell input keyevent KEYCODE_BACK
    # The push would go on into the next listener, which then fails to open on the old connection
    adb shell am force-stop "$PKG"
    sleep 1
    keep "$TMP/srt-$codec.txt" "srt-$codec.txt"
    [ -s "$TMP/srt-$codec.ts" ] || fail "FFmpeg got no SRT stream at $SRT_HOST:$SRT_PORT (UDP): $(head -c 300 "$TMP/srt-$codec.txt")"
    keep "$TMP/srt-$codec.ts" "srt-$codec.ts"
    SRT_GOT=$(ffprobe -v error -select_streams v -count_frames -show_entries stream=codec_name,nb_read_frames -of csv=p=0 "$TMP/srt-$codec.ts" 2>/dev/null | head -1)
}
srt_push h264
got=$SRT_GOT
[[ "$got" == h264,* ]] && [ "${got#h264,}" -ge 10 ] || fail "the SRT push doesn't play as H.264 (${got:-nothing})"
pass "SRT: FFmpeg plays the push as H.264 (${got#h264,} frames)" plugins srt h264
if [ "$encoder" = hardware ]; then
    srt_push h265
    got=$SRT_GOT
    [[ "$got" == hevc,* ]] && [ "${got#hevc,}" -ge 10 ] || fail "the SRT push in H.265 doesn't play as hevc (${got:-nothing})"
    pass "SRT: and as H.265 (${got#hevc,} frames)" plugins srt hevc
else
    pass "SRT: H.265 not pushed, the phone has no hardware H.265 encoder" plugins srt
fi
# Back to the plain settings for H.265
adb shell am force-stop "$PKG"
adb shell run-as "$PKG" rm -f shared_prefs/miroir_settings.xml
start_stream

# ---- H.265 ------------------------------------------------------------------------------------
if [ "$encoder" != none ]; then
    [ "$(h265_button)" = V ] || fail "the phone has an H.265 encoder ($encoder), but Picture doesn't offer it"
    set_mod --es codec h265
    wait_event '"hevc":true' || fail "codec=h265 didn't start an H.265 session: $(grep -o '"type":"session"[^}]*' "$TMP/wait.txt" | tail -1)"
    adb shell am start -W -n "$PKG/com.miroir.TestPattern" >/dev/null
    sleep 2
    curl -s -N -m 6 "$BASE/live.mp4" -o "$TMP/live-hevc.mp4" || true
    keep "$TMP/live-hevc.mp4" live-hevc.mp4
    got=$(ffprobe -v error -select_streams v -count_frames -show_entries stream=codec_name,nb_read_frames -of csv=p=0 "$TMP/live-hevc.mp4" 2>/dev/null | head -1)
    [[ "$got" == hevc,* ]] && [ "${got#hevc,}" -ge 5 ] || fail "/live.mp4 in H.265 doesn't decode as hevc (${got:-nothing})"
    pass "H.265: /live.mp4 decodes as hevc (${got#hevc,} frames)" plugins hevc mp4
    adb shell am broadcast -n "$PKG/com.miroir.TestSettings" --ei EXTRA_PORT $PORT --es EXTRA_PIN 123456 --es EXTRA_VIDEO_CODEC h265 --ez EXTRA_RTSP true >/dev/null
    sleep 2
    timeout 40 ffmpeg -hide_banner -nostats -rtsp_transport tcp -i "rtsp://127.0.0.1:$LOCAL/live" -t 5 -an -f null - > "$TMP/rtsp-hevc.txt" 2>&1 || true
    keep "$TMP/rtsp-hevc.txt" rtsp-hevc.txt
    frames=$(grep -o 'frame= *[0-9]*' "$TMP/rtsp-hevc.txt" | tail -1 | grep -o '[0-9]*$' || true)
    grep -q 'Video: hevc' "$TMP/rtsp-hevc.txt" && [ "${frames:-0}" -ge 5 ] \
        || fail "RTSP in H.265 doesn't decode as hevc ($(grep -o 'Video: [a-z0-9]*' "$TMP/rtsp-hevc.txt" | head -1), ${frames:-0} frames)"
    pass "H.265: RTSP decodes as hevc ($frames frames)" plugins hevc rtsp
    snap hevc-snapshot
    pass "H.265: /snapshot.jpg still gives a picture" plugins hevc jpeg
    adb shell input keyevent KEYCODE_BACK
    adb shell am broadcast -n "$PKG/com.miroir.TestSettings" --ei EXTRA_PORT $PORT --es EXTRA_PIN 123456 --es EXTRA_VIDEO_CODEC mjpeg --ez EXTRA_RTSP false >/dev/null
    set_mod --es codec mjpeg
else
    [ "$(h265_button)" = G ] || fail "the phone has no H.265 encoder for a screen, but Picture shows H.265"
    set_mod --es codec h265
    case $(pref video_codec) in *h265*) fail "codec=h265 was taken on a phone without an H.265 encoder";; esac
    wait_event '"hevc":true' && fail "an H.265 session started on a phone without an H.265 encoder"
    adb logcat -d -s ErrorReporter | grep -q 'H.265 not offered: ' || fail "the app didn't say why H.265 isn't offered"
    pass "H.265: hidden in Picture and refused over adb, and why said: $(adb logcat -d -s ErrorReporter | grep -o 'H.265 not offered: .*' | tail -1)" plugins hevc
fi

# ---- Uninstalled: gone after the next start --------------------------------------------------
plugin --es uninstall all
restart
set_mod --es video_mods "'[{\"kind\":\"hello\"}]'"
case $(pref video_mods) in *hello*) fail "Hello's kind is still in the Video composer after uninstalling";; esac
plugin --ez allow false
pass "uninstalled, the plugins are gone after a restart" plugins
