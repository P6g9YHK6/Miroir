#!/usr/bin/env bash
# The apps Miroir says it works with, each playing the stream from Miroir on the emulator: VLC,
# go2rtc, Frigate, Scrypted, Home Assistant, OctoPrint, Mainsail, Fluidd, Agent DVR, Kodi. Every app is tried even when one fails; the results also go to apps.json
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
APPS=${APPS:-vlc go2rtc frigate scrypted homeassistant octoprint klipper agentdvr kodi}
mkdir -p "$OUT"
RESULTS="$OUT/apps.json"
echo '[' > "$RESULTS"
FIRST=1
FAILED=0

cleanup() {
    adb logcat -d > "$OUT/logcat.txt" 2>/dev/null || true
    docker rm -f miroir-frigate miroir-ha miroir-octoprint miroir-agent miroir-scrypted miroir-moonraker miroir-mainsail miroir-fluidd >/dev/null 2>&1 || true
    [ -z "${GO2RTC:-}" ] || kill "$GO2RTC" 2>/dev/null || true
    adb shell am start -n "$PKG/$ACT" -a com.miroir.STOP_STREAM >/dev/null 2>&1 || true
    adb forward --remove tcp:$LOCAL >/dev/null 2>&1 || true
    # Docker's files are root's
    sudo rm -rf "$TMP" 2>/dev/null || rm -rf "$TMP"
}
trap cleanup EXIT

result() {
    local app=$1 ok=$2 detail=$3
    [ "$ok" = true ] && echo "ok   $app: $detail" || { echo "FAIL $app: $detail"; FAILED=1; }
    [ $FIRST = 1 ] || echo ',' >> "$RESULTS"
    FIRST=0
    # The boxes of the site's map this app proves: its own, and the modules it reads
    local keys
    case $app in
        VLC) keys="use-vlc links rtsp rtp mp4 mjpeg" ;;
        go2rtc|Frigate) keys="use-frigate-go2rtc rtsp rtp" ;;
        "Home Assistant (MJPEG)") keys="use-home-assistant links mjpeg" ;;
        "Home Assistant (ONVIF)") keys="use-home-assistant onvif" ;;
        "Home Assistant"*) keys="use-home-assistant" ;;
        OctoPrint) keys="use-octoprint links mjpeg" ;;
        Mainsail|Fluidd) keys="use-mainsail-fluidd links mjpeg" ;;
        Scrypted) keys="use-scrypted rtsp rtp" ;;
        "Agent DVR") keys="use-agent-dvr onvif" ;;
        Kodi) keys="use-smart-tvs-kodi dlna mp4" ;;
        *) keys="" ;;
    esac
    python3 -c 'import json,sys; print(json.dumps({"app": sys.argv[1], "ok": sys.argv[2] == "true", "detail": sys.argv[3], "keys": sys.argv[4].split()}), end="")' \
        "$app" "$ok" "$detail" "$keys" >> "$RESULTS"
}

# Video frames in a recording, by ffprobe
frames() { ffprobe -v error -count_packets -select_streams v:0 -show_entries stream=nb_read_packets -of csv=p=0 "$1" 2>/dev/null | head -1; }

# ---- Miroir streaming, with RTSP on, nobody asked for a PIN ----
adb install -r -g "$APK" >/dev/null
adb shell pm grant "$PKG" android.permission.RECORD_AUDIO
adb shell appops set "$PKG" PROJECT_MEDIA allow
adb shell am start -W -n "$PKG/$ACT" -a com.miroir.START_STREAM >/dev/null
adb forward tcp:$LOCAL tcp:8080 >/dev/null
adb logcat -c
for _ in $(seq 1 30); do curl -s -m 2 -o /dev/null "$BASE/ping" && break; sleep 1; done
# Something moving on the phone, so every player has new pictures to show
adb shell am start -a android.settings.SETTINGS >/dev/null
( for _ in $(seq 1 400); do adb shell input swipe 540 1600 540 900 300; adb shell input swipe 540 900 540 1600 300; done ) >/dev/null 2>&1 &
MOVING=$!
trap 'kill $MOVING 2>/dev/null; cleanup' EXIT

