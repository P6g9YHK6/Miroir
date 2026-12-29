#!/usr/bin/env bash
# Every combination, on a device already streaming with no PIN (the device test's end state, or
# START_STREAM): video chains of one to three steps in every order, in MJPEG and H.264; audio
# chains of every pair; each codec with each way out, with auto quality off and on.
# It checks each one plays, at the size its crops leave, gray when gray comes last, the sound's
# beeps where they should be, and that the app never restarts. It reports every failure, then
# exits 1 if there was one.
#
#   ANDROID_SERIAL=... BASE=http://127.0.0.1:18081 scripts/combo-test.sh [quick]
set -uo pipefail

PKG=com.miroir.debug
ACT=com.miroir.MainActivity
BASE=${BASE:-http://127.0.0.1:18080}
LOCAL=${BASE##*:}
TMP=$(mktemp -d)
QUICK=${1:-}
N=0
FAILS=0
trap 'rm -rf "$TMP"' EXIT

ok() { N=$((N + 1)); echo "ok   $*"; }
bad() { N=$((N + 1)); FAILS=$((FAILS + 1)); echo "FAIL $*"; }
set_app() { adb shell am start -W -n "$PKG/$ACT" -a com.miroir.SET "$@" >/dev/null; }
pid() { adb shell pidof "$PKG" | tr -d '\r'; }
PID=$(pid)
[ -n "$PID" ] || { echo "Miroir isn't running"; exit 1; }
alive() {
    local now
    now=$(pid)
    [ "$now" = "$PID" ] && return 0
    bad "the app restarted ($PID, now ${now:-gone}) after: $*"
    adb logcat -d -s AndroidRuntime:E | tail -20
    PID=$now
    return 1
}

# Smoothness with the debug test pattern moving on screen (scripts/smooth.py); limits as the device test's
if adb shell getprop ro.product.model | grep -q sdk_gphone; then
    SMOOTH_FPS=${SMOOTH_FPS:-5}; SMOOTH_GAP=${SMOOTH_GAP:-700}
else
    SMOOTH_FPS=${SMOOTH_FPS:-15}; SMOOTH_GAP=${SMOOTH_GAP:-250}
fi
smooth() {
    local tag=$1 url=$2 out
    adb shell am start -W -n "$PKG/com.miroir.TestPattern" >/dev/null
    sleep 2
    if out=$(python3 "$(dirname "$0")/smooth.py" "$url" 5 --min-fps "$SMOOTH_FPS" --max-gap "$SMOOTH_GAP"); then ok "$tag smooth: $out"
    else bad "$tag not smooth: $out"; fi
    adb shell input keyevent KEYCODE_BACK
    sleep 1
}

# One frame as the server makes it: JPEG in MJPEG, decoded from H.264 otherwise
snap() { rm -f "$TMP/snap.jpg"; curl -s -m 6 "$BASE/snapshot.jpg" -o "$TMP/snap.jpg"; }
dims() { ffprobe -v error -show_entries stream=width,height -of csv=p=0 "$1" 2>/dev/null | head -1; }
# How colourful its most colourful 2% is (0 for gray)
colour() {
    ffmpeg -v error -i "$1" -vf "scale=48:80,format=rgb24" -f rawvideo - 2>/dev/null | python3 -c '
import sys
d = sys.stdin.buffer.read()
c = sorted(max(d[i:i + 3]) - min(d[i:i + 3]) for i in range(0, len(d) - 2, 3))
print(c[-max(1, len(c) // 50)] if c else -1)'
}

declare -A KIND=(
    [gray]='{"kind":"gray"}'
    [flipH]='{"kind":"flip","set":"horizontal"}'
    [flipV]='{"kind":"flip","set":"vertical"}'
    [stamp]='{"kind":"stamp","set":"bl"}'
    [text]='{"kind":"text","set":"tr medium COMBO"}'
    [bubble]='{"kind":"bubble","set":"br medium main"}'
    [crop]='{"kind":"crop","set":"0,0,20,0"}'
)
NAMES=(gray flipH flipV stamp text bubble crop)

video_chain() {
    local codec=$1 base_w=$2 base_h=$3 base_c=$4
    shift 4
    local names=("$@") json="" n crops=0 last_gray=-1 last_bubble=-1 i=0 want_w d w h c
    for n in "${names[@]}"; do
        json+="${json:+,}${KIND[$n]}"
        [ "$n" = crop ] && crops=$((crops + 1))
        [ "$n" = gray ] && last_gray=$i
        [ "$n" = bubble ] && last_bubble=$i
        i=$((i + 1))
    done
    want_w=$(python3 -c "print(round($base_w * 0.8 ** $crops))")
    set_app --es video_mods "'[$json]'"
    # An H.264 snapshot is the last keyframe, up to 1.5 s old: wait for one after the change
    [ "$codec" = h264 ] && sleep 2
    # The size changes with a rebuild: give it time, then take the frame
    for _ in 1 2 3 4 5 6 7 8; do
        sleep 1
        snap
        d=$(dims "$TMP/snap.jpg")
        w=${d%,*}
        h=${d#*,}
        [ -n "$d" ] && [ $((w - want_w)) -le 16 ] && [ $((want_w - w)) -le 16 ] && break
    done
    alive "$codec ${names[*]}" || return
    if [ -z "$d" ]; then bad "$codec [${names[*]}]: no frame"; return; fi
    if [ $((w - want_w)) -gt 16 ] || [ $((want_w - w)) -gt 16 ] || [ $((h - base_h)) -gt 16 ] || [ $((base_h - h)) -gt 16 ]; then
        bad "$codec [${names[*]}]: ${w}x${h}, expected about ${want_w}x${base_h}"
        return
    fi
    c=$(colour "$TMP/snap.jpg")
    if [ "$last_gray" -ge 0 ] && [ "$last_gray" -gt "$last_bubble" ] && [ "${c:-99}" -gt 10 ]; then
        bad "$codec [${names[*]}]: gray comes last but colour is $c"
        cp "$TMP/snap.jpg" "${OUT:-$TMP}/fail-$codec-${names[*]// /-}.jpg" 2>/dev/null
        return
    fi
    if [ "$last_gray" -lt 0 ] && [ "$base_c" -ge 20 ] && [ "${c:-0}" -lt $((base_c / 3)) ]; then
        bad "$codec [${names[*]}]: no gray but colour fell from $base_c to $c"
        return
    fi
    ok "$codec [${names[*]}] ${w}x${h} colour $c"
}

video_all() {
    local codec=$1 depth=$2 d bw bh bc a b c
    set_app --es codec "$codec" --es video_mods "'[]'"
    sleep 4
    snap
    d=$(dims "$TMP/snap.jpg")
    bw=${d%,*}
    bh=${d#*,}
    bc=$(colour "$TMP/snap.jpg")
    [ -n "$d" ] || { bad "$codec: no frame with an empty chain"; return; }
    echo "     $codec, empty chain: ${bw}x${bh}, colour $bc"
    for a in "${NAMES[@]}"; do
        video_chain "$codec" "$bw" "$bh" "$bc" "$a"
        smooth "$codec [$a]" "$BASE/$([ "$codec" = h264 ] && echo live.mp4 || echo stream)"
    done
    for a in "${NAMES[@]}"; do for b in "${NAMES[@]}"; do video_chain "$codec" "$bw" "$bh" "$bc" "$a" "$b"; done; done
    [ "$depth" -ge 3 ] || return
    for a in "${NAMES[@]}"; do for b in "${NAMES[@]}"; do for c in "${NAMES[@]}"; do
        [ "$a" != "$b" ] && [ "$b" != "$c" ] && [ "$a" != "$c" ] || continue
        video_chain "$codec" "$bw" "$bh" "$bc" "$a" "$b" "$c"
    done; done; done
    set_app --es video_mods "'[]'"
}

# ---- Sound ----
declare -A SOUND=(
    [volume50]='{"kind":"volume","set":"50"}'
    [volume0]='{"kind":"volume","set":"0"}'
    [eq]='{"kind":"eq","set":"voice"}'
    [leveler]='{"kind":"leveler","set":"medium"}'
    [gate]='{"kind":"gate","set":"-50"}'
    [delay]='{"kind":"delay","set":"200"}'
    [balance]='{"kind":"balance","set":"-50"}'
    [mono]='{"kind":"mono"}'
)
SNAMES=(volume50 eq leveler gate delay balance mono volume0)

# The beeps' level in hundredths of full scale (median of the loudest tenths), and how many quiet tenths
tone() {
    local rate=$1 ch=$2 bits=$3
    rm -f "$TMP/tone.raw"
    timeout 9 curl -s -N "$BASE/audio" -o "$TMP/tone.raw" &
    local cpid=$!
    sleep 1
    adb shell am broadcast -n "$PKG/com.miroir.TestTone" --ei seconds 5 >/dev/null
    wait $cpid || true
    python3 - "$TMP/tone.raw" "$rate" "$ch" "$bits" <<'PY'
import array, sys
path, rate, ch, bits = sys.argv[1], int(sys.argv[2]), int(sys.argv[3]), int(sys.argv[4])
d = open(path, 'rb').read()
if bits == 16: a = array.array('h', d[:len(d) // 2 * 2]); full = 32768
elif bits == 32: a = array.array('f', d[:len(d) // 4 * 4]); full = 1.0
else: a = array.array('h', [(x - 128) * 256 for x in d]); full = 32768
win = rate * ch // 10
p = sorted(max((abs(x) for x in a[i:i + win]), default=0) / full for i in range(0, len(a) - win + 1, win))
loud = p[len(p) * 3 // 4:] or [0]
print(round(100 * loud[len(loud) // 2]), sum(x < 0.01 for x in p))
PY
}

sound_chain() {
    local rate=$1 ch=$2 bits=$3 plain=$4
    shift 4
    local names=("$@") json="" n silent=0 level quiet try
    for n in "${names[@]}"; do json+="${json:+,}${SOUND[$n]}"; done
    for n in "${names[@]}"; do [ "$n" = volume0 ] && silent=1; done
    set_app --es audio_mods "'[$json]'"
    sleep 2
    for try in 1 2 3; do
        read -r level quiet <<<"$(tone "$rate" "$ch" "$bits")"
        if [ "$silent" = 1 ]; then [ "${level:-99}" -le 1 ] && break; else [ "${level:-0}" -ge 5 ] && break; fi
    done
    alive "sound ${names[*]}" || return
    if [ "$silent" = 1 ]; then
        [ "${level:-99}" -le 1 ] && ok "sound [${names[*]}] silent ($level)" || bad "sound [${names[*]}]: a volume at 0 but level ${level:-none}"
    elif [ "${level:-0}" -lt 5 ]; then
        bad "sound [${names[*]}]: beeps gone (level ${level:-none}, plain $plain)"
    elif [ "${level}" -gt 100 ]; then
        bad "sound [${names[*]}]: over full scale ($level)"
    else
        ok "sound [${names[*]}] level $level (plain $plain), $quiet quiet tenths"
    fi
}

sound_all() {
    local hdr rate ch bits plain q a b all=""
    set_app --ez audio true --es audio_codec pcm --es audio_mods "'[]'"
    sleep 3
    hdr=$(curl -s -m 2 -D - -o /dev/null "$BASE/audio" | tr -d '\r') || true
    rate=$(printf '%s\n' "$hdr" | sed -n 's/^X-Audio-SampleRate: //Ip')
    ch=$(printf '%s\n' "$hdr" | sed -n 's/^X-Audio-Channels: //Ip')
    bits=$(printf '%s\n' "$hdr" | sed -n 's/^X-Audio-Bits: //Ip')
    [ -n "$rate" ] || { bad "sound: /audio answers no format"; return; }
    read -r plain q <<<"$(tone "$rate" "$ch" "${bits:-16}")"
    echo "     sound ${rate} Hz, $ch channels, ${bits:-16} bit: plain level $plain"
    [ "${plain:-0}" -ge 10 ] || { bad "sound: the test tone doesn't come through (level ${plain:-none})"; return; }
    for a in "${SNAMES[@]}"; do sound_chain "$rate" "$ch" "${bits:-16}" "$plain" "$a"; done
    if [ -z "$QUICK" ]; then
        for a in "${SNAMES[@]}"; do for b in "${SNAMES[@]}"; do
            [ "$a" != "$b" ] || continue
            sound_chain "$rate" "$ch" "${bits:-16}" "$plain" "$a" "$b"
        done; done
    fi
    for a in "${SNAMES[@]}"; do [ "$a" = volume0 ] || all+=" $a"; done
    # shellcheck disable=SC2086
    sound_chain "$rate" "$ch" "${bits:-16}" "$plain" $all
    set_app --es audio_mods "'[]'"
}

# ---- Each codec with each way out, auto quality off and on ----
plays() {
    # $1 name, $2 url, $3 what ffprobe must find (h264, mjpeg, aac, opus, pcm)
    local out
    out=$(timeout 20 ffprobe -v error -rw_timeout 8000000 -read_intervals "%+3" -show_entries stream=codec_name -of csv=p=0 "$2" 2>&1 | sort -u | tr '\n' ' ')
    if printf '%s' "$out" | grep -q "$3"; then return 0; fi
    echo "     $1 at $2 gave: ${out:-nothing}"
    return 1
}

outputs() {
    local codec auto acodec tag code seg
    for auto in false true; do
        for codec in mjpeg h264; do
            for acodec in pcm opus; do
                tag="$codec/$acodec/auto=$auto"
                # RTSP takes the whole stream to H.264: on with H.264 only
                set_app --es codec "$codec" --es audio_codec "$acodec" --ez auto_quality "$auto" --ez rtsp "$([ "$codec" = h264 ] && echo true || echo false)" --ez audio true \
                    --es video_mods "'[{\"kind\":\"stamp\",\"set\":\"bl\"},{\"kind\":\"gray\"},{\"kind\":\"crop\",\"set\":\"0,0,20,0\"}]'"
                sleep 5
                alive "$tag" || continue
                snap
                [ -n "$(dims "$TMP/snap.jpg")" ] && ok "$tag: snapshot" || bad "$tag: no snapshot"
                smooth "$tag" "$BASE/$([ "$codec" = h264 ] && echo live.mp4 || echo stream)"
                [ "$codec" = h264 ] && smooth "$tag RTSP" "rtsp://127.0.0.1:$LOCAL/live"
                if [ "$codec" = mjpeg ]; then
                    plays stream "$BASE/stream" mjpeg && ok "$tag: /stream" || bad "$tag: /stream"
                    code=$(curl -s -m 3 -o /dev/null -w '%{http_code}' "$BASE/video.mp4") || true
                    [ "$code" = 503 ] && ok "$tag: /video.mp4 off in MJPEG" || bad "$tag: /video.mp4 gave $code in MJPEG"
                else
                    plays video.mp4 "$BASE/video.mp4" h264 && ok "$tag: /video.mp4" || bad "$tag: /video.mp4"
                    plays live.mp4 "$BASE/live.mp4" h264 && ok "$tag: /live.mp4" || bad "$tag: /live.mp4"
                    plays aac "$BASE/live.mp4?audio=aac" aac && ok "$tag: /live.mp4 with AAC" || bad "$tag: /live.mp4 with AAC"
                    curl -s -m 4 "$BASE/video.h264" -o "$TMP/raw.h264" || true
                    [ "$(wc -c < "$TMP/raw.h264")" -gt 1000 ] && ok "$tag: /video.h264" || bad "$tag: /video.h264 sent $(wc -c < "$TMP/raw.h264") bytes"
                    : > "$TMP/live.m3u8"
                    curl -s -m 12 "$BASE/live.m3u8" -o "$TMP/live.m3u8" || true
                    seg=$(grep -v '^#' "$TMP/live.m3u8" | grep . | head -1 || true)
                    if [ -n "$seg" ]; then
                        curl -s -m 5 "$BASE/$(grep -o 'URI="[^"]*"' "$TMP/live.m3u8" | head -1 | sed 's/URI="//; s/"$//')" -o "$TMP/i.mp4" || true
                        curl -s -m 5 "$BASE/$seg" -o "$TMP/s.m4s" || true
                        cat "$TMP/i.mp4" "$TMP/s.m4s" > "$TMP/hls.mp4"
                        plays hls "$TMP/hls.mp4" h264 && ok "$tag: HLS" || bad "$tag: HLS segment"
                    else
                        bad "$tag: HLS playlist has no segment"
                    fi
                    timeout 25 ffprobe -v error -rtsp_transport tcp -show_entries stream=codec_name -of csv=p=0 "rtsp://127.0.0.1:$LOCAL/live" > "$TMP/rtsp.txt" 2>&1
                    grep -q h264 "$TMP/rtsp.txt" && ok "$tag: RTSP ($(sort -u "$TMP/rtsp.txt" | tr '\n' ' '))" || bad "$tag: RTSP gave $(tr '\n' ' ' < "$TMP/rtsp.txt")"
                fi
                if [ "$acodec" = pcm ]; then
                    code=$(curl -s -m 3 -o "$TMP/a.bin" -w '%{http_code}' "$BASE/audio") || true
                    [ "$code" = 200 ] && [ "$(wc -c < "$TMP/a.bin")" -gt 1000 ] && ok "$tag: /audio" || bad "$tag: /audio gave $code"
                else
                    plays webm "$BASE/audio.webm" opus && ok "$tag: /audio.webm" || bad "$tag: /audio.webm"
                fi
            done
        done
    done
    set_app --es codec mjpeg --es audio_codec pcm --ez auto_quality false --ez rtsp false --es video_mods "'[]'"
}

echo "     device $(adb shell getprop ro.product.model | tr -d '\r'), Android $(adb shell getprop ro.build.version.release | tr -d '\r')"
adb shell appops set "$PKG" PROJECT_MEDIA allow
set_app --ez auto_quality false --es codec mjpeg --es audio_mods "'[]'" --es video_mods "'[]'"
video_all mjpeg "$([ -n "$QUICK" ] && echo 2 || echo 3)"
video_all h264 2
sound_all
outputs
adb logcat -d -s AndroidRuntime:E | grep -q "FATAL EXCEPTION" && bad "a crash in the log: $(adb logcat -d -s AndroidRuntime:E | grep -A3 'FATAL' | head -4 | tr '\n' ' ')"
echo "$N combinations, $FAILS failed"
[ "$FAILS" = 0 ]
