#!/usr/bin/env bash
# The apps Miroir says it works with, each playing the stream from Miroir on the emulator: VLC,
# go2rtc, Frigate. Every app is tried even when one fails; the results also go to apps.json
# (app, ok, detail) for the site's map.
#   scripts/apps-test.sh [apk]          (APPS="vlc go2rtc" to run some only)
# Needs adb with the emulator, ffmpeg, and for each app what its function says.
set -uo pipefail

APK=${1:-app/build/outputs/apk/full/debug/app-full-debug.apk}
PKG=com.miroir.debug
ACT=com.miroir.MainActivity
LOCAL=${APPS_PORT:-18095}
BASE=http://127.0.0.1:$LOCAL
RTSP=rtsp://127.0.0.1:$LOCAL/live
TMP=$(mktemp -d)
OUT=${SMOKE_OUT:-apps-out}
APPS=${APPS:-vlc go2rtc frigate}
mkdir -p "$OUT"
RESULTS="$OUT/apps.json"
echo '[' > "$RESULTS"
FIRST=1
FAILED=0

cleanup() {
    docker rm -f miroir-frigate >/dev/null 2>&1 || true
    [ -z "${GO2RTC:-}" ] || kill "$GO2RTC" 2>/dev/null || true
    adb shell am start -n "$PKG/$ACT" -a com.miroir.STOP_STREAM >/dev/null 2>&1 || true
    adb forward --remove tcp:$LOCAL >/dev/null 2>&1 || true
    rm -rf "$TMP"
}
trap cleanup EXIT

result() {
    local app=$1 ok=$2 detail=$3
    [ "$ok" = true ] && echo "ok   $app: $detail" || { echo "FAIL $app: $detail"; FAILED=1; }
    [ $FIRST = 1 ] || echo ',' >> "$RESULTS"
    FIRST=0
    python3 -c 'import json,sys; print(json.dumps({"app": sys.argv[1], "ok": sys.argv[2] == "true", "detail": sys.argv[3]}), end="")' \
        "$app" "$ok" "$detail" >> "$RESULTS"
}

# Video frames in a recording, by ffprobe
frames() { ffprobe -v error -count_packets -select_streams v:0 -show_entries stream=nb_read_packets -of csv=p=0 "$1" 2>/dev/null | head -1; }

# ---- Miroir streaming, with RTSP on, nobody asked for a PIN ----
adb install -r -g "$APK" >/dev/null
adb shell pm grant "$PKG" android.permission.RECORD_AUDIO
adb shell appops set "$PKG" PROJECT_MEDIA allow
adb shell am start -W -n "$PKG/$ACT" -a com.miroir.SET --ez rtsp true >/dev/null
adb shell am start -W -n "$PKG/$ACT" -a com.miroir.START_STREAM >/dev/null
adb forward tcp:$LOCAL tcp:8080 >/dev/null
for _ in $(seq 1 30); do curl -s -m 2 -o /dev/null "$BASE/ping" && break; sleep 1; done
# Something moving on the phone, so every player has new pictures to show
adb shell am start -a android.settings.SETTINGS >/dev/null
( for _ in $(seq 1 400); do adb shell input swipe 540 1600 540 900 300; adb shell input swipe 540 900 540 1600 300; done ) >/dev/null 2>&1 &
MOVING=$!
trap 'kill $MOVING 2>/dev/null; cleanup' EXIT

# ---- VLC: RTSP, MP4 and MJPEG, recorded to a file as VLC reads them ----
vlc_reads() {
    local url=$1 name=$2
    rm -f "$TMP/$name.mkv"
    timeout 30 cvlc -q -I dummy --no-video-title-show "$url" --run-time 10 --play-and-exit \
        --sout "#std{access=file,mux=mkv,dst=$TMP/$name.mkv}" vlc://quit >"$TMP/vlc-$name.log" 2>&1 || true
    frames "$TMP/$name.mkv"
}
test_vlc() {
    command -v cvlc >/dev/null || { result VLC false "VLC isn't installed"; return; }
    local r m j
    r=$(vlc_reads "$RTSP" rtsp)
    m=$(vlc_reads "$BASE/video.mp4" mp4)
    j=$(vlc_reads "$BASE/stream" mjpeg)
    if [ "${r:-0}" -ge 10 ] && [ "${m:-0}" -ge 10 ] && [ "${j:-0}" -ge 5 ]; then
        result VLC true "RTSP ${r} frames, MP4 ${m}, MJPEG ${j} in 10 s"
    else
        result VLC false "RTSP ${r:-0} frames, MP4 ${m:-0}, MJPEG ${j:-0} in 10 s"
        tail -5 "$TMP"/vlc-*.log
    fi
}