# Miroir sends one picture codec at a time: H.264 (with RTSP on) or MJPEG
mode() {
    if [ "$1" = h264 ]; then adb shell am start -W -n "$PKG/$ACT" -a com.miroir.SET --ez rtsp true --es codec h264 >/dev/null
    else adb shell am start -W -n "$PKG/$ACT" -a com.miroir.SET --ez rtsp false --es codec mjpeg >/dev/null; fi
    adb shell am start -a android.settings.SETTINGS >/dev/null
    # Each codec's own address answers only in its mode
    local path=/stream; [ "$1" = h264 ] && path=/video.mp4
    for _ in $(seq 1 30); do
        [ "$(curl -s -m 2 -o /dev/null -w '%{http_code}' "$BASE$path")" = 200 ] && { sleep 2; return 0; }
        sleep .5
    done
    echo "Miroir didn't switch to $1"
}

# ---- VLC: RTSP, MP4 and MJPEG, recorded to a file as VLC reads them ----
# VLC as people get it from videolan.org: the snap (Ubuntu's own build has no RTSP). The
# snap has its own /tmp, so it records under the results folder.
VLC=${VLC:-$(command -v /snap/bin/vlc || command -v vlc)}
vlc_reads() {
    local url=$1 name=$2 mux=$3 rec
    rec=$(realpath "$OUT")/vlc-$name.rec
    rm -f "$rec"
    # Stopped after 10 s by a signal: --run-time counts the stream's own clock, which in a live
    # stream is already past 10 s. RTSP over TCP: its UDP doesn't pass the adb forward.
    timeout -s INT 10 "$VLC" -vv -I dummy --no-video-title-show $([ "${url%%://*}" = rtsp ] && echo --rtsp-tcp) "$url" \
        --sout "#std{access=file,mux=$mux,dst=$rec}" >"$TMP/vlc-$name.log" 2>&1 || true
    frames "$rec"
}
test_vlc() {
    [ -n "$VLC" ] || { result VLC false "VLC isn't installed"; return; }
    local r m j
    mode h264
    r=$(vlc_reads "$RTSP" rtsp ts)
    m=$(vlc_reads "$BASE/video.mp4" mp4 ts)
    mode mjpeg
    j=$(vlc_reads "$BASE/stream" mjpeg mpjpeg)
    # VLC sets RTSP up over TCP and records from the first keyframe: fewer frames there
    if [ "${r:-0}" -ge 3 ] && [ "${m:-0}" -ge 10 ] && [ "${j:-0}" -ge 5 ]; then
        result VLC true "RTSP ${r} frames, MP4 ${m}, MJPEG ${j} in 10 s"
    else
        result VLC false "RTSP ${r:-0} frames, MP4 ${m:-0}, MJPEG ${j:-0} in 10 s"
        for f in "$TMP"/vlc-*.log; do echo "--- $f"; grep -iE ' (error|warning)|cannot|unable|failed|no .* module' "$f" | head -n 15; done
        cp "$TMP"/vlc-*.log "$OUT/" 2>/dev/null || true
        "$VLC" --version 2>/dev/null | head -n 1
    fi
}

# ---- go2rtc: takes RTSP and hands it on as MP4 ----
GO2RTC_VERSION=1.9.9
test_go2rtc() {
    local bin=$TMP/go2rtc
    mode h264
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
    else result go2rtc false "${n:-0} frames from go2rtc's MP4"; tail -n 10 "$TMP/go2rtc.log"; fi
}

# ---- Frigate: watches the RTSP stream as a camera ----
FRIGATE_IMAGE=ghcr.io/blakeblackshear/frigate:0.14.1
test_frigate() {
    command -v docker >/dev/null || { result Frigate false "Docker isn't installed"; return; }
    mode h264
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
        || { result Frigate false "couldn't start $FRIGATE_IMAGE: $(tail -n 1 "$TMP/frigate.err")"; return; }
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
    else result Frigate false "camera at ${fps:-0} fps, no picture"; docker logs --tail 30 miroir-frigate 2>&1; fi
    docker rm -f miroir-frigate >/dev/null 2>&1 || true
}

