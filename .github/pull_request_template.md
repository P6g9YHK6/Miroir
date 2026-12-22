## What and why

<!-- What does this change, and what problem does it fix? Link the issue if there is one. -->

## Checklist

- [ ] `./gradlew testFullDebugUnitTest testLightDebugUnitTest lintFullDebug lintLightDebug` passes
- [ ] Miroir Light: a new screen, setting or route is left out of it, or added to `light-allowlist.txt` on purpose
- [ ] `scripts/device-smoke-test.sh` passes (if streaming, the server or the service changed)
- [ ] Changelog added (if the version changed)
- [ ] README updated (if behaviour or settings changed)
