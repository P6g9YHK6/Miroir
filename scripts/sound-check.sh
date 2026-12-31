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
            pass "no sound on API $sdk, and /audio says so (501)" sound wav
        else
            # curl gives up after 3 s on a stream that keeps going: 200 is the status it saw
            [ "$code" = 200 ] || fail "/audio returned $code on API $sdk with a microphone (expected 200)"
            pass "the microphone stands in for what plays on API $sdk" mic wav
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
            pass "the sound of what plays reaches /audio: beeps, with silence between" sound wav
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

# Full Miroir on Android 10+: what changes the sound on its way out. Both mixes the microphone
# (silent on an emulator) with what plays, so the beeps still come through; the equalizer at
# -12 dB on every band brings them down about four times, and off brings them back.
check_sound_mods() {
    local sdk
    sdk=$(adb shell getprop ro.build.version.sdk | tr -d '\r')
    [ "$sdk" -ge 29 ] || return 0
    set_sound() { adb shell am start -W -n "$PKG/$ACT" -a com.miroir.SET "$@" >/dev/null; sleep 2; }
    local hdr rate ch bits base cut
    hdr=$(curl -s -m 2 -D - -o /dev/null "$BASE/audio" | tr -d '\r') || true
    rate=$(printf '%s\n' "$hdr" | sed -n 's/^X-Audio-SampleRate: //Ip')
    ch=$(printf '%s\n' "$hdr" | sed -n 's/^X-Audio-Channels: //Ip')
    bits=$(printf '%s\n' "$hdr" | sed -n 's/^X-Audio-Bits: //Ip')

    # Mixing the microphone in is a step of the chain; the source stays the phone's sound
    set_sound --es audio_mods "'[{\"kind\":\"mic\",\"set\":\"100\"}]'"
    if adb shell pm has-feature android.hardware.microphone | grep -q true; then
        base=$(tone_until 20 "$rate" "$ch" "$bits" mix)
        [ "${base:-0}" -ge 20 ] || fail "with the microphone mixed in, the beeps didn't come through (level ${base:-none})"
        pass "apps and microphone mixed: the beeps still come through (level $base)" sound mic wav
    fi
    set_sound --es audio_mods "'[]'"
    base=$(tone_until 20 "$rate" "$ch" "$bits" flat)
    [ "${base:-0}" -ge 20 ] || fail "no beeps to measure the equalizer with (level ${base:-none})"
    local base440
    base440=$(at_440 "$TMP/level.raw" "$rate" "$ch" "$bits")
    eq_logged() { adb logcat -d -s ErrorReporter | grep -c 'Audio mods: eq custom -12,-12,-12,-12,-12' || true; }
    local before i
    before=$(eq_logged)
    set_sound --es eq custom --es eq_bands -12,-12,-12,-12,-12
    # Measured once the sound thread has it: a slow emulator can take a few seconds
    for i in $(seq 1 20); do
        [ "$(eq_logged)" -gt "$before" ] && break
        sleep 0.5
    done
    [ "$(eq_logged)" -gt "$before" ] || fail "the equalizer setting never reached the service"
    cut=$(tone_until 1 "$rate" "$ch" "$bits" eq)
    set_sound --es eq off
    # -12 dB is a quarter; filters overlap, so anything from a sixteenth to a half passes
    [ "${cut:-0}" -gt 0 ] && [ $((cut * 2)) -le "$base" ] && [ $((cut * 16)) -ge "$base" ] \
        || fail "the equalizer at -12 dB took the beeps from $base to ${cut:-none}"
    pass "the equalizer at -12 dB lowers the beeps from $base to $cut, before any codec" eq sound wav

    # A volume at half takes the beeps to about half
    local half quiet try
    set_sound --es audio_mods "'[{\"kind\":\"volume\",\"set\":\"50\"}]'"
    for try in 1 2 3 4; do
        half=$(tone_level "$rate" "$ch" "$bits" half)
        [ "${half:-0}" -gt 0 ] && [ $((half * 3)) -le $((base * 2)) ] && break
    done
    [ "${half:-0}" -gt 0 ] && [ $((half * 3)) -le $((base * 2)) ] && [ $((half * 3)) -ge "$base" ] \
        || fail "a volume at 50% took the beeps from $base to ${half:-none}"
    pass "a volume at 50% takes the beeps from $base to $half" volume sound wav
    # The phone's sound is a step too: a volume at 0 above it silences nothing that's there yet,
    # below it the beeps are gone
    local kept gone
    set_sound --es audio_mods "'[{\"kind\":\"volume\",\"set\":\"0\"},{\"kind\":\"source\"}]'"
    kept=$(tone_until "$((base * 2 / 3))" "$rate" "$ch" "$bits" source-under-volume)
    [ $((kept * 3)) -ge $((base * 2)) ] && [ $((kept * 2)) -le $((base * 3)) ] \
        || fail "a volume at 0 above the phone's sound took the beeps from $base to ${kept:-none}"
    set_sound --es audio_mods "'[{\"kind\":\"source\"},{\"kind\":\"volume\",\"set\":\"0\"}]'"
    for try in 1 2 3 4; do
        gone=$(tone_level "$rate" "$ch" "$bits" source-over-volume)
        [ "${gone:-99}" -eq 0 ] && break
    done
    [ "${gone:-99}" -eq 0 ] || fail "a volume at 0 under the phone's sound left the beeps at ${gone:-none}"
    pass "a volume at 0 above the phone's sound keeps the beeps ($kept of $base), below it silences them ($gone)" volume sound wav
    # Beeps at a quarter: a gate at -10 dB leaves silence, at -40 dB lets them by; a strong
    # leveler lifts them toward the loud level, under its -1 dBFS ceiling
    local q gated open lev
    set_sound --es audio_mods "'[{\"kind\":\"volume\",\"set\":\"25\"}]'"
    q=$(tone_until 2 "$rate" "$ch" "$bits" quarter)
    set_sound --es audio_mods "'[{\"kind\":\"volume\",\"set\":\"25\"},{\"kind\":\"gate\",\"set\":\"-10\"}]'"
    for try in 1 2 3 4; do
        gated=$(tone_level "$rate" "$ch" "$bits" gate-shut)
        [ "${gated:-99}" -eq 0 ] && break
    done
    [ "${gated:-99}" -eq 0 ] || fail "a gate at -10 dB let beeps at $q through (level ${gated:-none})"
    set_sound --es audio_mods "'[{\"kind\":\"volume\",\"set\":\"25\"},{\"kind\":\"gate\",\"set\":\"-40\"}]'"
    open=$(tone_until "$((q / 2))" "$rate" "$ch" "$bits" gate-open)
    [ "$((open * 2))" -ge "$q" ] && [ "$open" -le "$((q * 2))" ] || fail "a gate at -40 dB took beeps at $q to ${open:-none}"
    pass "a gate at -10 dB silences beeps at $q, at -40 dB lets them by ($open)" gate sound wav
    set_sound --es audio_mods "'[{\"kind\":\"volume\",\"set\":\"25\"},{\"kind\":\"leveler\",\"set\":\"strong\"}]'"
    lev=$(tone_until "$((q * 3 / 2 + 1))" "$rate" "$ch" "$bits" leveler)
    [ "$((lev * 2))" -ge "$((q * 3))" ] && [ "$lev" -le 90 ] || fail "a strong leveler took beeps at $q to ${lev:-none} (loud level $base)"
    pass "a strong leveler lifts beeps at $q to $lev (loud level $base), without clipping" leveler sound wav
    # The phone's sound, a volume at 0, then the microphone: only the microphone is left (silent here)
    if adb shell pm has-feature android.hardware.microphone | grep -q true; then
        set_sound --es audio_mods "'[{\"kind\":\"volume\",\"set\":\"0\"},{\"kind\":\"mic\",\"set\":\"100\"}]'"
        # A real microphone hears the speaker play the beeps (28 of 48 on a Pixel at 22 of 25), so the
        # speaker goes quiet meanwhile: what plays is recorded at full volume whatever it's set to.
        # A tenth of the beeps is left at most
        # (cmd audio where there is one: Android 16 ignores media_session's)
        local most=$(( base / 10 > 2 ? base / 10 : 2 )) loud via=audio
        loud=$(adb shell cmd audio get-stream-volume 3 2>/dev/null | sed -n 's/.*-> \([0-9]*\).*/\1/p')
        if [ -z "$loud" ]; then
            via=media_session
            loud=$(adb shell cmd media_session volume --stream 3 --get 2>/dev/null | sed -n 's/.*volume is \([0-9]*\) .*/\1/p')
        fi
        media_volume() {
            if [ "$via" = audio ]; then adb shell cmd audio set-volume 3 "$1" >/dev/null 2>&1 || true
            else adb shell cmd media_session volume --stream 3 --set "$1" >/dev/null 2>&1 || true; fi
        }
        [ -z "$loud" ] || media_volume 0
        # A real microphone also hears the room: what counts is the beeps' 440 Hz, under a tenth
        local q440
        for try in 1 2 3 4; do
            quiet=$(tone_level "$rate" "$ch" "$bits" mic-alone)
            q440=$(at_440 "$TMP/level.raw" "$rate" "$ch" "$bits")
            [ "${quiet:-99}" -le "$most" ] || [ $(( ${q440:-999999} * 10 )) -le "${base440:-0}" ] && break
        done
        [ -z "$loud" ] || media_volume "$loud"
        [ "${quiet:-99}" -le "$most" ] || [ $(( ${q440:-999999} * 10 )) -le "${base440:-0}" ] || fail "after a volume at 0, the phone's beeps still came through with the microphone (level ${quiet:-none})"
        pass "a volume at 0 then the microphone leaves the microphone alone: the beeps are gone (level $quiet)" volume mic wav
    fi
    # The source alone: sound_source mic and back never touch the chain
    if adb shell pm has-feature android.hardware.microphone | grep -q true; then
        mods() { adb shell "run-as $PKG sh -c 'cat shared_prefs/miroir_settings.xml'" | grep 'name="audio_mods"'; }
        local was now
        set_sound --es audio_mods "'[{\"kind\":\"eq\",\"set\":\"voice\"}]'"
        was=$(mods)
        set_sound --es sound_source mic
        now=$(mods)
        set_sound --es sound_source apps
        [ -n "$was" ] && [ "$now" = "$was" ] || fail "sound_source mic changed the audio chain: $was became $now"
        pass "sound_source mic leaves the audio chain as it was" sound mic
    fi
    set_sound --es audio_mods "'[]'"
}