# ---- Home Assistant: its MJPEG camera and its ONVIF camera, each set up the way a person does,
# and a picture through each. ONVIF hands out addresses on Miroir's own port 8080, so this
# computer's 8080 is forwarded to it too.
HA_IMAGE=ghcr.io/home-assistant/home-assistant:stable
test_homeassistant() {
    command -v docker >/dev/null || { result "Home Assistant" false "Docker isn't installed"; return; }
    mode mjpeg
    adb shell am start -W -n "$PKG/$ACT" -a com.miroir.SET --ez onvif true >/dev/null
    adb forward tcp:8080 tcp:8080 >/dev/null
    mkdir -p "$TMP/ha"
    docker run -d --name miroir-ha --network host -v "$TMP/ha:/config" "$HA_IMAGE" >/dev/null 2>"$TMP/ha.err" \
        || { result "Home Assistant" false "couldn't start Home Assistant: $(tail -n 1 "$TMP/ha.err")"; return; }
    local ha=http://127.0.0.1:8123
    for _ in $(seq 1 90); do curl -s -m 2 -o /dev/null "$ha/api/onboarding" && break; sleep 2; done
    # The setup, as a script run once per camera: MJPEG with Miroir in MJPEG, then ONVIF, which
    # Home Assistant only takes with H.264
    cat > "$TMP/ha.py" <<'PY'
import json, os, sys, time, urllib.error, urllib.parse, urllib.request
ha, base, which, saved = sys.argv[1:5]
cid = ha + "/"
class Failed(Exception): pass
def call(path, data=None, token=None, form=False):
    h = {}
    if token: h["Authorization"] = "Bearer " + token
    body = None
    if data is not None:
        if form: body = urllib.parse.urlencode(data).encode(); h["Content-Type"] = "application/x-www-form-urlencoded"
        else: body = json.dumps(data).encode(); h["Content-Type"] = "application/json"
    try:
        r = urllib.request.urlopen(urllib.request.Request(ha + path, body, h), timeout=60)
    except urllib.error.HTTPError as e:
        raise Failed("%s answered %d: %s" % (path, e.code, e.read().decode(errors="replace")[:300]))
    raw = r.read()
    return raw if path.startswith("/api/camera_proxy") else json.loads(raw or b"null")
# Home Assistant answers before it's ready for onboarding: wait for the user step
for _ in range(60):
    try:
        steps = json.loads(urllib.request.urlopen(ha + "/api/onboarding", timeout=5).read())
        if any(st.get("step") == "user" for st in steps): break
    except Exception: pass
    time.sleep(2)
if os.path.exists(saved): token = open(saved).read()
else:
    code = call("/api/onboarding/users", {"client_id": cid, "name": "CI", "username": "ci", "password": "ci-password", "language": "en"})["auth_code"]
    token = call("/auth/token", {"grant_type": "authorization_code", "code": code, "client_id": cid}, form=True)["access_token"]
    open(saved, "w").write(token)
def cameras(): return {s["entity_id"] for s in call("/api/states", token=token) if s["entity_id"].startswith("camera.")}
def integration(handler, answers):
    """Fills each form of the integration's setup with the answers it asks for (they change
    between versions), then fetches a picture from the camera it adds."""
    before = cameras()
    step = call("/api/config/config_entries/flow", {"handler": handler, "show_advanced_options": False}, token)
    for _ in range(5):
        if step.get("type") != "form": break
        asked = [f["name"] for f in step.get("data_schema", [])]
        step = call("/api/config/config_entries/flow/" + step["flow_id"], {k: v for k, v in answers.items() if k in asked}, token)
    if step.get("type") != "create_entry": raise Failed("setup: " + json.dumps(step)[:300])
    for _ in range(40):
        new = cameras() - before
        if new: break
        time.sleep(1)
    else: raise Failed("no camera entity")
    cam = sorted(new)[0]
    for _ in range(5):
        try:
            jpeg = call("/api/camera_proxy/" + cam, token=token)
            if jpeg[:2] == b"\xff\xd8": return "%s, %d bytes" % (cam, len(jpeg))
        except Failed: pass
        time.sleep(2)
    raise Failed("%s gives no picture" % cam)
miroir = urllib.parse.urlsplit(base)
for name, handler, answers in [
        ("MJPEG", "mjpeg", {"name": "Miroir", "mjpeg_url": base + "/stream", "still_image_url": base + "/snapshot.jpg",
            "username": "", "password": "", "verify_ssl": False}),
        ("ONVIF", "onvif", {"auto": False, "name": "Miroir ONVIF", "host": "127.0.0.1", "port": 8080,
            "username": "ci", "password": "ci"})]:
    if name != which: continue
    try: print("%s\tok\t%s" % (name, integration(handler, answers)))
    except Exception as e: print("%s\tfail\t%s" % (name, e))
PY
    python3 "$TMP/ha.py" "$ha" "$BASE" MJPEG "$TMP/ha.token" > "$TMP/ha.out" 2>&1
    mode h264
    python3 "$TMP/ha.py" "$ha" "$BASE" ONVIF "$TMP/ha.token" >> "$TMP/ha.out" 2>&1
    local any=
    while IFS=$'\t' read -r kind ok detail; do
        [ -n "$detail" ] || continue
        any=1
        if [ "$ok" = ok ]; then result "Home Assistant ($kind)" true "camera set up, picture through Home Assistant ($detail)"
        else result "Home Assistant ($kind)" false "$detail"; fi
    done < "$TMP/ha.out"
    [ -n "$any" ] || result "Home Assistant" false "the setup script stopped: $(tail -n 3 "$TMP/ha.out")"
    grep -q fail "$TMP/ha.out" && docker logs --tail 40 miroir-ha 2>&1 | grep -iE 'onvif|mjpeg|error' | tail -n 20
    docker rm -f miroir-ha >/dev/null 2>&1 || true
    adb forward --remove tcp:8080 >/dev/null 2>&1 || true
}

