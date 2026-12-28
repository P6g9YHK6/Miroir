#!/usr/bin/env bash
# DLNA end to end: Miroir, on the emulator, plays its stream on gmediarender (GStreamer's DLNA
# player, with fake sinks) on this computer. The emulator reaches the computer by its address;
# the stream address Miroir hands the player (the emulator's own 10.0.2.x) is sent to an adb
# forward. Needs gmediarender, the GStreamer decoders, and sudo for that redirect.
set -euo pipefail

APK=${1:-app/build/outputs/apk/full/debug/app-full-debug.apk}
PKG=com.miroir.debug
ACT=com.miroir.MainActivity
LOCAL=${DLNA_LOCAL:-18090}
TV_PORT=49494
TMP=$(mktemp -d)
OUT=${SMOKE_OUT:-}
GMR=
NAT=
PREFS_SAVED=

cleanup() {
    [ -z "$GMR" ] || kill "$GMR" 2>/dev/null || true
    [ -z "$NAT" ] || sudo iptables -t nat -D OUTPUT $NAT 2>/dev/null || true
    if [ -n "$PREFS_SAVED" ]; then
        adb shell am force-stop "$PKG" >/dev/null 2>&1 || true
        adb shell "run-as $PKG sh -c 'cat > shared_prefs/miroir_settings.xml'" < "$TMP/prefs.xml" || true
    fi
    [ -z "$OUT" ] || cp "$TMP/gmr.log" "$OUT/gmediarender.log" 2>/dev/null || true
    adb forward --remove tcp:$LOCAL >/dev/null 2>&1 || true
    rm -rf "$TMP"
}
trap cleanup EXIT
if [ -n "$OUT" ]; then
    mkdir -p "$OUT"
    exec > >(tee -a "$OUT/log.txt") 2>&1
fi

fail() {
    echo "FAIL: $*" >&2
    tail -30 "$TMP/gmr.log" >&2 2>/dev/null || true
    adb logcat -d -s ErrorReporter | tail -30 >&2
    exit 1
}
# A check that passed, and after its message the modules it exercises, kept in marks.tsv for
# the site's map
pass() {
    echo "ok   $1"
    [ -z "${OUT:-}" ] || printf '%s\t%s\t%s\n' "$(basename "$0" .sh)" "${*:2}" "$1" >> "$OUT/marks.tsv"
}

command -v gmediarender >/dev/null || fail "no gmediarender (apt-get install gmediarender gstreamer1.0-libav)"
adb shell pm path "$PKG" >/dev/null 2>&1 || adb install -r "$APK" >/dev/null

# The player, on this computer's network address so the emulator reaches it
IFACE=$(ip -4 route show default | awk '{print $5; exit}')
HOST_IP=$(ip -4 addr show "$IFACE" | awk '/inet /{sub("/.*", "", $2); print $2; exit}')
gmediarender -f "CI TV" -I "$IFACE" -p $TV_PORT --gstout-videosink fakesink --gstout-audiosink fakesink \
    --logfile "$TMP/gmr.log" &
GMR=$!
DESC=
for _ in $(seq 1 20); do
    for path in /description.xml /; do
        if curl -s -m 2 "http://$HOST_IP:$TV_PORT$path" | grep -q 'MediaRenderer'; then DESC="http://$HOST_IP:$TV_PORT$path"; break 2; fi
    done
    sleep 1
done
[ -n "$DESC" ] || fail "gmediarender didn't start"
CONTROL=$(python3 - "$DESC" <<'PY'
import re, sys, urllib.parse, urllib.request
d = urllib.request.urlopen(sys.argv[1], timeout=5).read().decode()
for svc in re.findall(r'<service>(.*?)</service>', d, re.S):
    if 'AVTransport' in svc:
        print(urllib.parse.urljoin(sys.argv[1], re.search(r'<controlURL>\s*(.*?)\s*</controlURL>', svc).group(1)))
PY
)
[ -n "$CONTROL" ] || fail "no AVTransport in gmediarender's description"
pass "gmediarender answers at $DESC"

state() {
    curl -s -m 5 -X POST "$CONTROL" -H 'Content-Type: text/xml; charset="utf-8"' \
        -H 'SOAPAction: "urn:schemas-upnp-org:service:AVTransport:1#GetTransportInfo"' \
        --data '<?xml version="1.0"?><s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/"><s:Body><u:GetTransportInfo xmlns:u="urn:schemas-upnp-org:service:AVTransport:1"><InstanceID>0</InstanceID></u:GetTransportInfo></s:Body></s:Envelope>' \
        | grep -o '<CurrentTransportState>[A-Z_]*' | cut -d'>' -f2
}

# The stream address Miroir gives is the emulator's own: send it to the adb forward
adb forward tcp:$LOCAL tcp:8080 >/dev/null
sudo sysctl -qw net.ipv4.conf.all.route_localnet=1
NAT="-d 10.0.2.0/24 -p tcp --dport 8080 -j DNAT --to-destination 127.0.0.1:$LOCAL"
# shellcheck disable=SC2086 # the rule is words
sudo iptables -t nat -A OUTPUT $NAT

# Casting is locked over adb unless the app allows it: allowed here, with sound
adb shell am force-stop "$PKG"
adb shell "run-as $PKG sh -c 'cat shared_prefs/miroir_settings.xml 2>/dev/null'" > "$TMP/prefs.xml" || true
PREFS_SAVED=1
adb shell "run-as $PKG sh -c 'mkdir -p shared_prefs && cat > shared_prefs/miroir_settings.xml'" <<'PREFS'
<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map>
    <boolean name="adb_protection" value="true" />
    <boolean name="audio_enabled" value="true" />
</map>
PREFS
adb shell appops set "$PKG" PROJECT_MEDIA allow
adb logcat -c
adb shell am start -W -n "$PKG/$ACT" -a com.miroir.CAST --es dlna "$DESC" >/dev/null

got=
for _ in $(seq 1 45); do
    got=$(state || true)
    [ "$got" = PLAYING ] && break
    sleep 1
done
[ "$got" = PLAYING ] || fail "gmediarender never played (last state: ${got:-none})"
adb logcat -d -s ErrorReporter | grep -q 'Playing on CI TV' || fail "the app doesn't name the TV"
adb logcat -d -s ErrorReporter | grep -q 'Live MP4 client connected (mp4a' || fail "the TV didn't get the MP4 with sound"
pass "Miroir plays on the DLNA player, picture and AAC sound" dlna mp4 h264 aac

sleep 10
[ "$(state || true)" = PLAYING ] || fail "the DLNA player stopped within 10 s: $(state || true)"
grep -qiE 'error' "$TMP/gmr.log" && grep -iE 'error' "$TMP/gmr.log" | head -5
pass "and keeps playing" dlna

adb shell am start -W -n "$PKG/$ACT" -a com.miroir.CAST_STOP >/dev/null
got=
for _ in $(seq 1 10); do
    got=$(state || true)
    [ "$got" = STOPPED ] && break
    sleep 1
done
[ "$got" = STOPPED ] || fail "CAST_STOP left the DLNA player $got"
pass "CAST_STOP stops it" dlna

adb shell am start -W -n "$PKG/$ACT" -a com.miroir.STOP_STREAM >/dev/null
echo "All DLNA checks passed"