# Full Miroir on Android 10+: a delay of 500 ms moves the first beep about half a second later than
# without it; a balance at -100 leaves the right channel silent; after it, mono puts half of the
# left on both channels.
check_sound_place() {
    local sdk
    sdk=$(adb shell getprop ro.build.version.sdk | tr -d '\r')
    [ "$sdk" -ge 29 ] || return 0
    set_sound() { adb shell am start -W -n "$PKG/$ACT" -a com.miroir.SET "$@" >/dev/null; sleep 2; }
    local hdr rate ch bits plain late shift try out l r
    hdr=$(curl -s -m 2 -D - -o /dev/null "$BASE/audio" | tr -d '\r') || true
    rate=$(printf '%s\n' "$hdr" | sed -n 's/^X-Audio-SampleRate: //Ip')
    ch=$(printf '%s\n' "$hdr" | sed -n 's/^X-Audio-Channels: //Ip')
    bits=$(printf '%s\n' "$hdr" | sed -n 's/^X-Audio-Bits: //Ip')

    # The tone starts a second into each recording, give or take adb: a few tries to line up
    for try in 1 2 3; do
        set_sound --es audio_mods "'[]'"
        plain=$(tone_sides "$rate" "$ch" "$bits" undelayed | cut -d' ' -f1)
        set_sound --es audio_mods "'[{\"kind\":\"delay\",\"set\":\"500\"}]'"
        late=$(tone_sides "$rate" "$ch" "$bits" delayed | cut -d' ' -f1)
        shift=$(( ${late:--9999} - ${plain:-9999} ))
        [ "$shift" -ge 300 ] && [ "$shift" -le 800 ] && break
    done
    [ "$shift" -ge 300 ] && [ "$shift" -le 800 ] \
        || fail "a delay of 500 ms moved the first beep from ${plain:-none} to ${late:-none} ms"
    pass "a delay of 500 ms moves the first beep from $plain to $late ms" delay sound wav

    [ "$ch" -ge 2 ] || { set_sound --es audio_mods "'[]'"; return 0; }
    set_sound --es audio_mods "'[{\"kind\":\"balance\",\"set\":\"-100\"}]'"
    for try in 1 2 3; do
        out=$(tone_sides "$rate" "$ch" "$bits" left)
        l=$(echo "$out" | cut -d' ' -f2); r=$(echo "$out" | cut -d' ' -f3)
        [ "${l:-0}" -ge 20 ] && [ "${r:-99}" -le 1 ] && break
    done
    [ "${l:-0}" -ge 20 ] && [ "${r:-99}" -le 1 ] || fail "a balance at -100 left the beeps at ${l:-none} left, ${r:-none} right"
    pass "a balance at -100 keeps the left ($l) and silences the right ($r)" balance sound wav
    set_sound --es audio_mods "'[{\"kind\":\"balance\",\"set\":\"-100\"},{\"kind\":\"mono\"}]'"
    for try in 1 2 3; do
        out=$(tone_sides "$rate" "$ch" "$bits" mono)
        l=$(echo "$out" | cut -d' ' -f2); r=$(echo "$out" | cut -d' ' -f3)
        [ "${r:-0}" -ge 10 ] && [ "$l" = "$r" ] && break
    done
    [ "${r:-0}" -ge 10 ] && [ "$l" = "$r" ] || fail "mono after a balance at -100 gave ${l:-none} left, ${r:-none} right"
    pass "mono after a balance at -100 puts the same beeps on both sides ($l, $r)" mono sound wav
    set_sound --es audio_mods "'[]'"
}