# ---- OctoPrint: its webcam snapshot test fetches Miroir's picture, as its timelapses do ----
OCTOPRINT_IMAGE=octoprint/octoprint:latest
test_octoprint() {
    command -v docker >/dev/null || { result OctoPrint false "Docker isn't installed"; return; }
    mode mjpeg
    docker run -d --name miroir-octoprint --network host "$OCTOPRINT_IMAGE" >/dev/null 2>"$TMP/op.err" \
        || { result OctoPrint false "couldn't start OctoPrint: $(tail -n 1 "$TMP/op.err")"; return; }
    local op=
    for _ in $(seq 1 60); do
        for u in http://127.0.0.1:5000 http://127.0.0.1:80; do
            curl -s -m 2 "$u/api/version" -o /dev/null -w '%{http_code}' | grep -qE '^(200|401|403)$' && { op=$u; break 2; }
        done
        sleep 2
    done
    [ -n "$op" ] || { result OctoPrint false "OctoPrint didn't answer"; docker logs --tail 30 miroir-octoprint 2>&1; docker rm -f miroir-octoprint >/dev/null; return; }
    # A user from its command line; OctoPrint reads its users when it starts
    docker exec miroir-octoprint octoprint --basedir /octoprint/octoprint user add ci --password ci-password --admin 2>&1 | tail -n 2
    docker restart miroir-octoprint >/dev/null
    for _ in $(seq 1 60); do
        curl -s -m 2 "$op/api/version" -o /dev/null -w '%{http_code}' | grep -qE '^(200|401|403)$' && break
        sleep 2
    done
    local out
    out=$(python3 - "$op" "$BASE" <<'PY'
import http.cookiejar, json, sys, urllib.error, urllib.request
op, base = sys.argv[1:3]
cookies = http.cookiejar.CookieJar()
jar = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(cookies))
jar.open(op + "/", timeout=30).read()  # sets the CSRF cookie that every POST repeats in a header
csrf = next((c.value for c in cookies if c.name.startswith("csrf_token")), "")
def post(path, data, extra=None):
    h = {"Content-Type": "application/json", "X-CSRF-Token": csrf}; h.update(extra or {})
    try: return json.loads(jar.open(urllib.request.Request(op + path, json.dumps(data).encode(), h), timeout=30).read() or b"null")
    except urllib.error.HTTPError as e: print("%s answered %d: %s" % (path, e.code, e.read()[:200])); sys.exit(1)
me = post("/api/login", {"user": "ci", "pass": "ci-password", "remember": False})
r = post("/api/util/test", {"command": "url", "url": base + "/snapshot.jpg", "method": "GET", "response": "bytes"},
    {"X-Api-Key": me.get("session", "")} if me.get("session") else None)
ct = r.get("response", {}).get("content_type", "") if isinstance(r.get("response"), dict) else ""
print("status %s, %s" % (r.get("status"), ct or r.get("result")))
sys.exit(0 if r.get("result") and r.get("status") == 200 else 1)
PY
) && result OctoPrint true "its snapshot test fetches Miroir's picture ($out)" \
      || { result OctoPrint false "${out:-no answer}"; docker logs --tail 20 miroir-octoprint 2>&1; }
    docker rm -f miroir-octoprint >/dev/null 2>&1 || true
}

