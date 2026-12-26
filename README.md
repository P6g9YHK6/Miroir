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

Stream your Android screen and sound to any browser on the same Wi-Fi, and control the phone from there if you allow it. No account, no cloud, nothing to install on the other side.

**[See it on the website](https://p6g9yhk6.github.io/Miroir/)**

<p align="center">
  <img src="graphics/hero.png" alt="A phone showing a mountain lake, and a browser at miroir.local:8080 showing the same picture live" />
</p>

<p align="center">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/4.png" width="24%" alt="The start page: what you're sharing, who can watch, and the Start button" />
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/1.png" width="24%" alt="Streaming live: the code to scan, the address and the PIN, with one person watching" />
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/5.png" width="24%" alt="The settings list" />
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/9.png" width="24%" alt="Streaming in the dark theme" />
</p>

---

## Quick start

1. Open **Miroir** and pick what you're sharing: Presentation, Gaming, Dashboard or Save data
2. Tap **Start streaming** and accept the screen capture prompt
3. On another device, scan the code or open the address shown, usually `http://miroir.local:8080`, then type the PIN. If it doesn't open, **Not opening? Other addresses** lists the phone's IP addresses

Requires Android 6.0+. Choose who can watch under **Who can watch**: anyone on the Wi-Fi, people with the PIN, or people with a password.

On a [release](https://github.com/P6g9YHK6/Miroir/releases), `Miroir-<version>-arm64-v8a.apk` fits almost every phone from the last 8 years and is half the size; `Miroir-<version>.apk` works on every phone, and they update one another.

### Miroir Light

For weaker phones, every [release](https://github.com/P6g9YHK6/Miroir/releases) also has `Miroir-Light-<version>.apk`: the screen, sound (also on its own), PIN or password, the networks that can watch, presets, auto quality, `/snapshot.jpg` and settings over ADB, without the camera, RTSP, ONVIF and NVR control, motion, the date stamp, remote control, HTTPS, `miroir.local`, start at boot, grayscale, flip and the E-ink preset, or the list of viewers. It is about a third of the size, asks for fewer permissions and installs next to Miroir; only one of them can stream on a port at a time.

Light is built from the same code. Anything added to Miroir later stays out of Light until it is put on its list, `app/src/light/assets/light-allowlist.txt`, and CI checks what Light shows (`app/src/testLight/resources/light-ui.txt`) and that the code it leaves out is really gone from its APK.

## Features

- **Video and audio** in any browser, no plugins (audio needs Android 10+)
- **Private by design**: no ads, no tracking, and the stream never leaves your network
- **Only your own networks can watch**: pick them under **Networks that can watch**. Wi-Fi, Ethernet, hotspot and VPN by default; mobile data and anyone on the internet stay out unless you let them in
- **Easy to join**: scan a QR code or open `miroir.local`, no IP address to type
- **Remote control** from the browser: touch, typing and the phone's buttons. Off by default
- **Any size, any speed**: 50% to 100% of the phone's resolution, which follows it as it turns or unfolds, or 480p to 1080p and any exact size in pixels, up to 120 fps, or down to a frame every few seconds for an e-ink reader (type 0.2 for one every 5 s)
- **H.264 and Opus** when Wi-Fi is tight, MJPEG and PCM by default because they play everywhere
- **Presets**: Presentation, Gaming, Dashboard, Save data, E-ink reader and Music
- **PIN or Basic Auth**, blocked for 5 minutes after 10 wrong tries, and **HTTPS** with a self-signed certificate or your own
- **Follows rotation and foldables**, restarts and reconnects on its own
- **Crop the edges**: leave out the status bar, a notch or half of a foldable, and stream only the rest, at its full sharpness
- **Grayscale and flip**: stream in gray, as an e-ink screen shows it and with less data, or mirrored or upside down for a head-up display reflected in a windshield. Remote control follows the flip
- **Picture and sound in step**: in H.264 with sound, **Sound → Picture and sound → In sync** has the viewer page play both in one player, so they never drift apart, with picture-in-picture and play and pause on the lock screen. It costs 100 to 200 ms of delay, so **Low delay**, the fastest player for each with the sound apart, stays the default
- **Sound only**: stream what the phone plays without the picture, to listen on a laptop, another phone with its Bluetooth headphones, or VLC over RTSP. The viewer page shows a player with play and pause on the listener's lock screen. Android 10 and later; Android still asks to record the screen, as it does for any app that records the phone's sound
- **Quick Settings tile and launcher shortcuts** to start, stop, pause, show the QR code, switch the camera or pick a preset
- **Every setting over ADB**: start, stop and change anything from a computer or a script, see **[ADB_Shortcuts.md](ADB_Shortcuts.md)**
- **A camera too**: stream a camera instead of the screen, or as a small picture in a corner, from any lens the phone offers, or the front and back cameras at once. It stays upright as the phone turns, or keeps a fixed turn on a stand or a mount
- **An IP camera from an old phone**: watch a room like CCTV, or a 3D printer from OctoPrint, Mainsail or Fluidd, all from the `/stream` address. The camera alone needs no screen capture prompt, and **Start when the phone starts** brings it back by itself after a power cut
- **A security camera for NVRs**: RTSP for Frigate, Scrypted and Blue Iris, ONVIF so NVRs and Home Assistant can find it and add it, motion detection, and a date and time stamp in the picture
- **Adjusts to the viewers**: optional auto quality lowers the quality, size or frame rate when a viewer or the phone can't keep up, and brings them back when they can. Lock any of them to keep it as set
- **Works with your tools**: VLC, Home Assistant and anything else that reads MJPEG, RTSP or a still picture at `/snapshot.jpg`

Why a browser? Miracast needs Wi-Fi Direct, which many networks block, and Chromecast needs a Google account and a network that doesn't isolate clients. Miroir is a small web server on the phone: if a device can open a web page, it can watch.

---

## Remote control

Tap, swipe and type on the phone from the stream page, with buttons for Back, Home, Recents, notifications, volume and the keyboard.

<p align="center">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/3.png" width="80%" alt="The stream page while controlling the phone, with the control buttons under the picture" />
</p>

Open **Remote control** in the app, turn on **Let viewers control this phone** and choose **Ask me each time** or **Anyone watching**. Then turn on one of these; one is enough, and with both, each covers for the other. Both are under **Permissions** on that page.

| | Accessibility | Wireless debugging |
| --- | --- | --- |
| Tap, swipe, scroll, type | Yes | Yes, with smoother touch |
| Back, Home, Recents, notifications, volume | Yes | Yes |
| Keyboard shortcuts, copying from the phone | | Yes |
| Rotate, power, phone screen off while streaming | | Yes |
| Needs | Android 7+ | Android 11+, Wi-Fi and a one-time pairing |

Then click **Control** on the stream page. If control isn't available, the button says what's missing.

With a camera in the stream, taking control also shows a **Camera** button in the dock: torch, autofocus, the date stamp, the privacy pause, zoom and restarting the stream, the same controls an NVR has, and **Swap** with two cameras. With the camera instead of the screen, it is all there is to control, and it needs neither accessibility nor wireless debugging.

- If Android calls the accessibility setting restricted, open Miroir's App info, tap ⋮ and choose **Allow restricted settings**
- **Show the app in front to viewers** (off by default) puts the title of the app open on the phone in the viewer's tab and media notification, as in "Live | YouTube · Miroir". It uses the accessibility service, so it works only while that is on. The lock screen, the notification shade and Miroir itself are never named, and nothing is sent during the privacy pause
- Wireless debugging gives Miroir the same access as a computer connected over ADB. It's only used on the setup screen and while a stream with remote control runs, the key stays on the phone, and **Unpair Miroir** deletes it
- Over plain HTTP, what viewers type can be read on the network. Turn on HTTPS before typing passwords

### Viewer shortcuts

| Key | While watching | Key | While controlling (with Alt+Shift, or Ctrl+Option on a Mac) |
| --- | --- | --- | --- |
| C | Start or stop control | B, H, A | Back, Home, Recents |
| M | Mute | N | Notifications |
| S | Save a snapshot | ↑ ↓ | Volume |
| F | Fullscreen | R | Rotate |
| O | Settings | X, P | Phone screen off or on, power |
| D | Diagnostics | K | Keyboard |
| G | Headset view | | |
| I | Picture-in-picture, when picture and sound play in step | | |
| Play/Pause media key | Pauses this viewer on its last picture, or goes back to live (also headphone buttons, the lock screen and the media notification, which shows a live thumbnail) | | |

The keys on the left also take Alt+Shift while controlling, since plain letters are typed on the phone. To always use Alt+Shift, so stray key presses do nothing, turn off **Single-letter shortcuts** in the page's settings. The less used phone buttons are under **More**.

### In a headset

**Headset view** in the stream page's settings (or G) shows the picture once for each eye, side by side and bent to undo the lenses of a phone headset such as Google Cardboard, in full screen, landscape and with the screen kept on. Tap the picture for its settings: the viewer (**Cardboard v1**, **Cardboard v2**, or **No lenses** for video glasses that show each half of the screen to one eye), the **Size** and the distance between the **Eyes**. They're remembered in that browser. Back, Escape or **Leave** ends it. It needs WebGL, which every current browser has, and works in Miroir Light too.

The picture is the same for both eyes: it's a flat screen floating in front of the viewer, not 3D.

**On a Meta Quest**, Miroir installs like any other Android app (sideloaded, as it's not in the Meta store) and needs no Google services; its window can be resized and turned like other 2D apps. What Horizon OS lets apps capture there is up to Meta, and Miroir hasn't been tried on a Quest. To watch from a Quest, open the address in its browser.

---

## On a TV

Miroir runs on Android TV and Google TV (Android 6 and later), and shares the TV's screen and sound like a phone's. It's the same app and the same APK: on a TV it shows in the TV's own launcher and is worked with the remote.

<p align="center">
  <img src="fastlane/metadata/android/en-US/images/tvScreenshots/1.png" width="80%" alt="Miroir live on a TV: the address and its QR code, the number of viewers, and Stop with the remote's focus on it" />
</p>

- **Start** has the focus when Miroir opens: OK starts the stream. Up reaches the settings, Left always comes back to Start, and Back leaves a settings page
- The address and its QR code are bigger, to read from the sofa; Share and Copy are left out, and so is the camera without one
- With remote control on, viewers get a **Remote** in the dock instead of touch: arrows around OK, Back, Home, play/pause and volume. The keyboard's arrows, Enter and Escape work too. Recents, notifications and rotation aren't offered
- A TV has no notification shade, so Stop and Pause are in the app. With a TV in standby, viewers see "The TV is asleep"
- Some TVs don't let apps capture the screen at all; Miroir says so instead of starting
- Sound sent to an amplifier as Dolby or DTS can't be captured: set the TV's sound to stereo or PCM for viewers to hear it
- On older TVs (before Android 13) remote control through accessibility moves the focus from control to control, as the remote does; wireless debugging presses the remote's real keys

To install it without the Play Store, send the APK with an app like Send Files to TV, or over ADB: `adb connect` to the TV's address, then `adb install`.

---

## Camera

**Camera** in the settings: **Instead of the screen**, or **On top of the screen** in a corner and size of your choice. **Turn the picture** keeps it upright as the phone turns, or fixes it at 0°, 90°, 180° or 270° for a phone on a stand or a mount. Tap **Back** or **Front** to pick a side, and long press it for every lens on that side (ultra wide, main, telephoto) where the phone lets apps use them. Changes reach viewers right away. While the camera replaces the screen, remote control is the camera menu alone.

**Second camera** adds the other side's camera to the same picture, front and back at once. With the camera instead of the screen, pick a **Layout**: **Bubble** (one camera fills the picture, the other sits in a corner), **Side by side** or **Above and below** (each camera whole, with bars). On top of the screen, the two cameras are bubbles in opposite corners. **Back** or **Front** picks the main camera, so tapping the other one swaps them; viewers in control get a **Swap** button too. Zoom and focus go to the main camera, the torch to whichever has a light. Two cameras use about twice the power and heat of one. Not every phone can run both: Android 11 and later says which can, and on others Miroir tries, and if the second camera won't start, the main one carries on alone and the app says so. NVRs get the combined picture.

An old phone makes a good IP camera, for a room or a 3D printer. Give your tool the MJPEG address, with `?pin=` and the PIN if you set one:

```
http://miroir.local:8080/stream
```

| Tool | Where it goes |
| --- | --- |
| OctoPrint | **Stream URL** of the Classic Webcam (Webcam & Timelapse in older versions) |
| Mainsail, Fluidd | A webcam of the MJPEG stream kind |
| Home Assistant | The **MJPEG IP Camera** integration |
| Blue Iris, Agent DVR, ZoneMinder | An MJPEG camera; they do the recording, Miroir only streams |
| VLC | **Open Network Stream** |

Some tools can't find `.local` names: use the phone's IP address from the app.

For a single picture, such as OctoPrint timelapses or a Home Assistant notification, use `/snapshot.jpg`.

### After a power cut

With the camera instead of the screen, Miroir doesn't ask to capture the screen, so it can start on its own. Turn on **Start when the phone starts**, and on Android 10 and later allow **Display over other apps** when Miroir asks: after a restart it opens for a moment, starts the camera and steps back, with nobody touching the phone. Without that permission, a notification waits for a tap instead.

- A phone with a screen lock (PIN, pattern or password) starts after its first unlock, as Android only tells apps it has started then. A camera phone with no screen lock starts right away
- Some brands also block apps at boot until they're allowed under **Autostart** or **Background activity** in the phone's own settings (Xiaomi, Huawei, Honor, Oppo, Vivo, OnePlus)
- The camera alone has no sound: the sound Miroir streams is what the phone plays, which needs screen capture
- The screen can start at boot too, but Android asks every time an app captures the screen, so it waits for a tap unless allowed once over ADB (see [ADB_Shortcuts.md](ADB_Shortcuts.md))

### Security camera

**Settings → Security camera** turns the phone into a camera that NVRs understand:

- **RTSP for NVRs**: `rtsp://miroir.local:8080/live`, on the same port as the web page, even with HTTPS on. The stream is in H.264 while it's on, with the sound when sound is on. With **Sound only** it has just the audio track.
- **Found by NVRs (ONVIF)**: NVRs and Home Assistant find the phone and add it as a camera. The screen shows the address, port and login to type in when they don't.
- **Motion detection**: tells NVRs and Home Assistant when something moves in what is streamed, camera or screen. **Sensitivity** and **Stays on for** are sliders; while streaming, the screen shows how much moves and which sensitivity would catch it.
- **Let the NVR control the camera** (on by default): flashlight, zoom, focus, the date stamp and restart, from the NVR. Behind the same PIN or password as the stream.
- **Date and time in the picture**: in the phone's time zone, in every stream and in `/snapshot.jpg`.

| Tool | How to add it |
| --- | --- |
| Frigate, go2rtc, Scrypted | The RTSP address as the camera's input |
| Blue Iris, Agent DVR, other NVRs | Find it with ONVIF, or add the RTSP address |
| Home Assistant | The **ONVIF** integration: the stream, a snapshot, a motion sensor, a flashlight (IR lamp) and autofocus switches, zoom through `onvif.ptz`, and the Reboot and Set System Date and Time buttons, which restart the stream and turn the date stamp on and off. Its **Wiper** switch pauses the stream for privacy: viewers see the pause card and motion detection stops until it is turned off |

With a PIN, the user name can be anything and the PIN is the password. After a change on this screen, reload the camera in the NVR or Home Assistant, as they only ask what it can do when it is added. Finding it on its own needs a Wi-Fi that passes multicast; many routers and mesh systems don't, so add it by address there.

---

## Codecs

**Picture → Advanced → Video codec** and **Sound → Audio codec**. The viewer page picks whatever the phone sends.

| Mode | Endpoint | Plays in |
| --- | --- | --- |
| MJPEG (default) | `/stream` | Any browser, VLC, Home Assistant and other MJPEG tools |
| H.264 | `/video.mp4` (fragmented MP4) | Chrome, Edge, Firefox, Safari (iPhone: iOS 17.1+) |
| H.264 with sound | `/live.mp4` (picture and Opus in one MP4; `?audio=aac` for AAC, which the phone encodes only while someone watches it) | Opus: Chrome, Edge, Firefox. AAC: also Safari, and with the sound in PCM. Picture only, with `X-Audio-Codec: none`, when the sound is off |
| H.264, low latency | `/video.h264` (raw frames for the viewer page) | Browsers with WebCodecs, over HTTPS only; picked automatically |
| PCM (default) | `/audio` (raw, format in `X-Audio-*` headers) | Any browser with Web Audio |
| Opus | `/audio.webm`, plus `/audio` as a fallback | Chrome, Edge, Firefox |
| Still picture | `/snapshot.jpg` | Anything that reads a JPEG, in either mode |
| RTSP | `rtsp://<phone>:<web port>/live` (H.264, with Opus or PCM sound) | NVRs, VLC, ffmpeg; on when **RTSP for NVRs** is |

In H.264 mode `/stream` answers 503, since the screen goes straight into the hardware encoder. A phone without an H.264 or Opus encoder falls back to MJPEG or PCM and says so in the diagnostics.

## Your own certificate

With HTTPS on, **Network → Certificate → Import .p12 / .pfx** gets rid of the browser warning. The certificate has to cover the address viewers open; `miroir.local` is the easiest, since it doesn't change with the phone's IP.

```bash
openssl pkcs12 -export -in cert.pem -inkey key.pem -out miroir.p12   # add -legacy for Android 9 and older
```

If something else renews the certificate, use **Follow a file**: Miroir keeps reading that file and switches to each new version, even during a stream. An imported certificate stays in app-private storage, excluded from backups.

## ADB

**[ADB_Shortcuts.md](ADB_Shortcuts.md)** has every action and setting, with ready-made combinations to copy.

Skip the screen capture prompt for good (undo with `default`):

```bash
adb shell appops set com.miroir PROJECT_MEDIA allow
```

Every action and every setting (codec, size, frame rate, sound, camera, port, theme, PIN, HTTPS, remote control) can be changed from a computer:

```bash
adb shell am start -n com.miroir/.MainActivity -a com.miroir.SET --es codec h264 --ei fps 30 --es percent 75
adb shell am start -n com.miroir/.MainActivity -a com.miroir.START_STREAM
```

Apps on the phone can send the same commands. The PIN, password, HTTPS and remote control stay locked until you turn on **Protection over ADB** under Network.

---

## Good to know

- The self-signed certificate always gets a browser warning; import your own to avoid it
- Some browsers need a click before they play sound, and some apps don't let theirs be captured
- An NVR or player shows nothing over RTSP? Some phones make H.264 in High profile, which older ones can't decode: pick **Baseline** under **Profile**, below the codec in Picture
- Can't connect from a network you expected to work? Check **Networks that can watch** under Network: the phone closes connections from networks that are off, and the log says which one it was
- A VPN on the phone may block local viewers; exclude Miroir in the VPN app. Viewers on the same VPN can use the phone's VPN address, listed in the address picker
- Some Android and car browsers don't resolve `.local` names; use the IP address there
- "Keep this screen on" on the viewer page needs HTTPS, as browsers only allow it on secure pages
- **E-ink readers**: the **E-ink reader** preset sends gray MJPEG at a frame every 2 s. Or tap the frame rate and type a number below 1, such as 0.2 for a frame every 5 s, and use MJPEG (H.264 stays at a frame a second, as players need a steady stream). A still screen is then sent again only as often as that, so the reader repaints less. The phone still captures the screen at Android's pace, so the battery saved is mostly in encoding and Wi-Fi
- **Tesla**: the car browser refuses private IPs (`10.x`, `172.16-31.x`, `192.168.x`), so the phone needs an address outside those ranges

## Permissions

| Permission | Purpose |
| --- | --- |
| `FOREGROUND_SERVICE` / `FOREGROUND_SERVICE_MEDIA_PROJECTION` | Capture the screen in the background |
| `INTERNET` | Serve the stream on the local network |
| `RECORD_AUDIO` / `FOREGROUND_SERVICE_MICROPHONE` | Record the sound the phone plays (Android 10+, optional), also while another app is in front |
| `CAMERA` / `FOREGROUND_SERVICE_CAMERA` | Stream a camera instead of the screen or on top of it (optional, asked when you turn it on) |
| `ACCESS_NETWORK_STATE` / `ACCESS_WIFI_STATE` | Find the address for the stream |
| `CHANGE_WIFI_MULTICAST_STATE` | Answer `miroir.local` lookups (can be turned off under Network), and NVRs looking for ONVIF cameras when that is on |
| `POST_NOTIFICATIONS` | The stream's controls, control requests and errors (Android 13+) |
| `WAKE_LOCK` | Keep the screen awake while streaming (**Keep the screen on** in Settings) |
| `RECEIVE_BOOT_COMPLETED` | Start the stream when the phone starts, only with **Start when the phone starts** on (not in Light) |
| `SYSTEM_ALERT_WINDOW` (Display over other apps) | Lets Miroir open itself after a restart to start the camera; only once you allow it in Android's settings, otherwise a notification asks for a tap (not in Light) |
| Accessibility service (`BIND_ACCESSIBILITY_SERVICE`) | Remote control, only once you turn it on in Android's settings. It sends touches and types into the focused text field. With **Show the app in front to viewers** on (off by default), it also reads the app title in front and sends it to the viewers, who already see the screen. It reads no other screen content, asks for no events, and sends nothing outside the stream ([more](ACCESSIBILITY.md#the-accessibility-permission)) |
| Wireless debugging pairing | The other way to remote control, set up once under Remote control. It adds copying to the browser, rotation, turning the screen off and more; either way is enough on its own |
| `WRITE_SECURE_SETTINGS` | Only if you ask Miroir to turn wireless debugging back on by itself; granted through the pairing, never by Android |

---

## Build

Needs JDK 21 and the Android SDK (API 36). Open the folder in Android Studio, or:

```bash
git clone https://github.com/P6g9YHK6/Miroir.git && cd Miroir
./gradlew assembleFullDebug        # or assembleLightDebug for Miroir Light
adb install app/build/outputs/apk/full/debug/app-full-debug.apk
```

Tests:

```bash
./gradlew testFullDebugUnitTest testLightDebugUnitTest lintFullDebug lintLightDebug   # unit tests and lint
scripts/device-smoke-test.sh             # end-to-end on a connected phone or emulator
scripts/light-smoke-test.sh              # the same for Miroir Light
```

CI runs both on every push (the device test on emulators). A new version on `main` is released by CI once everything passes: tagged, signed, published, and the F-Droid recipe pointed at it (see [CONTRIBUTING.md](CONTRIBUTING.md)).

Every push also measures both editions (start, idle work, streaming, memory, leaks, sizes) and reports the numbers against `main` and the targets: see [PERFORMANCE.md](PERFORMANCE.md), and the curves on the [website](https://p6g9yhk6.github.io/Miroir/performance.html).

All pictures are real captures from an emulator. When a push to `main` changes how the app looks, CI takes new ones and commits them, and every release gets fresh ones on the website. To make them yourself:

```bash
node scripts/media/capture.mjs app-release.apk    # a signed release build, on an emulator
node scripts/media/compose.mjs                    # writes build/media/repo and build/site
```

## To do

- Web terminal: a shell on the phone from the viewer page, when wireless debugging is set up

## Contributing

See [CONTRIBUTING.md](CONTRIBUTING.md) before opening a pull request, and [SECURITY.md](SECURITY.md) to report a vulnerability privately. There is also a [code of conduct](CODE_OF_CONDUCT.md), and [ACCESSIBILITY.md](ACCESSIBILITY.md) says how Miroir works for people with disabilities.

## License

[MPL-2.0](LICENSE)

<p align="center"><i>Miroir, miroir, on the wall, bonjour to one and all.</i></p>
