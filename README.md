<p align="center">
  <img src="graphics/icon.svg" width="128" height="128" alt="Miroir logo" />
</p>

# Miroir

[![CI](https://github.com/P6g9YHK6/Miroir/actions/workflows/build.yml/badge.svg)](https://github.com/P6g9YHK6/Miroir/actions/workflows/build.yml)
[![F-Droid](https://img.shields.io/badge/dynamic/json?url=https%3A%2F%2Ff-droid.org%2Fapi%2Fv1%2Fpackages%2Fcom.miroir&query=%24.packages%5B0%5D.versionName&label=F-Droid&logo=f-droid)](https://f-droid.org/packages/com.miroir/)
[![GitHub release](https://img.shields.io/github/v/release/P6g9YHK6/Miroir)](https://github.com/P6g9YHK6/Miroir/releases/latest)
![Android 6.0+](https://img.shields.io/badge/Android-6.0%2B-3DDC84?logo=android&logoColor=white)
[![License](https://img.shields.io/github/license/P6g9YHK6/Miroir)](LICENSE)

*Miroir, miroir, on the wall, stream my screen to one and all.*

<p align="center">
  <a href="https://f-droid.org/packages/com.miroir/"><img src="https://f-droid.org/badge/get-it-on.png" alt="Get it on F-Droid" height="80" /></a>
  <a href="https://github.com/P6g9YHK6/Miroir/releases/latest"><img src="https://raw.githubusercontent.com/Kunzisoft/Github-badge/main/get-it-on-github.png" alt="Get it on GitHub" height="80" /></a>
  <a href="https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https://github.com/P6g9YHK6/Miroir"><img src="https://raw.githubusercontent.com/ImranR98/Obtainium/main/assets/graphics/badge_obtainium.png" alt="Get it on Obtainium" height="80" /></a>
</p>

An Android phone's screen and sound in any browser on the same network, with remote control if allowed. No account, no cloud, nothing to install on the other side. **[Website](https://p6g9yhk6.github.io/Miroir/)**

<p align="center">
  <img src="graphics/hero.png" alt="A phone showing a mountain lake, and a browser at miroir.local:8080 showing the same picture live" />
</p>

<p align="center">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/03-app-home.png" width="24%" alt="The start page: what is shared, who can watch, and the Start button" />
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/01-app-live.png" width="24%" alt="Streaming live: the code to scan, the address and the PIN, with one person watching" />
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/04-app-settings.png" width="24%" alt="The settings list" />
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/08-app-dark.png" width="24%" alt="Streaming in the dark theme" />
</p>

## Quick start

1. Pick a preset and tap **Start streaming**
2. On another device, scan the code or open `http://miroir.local:8080` and type the PIN

Releases have `Miroir-<version>.apk` (every phone), `-arm64-v8a.apk` (half the size, most phones) and **Miroir Light** (a third of the size, for weak phones: screen, sound, PIN and presets only).

## Features

- Screen and sound in any browser; MJPEG and PCM by default, H.264 and Opus to save data, H.265 as a plugin. The sound is what the phone plays (Android 10+), the microphone, or both
- Only local networks can watch by default; PIN or password, HTTPS with a self-signed or imported certificate
- 480p to 1080p or 50 to 100 %, up to 120 fps or down to a frame every few seconds for e-ink
- Video and Audio composers: mods in any order, as often as needed. Crop, grayscale, flip, turn, date stamp, text, camera bubble; equalizer, leveler, noise gate, mono, balance, volume, sound delay, microphone
- Presets, auto quality, picture and sound in sync, sound only
- Remote control, keyboard shortcuts, headset view (Cardboard) in the page
- Runs on Android TV, worked with the remote; **Play on a TV** sends to Chromecast, Google TV (without Google's libraries) and DLNA TVs (tested with Kodi)
- Camera instead of or on top of the screen, both cameras at once, its light from the app or the notification, starts after a power cut
- RTSP, ONVIF, motion detection and a date stamp for NVRs and Home Assistant; with nobody watching, motion detection rests the encoder
- HLS at `/live.m3u8`; pushes to RTMP (YouTube, Twitch, MediaMTX, rtmps:// too), WHIP (WebRTC) and SRT (plugin)
- Plugins from signed repositories: H.265, SRT, Pixelate, Voice changer
- Diagnostics: last-minute graphs, viewers, event log, sync and smoothness tests; About with links and licences
- Quick Settings tile, launcher shortcuts, and every setting over [ADB](ADB_Shortcuts.md)

## Remote control

<p align="center">
  <img src="graphics/viewer-control.png" width="80%" alt="The stream page while controlling the phone, with the control buttons under the picture" />
</p>

Turn it on under **Where the stream goes → Browsers → Remote control**, then allow one of these:

| | Accessibility | Wireless debugging |
| --- | --- | --- |
| Touch, typing, Back, Home, Recents, volume | Yes | Yes |
| Shortcuts, copy, rotate, power, screen off | | Yes |
| Needs | Android 7+ | Android 11+, one-time pairing |

Over plain HTTP, typing can be read on the network: use HTTPS for passwords.

### Viewer shortcuts

| Key | Does | Key (Alt+Shift while controlling) | Does |
| --- | --- | --- | --- |
| C | Control | B, H, A | Back, Home, Recents |
| M | Mute | N | Notifications |
| S | Snapshot | ↑ ↓ | Volume |
| F | Fullscreen | R | Rotate |
| O | Settings | X, P | Screen off, power |
| D | Diagnostics | K | Keyboard |
| G | Headset view | I | Picture-in-picture |

The media Play/Pause key pauses this viewer.

## On a TV

<p align="center">
  <img src="fastlane/metadata/android/en-US/images/tvScreenshots/01-tv-live.png" width="80%" alt="Miroir live on a TV: the address and its QR code, the number of viewers, and Stop with the remote's focus on it" />
</p>

Same APK on Android TV and Google TV, worked with the remote. Viewers in control get a remote pad. Dolby and DTS sound can't be captured: set the TV to stereo or PCM.

## Camera and NVRs

Stream a camera instead of the screen or in a corner of it, one or both sides. For other tools, use `http://miroir.local:8080/stream` (add `?pin=`) or `/snapshot.jpg`; turn on RTSP or ONVIF for NVRs and Home Assistant (its ONVIF setup needs H.264). The map below shows each address and what plays it.

With a PIN, the user name is anything and the PIN is the password. **Start when the phone starts** brings the camera back after a power cut.

## What plays what

<a href="https://p6g9yhk6.github.io/Miroir/#built"><img src="site/modules.svg" alt="What Miroir is built from: sources, mods, codecs, formats with their addresses, targets, and the apps each works with"></a>

Drawn from the code by a test, so it can't drift. Solid boxes are modules. [Miroir Light](site/modules-light.svg) has its own map. Hover it on the [site](https://p6g9yhk6.github.io/Miroir/#built).

## Troubleshooting

- No page: same network? Try an IP address from **Not opening? Other addresses**; a VPN may block it
- No sound: Android 10+ for what the phone plays (the microphone works on any), a click on the page, and some apps block capture. Hold **Diagnostics → Sound and picture in sync** while streaming: viewers should hear a beep each time the corner number changes
- Jumpy picture: open **Diagnostics → Smooth picture** while streaming: the bar should glide on viewers, with no jumps or stops
- Nothing over RTSP: pick **Baseline** under Picture → Profile
- "421 Misdirected Request": without a PIN or password, Miroir answers only to its address, `miroir.local` or a local name (`.lan`, `.home.arpa`, `.internal`, `.ts.net`), so other websites can't read the stream. Set a PIN to use another name, such as through a reverse proxy
- Skip the capture prompt for good: `adb shell appops set com.miroir PROJECT_MEDIA allow`

## Permissions

| Permission | Why |
| --- | --- |
| Foreground service, notifications | Stream in the background, with its controls |
| Internet, network and Wi-Fi state, multicast | Serve the stream, push it to servers, get plugins, find the address, answer `miroir.local` |
| Microphone (optional) | Capture the sound the phone plays, or record with the microphone |
| Camera (optional) | Camera streaming |
| Wake lock | Keep the screen on |
| Start at boot, display over apps (optional) | Start after a power cut |
| Accessibility service (optional) | Remote control; sends touches and text, reads only the app title if allowed ([more](ACCESSIBILITY.md#the-accessibility-permission)) |
| Wireless debugging, secure settings (optional) | The other way to remote control |

## To do

- Profiles: saved settings as home screen presets that can be unselected ([#33](https://github.com/P6g9YHK6/Miroir/issues/33))
- A quick switch between screen and camera, and front and back camera, on the home or streaming screen ([#33](https://github.com/P6g9YHK6/Miroir/issues/33))

## Build

```bash
./gradlew assembleFullDebug   # or assembleLightDebug; JDK 21, Android SDK 36
./gradlew testFullDebugUnitTest testLightDebugUnitTest lintFullDebug lintLightDebug
scripts/device-smoke-test.sh  # on a phone or emulator
```

CI tests every push on emulators, measures it ([PERFORMANCE.md](PERFORMANCE.md)) and releases `main`. See [CONTRIBUTING.md](CONTRIBUTING.md), [SECURITY.md](SECURITY.md), [ACCESSIBILITY.md](ACCESSIBILITY.md).

[Sponsor on GitHub](https://github.com/sponsors/P6g9YHK6) if Miroir is useful.

## License

[MPL-2.0](LICENSE)