# ---- go2rtc: takes RTSP and hands it on as MP4 ----
GO2RTC_VERSION=1.9.9
test_go2rtc() {
    local bin=$TMP/go2rtc
    curl -sL -o "$bin" "https://github.com/AlexxIT/go2rtc/releases/download/v$GO2RTC_VERSION/go2rtc_linux_amd64" && chmod +x "$bin" \
        || { result go2rtc false "couldn't download go2rtc $GO2RTC_VERSION"; return; }
    printf 'api:\n  listen: "127.0.0.1:1984"\nrtsp:\n  listen: ""\nwebrtc:\n  listen: ""\nstreams:\n  miroir: %s\n' "$RTSP" > "$TMP/go2rtc.yaml"
    "$bin" -config "$TMP/go2rtc.yaml" >"$TMP/go2rtc.log" 2>&1 &
    GO2RTC=$!
    for _ in $(seq 1 20); do curl -s -m 1 -o /dev/null http://127.0.0.1:1984/api && break; sleep .5; done
    timeout 15 curl -s -m 12 "http://127.0.0.1:1984/api/stream.mp4?src=miroir" -o "$TMP/go2rtc.mp4" || true
    local n; n=$(frames "$TMP/go2rtc.mp4")
    kill "$GO2RTC" 2>/dev/null; GO2RTC=
    if [ "${n:-0}" -ge 10 ]; then result go2rtc true "$n frames of RTSP handed on as MP4 in 12 s"
    else result go2rtc false "${n:-0} frames from go2rtc's MP4"; tail -10 "$TMP/go2rtc.log"; fi
}

# ---- Frigate: watches the RTSP stream as a camera ----
FRIGATE_IMAGE=ghcr.io/blakeblackshear/frigate:0.14.1
test_frigate() {
    command -v docker >/dev/null || { result Frigate false "Docker isn't installed"; return; }
    mkdir -p "$TMP/frigate"
    cat > "$TMP/frigate/config.yml" <<EOF
mqtt:
  enabled: false
cameras:
  miroir:
    ffmpeg:
      inputs:
        - path: $RTSP
          input_args: preset-rtsp-generic
          roles: [detect]
    detect:
      enabled: false
      width: 540
      height: 1200
EOF
    docker run -d --name miroir-frigate --network host --shm-size 256m \
        -v "$TMP/frigate:/config" "$FRIGATE_IMAGE" >/dev/null 2>"$TMP/frigate.err" \
        || { result Frigate false "couldn't start $FRIGATE_IMAGE: $(tail -1 "$TMP/frigate.err")"; return; }
    local fps= got=
    for _ in $(seq 1 90); do
        fps=$(curl -s -m 2 http://127.0.0.1:5000/api/stats | python3 -c 'import json,sys
try: print(json.load(sys.stdin)["cameras"]["miroir"]["camera_fps"])
except Exception: print(0)' 2>/dev/null)
        if python3 -c "import sys; sys.exit(0 if float('${fps:-0}') > 1 else 1)"; then
            curl -s -m 5 http://127.0.0.1:5000/api/miroir/latest.jpg -o "$TMP/frigate.jpg" || true
            [ "$(head -c 2 "$TMP/frigate.jpg" | od -An -tx1 | tr -d ' ')" = ffd8 ] && got=1
            break
        fi
        sleep 2
    done
    if [ -n "$got" ]; then result Frigate true "the camera runs at $fps fps, with a picture"
    else result Frigate false "camera at ${fps:-0} fps, no picture"; docker logs --tail 20 miroir-frigate 2>&1; fi
    docker rm -f miroir-frigate >/dev/null 2>&1 || true
}

for app in $APPS; do "test_$app"; done
echo ']' >> "$RESULTS"
exit $FAILED
