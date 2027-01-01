# Performance

Every push measures Miroir and Miroir Light, and the job summary of CI's **Performance report** shows the numbers next to the last `main` run and the targets. On a pull request the same report is posted as a comment. The `perf` artifact keeps it for 90 days; each `main` run is also added to `history.jsonl` on the `perf-history` branch (`scripts/perf/history.py`), which the [website's performance page](https://p6g9yhk6.github.io/Miroir/performance.html) draws its curves from, next to a comparison with other ways of showing a phone's screen (`site/compare.json`, every figure with its source).

## What is measured

The release build, minified like the real one, on an emulator (`scripts/perf/perf_test.py`):

Every number from the device is the **median of the best quarter** of many samples, at least three (`probe.best`; `PERF_BEST` changes the share, `PERF_TRIES` the tries). It is what the app manages at its best on that machine, with the emulator's own hiccups left out, but never one lucky sample. Builds up to 23 December 2026 were measured later on a faster local emulator (`backfill.py`), the rest by CI: the charts break the line there, since the two machines differ about twofold.

- **Start**: cold start of the app's screen, 20 times.
- **Latency**, on a still screen, 20 times: Android's pointer location bar is turned on and off, and the time runs from the setting being written to the change reaching a viewer (`probe.py`), then to it being drawn on the viewer page in Chrome (`browser_latency.mjs`): MJPEG, H.264 through WebCodecs (HTTPS, or the same computer) and through the media element (plain HTTP). Anything Android still has to draw counts against Miroir.
- **Nobody watching** and **paused**, with the screen moving (Android's settings scrolled up and down): screen frames captured, frames encoded, the H.264 encoder, audio reads, CPU. Ideally all zero.
- **MJPEG** with 1 and 2 viewers, on a still and a moving screen: CPU, encode time per frame, frames and data a viewer gets, allocations, garbage collections, memory, threads.
- **H.264** with 1 viewer: CPU, data, allocations, garbage collections.
- **A slow viewer** (about 40 KB/s, read on the phone itself so TCP pushes back) beside a normal one: what the normal one still gets, and the CPU.
- **Motion detection** with nobody watching, and **sound** to one listener: CPU and memory.
- **A real browser** on the viewer page: the connections it opens.
- **Leaks**: screens still alive after 5 theme switches.
- Without a device (`scripts/perf/perf_static.py`): APK sizes and their parts, the viewer page, unit test times.

The phone's own counters come from `adb shell dumpsys activity service com.miroir/com.miroir.MiroirService`: only adb can read them, nothing goes over the network.

## Targets and the gate

`perf/targets.json` holds the targets. The numbers that don't depend on the machine (APK sizes, the viewer page, anything captured, encoded or recorded with nobody watching or paused, leaked screens) **fail the build** when they get worse than on `main`. Emulator timings (CPU, start, memory) are noisy: they only warn. The connections a browser opens fail it past 10 more a minute than on `main`: a page polling the phone opens about 30, while a slow emulator can make it reconnect once or twice.

## Running it

```bash
# a signed release build (any key), and an emulator or phone on adb
./gradlew assembleFullRelease assembleLightRelease
scripts/perf/perf_test.py app/build/outputs/apk/full/release/app-full-release.apk full.json
scripts/perf/perf_test.py app/build/outputs/apk/light/release/app-light-release.apk light.json --light
scripts/perf/perf_static.py static.json
scripts/perf/report.py static.json full.json light.json [--previous earlier-merged.json]
```

`PERF_WINDOW` sets the seconds per scenario (30 by default, 20 on CI). A scenario's window is cut into slices, each one sample: one second for the processor and the frames viewers get, read from outside the app; five for the app's own counters, as each read costs the app about 33 KB of allocations. Slices where ART reset its counters are left out. Memory is read three times after the window, since `dumpsys meminfo` makes the app collect its garbage. Garbage collections, connections and bandwidth are over the whole window: in one slice they are often zero, so their best would always be zero.

## Now and worst seen

The latest local run (release build, Android 14 emulator) next to the worst each number has been in any local run since the baseline before the optimisations (f30355d). Measured on Miroir: Android API 34, 1080x2400, 10 s per scenario; Miroir Light: Android API 34, 1080x2400, 10 s per scenario.

### Size

| Metric | Now | Worst seen | Change | Target | |
| --- | ---: | ---: | ---: | ---: | --- |
| Full APK (universal) | **6 855 KB** | 7 073.7 KB | -3 % | 4 500 KB | 🟢 better, 🎯 not yet |
| Full APK for arm64 phones | **3 603.9 KB** | 3 603.9 KB | = | 3 584 KB | 🎯 not yet |
| Full: code (dex) | **1 106.7 KB** | 1 106.7 KB | = |  |  |
| Full: native libraries | **4 327.1 KB** | 4 327.1 KB | = |  |  |
| Full: resource table | **970.1 KB** | 973.3 KB | = |  |  |
| Full: resource files | **273 KB** | 447.7 KB | -39 % |  | 🟢 better |
| Light APK | **2 154.5 KB** | 2 362.8 KB | -9 % | 2 250 KB | 🟢 better, ✅ on target |

### Viewer page

| Metric | Now | Worst seen | Change | Target | |
| --- | ---: | ---: | ---: | ---: | --- |
| viewer.html, raw | **76.2 KB** | 76.2 KB | = | 50 KB | 🎯 not yet |
| viewer.html, gzipped | **24.5 KB** | 24.5 KB | = | 17 KB | 🎯 not yet |
| Page over the wire | **26.7 KB** | 80.4 KB | -67 % | 24 KB | 🟢 better, 🎯 not yet |
| First frame | **3 ms** | 3 ms | = | 300 ms | ✅ on target |

### Network

| Metric | Now | Worst seen | Change | Target | |
| --- | ---: | ---: | ---: | ---: | --- |
| Connections a browser opens per minute | **0 /min** | 29.8 /min | -100 % | 1 /min | 🟢 better, ✅ on target |

### Latency

| Metric | Now | Worst seen | Change | Target | |
| --- | ---: | ---: | ---: | ---: | --- |
| Latency on the page, MJPEG | **194 ms** | 2,064 ms | -91 % | 200 ms | 🟢 better, ✅ on target |
| Latency on the page, H.264 (HTTPS) | **67 ms** | 67 ms | 0 % | 100 ms | ✅ on target |
| Latency on the page, H.264 (HTTP) | **336 ms** | 731 ms | -54 % | 300 ms | 🟢 better, 🎯 not yet |
| Latency to a viewer, MJPEG | **40 ms** | 46 ms | -13 % | 100 ms | ✅ on target |
| Latency to a viewer, H.264 | **66 ms** | 66 ms | 0 % | 100 ms | ✅ on target |

The worst MJPEG figure is a change on a still screen: a browser shows a picture only once the next one starts, which was the keep-alive two seconds later; the last picture is now sent again after 100 ms. The H.264 one is the media element playing through a still spell before what changed; it now jumps to the newest picture as soon as it arrives.

### Start

| Metric | Now | Worst seen | Change | Target | |
| --- | ---: | ---: | ---: | ---: | --- |
| Cold start (Miroir) | **539 ms** | 612 ms | -12 % | 500 ms | 🎯 not yet |
| Cold start (Miroir Light) | **462 ms** | 546 ms | -15 % | 500 ms | 🟢 better, ✅ on target |

### Nobody watching (screen moving)

| Metric | Now | Worst seen | Change | Target | |
| --- | ---: | ---: | ---: | ---: | --- |
| CPU, nobody watching (Miroir) | **0%** | 1.8% | -100 % | 1% | ✅ on target |
| CPU, nobody watching (Miroir Light) | **0%** | 1.2% | -100 % | 1% | ✅ on target |
| Screen frames captured (Miroir) | **0 fps** | 60 fps | -100 % | 0 fps | 🟢 better, ✅ on target |
| Screen frames captured (Miroir Light) | **0 fps** | 60 fps | -100 % | 0 fps | 🟢 better, ✅ on target |
| Frames encoded (Miroir) | **0 fps** | 0 fps |  | 0 fps | ✅ on target |
| Frames encoded (Miroir Light) | **0 fps** | 0 fps |  | 0 fps | ✅ on target |
| Audio reads (Miroir) | **0 /s** | 31.3 /s | -100 % | 0 /s | 🟢 better, ✅ on target |
| Audio reads (Miroir Light) | **0 /s** | 31.3 /s | -100 % | 0 /s | 🟢 better, ✅ on target |
| H.264 encoder, nobody watching | **0 fps** | 28.3 fps | -100 % | 0 fps | 🟢 better, ✅ on target |
| H.264 allocations, nobody watching | **0 MB/s** | 6.27 MB/s | -100 % | 0 MB/s | 🟢 better, ✅ on target |

### MJPEG

| Metric | Now | Worst seen | Change | Target | |
| --- | ---: | ---: | ---: | ---: | --- |
| CPU, 1 viewer, still screen (Miroir) | **0.8%** | 1.8% | -56 % | 2% | 🟢 better, ✅ on target |
| CPU, 1 viewer, still screen (Miroir Light) | **0.6%** | 1.2% | -50 % | 2% | 🟢 better, ✅ on target |
| CPU, 1 viewer (Miroir) | **55.8%** | 63.8% | -13 % | 35% | 🎯 not yet |
| CPU, 1 viewer (Miroir Light) | **56.7%** | 57.4% | -1 % | 35% | 🎯 not yet |
| CPU, 2 viewers | **55.9%** | 60.8% | -8 % | 35% | 🎯 not yet |
| Encode per frame (Miroir) | **19.4 ms** | 26.4 ms | -27 % | 15 ms | 🟢 better, 🎯 not yet |
| Encode per frame (Miroir Light) | **20 ms** | 20.1 ms | = | 15 ms | 🎯 not yet |
| Screen frames captured for a 30 fps stream (Miroir) | **59.9 fps** | 59.9 fps | = | 33 fps | 🎯 not yet |
| Screen frames captured for a 30 fps stream (Miroir Light) | **45.4 fps** | 59.3 fps | -23 % | 33 fps | 🟢 better, 🎯 not yet |
| Frames a viewer gets (Miroir) | **29.9 fps** | 29.5 fps | +1 % | 29 fps | ✅ on target |
| Frames a viewer gets (Miroir Light) | **30 fps** | 29.9 fps | = | 29 fps | ✅ on target |
| Data per viewer (Miroir) | **21 756 kbps** | 26 365 kbps | -17 % |  | 🟢 better |
| Data per viewer (Miroir Light) | **21 843 kbps** | 23 094 kbps | -5 % |  |  |
| Allocations (Miroir) | **0.16 MB/s** | 3.57 MB/s | -96 % | 1 MB/s | ✅ on target |
| Allocations (Miroir Light) | **0.16 MB/s** | 3.15 MB/s | -95 % | 1 MB/s | ✅ on target |
| Garbage collections (Miroir) | **0 /min** | 41.6 /min | -100 % | 5 /min | 🟢 better, ✅ on target |
| Garbage collections (Miroir Light) | **0 /min** | 35.8 /min | -100 % | 5 /min | 🟢 better, ✅ on target |
| Memory (PSS) (Miroir) | **58.2 MB** | 65.5 MB | -11 % | 50 MB | 🎯 not yet |
| Memory (PSS) (Miroir Light) | **58 MB** | 66 MB | -12 % | 50 MB | 🎯 not yet |
| Threads, 2 viewers | **35** | 36 | -3 % |  |  |

### H.264

| Metric | Now | Worst seen | Change | Target | |
| --- | ---: | ---: | ---: | ---: | --- |
| CPU, 1 viewer | **2.4%** | 4.1% | -41 % | 3% | 🟢 better, ✅ on target |
| Data per viewer | **5 360 kbps** | 7 235 kbps | -26 % |  | 🟢 better |
| Allocations | **0.81 MB/s** | 7.51 MB/s | -89 % | 1.5 MB/s | 🟢 better, ✅ on target |
| Garbage collections | **5.9 /min** | 65.6 /min | -91 % | 5 /min | 🟢 better, 🎯 not yet |

### Paused (screen moving)

| Metric | Now | Worst seen | Change | Target | |
| --- | ---: | ---: | ---: | ---: | --- |
| CPU, paused (Miroir) | **0.1%** | 2% | -95 % | 0.5% | 🟢 better, ✅ on target |
| CPU, paused (Miroir Light) | **0%** | 1.2% | -100 % | 0.5% | 🟢 better, ✅ on target |
| Screen frames captured (Miroir) | **0 fps** | 60 fps | -100 % | 0 fps | 🟢 better, ✅ on target |
| Screen frames captured (Miroir Light) | **0 fps** | 59.9 fps | -100 % | 0 fps | 🟢 better, ✅ on target |
| Frames encoded (Miroir) | **0 fps** | 0 fps |  | 0 fps | ✅ on target |
| Frames encoded (Miroir Light) | **0 fps** | 0 fps |  | 0 fps | ✅ on target |
| Audio reads (Miroir) | **0 /s** | 31.3 /s | -100 % | 0 /s | 🟢 better, ✅ on target |
| Audio reads (Miroir Light) | **0 /s** | 31.3 /s | -100 % | 0 /s | 🟢 better, ✅ on target |

### Leaks

| Metric | Now | Worst seen | Change | Target | |
| --- | ---: | ---: | ---: | ---: | --- |
| Screens alive after 5 theme switches | **1** | 7 | -86 % | 1 | 🟢 better, ✅ on target |

### Build

| Metric | Now | Worst seen | Change | Target | |
| --- | ---: | ---: | ---: | ---: | --- |
| Unit tests, full | **21.1 s** | 22.7 s | -7 % | 12 s | 🎯 not yet |
| Unit tests, Light | **2.5 s** | 3.7 s | -32 % |  | 🟢 better |
