<p align="center">
  <img src="graphics/icon.svg" width="128" height="128" alt="Miroir logo" />
</p>

# Miroir

[![CI](https://github.com/P6g9YHK6/Miroir/actions/workflows/build.yml/badge.svg)](https://github.com/P6g9YHK6/Miroir/actions/workflows/build.yml)
[![F-Droid](https://img.shields.io/f-droid/v/com.miroir)](https://f-droid.org/packages/com.miroir/)
[![GitHub release](https://img.shields.io/github/v/release/P6g9YHK6/Miroir)](https://github.com/P6g9YHK6/Miroir/releases/latest)
![Android 6.0+](https://img.shields.io/badge/Android-6.0%2B-3DDC84?logo=android&logoColor=white)
[![License](https://img.shields.io/github/license/P6g9YHK6/Miroir)](LICENSE)

*Miroir, miroir, on the wall, stream my screen to one and all.*

<p align="center">
  <a href="https://f-droid.org/packages/com.miroir/"><img src="https://fdroid.gitlab.io/artwork/badge/get-it-on.png" alt="Get it on F-Droid" height="80" /></a>
  <a href="https://github.com/P6g9YHK6/Miroir/releases/latest"><img src="https://raw.githubusercontent.com/Kunzisoft/Github-badge/main/get-it-on-github.png" alt="Get it on GitHub" height="80" /></a>
  <a href="https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https://github.com/P6g9YHK6/Miroir"><img src="https://raw.githubusercontent.com/ImranR98/Obtainium/main/assets/graphics/badge_obtainium.png" alt="Get it on Obtainium" height="80" /></a>
</p>

Stream your Android screen to any browser on your local Wi-Fi. No accounts, no cloud, no cables: tap Start, share the URL, and anyone on the same network can watch.

<p align="center">
  <img src="graphics/hero.png" alt="Miroir streaming a phone screen to a browser on the same Wi-Fi" />
</p>

<p align="center">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/2.png" width="32%" alt="Home screen with presets" />
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/1.png" width="32%" alt="Streaming live with a PIN" />
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/3.png" width="32%" alt="Advanced settings" />
</p>

---

## Features

- **Video and audio** in any browser, no plugins (audio needs Android 10+)
- **Optional H.264 and Opus** for much less Wi-Fi traffic, with MJPEG and PCM still the default
- **Presets**: Presentation, Gaming, Dashboard and Low Bandwidth
- **Tunable**: 5 to 60 fps, 480p to 1080p, quality or bitrate, audio format, port
- **Pause** from the app or the notification: viewers see a "Paused" card, never your screen
- **Find it as `miroir.local`** on the network, no IP to type
- **Optional PIN or Basic Auth**, blocked for 5 minutes after 10 wrong tries, and HTTPS with a self-signed or your own certificate
- **Follows rotation and foldables**, restarts and reconnects on its own
- **Quick Settings tile** and **launcher shortcuts** to start, stop or pick a preset (also usable from ADB)
- **A viewer that gets out of the way**: controls hide while you watch; snapshot, fullscreen and mute with S, F and M
- **14 languages**: the viewer page uses the phone's language, and each viewer can pick another
- **Light on the battery**: only encodes while someone is watching
- **Local only**: no internet needed

---

## Why a browser

Miracast needs Wi-Fi Direct, which many networks block, and Chromecast needs a Google account and a network that doesn't isolate clients. Both can fail on codec negotiation with no useful error.

Miroir just runs a small HTTP server on the phone. If a device can open a web page, it can watch: a laptop on a projector, a smart TV, a wall tablet, a car browser.

> **Tesla**: the car browser refuses private IPs (`10.x`, `172.16-31.x`, `192.168.x`), so the phone needs an address outside those ranges.

---

## Usage

1. Open **Miroir** and pick a preset (or tweak the settings)
2. Tap **Start Streaming** and accept the screen capture prompt
3. Open the URL it shows, e.g. `http://192.168.1.42:8080`, in a browser on the same Wi-Fi. Most computers and phones also find it at `http://miroir.local:8080` (the address list in the app shows the exact name)

Requires Android 6.0+.

### Codecs

**Advanced → Video codec** and **Audio codec** switch from MJPEG and PCM, which play everywhere, to H.264 and Opus, which need a fraction of the bandwidth. The viewer page picks whatever the phone sends.

| Mode | Endpoints | Plays in |
| --- | --- | --- |
| MJPEG (default) | `/stream` | Any browser, VLC, Home Assistant and other MJPEG tools |
| H.264 | `/video.mp4` (fragmented MP4) | Browsers with Media Source Extensions: Chrome, Edge, Firefox, Safari (iPhone: iOS 17.1+) |
| H.264, low latency | `/video.h264` (raw frames for the viewer page) | Browsers with WebCodecs, over HTTPS only; picked automatically, the others use `/video.mp4` |
| PCM (default) | `/audio` (raw, format in `X-Audio-*` headers) | Any browser with Web Audio |
| Opus | `/audio.webm`, plus `/audio` as a fallback | Chrome, Edge, Firefox |

In H.264 mode `/stream` answers 503, since the screen goes straight into the hardware encoder. If the phone has no H.264 or Opus encoder, the session falls back to MJPEG or PCM and says so in the diagnostics.

### Your own certificate

With HTTPS on, **Advanced → Certificate → Import .p12 / .pfx** makes browsers trust the stream. The certificate must cover the address viewers open: `miroir.local` is the easiest, since it doesn't change with the phone's IP.

```bash
openssl pkcs12 -export -in cert.pem -inkey key.pem -out miroir.p12   # add -legacy for Android 9 and older
```

The file stays in app-private storage, excluded from backups; **Remove** goes back to the self-signed one.

---

## Tips

Skip the screen capture prompt for good (undo with `default`):

```bash
adb shell appops set com.miroir PROJECT_MEDIA allow
```

Start or stop from ADB, or use a preset action (`com.miroir.PRESET_GAMING`, etc.):

```bash
adb shell am start -n com.miroir/.MainActivity -a com.miroir.START_STREAM
```

---

## Build

Needs JDK 21 and the Android SDK (API 36). Open the folder in Android Studio, or:

```bash
git clone https://github.com/P6g9YHK6/Miroir.git && cd Miroir
./gradlew assembleDebug
adb install app/build/outputs/apk/debug/app-debug.apk
```

Tests:

```bash
./gradlew testDebugUnitTest lintDebug    # unit tests and lint
scripts/device-smoke-test.sh             # end-to-end on a connected phone or emulator
```

CI runs both on every push (the device test on emulators), and a `v*` tag publishes a signed release.

---

## Permissions

| Permission | Purpose |
| --- | --- |
| `FOREGROUND_SERVICE` / `MEDIA_PROJECTION` | Capture the screen in the background |
| `INTERNET` | Serve the stream on the local network |
| `RECORD_AUDIO` | Audio capture (Android 10+, optional) |
| `ACCESS_WIFI_STATE` | Read the local IP for the stream URL |
| `CHANGE_WIFI_MULTICAST_STATE` | Answer `miroir.local` lookups (can be turned off in Advanced) |
| `POST_NOTIFICATIONS` | Error notifications (Android 13+) |

---

## Known limitations

- The built-in self-signed certificate always gets a browser warning; import your own to avoid it
- Some browsers need a tap before they play audio
- A VPN on the phone may block local viewers; if it does, exclude Miroir in the VPN app (the app warns when a VPN is active). Viewers on the same VPN can use the phone's VPN address, listed in the address picker
- Some Android and car browsers don't resolve `.local` names; use the IP address there
- The viewer's "Keep this screen on" option needs HTTPS (or localhost), as browsers only allow it on secure pages

## Contributing

See [CONTRIBUTING.md](CONTRIBUTING.md) before opening a pull request, and [SECURITY.md](SECURITY.md) to report a vulnerability privately.

## License

[MPL-2.0](LICENSE)

<p align="center"><i>Miroir, miroir, on the wall, bonjour to one and all.</i></p>