# The first beep's start in ms from the stream's start, then the left and right channels'
# loudness in hundredths of full scale, as tone_level measures it
tone_sides() {
    local rate=$1 ch=$2 bits=$3 name=$4
    rm -f "$TMP/sides.raw"
    timeout 9 curl -s -N "$BASE/audio" -o "$TMP/sides.raw" &
    local cpid=$!
    sleep 1
    adb shell am broadcast -n "$PKG/com.miroir.TestTone" --ei seconds 5 >/dev/null
    wait $cpid || true
    keep "$TMP/sides.raw" "sound-$name.raw"
    python3 - "$TMP/sides.raw" "$rate" "$ch" "$bits" <<'PY'
import array, sys
path, rate, ch, bits = sys.argv[1], int(sys.argv[2]), int(sys.argv[3]), int(sys.argv[4])
data = open(path, 'rb').read()
if bits == 16:
    a = array.array('h', data[:len(data) // 2 * 2]); full = 32768
elif bits == 32:
    a = array.array('f', data[:len(data) // 4 * 4]); full = 1.0
else:
    a = array.array('B', data); a = array.array('h', [(x - 128) * 256 for x in a]); full = 32768
first = next((i // ch for i, x in enumerate(a) if abs(x) > 0.2 * full), -1)
onset = first * 1000 // rate if first >= 0 else -1
win = rate // 10
def level(c):
    s = a[c::ch]
    peaks = sorted((max((abs(x) for x in s[i:i + win]), default=0) / full for i in range(0, len(s) - win + 1, win)), reverse=True)[:12]
    return int(100 * peaks[len(peaks) // 2]) if peaks else 0
print(onset, level(0), level(min(1, ch - 1)))
PY
}

# tone_level up to three times until it reaches a least level: a switch of the sound source
# restarts the capture, and a busy emulator can be slow to start it or the tone
tone_until() {
    local least=$1 level= try
    shift
    for try in 1 2 3; do
        level=$(tone_level "$@")
        [ "${level:-0}" -ge "$least" ] && break
    done
    echo "${level:-0}"
}

# How much of the beeps' 440 Hz a recording holds (first channel, in thousandths of full scale)
at_440() {
    python3 - "$@" <<'PY'
import array, math, sys
path, rate, ch, bits = sys.argv[1], int(sys.argv[2]), int(sys.argv[3]), int(sys.argv[4])
data = open(path, 'rb').read()
if bits == 16:
    a = array.array('h', data[:len(data) // 2 * 2]); full = 32768
elif bits == 32:
    a = array.array('f', data[:len(data) // 4 * 4]); full = 1.0
else:
    a = array.array('B', data); a = array.array('h', [(x - 128) * 256 for x in a]); full = 32768
x = a[0::ch]
k = 2 * math.cos(2 * math.pi * 440 / rate); s1 = s2 = 0.0
for v in x:
    s1, s2 = v + k * s1 - s2, s1
print(int(1000 * math.sqrt(max(0.0, s1 * s1 + s2 * s2 - k * s1 * s2)) / max(1, len(x)) / full))
PY
}

# The beeps' loudness, in hundredths of full scale: the median of the loudest tenths of a second.
tone_level() {
    local rate=$1 ch=$2 bits=$3 name=$4
    rm -f "$TMP/level.raw"
    timeout 9 curl -s -N "$BASE/audio" -o "$TMP/level.raw" &
    local cpid=$!
    sleep 1
    adb shell am broadcast -n "$PKG/com.miroir.TestTone" --ei seconds 5 >/dev/null
    wait $cpid || true
    keep "$TMP/level.raw" "sound-$name.raw"
    python3 - "$TMP/level.raw" "$rate" "$ch" "$bits" <<'PY'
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
peaks = sorted((max((abs(x) for x in a[i:i + win]), default=0) / full for i in range(0, len(a) - win + 1, win)), reverse=True)
top = peaks[:12]
print(int(100 * top[len(top) // 2]) if top else 0)
PY
}

