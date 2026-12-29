#!/usr/bin/env bash
# Real NVR software gets Miroir's ONVIF motion: Home Assistant's ONVIF integration adds the
# phone, then its motion binary sensors must turn on and off, first by push (HA's webhook,
# WS-BaseNotification Subscribe), then by PullPoint (webhooks off in the integration's options).
#
#   scripts/nvr-check.sh start        starts Home Assistant and returns (Docker, or NVR_HA_VENV's hass)
#   scripts/nvr-check.sh              checks the debug app on the device adb picks (stream on port 8080)
#   scripts/nvr-check.sh --stub PORT  checks the ONVIF module alone, served by OnvifStub on PORT:
#       ONVIF_STUB_PORT=PORT ./gradlew :modules:onvif:testDebugUnitTest --tests '*OnvifStub' --rerun
#
# NVR_CALLBACK is HA's address as the phone reaches it, for pushes (the emulator's host by default).
# Set SMOKE_OUT to keep HA's log and diagnostics there.
set -euo pipefail

HA_IMAGE=ghcr.io/home-assistant/home-assistant:2026.12.4
HA=http://127.0.0.1:8123
HA_DIR=${NVR_HA_DIR:-/tmp/nvr-ha}
CALLBACK=${NVR_CALLBACK:-http://10.0.2.2:8123}
PKG=com.miroir.debug
ACT=com.miroir.MainActivity
OUT=${SMOKE_OUT:-}

if [ "${1:-}" = start ]; then
    rm -rf "$HA_DIR" && mkdir -p "$HA_DIR"
    # Only what the check uses: no frontend, no discovery. internal_url is where ONVIF tells the
    # phone to push.
    cat > "$HA_DIR/configuration.yaml" <<EOF
homeassistant:
  name: nvr-check
  time_zone: UTC
  internal_url: $CALLBACK
http:
api:
onboarding:
config:
diagnostics:
webhook:
logger:
  default: warning
  logs:
    homeassistant.components.onvif: debug
EOF
    if [ -n "${NVR_HA_VENV:-}" ]; then
        nohup "$NVR_HA_VENV/bin/hass" -c "$HA_DIR" > "$HA_DIR/stdout.log" 2>&1 &
    else
        docker rm -f nvr-ha >/dev/null 2>&1 || true
        # Host networking: HA reaches the phone through adb's forward on 127.0.0.1
        docker run -d --name nvr-ha --network host -e TZ=UTC -v "$HA_DIR:/config" "$HA_IMAGE" >/dev/null
    fi
    echo "Home Assistant starting, config in $HA_DIR"
    exit 0
fi

STUB=
PORT=8080
if [ "${1:-}" = --stub ]; then STUB=1; PORT=$2; fi
TMP=$(mktemp -d)
if [ -n "$OUT" ]; then
    mkdir -p "$OUT"
    exec > >(tee -a "$OUT/log.txt") 2>&1
fi

cleanup() {
    if [ -n "$OUT" ]; then
        cp "$HA_DIR/home-assistant.log" "$OUT/nvr-ha.log" 2>/dev/null || true
        cp "$TMP"/diag-*.json "$OUT/" 2>/dev/null || true
    fi
    if [ -z "$STUB" ]; then
        adb shell am start -W -n "$PKG/$ACT" -a com.miroir.STOP_STREAM >/dev/null 2>&1 || true
        adb forward --remove tcp:$PORT >/dev/null 2>&1 || true
    fi
    rm -rf "$TMP"
}
trap cleanup EXIT

fail() {
    echo "FAIL: $*" >&2
    grep -iE 'onvif|error' "$HA_DIR/home-assistant.log" 2>/dev/null | tail -30 >&2 || true
    exit 1
}
pass() {
    echo "ok   $1"
    [ -z "$OUT" ] || printf '%s\t%s\t%s\n' nvr-check onvif "$1" >> "$OUT/marks.tsv"
}

motion() {
    if [ -n "$STUB" ]; then
        curl -sf -m 5 -o /dev/null "http://127.0.0.1:$PORT/motion?on=$1"
    else
        adb shell am broadcast -n "$PKG/com.miroir.TestMotion" --ez on "$1" >/dev/null
    fi
}

# ---- The phone: ONVIF and motion on, streaming, on the same port on both sides (ONVIF's
# addresses carry the phone's own port) ----
if [ -z "$STUB" ]; then
    adb shell appops set "$PKG" PROJECT_MEDIA allow
    # Least sensitive, so only the test's own motion counts
    adb shell am start -W -n "$PKG/$ACT" -a com.miroir.SET --ez onvif true --ez motion true --ez rtsp true \
        --es codec h264 --ei motion_sensitivity 1 >/dev/null
    sleep 2
    adb shell am start -W -n "$PKG/$ACT" -a com.miroir.START_STREAM >/dev/null
    adb forward tcp:$PORT tcp:$PORT >/dev/null
    # The app's screen draws the live motion level: a still home screen instead
    sleep 3
    adb shell input keyevent KEYCODE_HOME
fi
for _ in $(seq 1 30); do
    curl -s -m 2 -o /dev/null -H 'Content-Type: application/soap+xml' "http://127.0.0.1:$PORT/onvif/device_service" \
        --data '<s:Envelope xmlns:s="http://www.w3.org/2003/05/soap-envelope"><s:Body><GetSystemDateAndTime xmlns="http://www.onvif.org/ver10/device/wsdl"/></s:Body></s:Envelope>' && break
    sleep 1
done
motion false

# ---- Home Assistant: up, onboarded with a throwaway user, a token ----
for _ in $(seq 1 180); do
    curl -sf -m 2 -o /dev/null "$HA/api/onboarding" && break
    sleep 1
done
curl -sf -m 2 -o /dev/null "$HA/api/onboarding" || fail "Home Assistant didn't start in 3 minutes"
CLIENT=$HA/
code=$(curl -sf -m 30 -H 'Content-Type: application/json' "$HA/api/onboarding/users" \
    -d "{\"client_id\":\"$CLIENT\",\"name\":\"nvr\",\"username\":\"nvr\",\"password\":\"nvr-check-$RANDOM$RANDOM\",\"language\":\"en\"}" \
    | jq -r .auth_code) || fail "onboarding refused the user"
TOKEN=$(curl -sf -m 10 "$HA/auth/token" --data-urlencode grant_type=authorization_code \
    --data-urlencode "code=$code" --data-urlencode "client_id=$CLIENT" | jq -r .access_token)
[ -n "$TOKEN" ] && [ "$TOKEN" != null ] || fail "no token from Home Assistant"
api() {
    local method=$1 path=$2
    shift 2
    curl -sf -m 60 -X "$method" -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' "$HA$path" "$@"
}

# ---- The ONVIF integration, as a user adds a camera by hand ----
flow=$(api POST /api/config/config_entries/flow -d '{"handler":"onvif","show_advanced_options":false}' | jq -r .flow_id)
api POST "/api/config/config_entries/flow/$flow" -d '{"auto":false}' >/dev/null
api POST "/api/config/config_entries/flow/$flow" \
    -d "{\"host\":\"127.0.0.1\",\"port\":$PORT,\"username\":\"\",\"password\":\"\"}" > "$TMP/flow.json" \
    || fail "the ONVIF flow failed"
[ "$(jq -r .type "$TMP/flow.json")" = create_entry ] || fail "HA didn't add the phone: $(cat "$TMP/flow.json")"
ENTRY=$(jq -r .result.entry_id "$TMP/flow.json")
pass "Home Assistant adds the phone over ONVIF ($(jq -r .title "$TMP/flow.json"))"

entry_state() { api GET "/api/config/config_entries/entry?domain=onvif" | jq -r ".[] | select(.entry_id==\"$ENTRY\") | .state"; }
wait_loaded() {
    for _ in $(seq 1 60); do
        [ "$(entry_state)" = loaded ] && return 0
        sleep 1
    done
    fail "the ONVIF entry isn't loaded: $(entry_state)"
}
# "webhook pullpoint" manager states, as "started paused": HA writes each as its enum's repr
diag() {
    api GET "/api/diagnostics/config_entry/$ENTRY" > "$TMP/diag-$1.json"
    jq -r '.data.events | [.webhook_manager_state, .pullpoint_manager_state]
        | map(if type == "object" then .repr else tostring end | ascii_downcase | sub(".*\\.(?<n>[a-z]+).*"; "\(.n)"))
        | join(" ")' "$TMP/diag-$1.json"
}
sensors() {
    api GET /api/states | jq -r '[.[] | select((.entity_id | startswith("binary_sensor.")) and .attributes.device_class == "motion")]
        | map("\(.entity_id)=\(.state)") | join(" ")'
}
# Waits until there are motion sensors and all of them are $1
wait_sensors() {
    local s=
    for _ in $(seq 1 "${2:-30}"); do
        s=$(sensors)
        if [ -n "$s" ] && ! tr ' ' '\n' <<<"$s" | grep -qv "=$1\$"; then echo "$s"; return 0; fi
        sleep 1
    done
    echo "$s"
    return 1
}
# Motion on, then off: every motion sensor follows
check_motion() {
    local s
    s=$(wait_sensors off) || fail "$1: motion sensors not there or not off before motion: ${s:-none}"
    [ "$(wc -w <<<"$s")" -ge 2 ] || fail "$1: expected both motion topics as sensors, got $s"
    motion true
    s=$(wait_sensors on 20) || fail "$1: motion didn't reach Home Assistant: $s"
    motion false
    s=$(wait_sensors off 20) || fail "$1: the end of motion didn't reach Home Assistant: $s"
    echo "     ${s//=off/}"
}

# Push first: the webhook takes over from the pull point once a notification reaches it
wait_loaded
for _ in $(seq 1 30); do
    state=$(diag push)
    [ "$state" = "started paused" ] && break
    sleep 1
done
[ "$state" = "started paused" ] || fail "push: webhook and pull point are '$state', expected 'started paused' (the phone couldn't post to $CALLBACK?)"
check_motion push
state=$(diag push)
[ "$state" = "started paused" ] || fail "push: the pull point took over again ($state)"
pass "Home Assistant gets motion and its end by push, on its webhook"

# Then PullPoint: webhooks off in the integration's options, which reloads it
opt=$(api POST /api/config/config_entries/options/flow -d "{\"handler\":\"$ENTRY\"}" | jq -r .flow_id)
api POST "/api/config/config_entries/options/flow/$opt" \
    -d '{"enable_webhooks":false,"more_options":{}}' > "$TMP/opt.json" \
    || fail "the options flow failed"
[ "$(jq -r .type "$TMP/opt.json")" = create_entry ] || fail "options not saved: $(cat "$TMP/opt.json")"
sleep 2
wait_loaded
state=$(diag pull)
[ "${state#* }" = started ] || fail "pull: pull point is '${state#* }', expected 'started'"
check_motion pull
pass "Home Assistant gets motion and its end by PullPoint"
