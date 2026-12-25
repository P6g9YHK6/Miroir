# Miroir over ADB

Everything Miroir can do, and every setting it keeps, can be done from a computer with `adb`. This page lists all of it, with ready-made combinations at the end.

## How

Every command is `adb shell am start -n com.miroir/.MainActivity -a com.miroir.<ACTION>`. Apps on the phone (Tasker, Automate, launcher shortcuts) can send the same actions.

For a debug build, the package is `com.miroir.debug` and the class keeps its full name:

```bash
adb shell am start -n com.miroir.debug/com.miroir.MainActivity -a com.miroir.SET --es fps 30
```

It opens Miroir's screen, as a tap on its icon would.

## Protection is locked until you allow it

Any app on the phone can send these commands, so the settings that decide who can watch and control the phone are locked by default: `auth`, `pin`, `user`, `password`, `https`, `control`, `share_diagnostics`, `networks`, `internet` and `front_app`. Sent while locked, they are left alone and the phone says so.

To change them over ADB, turn on **Settings → Network → Protection over ADB** in the app. That switch has no ADB key on purpose: otherwise any app could turn it on. `control off` and `CONTROL_OFF` always work, since they only take control away.

## Skip the screen capture prompt

Once, and Miroir starts without asking (undo with `default`):

```bash
adb shell appops set com.miroir PROJECT_MEDIA allow
```

## Actions

| Action | Does | Launcher shortcut |
| --- | --- | --- |
| `SET` | Change settings, see below | |
| `START_STREAM` / `STOP_STREAM` | Start or stop the stream | yes |
| `PAUSE_STREAM` / `RESUME_STREAM` / `TOGGLE_PAUSE` | Pause viewers on the pause card, and back | `TOGGLE_PAUSE` |
| `SHOW_QR` | Show the QR code, starting the stream first if needed | yes |
| `CAMERA_INSTEAD` / `CAMERA_OVER` / `CAMERA_OFF` | Stream a camera instead of the screen, on top of it, or not, and start. Optional `--es lens`, `--es corner`, `--es size`, `--es turn`, with the values of `camera_lens` and the others below | `CAMERA_INSTEAD` |
| `AUTO_QUALITY` | Adjust the quality to the viewers; `--ez on false` turns it off | |
| `CONTROL_OFF` | Take remote control away | |
| `PRESET_PRESENTATION` / `PRESET_GAMING` / `PRESET_DASHBOARD` / `PRESET_LOW_BANDWIDTH` | Apply a preset and start | yes |
| `PRESET_EINK` | The E-ink reader preset (gray, MJPEG, a frame every 2 s, 75%, muted) and start; not in Light | yes |
| `PRESET_MUSIC` | The Music preset (sound only, Opus, 48 kHz stereo) and start; Android 10 and later | yes |

## Settings: `com.miroir.SET`

Give any number of settings in one go. Each is checked, saved, shown in the app, and applied right away to a running stream (or to the next one). A value that doesn't fit is skipped, the others still go through, and the phone says which were not changed.

Values can be sent as `--es` (text), `--ei` (number) or `--ez` (true or false): `--ei fps 30` and `--es fps 30` do the same. For on and off, `true`, `false`, `on`, `off`, `1` and `0` all work.

```bash
adb shell am start -n com.miroir/.MainActivity -a com.miroir.SET --es codec h264 --ei fps 30 --es percent 75
```

### Picture

| Key | Values | Note |
| --- | --- | --- |
| `codec` | `mjpeg`, `h264` | The video format |
| `h264_profile` | `auto`, `baseline`, `main`, `high` | The H.264 profile asked of the encoder. `auto` is the phone's own; one its encoder doesn't offer is refused. Pick `baseline` for an NVR or player that shows nothing |
| `fps` | `0.01` to `120` | Frames a second. Below 1 is for e-ink with MJPEG: `--es fps 0.2` sends a frame every 5 s. H.264 stays at 1, as players and NVRs need a steady stream. Auto quality leaves it as set |
| `quality` | `10` to `100` | MJPEG's sharpness; for H.264, its bitrate |
| `percent` | `10` to `100` | Size as a share of the screen (also switches to %) |
| `size` | `WIDTHxHEIGHT`, from 144 to 3840 | Size in pixels (also switches to pixels). Odd numbers go down by one |
| `exact` | `true`, `false` | With `size`: stream that very size, rather than fit the phone's shape inside it |
| `auto_quality` | `true`, `false` | Adjust to the viewers |
| `auto_locks` | `none`, or a list of `quality`, `size`, `fps` such as `size,fps` | What auto quality leaves as set |

