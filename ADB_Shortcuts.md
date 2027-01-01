# Miroir over ADB

```bash
adb shell am start -n com.miroir/.MainActivity -a com.miroir.<ACTION>    # debug: com.miroir.debug/com.miroir.MainActivity
adb shell appops set com.miroir PROJECT_MEDIA allow                      # skip the capture prompt for good (undo: default)
```

Apps on the phone (Tasker, launcher shortcuts) can send the same actions. Settings that decide who can watch or control are locked until **Network → Protection over ADB** is on in the app.

## Actions

| Action | Does |
| --- | --- |
| `SET` | Change settings (below) |
| `START_STREAM`, `STOP_STREAM` | Start, stop |
| `PAUSE_STREAM`, `RESUME_STREAM`, `TOGGLE_PAUSE` | Pause viewers, resume |
| `SHOW_QR` | Show the QR code, starting if needed |
| `CAMERA_INSTEAD`, `CAMERA_OVER`, `CAMERA_OFF` | Camera as the source, a bubble over the screen, or neither, and start; optional `--es lens`, `corner`, `size`, `turn` (as below) |
| `AUTO_QUALITY` | Auto quality on (`--ez on false`: off) |
| `CONTROL_OFF` | End remote control (always allowed) |
| `PRESET_PRESENTATION`, `PRESET_GAMING`, `PRESET_DASHBOARD`, `PRESET_LOW_BANDWIDTH`, `PRESET_EINK`, `PRESET_MUSIC` | Apply a preset and start |
| `CAST` | Play on a TV, starting if needed: Cast `--es tv 192.168.1.20`, DLNA `--es dlna http://192.168.1.37:1497/` (its description URL) (locked) |
| `CAST_STOP` | Stop every TV (always allowed) |

## Settings: `SET`

Any number at once, as `--es`, `--ei` or `--ez`; booleans take `true`/`false`/`on`/`off`/`1`/`0`. Bad values are skipped and reported.

```bash
adb shell am start -n com.miroir/.MainActivity -a com.miroir.SET --es codec h264 --ei fps 30 --es percent 75
```

