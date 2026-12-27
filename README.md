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
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/04-app-home.png" width="24%" alt="The start page: what is shared, who can watch, and the Start button" />
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/01-app-live.png" width="24%" alt="Streaming live: the code to scan, the address and the PIN, with one person watching" />
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/05-app-settings.png" width="24%" alt="The settings list" />
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/09-app-dark.png" width="24%" alt="Streaming in the dark theme" />
</p>

## Quick start

1. Pick a preset and tap **Start streaming**
2. On another device, scan the code or open `http://miroir.local:8080` and type the PIN

Releases have `Miroir-<version>.apk` (every phone), `-arm64-v8a.apk` (half the size, most phones) and **Miroir Light** (a third of the size, for weak phones: screen, sound, PIN and presets only).

## Features

- Screen and sound (Android 10+) in any browser; MJPEG and PCM by default, H.264 and Opus to save data
- Only local networks can watch by default; PIN or password, HTTPS with a self-signed or imported certificate
- 480p to 1080p or 50 to 100 %, up to 120 fps or down to a frame every few seconds for e-ink; crop, grayscale, flip
- Presets, auto quality, picture and sound in sync, sound only
- Remote control, keyboard shortcuts, headset view (Cardboard) in the page
- Runs on Android TV, worked with the remote; plays on Chromecast, Google TV (without Google's libraries) and DLNA TVs (tested with Kodi)
- Camera instead of or on top of the screen, both cameras at once, starts after a power cut
- RTSP, ONVIF, motion detection and a date stamp for NVRs and Home Assistant
- Quick Settings tile, launcher shortcuts, and every setting over [ADB](ADB_Shortcuts.md)

## Remote control

<p align="center">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/03-viewer-control.png" width="80%" alt="The stream page while controlling the phone, with the control buttons under the picture" />
</p>

Turn it on under **Remote control**, then allow one of these:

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

Stream a camera instead of the screen or in a corner of it, one or both sides. For other tools, use `http://miroir.local:8080/stream` (add `?pin=`) or `/snapshot.jpg`.

| Tool | Add it as |
| --- | --- |
| OctoPrint, Mainsail, Fluidd | An MJPEG webcam |
| Frigate, go2rtc, Scrypted | `rtsp://miroir.local:8080/live` (turn on RTSP) |
| Blue Iris, Agent DVR, other NVRs | ONVIF, or the RTSP address |
| Home Assistant | The ONVIF integration: stream, motion, light, zoom |
| VLC | A network stream |

With a PIN, the user name is anything and the PIN is the password. **Start when the phone starts** brings the camera back after a power cut.

## Streams

| Address | What |
| --- | --- |
| `/stream` | MJPEG |
| `/video.mp4`, `/live.mp4` | H.264 in MP4, the second with sound (`?audio=aac` for Safari) |
| `/audio`, `/audio.webm` | PCM, Opus |
| `/snapshot.jpg` | A still picture |
| `rtsp://…/live` | H.264 with sound, same port |

## Troubleshooting

- No page: same network? Try an IP address from **Not opening? Other addresses**; a VPN may block it
- No sound: Android 10+, a click on the page, and some apps block capture. Hold **Diagnostics → Sound and picture in sync** while streaming: viewers should hear a beep each time the corner number changes
- Nothing over RTSP: pick **Baseline** under Picture → Profile
- Skip the capture prompt for good: `adb shell appops set com.miroir PROJECT_MEDIA allow`

## Permissions

| Permission | Why |
| --- | --- |
| Foreground service, notifications | Stream in the background, with its controls |
| Internet, network and Wi-Fi state, multicast | Serve the stream, find the address, answer `miroir.local` |
| Microphone (optional) | Capture the sound the phone plays |
| Camera (optional) | Camera streaming |
| Wake lock | Keep the screen on |
| Start at boot, display over apps (optional) | Start after a power cut |
| Accessibility service (optional) | Remote control; sends touches and text, reads only the app title if allowed ([more](ACCESSIBILITY.md#the-accessibility-permission)) |
| Wireless debugging, secure settings (optional) | The other way to remote control |

## How it's built

Miroir is a core with modules plugged in: sources, picture mods, codecs, formats and targets. Each build lists its own; dashed parts are still inside the app. Written from the code by a test.

Miroir:

<!-- modules:full -->
```mermaid
flowchart LR
    subgraph Sources
        sound
    end
    subgraph Mods
        stamp
    end
    subgraph Codecs
        h264
        opus
        aac
    end
    subgraph Formats
        mp4
    end
    subgraph Targets
        cast
        dlna
    end
    sound --> opus
    sound --> aac
    stamp -. draws on .-> h264
    h264 --> mp4
    opus --> mp4
    aac --> mp4
    mp4 -->|h264 + aac| cast
    mp4 -->|h264 + aac| dlna
    classDef app stroke-dasharray: 4 4
    class h264,aac app
```

| Target | mp4 |
|---|---|
| cast | h264 + aac |
| dlna | h264 + aac |
<!-- /modules:full -->

Miroir Light:

<!-- modules:light -->
```mermaid
flowchart LR
    subgraph Sources
        sound
    end
    subgraph Codecs
        h264
        opus
        aac
    end
    subgraph Formats
        mp4
    end
    sound --> opus
    sound --> aac
    h264 --> mp4
    opus --> mp4
    aac --> mp4
    classDef app stroke-dasharray: 4 4
    class h264,aac app
```

No target is a module yet.
<!-- /modules:light -->

## Build

```bash
./gradlew assembleFullDebug   # or assembleLightDebug; JDK 21, Android SDK 36
./gradlew testFullDebugUnitTest testLightDebugUnitTest lintFullDebug lintLightDebug
scripts/device-smoke-test.sh  # on a phone or emulator
```

CI tests every push on emulators, measures it ([PERFORMANCE.md](PERFORMANCE.md)) and releases `main`. See [CONTRIBUTING.md](CONTRIBUTING.md), [SECURITY.md](SECURITY.md), [ACCESSIBILITY.md](ACCESSIBILITY.md).

## License

[MPL-2.0](LICENSE)
