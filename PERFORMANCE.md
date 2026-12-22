# Performance

Every push measures Miroir and Miroir Light, and the job summary of CI's **Performance report** shows the numbers next to the last `main` run and the targets. On a pull request the same report is posted as a comment. The `perf` artifact keeps it for 90 days.

## What is measured

The release build, minified like the real one, on an emulator (`scripts/perf/perf_test.py`):

- **Start**: cold start of the app's screen, median of 10.
- **Nobody watching** and **paused**, with the screen moving (Android's settings scrolled up and down): screen frames captured, frames encoded, the H.264 encoder, audio reads, CPU. Ideally all zero.
- **MJPEG** with 1 and 2 viewers, on a still and a moving screen: CPU, encode time per frame, frames and data a viewer gets, allocations, garbage collections, memory, threads.
- **H.264** with 1 viewer: CPU, data, allocations, garbage collections.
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

`PERF_WINDOW` sets the seconds per scenario (30 by default, 20 on CI).

## Baseline, f30355d plus the counters, local emulator

Measured on Miroir: Android API 34, 1080x2400, 10 s per scenario; Miroir Light: Android API 34, 1080x2400, 10 s per scenario. Emulator timings are noisy: only sizes, the page, idle work and leaks can fail the build.

No earlier main run to compare with: this is the baseline.

### Size

| Metric | Now | Last main | Change | Target | |
| --- | ---: | ---: | ---: | ---: | --- |
| Full APK (universal) | **7 071 KB** |  |  | 4 500 KB | 🎯 not yet |
| Full: code (dex) | **1 103 KB** |  |  |  |  |
| Full: native libraries | **4 327.1 KB** |  |  |  |  |
| Full: resource table | **973.3 KB** |  |  |  |  |
| Full: resource files | **447.7 KB** |  |  |  |  |
| Light APK | **2 360.3 KB** |  |  | 2 250 KB | 🎯 not yet |

### Viewer page

| Metric | Now | Last main | Change | Target | |
| --- | ---: | ---: | ---: | ---: | --- |
| viewer.html, raw | **74.8 KB** |  |  | 50 KB | 🎯 not yet |
| viewer.html, gzipped | **24.1 KB** |  |  | 17 KB | 🎯 not yet |
| Page over the wire | **80.4 KB** |  |  | 24 KB | 🎯 not yet |
| First frame | **3 ms** |  |  | 300 ms | ✅ on target |

### Network

| Metric | Now | Last main | Change | Target | |
| --- | ---: | ---: | ---: | ---: | --- |
| Connections a browser opens per minute | **29.8 /min** |  |  | 1 /min | 🎯 not yet |

### Start

| Metric | Now | Last main | Change | Target | |
| --- | ---: | ---: | ---: | ---: | --- |
| Cold start (Miroir) | **520 ms** |  |  | 500 ms | 🎯 not yet |
| Cold start (Miroir Light) | **479 ms** |  |  | 500 ms | ✅ on target |

### Nobody watching (screen moving)

| Metric | Now | Last main | Change | Target | |
| --- | ---: | ---: | ---: | ---: | --- |
| CPU, nobody watching (Miroir) | **1.1%** |  |  | 1% | 🎯 not yet |
| CPU, nobody watching (Miroir Light) | **1.2%** |  |  | 1% | 🎯 not yet |
| Screen frames captured (Miroir) | **60 fps** |  |  | 0 fps | 🎯 not yet |
| Screen frames captured (Miroir Light) | **59.9 fps** |  |  | 0 fps | 🎯 not yet |
| Frames encoded (Miroir) | **0 fps** |  |  | 0 fps | ✅ on target |
| Frames encoded (Miroir Light) | **0 fps** |  |  | 0 fps | ✅ on target |
| Audio reads (Miroir) | **31.2 /s** |  |  | 0 /s | 🎯 not yet |
| Audio reads (Miroir Light) | **31.3 /s** |  |  | 0 /s | 🎯 not yet |
| H.264 encoder, nobody watching | **27.2 fps** |  |  | 0 fps | 🎯 not yet |
| H.264 allocations, nobody watching | **6.27 MB/s** |  |  | 0 MB/s | 🎯 not yet |

### MJPEG

| Metric | Now | Last main | Change | Target | |
| --- | ---: | ---: | ---: | ---: | --- |
| CPU, 1 viewer, still screen (Miroir) | **1%** |  |  | 2% | ✅ on target |
| CPU, 1 viewer, still screen (Miroir Light) | **1%** |  |  | 2% | ✅ on target |
| CPU, 1 viewer (Miroir) | **55.6%** |  |  | 35% | 🎯 not yet |
| CPU, 1 viewer (Miroir Light) | **57.4%** |  |  | 35% | 🎯 not yet |
| CPU, 2 viewers | **55.4%** |  |  | 35% | 🎯 not yet |
| Encode per frame (Miroir) | **18.8 ms** |  |  | 15 ms | 🎯 not yet |
| Encode per frame (Miroir Light) | **20 ms** |  |  | 15 ms | 🎯 not yet |
| Screen frames captured for a 30 fps stream (Miroir) | **45.8 fps** |  |  | 33 fps | 🎯 not yet |
| Screen frames captured for a 30 fps stream (Miroir Light) | **49.3 fps** |  |  | 33 fps | 🎯 not yet |
| Frames a viewer gets (Miroir) | **30 fps** |  |  | 29 fps | ✅ on target |
| Frames a viewer gets (Miroir Light) | **30 fps** |  |  | 29 fps | ✅ on target |
| Data per viewer (Miroir) | **25 006 kbps** |  |  |  |  |
| Data per viewer (Miroir Light) | **22 853 kbps** |  |  |  |  |
| Allocations (Miroir) | **3.38 MB/s** |  |  | 1 MB/s | 🎯 not yet |
| Allocations (Miroir Light) | **3.11 MB/s** |  |  | 1 MB/s | 🎯 not yet |
| Garbage collections (Miroir) | **29.8 /min** |  |  | 5 /min | 🎯 not yet |
| Garbage collections (Miroir Light) | **29.8 /min** |  |  | 5 /min | 🎯 not yet |
| Memory (PSS) (Miroir) | **65.5 MB** |  |  | 50 MB | 🎯 not yet |
| Memory (PSS) (Miroir Light) | **60.2 MB** |  |  | 50 MB | 🎯 not yet |
| Threads, 2 viewers | **33** |  |  |  |  |

### H.264

| Metric | Now | Last main | Change | Target | |
| --- | ---: | ---: | ---: | ---: | --- |
| CPU, 1 viewer | **4.1%** |  |  | 3% | 🎯 not yet |
| Data per viewer | **6 065 kbps** |  |  |  |  |
| Allocations | **7.51 MB/s** |  |  | 1.5 MB/s | 🎯 not yet |
| Garbage collections | **65.6 /min** |  |  | 5 /min | 🎯 not yet |

### Paused (screen moving)

| Metric | Now | Last main | Change | Target | |
| --- | ---: | ---: | ---: | ---: | --- |
| CPU, paused (Miroir) | **1.2%** |  |  | 0.5% | 🎯 not yet |
| CPU, paused (Miroir Light) | **1.2%** |  |  | 0.5% | 🎯 not yet |
| Screen frames captured (Miroir) | **60 fps** |  |  | 0 fps | 🎯 not yet |
| Screen frames captured (Miroir Light) | **59.7 fps** |  |  | 0 fps | 🎯 not yet |
| Frames encoded (Miroir) | **0 fps** |  |  | 0 fps | ✅ on target |
| Frames encoded (Miroir Light) | **0 fps** |  |  | 0 fps | ✅ on target |
| Audio reads (Miroir) | **31.3 /s** |  |  | 0 /s | 🎯 not yet |
| Audio reads (Miroir Light) | **31.3 /s** |  |  | 0 /s | 🎯 not yet |

### Leaks

| Metric | Now | Last main | Change | Target | |
| --- | ---: | ---: | ---: | ---: | --- |
| Screens alive after 5 theme switches | **7** |  |  | 1 | 🎯 not yet |

### Build

| Metric | Now | Last main | Change | Target | |
| --- | ---: | ---: | ---: | ---: | --- |
| Unit tests, full | **21.3 s** |  |  | 12 s | 🎯 not yet |
| Unit tests, Light | **2.7 s** |  |  |  |  |