# ---- Agent DVR: adds Miroir through ONVIF with its API, connects, and hands a frame. ONVIF
# hands out addresses on Miroir's own port 8080, forwarded here too ----
AGENT_IMAGE=ispysoftware/agentdvr:latest
test_agentdvr() {
    command -v docker >/dev/null || { result "Agent DVR" false "Docker isn't installed"; return; }
    mode h264
    adb shell am start -W -n "$PKG/$ACT" -a com.miroir.SET --ez onvif true >/dev/null
    adb forward tcp:8080 tcp:8080 >/dev/null
    docker run -d --name miroir-agent --network host -e AGENTDVR_WEBUI_PORT=8090 -e TZ=UTC "$AGENT_IMAGE" >/dev/null 2>"$TMP/agent.err" \
        || { result "Agent DVR" false "couldn't start Agent DVR: $(tail -n 1 "$TMP/agent.err")"; return; }
    local ag=http://127.0.0.1:8090 oid= status= w=0
    for _ in $(seq 1 90); do curl -s -m 2 "$ag/command/ping" | grep -q ok && break; sleep 2; done
    # Errors come back as 200 with {"error": ...}: the body says
    # Miroir has one ONVIF profile: it is both streams
    oid=$(curl -s -G "$ag/command/addOnvif" --data-urlencode name=Miroir \
        --data-urlencode uri=http://127.0.0.1:8080/onvif/device_service --data-urlencode substream=0 --data-urlencode mainstream=0 \
        | tee "$TMP/agent-add.json" | python3 -c 'import json,sys; print(json.load(sys.stdin).get("oid", ""))' 2>/dev/null)
    if [ -n "$oid" ]; then
        for _ in $(seq 1 45); do
            status=$(curl -s -m 3 "$ag/q/getobjectstatus?ot=2&oid=$oid")
            w=$(echo "$status" | python3 -c 'import json,sys; d=json.load(sys.stdin); print(d.get("width", 0) if d.get("connected") else 0)' 2>/dev/null)
            [ "${w:-0}" -gt 0 ] && break
            sleep 2
        done
    fi
    curl -s -m 10 "$ag/grab.jpg?oid=$oid&size=640x360" -o "$TMP/agent.jpg" || true
    if [ "${w:-0}" -gt 0 ] && [ "$(head -c 2 "$TMP/agent.jpg" | od -An -tx1 | tr -d ' ')" = ffd8 ]; then
        cp "$TMP/agent.jpg" "$OUT/agentdvr.jpg"
        result "Agent DVR" true "camera added through ONVIF, connected at ${w} wide, with a frame"
    else
        result "Agent DVR" false "camera ${oid:-not added: $(head -c 200 "$TMP/agent-add.json")}, status: ${status:0:200}"
        docker logs --tail 30 miroir-agent 2>&1 | tail -n 15
    fi
    docker rm -f miroir-agent >/dev/null 2>&1 || true
    adb forward --remove tcp:8080 >/dev/null 2>&1 || true
}

