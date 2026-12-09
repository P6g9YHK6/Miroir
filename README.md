<p align="center">
  <img src="graphics/icon.svg" width="128" height="128" alt="Miroir logo" />
</p>

<h1 align="center">Miroir</h1>

<p align="center"><i>Miroir, miroir, on the wall, stream my screen to one and all.</i></p>

<p align="center">
  <a href="https://f-droid.org/packages/com.miroir/"><img src="https://img.shields.io/f-droid/v/com.miroir" alt="F-Droid version" /></a>
  <a href="https://github.com/P6g9YHK6/Miroir/releases/latest"><img src="https://img.shields.io/github/v/release/P6g9YHK6/Miroir" alt="GitHub release" /></a>
  <a href="https://github.com/P6g9YHK6/Miroir/releases"><img src="https://img.shields.io/github/downloads/P6g9YHK6/Miroir/total" alt="GitHub downloads" /></a>
  <a href="https://github.com/P6g9YHK6/Miroir/actions/workflows/build.yml"><img src="https://github.com/P6g9YHK6/Miroir/actions/workflows/build.yml/badge.svg" alt="CI" /></a>
  <img src="https://img.shields.io/badge/Android-6.0%2B-3DDC84?logo=android&logoColor=white" alt="Android 6.0+" />
  <a href="LICENSE"><img src="https://img.shields.io/github/license/P6g9YHK6/Miroir" alt="License" /></a>
</p>

<p align="center">
  <a href="https://f-droid.org/packages/com.miroir/"><img src="https://fdroid.gitlab.io/artwork/badge/get-it-on.png" alt="Get it on F-Droid" height="80" /></a>
  <a href="https://github.com/P6g9YHK6/Miroir/releases/latest"><img src="https://raw.githubusercontent.com/Kunzisoft/Github-badge/main/get-it-on-github.png" alt="Get it on GitHub" height="80" /></a>
  <a href="https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https://github.com/P6g9YHK6/Miroir"><img src="https://raw.githubusercontent.com/ImranR98/Obtainium/main/assets/graphics/badge_obtainium.png" alt="Get it on Obtainium" height="54" /></a>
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

## Download

- **[F-Droid](https://f-droid.org/packages/com.miroir/)**: updates automatically (new versions land a few days after a release)
- **[GitHub releases](https://github.com/P6g9YHK6/Miroir/releases/latest)**: signed APK, or [grab the latest directly](https://github.com/P6g9YHK6/Miroir/releases/latest/download/app-release.apk)
- **[Obtainium](https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https://github.com/P6g9YHK6/Miroir)**: updates straight from GitHub releases

F-Droid ships the same signed APK as GitHub (it's a reproducible build), so you can switch between them without reinstalling.

Requires Android 6.0+.

---

## Features

- **Video and audio** in any browser, no plugins (audio needs Android 10+)
- **Presets**: Presentation, Gaming, Dashboard and Low Bandwidth
- **Tunable**: 5 to 60 fps, 480p to 1080p, JPEG quality, audio format, port
- **Optional PIN or Basic Auth**, and HTTPS with a self-signed or your own certificate
- **Follows rotation and foldables**, restarts and reconnects on its own
- **Launcher shortcuts** to start, stop or pick a preset (also usable from ADB)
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
3. Open the URL it shows, e.g. `http://192.168.1.42:8080`, in a browser on the same Wi-Fi

### Your own certificate

With HTTPS on, **Advanced → Certificate → Import .p12 / .pfx** makes browsers trust the stream. The certificate must cover the address viewers open (a local host name or the phone's IP).

```bash
openssl pkcs12 -export -in cert.pem -inkey key.pem -out miroir.p12   # add -legacy for Android 9 and older
```

The file stays in app-private storage, excluded from backups; **Remove** goes back to the self-signed one.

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
| `POST_NOTIFICATIONS` | Error notifications (Android 13+) |

---

## Known limitations

- The built-in self-signed certificate always gets a browser warning; import your own to avoid it
- Some browsers need a tap before they play audio
- A VPN on the phone blocks local viewers; exclude Miroir in the VPN app (the app warns about it)

<p align="center"><i>Miroir, miroir, on the wall, bonjour to one and all.</i></p>