| Key | Values |
| --- | --- |
| `codec` | `mjpeg`, `h264`, `h265` (with the H.265 plugin, on phones that encode it) |
| `h264_profile` | `auto`, `baseline`, `main`, `high` |
| `fps` | `0.01` to `120` (below 1: MJPEG only) |
| `quality` | `10` to `100` |
| `percent` | `10` to `100` |
| `size` | `WIDTHxHEIGHT`, 144 to 3840 |
| `exact` | bool: stream that very size |
| `auto_quality` | bool |
| `auto_locks` | `none`, or `quality,size,fps` |
| `fit_viewer` | bool: with auto quality in MJPEG, no bigger than the largest viewer window |
| `audio` | bool: `false` is the sound's None, `true` the last source picked; refused while the picture is None |
| `audio_codec` | `pcm`, `opus` |
| `sample_rate` | `16000`, `22050`, `44100`, `48000` |
| `channels` | `1`, `2` |
| `encoding` | `16bit`, `8bit`, `float` |
| `sound_only` | bool: `true` is the picture's None (sound alone), `false` the screen again; refused while the sound is None |
| `sound_source` | `phone` (or `apps`) or `mic`: the source alone, the audio chain is left as it is. To mix the microphone in, add a `mic` step with `audio_mods` (full Miroir; before Android 10, the microphone only) |
| `audio_mods` | the audio composer's whole chain, top to bottom, JSON: `[{"kind":"volume","set":"0"},{"kind":"mic","set":"100"}]` for the microphone alone. Kinds: `eq` (`voice`, `music`, `bass`, `custom a,b,c,d,e`), `volume` and `mic` (percent, 0 to 200), `leveler` (`light`, `medium`, `strong`), `gate` (threshold in dB, -80 to -10), `delay` (ms the sound is held back, 0 to 1000), `balance` (-100 left to 100 right), `mono` (no setting), `source` (the phone's sound, first when left out: steps above it work on what's there before it) (full Miroir) |
| `eq` | `off`, `voice`, `music`, `bass`, `custom`: the first equalizer of the chain, added if there's none; `off` turns them all off |
| `eq_bands` | five dB from -12 to 12 for `custom`, 60 Hz to 14 kHz: `2,0,-1,3,1` |
| `av_mode` | `sync`, `low_delay` |
| `camera` | `off`, `instead` (the camera as the source), `over` (turns on the first camera bubble in the video composer, or adds one first; `off` turns the bubbles off) |
| `camera_lens` | `front`, `back`, or a lens name |
| `camera_corner` | `top_left`, `top_right`, `bottom_left`, `bottom_right`: the first bubble's |
| `camera_size` | `small`, `medium`, `large`, as `camera_corner` |
| `camera_turn` | `90`, `180`, `270`: the first turn step, added first when there's none; `0` takes them away |
| `camera_swap` | `true` |
| `crop` | `off`, or `LEFT,TOP,RIGHT,BOTTOM` in percent: the first crop step, added first in the chain when there's none; `off` turns them off (full Miroir) |
| `video_mods` | the video composer's whole chain, top to bottom, JSON: `[{"kind":"flip","set":"horizontal"},{"kind":"stamp","set":"tl Front door"}]`. Kinds: `stamp` (`bl`, `br`, `tl`, `tr`, then words), `text` (`tl`, `tr`, `bl`, `br`, then `small`, `medium`, `large`, then words), `gray`, `flip` (`horizontal`, `vertical`), `crop` (`LEFT,TOP,RIGHT,BOTTOM` percent, cuts everything above it), `turn` (`90`, `180`, `270` clockwise, turns everything above it), `bubble` (a corner, a size, `main` or `second`, and a turn `0` to `270` or none to follow the phone, in any order; a `second` one opens the second camera), `source` (the screen or camera, first when left out: it covers everything above it) |
| `grayscale` | bool: the first gray step, as `eq` |
| `flip` | `none`, `horizontal`, `vertical`: the first flip step, as `eq` |
| `port` | `1` to `65535` |
| `mdns` | bool |
| `boot` | bool |
| `browsers` | bool: off, nobody can open the viewer page |
| `direct_links` | bool: off, apps can't open `/stream`, `/snapshot.jpg`, `/video.mp4`, `/live.mp4`, `/audio` themselves |
| `rtsp` | bool |
| `onvif` | bool |
| `whip` | bool: pushes to the WebRTC server while streaming; needs `whip_url` (full Miroir) |
| `motion` | bool |
| `motion_sensitivity` | `1` to `100` |
| `motion_hold` | `1` to `600` seconds |
| `nvr_control` | bool |
| `timestamp` | bool: the first date stamp, as `eq` |
| `keep_awake` | bool |
| `auto_restart` | bool |
| `theme` | `system`, `light`, `dark`, `black`, `contrast`, `you` |

Locked until Protection over ADB is on:

| Key | Values |
| --- | --- |
| `auth` | `none`, `pin`, `password` |
| `pin` | six digits, or `new` |
| `user` | a name without `:` |
| `password` | without `:`, or `new` |
| `https` | bool |
| `control` | `off`, `ask`, `anyone` |
| `share_diagnostics` | bool |
| `front_app` | bool |
| `networks` | `wifi`, `ethernet`, `hotspot`, `vpn`, `mobile`, `other`, or `all` |
| `internet` | bool |
| `rtmp` | bool: pushes to the RTMP server while streaming; needs `rtmp_url` (full Miroir) |
| `rtmp_url` | `rtmp://` or `rtmps://` server address, such as `rtmp://a.rtmp.youtube.com/live2` |
| `rtmp_key` | the stream key, as typed; empty when it ends `rtmp_url` |
| `whip_url` | the server's WHIP endpoint, `http://` or `https://`, as given (full Miroir) |
| `whip_token` | its Bearer token, as given; empty for none. Never shown or logged |
| `push_<id>`, `push_<id>_url`, `push_<id>_key` | any push target by its id (`push_srt`, `push_rtmp_url`...): on, address and key. A plugin's push takes these alone |

## Examples

```bash
A="adb shell am start -n com.miroir/.MainActivity -a com.miroir"
$A.SET --es codec mjpeg --ei fps 10 --es percent 50 --ez audio false     # OctoPrint or Home Assistant camera
$A.SET --ez rtsp true --ez onvif true --es camera instead --es size 1280x720 --ez exact true   # NVR
$A.SET --es codec h264 --ei fps 60 --ez auto_quality true --es auto_locks fps                  # games
$A.SET --es rtmp_url rtmp://a.rtmp.youtube.com/live2 --es rtmp_key xxxx-xxxx --ez rtmp true   # YouTube Live, with Protection over ADB on
$A.SET --es whip_url https://example.com/live/whip --es whip_token T0KEN --ez whip true      # WebRTC server (Protection over ADB on)
$A.START_STREAM
```