# ---- Scrypted: its RTSP camera plugin reads Miroir, and its snapshot plugin takes a frame from
# that stream (no snapshot address given, so the frame can only come from the stream) ----
SCRYPTED_IMAGE=ghcr.io/koush/scrypted:latest
test_scrypted() {
    command -v docker >/dev/null && command -v npm >/dev/null || { result Scrypted false "Docker or npm isn't installed"; return; }
    mode h264
    mkdir -p "$TMP/scrypted" "$TMP/scrypted-client"
    docker run -d --name miroir-scrypted --network host -v "$TMP/scrypted:/server/volume" "$SCRYPTED_IMAGE" >/dev/null 2>"$TMP/scr.err" \
        || { result Scrypted false "couldn't start Scrypted: $(tail -n 1 "$TMP/scr.err")"; return; }
    ( cd "$TMP/scrypted-client" && npm init -y >/dev/null && npm install -s @scrypted/client >/dev/null 2>&1 ) &
    local npm_pid=$! sc=https://127.0.0.1:10443 auth= id= step=
    for _ in $(seq 1 90); do curl -sk -m 3 "$sc/login" | grep -q hasLogin && break; sleep 2; done
    # The first login makes the admin
    auth=$(curl -sk -m 30 -H 'Content-Type: application/json' -d '{"username":"ci","password":"ci-password"}' "$sc/login" \
        | python3 -c 'import json,sys; print(json.load(sys.stdin).get("authorization", ""))' 2>/dev/null)
    if [ -z "$auth" ]; then step="no admin login"
    else
        # The RTSP plugin's own dependencies first: the server installs those later on its own
        for plugin in @scrypted/prebuffer-mixin @scrypted/snapshot @scrypted/rtsp; do
            curl -sk -m 300 -u ci:ci-password -X POST "$sc/web/component/script/install/$plugin" >"$TMP/scr-install.txt" 2>&1 \
                || { step="couldn't install $plugin"; break; }
        done
    fi
    wait "$npm_pid" || step=${step:-"couldn't install @scrypted/client"}
    if [ -z "$step" ]; then
        cat > "$TMP/scrypted-client/add.js" <<'JS'
const { connectScryptedClient } = require('@scrypted/client');
(async () => {
  const sdk = await connectScryptedClient({ baseUrl: 'https://127.0.0.1:10443', pluginId: '@scrypted/core',
    username: 'ci', password: 'ci-password' });
  const rtsp = sdk.systemManager.getDeviceById('@scrypted/rtsp');
  const id = await rtsp.createDevice({ newCamera: 'Miroir' });
  const cam = sdk.systemManager.getDeviceById(id);
  await cam.putSetting('urls', [process.argv[2]]);
  // A picture through the camera: the snapshot plugin takes it from the stream, as no
  // snapshot address was given
  let last = 'no picture';
  for (let i = 0; i < 20; i++) {
    try {
      const jpeg = await sdk.mediaManager.convertMediaObjectToBuffer(await cam.takePicture(), 'image/jpeg');
      if (jpeg[0] === 0xff && jpeg[1] === 0xd8) {
        require('fs').writeFileSync(process.argv[3], jpeg);
        console.log(id + ' ' + jpeg.length);
        sdk.disconnect();
        process.exit(0);
      }
      last = 'not a JPEG';
    } catch (e) { last = String(e); }
    await new Promise(r => setTimeout(r, 5000));
  }
  console.error(last);
  process.exit(1);
})().catch(e => { console.error(String(e)); process.exit(1); });
JS
        id=$(cd "$TMP/scrypted-client" && NODE_TLS_REJECT_UNAUTHORIZED=0 timeout 300 node add.js "$RTSP" "$TMP/scrypted.jpg" 2>"$TMP/scr-add.err" | tail -n 1)
        [ -n "$id" ] || step="no picture: $(tail -n 2 "$TMP/scr-add.err" | tr '\n' ' ' | cut -c1-200)"
    fi
    local got=
    [ -n "$id" ] && got=1
    if [ -n "$got" ]; then
        cp "$TMP/scrypted.jpg" "$OUT/scrypted.jpg"
        result Scrypted true "RTSP camera ${id% *} added, a frame from its stream (${id#* } bytes)"
    else
        result Scrypted false "$step"
        docker logs --tail 40 miroir-scrypted 2>&1 | grep -iE 'error|rtsp|ffmpeg|snapshot' | tail -n 15
    fi
    docker rm -f miroir-scrypted >/dev/null 2>&1 || true
}

