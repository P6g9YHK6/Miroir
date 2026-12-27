#!/usr/bin/env bash
# Sound for the device tests, sourced after PKG, BASE, TMP, fail, pass and keep are set.
# Android 10 and later: the debug build's test tone (0.3 s beeps each second) must reach /audio,
# with silence between beeps. Android 9 can't record what plays: Miroir falls back to the microphone
# (which hears nothing on an emulator) and Light, without one, must say so with a 501.
type keep >/dev/null 2>&1 || keep() { [ -z "$OUT" ] || cp "$1" "$OUT/$2"; }

check_sound() {
    local q=${1:-} sdk
    sdk=$(adb shell getprop ro.build.version.sdk | tr -d '\r')
    if [ "$sdk" -lt 29 ]; then
        local code
        code=$(curl -s -m 3 -o /dev/null -w '%{http_code}' "$BASE/audio$q") || true
        if [ "$PKG" != "${PKG%.light*}" ] || ! adb shell pm has-feature android.hardware.microphone | grep -q true; then
            [ "$code" = 501 ] || fail "/audio returned $code on API $sdk, which can't record what plays (expected 501)"
            pass "no sound on API $sdk, and /audio says so (501)"
        else
            # curl gives up after 3 s on a stream that keeps going: 200 is the status it saw
            [ "$code" = 200 ] || fail "/audio returned $code on API $sdk with a microphone (expected 200)"
            pass "the microphone stands in for what plays on API $sdk"
        fi
        return
    fi
    local hdr rate ch bits
    hdr=$(curl -s -m 2 -D - -o /dev/null "$BASE/audio$q" | tr -d '\r') || true
    rate=$(printf '%s\n' "$hdr" | sed -n 's/^X-Audio-SampleRate: //Ip')
    ch=$(printf '%s\n' "$hdr" | sed -n 's/^X-Audio-Channels: //Ip')
    bits=$(printf '%s\n' "$hdr" | sed -n 's/^X-Audio-Bits: //Ip')
    [ -n "$rate" ] || fail "/audio sent no format headers on API $sdk"
    # Twice at most: a busy emulator can be slow to start the tone or the capture
    local try
    for try in 1 2; do
        if record_tone "$rate" "$ch" "$bits" "$q"; then
            pass "the sound of what plays reaches /audio: beeps, with silence between"
            return
        fi
    done
    fail "the sound of what plays didn't reach /audio (see sound1.raw and sound2.raw)"
}

record_tone() {
    local rate=$1 ch=$2 bits=$3 q=$4
    rm -f "$TMP/sound.raw"
    timeout 9 curl -s -N "$BASE/audio$q" -o "$TMP/sound.raw" &
    local cpid=$!
    sleep 1
    adb shell am broadcast -n "$PKG/com.miroir.TestTone" --ei seconds 5 >/dev/null
    wait $cpid || true
    keep "$TMP/sound.raw" "sound$try.raw"
    python3 - "$TMP/sound.raw" "$rate" "$ch" "$bits" <<'PY' && return 0
import array, sys
path, rate, ch, bits = sys.argv[1], int(sys.argv[2]), int(sys.argv[3]), int(sys.argv[4])
data = open(path, 'rb').read()
if bits == 16:
    a = array.array('h', data[:len(data) // 2 * 2]); full = 32768
elif bits == 32:
    a = array.array('f', data[:len(data) // 4 * 4]); full = 1.0
else:
    a = array.array('B', data); a = array.array('h', [(x - 128) * 256 for x in a]); full = 32768
win = rate * ch // 10
peaks = [max((abs(x) for x in a[i:i + win]), default=0) / full for i in range(0, len(a) - win + 1, win)]
loud = sum(p > 0.2 for p in peaks); quiet = sum(p < 0.01 for p in peaks)
print(f"     {len(peaks) / 10:.1f} s of sound: {loud} loud and {quiet} quiet tenths")
# 5 beeps of 0.3 s: about 15 loud tenths, and the gaps between them quiet
sys.exit(0 if loud >= 8 and quiet >= 8 else 1)
PY
    return 1
}
