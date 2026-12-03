# Miroir

<p align="center">
  <img src="graphics/icon.svg" width="120" height="120" alt="Miroir logo" />
</p>

Stream your Android screen to any browser on your local Wi-Fi network. No accounts, no cloud, no cables. Open the app, tap Start, and share the URL: anyone on the same network can watch immediately in Chrome, Firefox, Safari, or any modern browser.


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

- **Live video**: MJPEG stream viewable in any browser, no plugins required
- **Audio streaming**: PCM audio capture (16/22/44.1/48 kHz, mono/stereo, 8/16/32-bit)
- **Presets**: Presentation, Gaming, Dashboard and Low Bandwidth in one tap
- **Adjustable frame rate**: 5, 10, 15, 24, 30, or 60 fps
- **Resolution cap**: 480p, 720p or 1080p
- **JPEG quality slider**: trade sharpness for bandwidth (10 to 100%)
- **Configurable port**: 1 to 65535 (default 8080; some devices only allow 1024 and above)
- **Authentication**: optional PIN or Basic Auth (off by default)
- **Optional HTTPS**: built-in self-signed certificate, or import your own `.p12`/`.pfx` so browsers don't warn
- **Rotation and foldables**: the stream follows the phone when you rotate it or fold/unfold it, and the viewer page resizes to match
- **Auto-restart / Auto-reconnect**: stream restarts on client/server interruption
- **App shortcuts**: 6 launcher shortcuts (start/stop, 4 presets), also usable from ADB
- **Light on the battery**: frames are only encoded while someone is watching
- **No internet required**: local network only

---

## Why a browser instead of Miracast or Chromecast

Miracast and Chromecast are standard ways to mirror an Android screen, but both have many failure modes:

- **Miracast** requires Wi-Fi Direct, which many routers, corporate networks, and hotel networks block. Some manufacturers ship broken implementations. Compatibility is inconsistent; connections often fail silently.
- **Chromecast** requires a Google account, the Google Home app, and same network segment. It fails on networks that isolate clients (offices, hotels, schools, hotspots). Requires a Chromecast device on the display.
- Both have **codec negotiation** that fails depending on device/driver/firmware, often with no useful error message.

Miroir sidesteps all of this. It runs a plain HTTP server on your phone serving MJPEG over standard browser requests. Any device with a browser and network access can view: laptop, desktop, smart TV, another phone. No pairing, no viewer app install, no codec negotiation, no protocol handshake. If the browser loads a webpage, it displays the stream.

Useful where casting fails: presentations to a projector via laptop, streaming to a car browser, demos on networks blocking Wi-Fi Direct.

### Projector / presentation
Connect laptop to projector, open stream URL in browser. Present from phone wirelessly, no HDMI dongle.

### Mobile game on TV
Stream game with audio to smart TV browser or laptop connected to TV.

### Car screen
Open stream URL in car's built-in browser. Note for Tesla: browser refuses RFC 1918 private IPs (`10.0.0.0/8`, `172.16.0.0/12`, `192.168.0.0/16`), so phone IP must fall outside those ranges.

### Demo or support
Show exactly what's on your screen over local network. Useful for tech support, app demos, or walkthroughs.

### Home dashboard
Leave stream open on wall-mounted screen/tablet for home automation dashboard, live camera feed, or any phone app.

---

## Requirements

- Android 6.0+ (API 23+)
- Wi-Fi connection shared with viewing device
- Audio capture requires Android 10+ (API 29+)

---

## Setup

```bash
git clone https://github.com/P6g9YHK6/Miroir.git
cd Miroir
```

## Build

### Prerequisites
- Android Studio Hedgehog (2023.1) or newer
- JDK 21
- Android SDK with API 36

### From Android Studio
1. Open the `Miroir` folder
2. Let Gradle sync complete
3. Connect a device with USB debugging enabled
4. Run → Run 'app'

### From the command line
```bash
cd Miroir
./gradlew assembleDebug
adb install app/build/outputs/apk/debug/app-debug.apk
```

### Tests
```bash
./gradlew testDebugUnitTest lintDebug    # unit tests and lint
scripts/device-smoke-test.sh             # end-to-end on a connected phone or emulator
```
The device test installs the debug build, starts a stream without any taps and checks the viewer page, the MJPEG stream, server-sent events, audio, background behaviour and stopping, through an adb port forward.

### GitHub Actions
Every push runs the unit tests and lint, plus the device test on an Android emulator. Debug and unsigned release APKs are kept as workflow artifacts for 30 days, and tags (`v*`) publish a signed release.

---

## Usage

1. Open **Miroir** on your Android device
2. Pick a preset, or set frame rate, quality, audio, port and authentication yourself
3. Tap **Start Streaming** and accept screen capture prompt
4. App shows stream URL, e.g. `http://192.168.1.42:8080` (or `https://...` if HTTPS on)
5. Open that URL in any browser on same Wi-Fi

### Using your own certificate

With HTTPS on, **Advanced → Certificate → Import .p12 / .pfx** loads a certificate and its private key, so browsers trust the stream without a warning. The certificate has to cover the address viewers open: a host name (for example `miroir.home`, resolved by your router or local DNS) or the phone's IP. The app then shows that address as the stream URL.

```bash
# e.g. from a certificate and key you already have
openssl pkcs12 -export -in cert.pem -inkey key.pem -out miroir.p12
```

Older Android versions (tested: Android 9) can't read the newer default format OpenSSL 3 writes. Add `-legacy` to the export command for those; Android 14 and newer read both.

The file is stored in app-private storage that is excluded from backups, and **Remove** goes back to the self-signed certificate.

---

## Permissions

| Permission | Purpose |
| --- | --- |
| `FOREGROUND_SERVICE` / `MEDIA_PROJECTION` | Capture screen in background |
| `INTERNET` | Serve HTTP stream on local network |
| `RECORD_AUDIO` | Audio capture (Android 10+, optional) |
| `ACCESS_WIFI_STATE` | Read local IP for stream URL |
| `POST_NOTIFICATIONS` | Error notifications (Android 13+) |

---

## Known limitations

- The built-in self-signed certificate always gets a browser warning; import your own to avoid it
- Audio is PCM over raw HTTP; some browsers need user gesture for auto-play
- Resolution is capped by the chosen setting (up to 1080p) for performance
- A VPN on the phone blocks viewers on the local network; exclude Miroir in the VPN app (the app warns when a VPN is active)
- Not tested on all Android versions/device configurations