# ---- Mainsail and Fluidd: Moonraker lists Miroir as an MJPEG webcam, and each page, open in
# Chrome, shows its stream. No printer and no Klipper: the webcam doesn't need them ----
MOONRAKER_IMAGE=mkuf/moonraker:latest
MAINSAIL_IMAGE=ghcr.io/mainsail-crew/mainsail:latest
FLUIDD_IMAGE=ghcr.io/fluidd-core/fluidd:latest
test_klipper() {
    command -v docker >/dev/null || { result Mainsail false "Docker isn't installed"; result Fluidd false "Docker isn't installed"; return; }
    mode mjpeg
    mkdir -p "$TMP/mr" && chmod 777 "$TMP/mr"
    cat > "$TMP/mr/moonraker.conf" <<CONF
[server]
host: 0.0.0.0
port: 7125
klippy_uds_address: /opt/printer_data/run/klipper.sock

[machine]
provider: none
validate_service: False

[authorization]
trusted_clients:
  127.0.0.0/8
cors_domains:
  http://127.0.0.1:*
  http://localhost:*

[webcam miroir]
service: mjpegstreamer
stream_url: $BASE/stream
snapshot_url: $BASE/snapshot.jpg
CONF
    echo '{"defaultLocale":"en","defaultMode":"dark","defaultTheme":"mainsail","hostname":"127.0.0.1","port":7125,"path":null,"instancesDB":"moonraker","instances":[]}' > "$TMP/mainsail.json"
    if ! { docker run -d --name miroir-moonraker --network host -v "$TMP/mr:/opt/printer_data/config" "$MOONRAKER_IMAGE" >/dev/null 2>"$TMP/mr.err" \
        && docker run -d --name miroir-mainsail -p 8081:80 -v "$TMP/mainsail.json:/usr/share/nginx/html/config.json:ro" "$MAINSAIL_IMAGE" >/dev/null 2>>"$TMP/mr.err" \
        && docker run -d --name miroir-fluidd -p 8082:80 "$FLUIDD_IMAGE" >/dev/null 2>>"$TMP/mr.err"; }; then
        result Mainsail false "couldn't start: $(tail -n 1 "$TMP/mr.err")"
        result Fluidd false "couldn't start: $(tail -n 1 "$TMP/mr.err")"
        docker rm -f miroir-moonraker miroir-mainsail miroir-fluidd >/dev/null 2>&1
        return
    fi
    for _ in $(seq 1 60); do curl -s -m 2 http://127.0.0.1:7125/server/webcams/list | grep -q miroir && break; sleep 2; done
    # The page check, next to the Chrome helper it imports, removed after
    cat > ./.apps-webcam.mjs <<'JS'
import {openChrome, sleep} from './scripts/media/chrome.mjs';
const out = process.argv[2];
const c = await openChrome();
const check = async (name, url, shown, from) => {
  const p = await c.open(url, 1280, 800, 1);
  try {
    await p.until(shown, 60000);
    await sleep(2000);
    await p.save(`${out}/${name.toLowerCase()}.png`);
    console.log(`${name}\tok\t${await p.js(from)}`);
  } catch (e) {
    await p.save(`${out}/${name.toLowerCase()}-failed.png`).catch(() => {});
    const text = await p.js("document.body.innerText.replace(/\\s+/g, ' ').slice(0, 160)").catch(() => '');
    console.log(`${name}\tfail\tno picture in 60 s: ${text}`);
  }
};
// Mainsail draws the stream on a canvas from a worker, and shows it only once a frame is decoded
await check('Mainsail', 'http://127.0.0.1:8081/cam',
  "(c => !!c && getComputedStyle(c).display !== 'none' && c.getBoundingClientRect().width > 0)(document.querySelector('canvas.webcamImage'))",
  "'its camera page shows the stream on a ' + Math.round(document.querySelector('canvas.webcamImage').getBoundingClientRect().width) + ' px canvas'");
// Fluidd turns each frame of the stream into a blob: picture
await check('Fluidd', 'http://127.0.0.1:8082/',
  "[...document.querySelectorAll('img.camera-image')].some(i => i.complete && i.naturalWidth > 0 && i.src.startsWith('blob:'))",
  "(i => 'its dashboard shows the stream, frames of ' + i.naturalWidth + 'x' + i.naturalHeight)([...document.querySelectorAll('img.camera-image')].find(i => i.naturalWidth > 0))");
await c.close();
JS
    timeout 240 node ./.apps-webcam.mjs "$(realpath "$OUT")" > "$TMP/webcam.out" 2>&1 || true
    rm -f ./.apps-webcam.mjs
    local any=
    while IFS=$'\t' read -r app ok detail; do
        [ -n "$detail" ] || continue
        any=1
        if [ "$ok" = ok ]; then result "$app" true "$detail"; else result "$app" false "$detail"; fi
    done < "$TMP/webcam.out"
    if [ -z "$any" ]; then
        result Mainsail false "the browser check stopped: $(tail -n 2 "$TMP/webcam.out" | tr '\n' ' ')"
        result Fluidd false "the browser check stopped"
    fi
    grep -q fail "$TMP/webcam.out" && docker logs --tail 20 miroir-moonraker 2>&1 | tail -n 10
    docker rm -f miroir-moonraker miroir-mainsail miroir-fluidd >/dev/null 2>&1 || true
}

