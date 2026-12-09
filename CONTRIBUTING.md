# Contributing

Bug reports, ideas and pull requests are welcome. For anything bigger than a small fix, open an issue first so we can agree on the approach.

## Building

See [Build](README.md#build) in the README: JDK 21 and the Android SDK (API 36).

## Before opening a pull request

```bash
./gradlew testDebugUnitTest lintDebug    # must pass
scripts/device-smoke-test.sh             # if you touched streaming, the server or the service
```

The device test needs a phone or emulator on `adb`. CI runs it on Android 9 and 14 anyway, and keeps screenshots and captured frames as artifacts.

## Releases

`scripts/check-release.sh` enforces this in CI, so only touch it when a version bump is part of the change:

1. Bump `versionCode` and `versionName` in `app/build.gradle`
2. Add `fastlane/metadata/android/en-US/changelogs/<versionCode>.txt`
3. Add the build to `metadata/com.miroir.yml` (F-Droid recipe)

## Style

- Match the surrounding code; `.editorconfig` covers the basics
- Keep pull requests focused on one thing
- Contributions are under the [MPL-2.0](LICENSE), same as the rest of the project
