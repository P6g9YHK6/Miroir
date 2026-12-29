# Contributing

Bug reports, ideas and pull requests are welcome. For anything bigger than a small fix, open an issue first so we can agree on the approach. Everyone taking part follows the [code of conduct](CODE_OF_CONDUCT.md).

## Building

See [Build](README.md#build) in the README: JDK 21 and the Android SDK (API 36).

## Before opening a pull request

```bash
./gradlew testFullDebugUnitTest testLightDebugUnitTest lintFullDebug lintLightDebug   # must pass
node scripts/viewer-page-test.mjs        # if you touched the viewer page, needs Chrome
scripts/device-smoke-test.sh             # if you touched streaming, the server or the service
scripts/plugin-device-test.sh            # if you touched plugins or the plugin API
```

The first two also check [accessibility](ACCESSIBILITY.md): contrast, names for screen readers, size of buttons, large text, and keyboard use of the page.

The device tests need a phone or emulator on `adb`. CI runs them on Android 9 and 14 anyway (the plugin test on 14), and keeps screenshots and captured frames as artifacts.

## Releases

A release is one commit on `main` (`scripts/check-release.sh` checks it in CI):

1. Bump `versionCode` and `versionName` in `app/build.gradle`
2. Add `fastlane/metadata/android/en-US/changelogs/<versionCode>.txt`

Once everything passes on that commit, CI does the rest: it tags it `v<versionName>`, builds and signs the APKs, publishes the GitHub release with the changelog as its notes, and points the F-Droid recipe (`metadata/com.miroir.yml`) at the tagged commit. Pushing a `v*` tag by hand still works the same way.

## Style

- Match the surrounding code; `.editorconfig` covers the basics
- Keep pull requests focused on one thing
- Contributions are under the [MPL-2.0](LICENSE), same as the rest of the project