# ---- Kodi: Miroir casts to it as a DLNA player (smart TVs take the same), and Kodi plays ----
test_kodi() {
    command -v kodi >/dev/null && command -v xvfb-run >/dev/null || { result Kodi false "Kodi or Xvfb isn't installed"; return; }
    local home=$TMP/kodi
    mkdir -p "$home/.kodi/userdata"
    cat > "$home/.kodi/userdata/guisettings.xml" <<'XML'
<settings version="2">
    <setting id="services.upnp">true</setting>
    <setting id="services.upnprenderer">true</setting>
    <setting id="services.webserver">true</setting>
    <setting id="services.webserverport">8081</setting>
    <setting id="services.webserverauthentication">false</setting>
</settings>
XML
    # Its own home, with the runner's sound server (a silent PulseAudio sink on CI)
    local pulse; pulse=$(pactl info 2>/dev/null | sed -n 's/^Server String: //p')
    env HOME="$home" KODI_AE_SINK=PULSE PULSE_SERVER="${pulse:-}" PULSE_COOKIE="$HOME/.config/pulse/cookie" \
        xvfb-run -a -s "-screen 0 1280x720x24" kodi --standalone >"$TMP/kodi.log" 2>&1 &
    KODI=$!
    rpc() { curl -s -m 3 -H 'Content-Type: application/json' -d "$1" http://127.0.0.1:8081/jsonrpc; }
    for _ in $(seq 1 60); do rpc '{"jsonrpc":"2.0","id":1,"method":"JSONRPC.Ping"}' | grep -q pong && break; sleep 2; done
    # Its DLNA player, found as a TV would be, by SSDP
    local desc
    desc=$(python3 - <<'PY'
import socket, time
s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM); s.settimeout(1)
msg = ('M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nMAN: "ssdp:discover"\r\nMX: 1\r\n'
       'ST: urn:schemas-upnp-org:device:MediaRenderer:1\r\n\r\n').encode()
end = time.time() + 20
while time.time() < end:
    s.sendto(msg, ('239.255.255.250', 1900))
    try:
        while True:
            data = s.recv(4096).decode(errors='replace')
            for line in data.split('\r\n'):
                if line.lower().startswith('location:'): print(line.split(':', 1)[1].strip()); raise SystemExit
    except socket.timeout: pass
PY
)
    if [ -z "$desc" ]; then result Kodi false "Kodi's DLNA player didn't answer"; tail -n 20 "$TMP/kodi.log"; kill "$KODI"; return; fi
    # The stream address Miroir gives is the emulator's own: sent to the adb forward
    sudo sysctl -qw net.ipv4.conf.all.route_localnet=1
    local nat="-d 10.0.2.0/24 -p tcp --dport 8080 -j DNAT --to-destination 127.0.0.1:$LOCAL"
    # shellcheck disable=SC2086 # the rule is words
    sudo iptables -t nat -A OUTPUT $nat
    # Casting over adb is locked unless the app allows it
    adb shell am force-stop "$PKG"
    adb shell "run-as $PKG sh -c 'mkdir -p shared_prefs && cat > shared_prefs/miroir_settings.xml'" <<'PREFS'
<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map>
    <boolean name="adb_protection" value="true" />
    <boolean name="audio_enabled" value="true" />
</map>
PREFS
    adb shell appops set "$PKG" PROJECT_MEDIA allow
    adb shell am start -W -n "$PKG/$ACT" -a com.miroir.CAST --es dlna "$desc" >/dev/null
    local player= time= props=
    for _ in $(seq 1 45); do
        player=$(rpc '{"jsonrpc":"2.0","id":1,"method":"Player.GetActivePlayers"}' \
            | python3 -c 'import json,sys; print(next((p["playerid"] for p in json.load(sys.stdin)["result"] if p["type"] in ("video","audio")), ""))' 2>/dev/null)
        [ -n "$player" ] && break
        sleep 1
    done
    if [ -n "$player" ]; then
        sleep 10
        props=$(rpc '{"jsonrpc":"2.0","id":1,"method":"Player.GetProperties","params":{"playerid":'"$player"',"properties":["time","speed","currentvideostream"]}}')
        time=$(echo "$props" | python3 -c 'import json,sys; t=json.load(sys.stdin)["result"]["time"]; print(t["hours"]*3600+t["minutes"]*60+t["seconds"])' 2>/dev/null)
    fi
    cp "$home/.kodi/temp/kodi.log" "$OUT/kodi.log" 2>/dev/null || true
    if [ -n "$player" ] && [ "${time:-0}" -ge 3 ]; then result Kodi true "Miroir casts to Kodi's DLNA player, playing ${time} s in"
    elif [ -n "$player" ]; then result Kodi false "Kodi plays but stays at ${time:-0} s: ${props:0:200}"
    else result Kodi false "Kodi never played"; fi
    [ -n "$player" ] && [ "${time:-0}" -ge 3 ] || grep -iE 'error|failed|ffmpeg|upnp' "$home/.kodi/temp/kodi.log" | tail -n 25
    adb shell am start -W -n "$PKG/$ACT" -a com.miroir.CAST_STOP >/dev/null
    # shellcheck disable=SC2086
    sudo iptables -t nat -D OUTPUT $nat 2>/dev/null || true
    kill "$KODI" 2>/dev/null; pkill -f 'kodi' 2>/dev/null || true
}

for app in $APPS; do "test_$app"; done
echo ']' >> "$RESULTS"
exit $FAILED