### Sound

| Key | Values |
| --- | --- |
| `audio` | `true`, `false` |
| `audio_codec` | `pcm`, `opus` |
| `sample_rate` | `16000`, `22050`, `44100`, `48000` |
| `channels` | `1`, `2` |
| `encoding` | `16bit`, `8bit`, `float` |

### Camera

| Key | Values |
| --- | --- |
| `camera` | `off`, `instead`, `over` (doesn't start the stream, unlike the `CAMERA_*` actions) |
| `camera_lens` | `front`, `back`, or a lens's name as the app lists them |
| `camera_corner` | `top_left`, `top_right`, `bottom_left`, `bottom_right` |
| `camera_size` | `small`, `medium`, `large` |
| `camera_turn` | `auto`, `0`, `90`, `180`, `270` |
| `camera_second` | `true`, `false`: the other side's camera too, in the same picture (default `false`) |
| `camera_layout` | `bubble`, `side`, `stack`: how two cameras share the picture when the camera replaces the screen (default `bubble`) |
| `camera_swap` | `true`: the second camera becomes the main one |

### Network and app

| Key | Values | Note |
| --- | --- | --- |
| `port` | `1` to `65535` | |
| `mdns` | `true`, `false` | Answer `miroir.local` |
| `boot` | `true`, `false` | Start the stream when the phone starts. Unattended with the camera instead of the screen, once **Display over other apps** is allowed in Android's settings; otherwise a notification to tap. Not in Light |
| `rtsp` | `true`, `false` | RTSP for NVRs at `rtsp://<phone>:<port>/live`, on the web port. Puts the stream in H.264 |
| `onvif` | `true`, `false` | NVRs and camera apps find the phone by themselves (ONVIF) |
| `motion` | `true`, `false` | Motion detection for NVRs and Home Assistant (needs `onvif`) |
| `motion_sensitivity` | `1` to `100` | Higher catches smaller moves. Default `50` |
| `motion_hold` | `1` to `600` | Seconds motion stays on after the last move. Default `5` |
| `nvr_control` | `true`, `false` | Let the NVR control flashlight, zoom, focus, date stamp and restart. Default `true` |
| `timestamp` | `true`, `false` | Date and time in the picture |
| `crop` | `off`, or `LEFT,TOP,RIGHT,BOTTOM` in percent, such as `0,4,0,6`, or `0,0,50,0` for the left half | Leave out the screen's edges, as the phone is turned now; at least 10% stays across and down. Not in Light |
| `grayscale` | `true`, `false` | The whole picture in gray, as an e-ink screen shows it, with less data. Not in Light |
| `flip` | `none`, `horizontal`, `vertical` | Mirror the picture left to right, or turn it upside down, for a head-up display reflected in a windshield. Remote control follows it; the date stamp stays readable. Not in Light |
| `sound_only` | `true`, `false` | Stream the phone's sound without the picture, to listen on other devices; turns the sound on. The picture paths answer 503 and RTSP has only the audio track. Android 10 and later |
| `av_mode` | `sync`, `low_delay` (default) | With H.264 and sound: `sync` plays both in one player on the viewer page (`/live.mp4`), in step, with picture-in-picture and lock-screen controls; `low_delay` uses the fastest player for each, the sound apart, and over HTTPS 100 to 200 ms sooner. Open pages switch at once |
| `keep_awake` | `true`, `false` | Keep the phone awake while streaming |
| `auto_restart` | `true`, `false` | Start again when the system ends the stream |
| `theme` | `system`, `light`, `dark`, `black`, `contrast`, `you` | `you` needs Android 12 |

### Protection: locked until allowed in the app

| Key | Values | Note |
| --- | --- | --- |
| `auth` | `none`, `pin`, `password` | Who can watch |
| `pin` | six digits, or `new` for a random one | |
| `user` | a name, without `:` | For `password` |
| `password` | a password without `:`, or `new` for a random one | For `password`; as typed, capitals kept |
| `https` | `true`, `false` | |
| `control` | `off`, `ask`, `anyone` | Remote control. `off` also works from any app, as `CONTROL_OFF` |
| `share_diagnostics` | `true`, `false` | Send the phone's battery, heat, Wi-Fi and who is watching to viewers |
| `front_app` | `true`, `false` | Show the app in front to viewers, in their tab and media notification. Default `false` (not in Light) |
| `networks` | `wifi`, `ethernet`, `hotspot`, `vpn`, `mobile`, `other`, comma separated, or `all` | Networks viewers can come in through. Default all but `mobile`; at least one |
| `internet` | `true`, `false` | Let viewers in from public internet addresses, not just your own networks. Default `false` |

Not over ADB: importing a certificate (it needs Android's file picker) and pairing wireless debugging (it needs the code on screen).

## Combinations

**Home Assistant or OctoPrint camera:** MJPEG, steady and light, PIN off as it stays on your network (needs Protection over ADB).

```bash
adb shell am start -n com.miroir/.MainActivity -a com.miroir.SET --es codec mjpeg --ei fps 10 --ei quality 60 --es percent 50 --ez audio false --es auth none
adb shell am start -n com.miroir/.MainActivity -a com.miroir.START_STREAM
```

**NVR (Frigate, Scrypted, Blue Iris):** an exact 1280x720 over RTSP from the back camera, found through ONVIF.

```bash
adb shell am start -n com.miroir/.MainActivity -a com.miroir.SET --ez rtsp true --ez onvif true --ei fps 15 --es size 1280x720 --ez exact true --ez audio false --es camera instead --es camera_lens back --es camera_turn 0 --ez auto_restart true
adb shell am start -n com.miroir/.MainActivity -a com.miroir.START_STREAM
```

**Smooth game over the network:** H.264 at 60, auto quality free to lower the size but not the frame rate.

```bash
adb shell am start -n com.miroir/.MainActivity -a com.miroir.SET --es codec h264 --ei fps 60 --es percent 100 --ez auto_quality true --es auto_locks fps --es audio_codec opus
```

**Presentation with your face in the corner:**

```bash
adb shell am start -n com.miroir/.MainActivity -a com.miroir.SET --es codec mjpeg --ei fps 15 --ei quality 90 --es camera over --es camera_lens front --es camera_corner bottom_right --es camera_size small
```

**Slow connection:**

```bash
adb shell am start -n com.miroir/.MainActivity -a com.miroir.SET --ei fps 8 --ei quality 40 --es percent 40 --ez auto_quality true --es auto_locks none --es audio_codec opus --ei sample_rate 16000 --ei channels 1
```

**Locked down:** password, HTTPS, no remote control, nothing shared (needs Protection over ADB).

```bash
adb shell am start -n com.miroir/.MainActivity -a com.miroir.SET --es auth password --es user viewer --es password new --ez https true --es control off --ez share_diagnostics false --ez mdns false
```

**Help someone from afar:** a fresh PIN, remote control on request, diagnostics shared (needs Protection over ADB).

```bash
adb shell am start -n com.miroir/.MainActivity -a com.miroir.SET --es auth pin --es pin new --es control ask --ez share_diagnostics true
adb shell am start -n com.miroir/.MainActivity -a com.miroir.SHOW_QR
```

**Wall display that runs for days:** the capture prompt skipped once, then a stream that comes back on its own.

```bash
adb shell appops set com.miroir PROJECT_MEDIA allow
adb shell am start -n com.miroir/.MainActivity -a com.miroir.SET --ez auto_restart true --ez keep_awake true --es theme black
adb shell am start -n com.miroir/.MainActivity -a com.miroir.START_STREAM
```

**Another port, after something else took 8080:**

```bash
adb shell am start -n com.miroir/.MainActivity -a com.miroir.SET --ei port 8443
```

**Pause for a moment, then back:**

```bash
adb shell am start -n com.miroir/.MainActivity -a com.miroir.PAUSE_STREAM
adb shell am start -n com.miroir/.MainActivity -a com.miroir.RESUME_STREAM
```
