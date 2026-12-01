# Development

## AI-assisted changes

Start with [AGENTS.md](AGENTS.md), the only rulebook for AI assistants. Tool-specific instruction
files (CLAUDE.md, GEMINI.md, Cursor, Copilot) only point to it. Its PR template goes in the PR body.

## Requirements

- JDK 17
- Android SDK 35 (platform `android-35`, build-tools `35.0.0` and `36.0.0`)
- Gradle 9.6.0 with Android Gradle plugin 9.4.1 (the project has no Gradle wrapper; CI installs this version)
- Node 22 only for formatting (prettier); the app has no Python or JavaScript at run time
- An Android TV emulator or device for device tests (CI uses API 28, `tv_1080p` profile). The app's minimum is API 25 (Android 7.1, Fire TV Stick 4K 1st gen), but CI has no API 25
  emulator run

Every build has the same features. The normal build is MovieHub (`local.tv.home`); adding
`-Pexperimental` changes only the identity, to the separate MovieHub Experimental test app
(`local.tv.home.experimental`, own data, no home-screen role, own update feed), so a risky change can be
tried on the TV beside the real app. Those builds are published by `publish-experimental.yml` to the
`android-tv-experimental` pre-release and never touch the normal update feed.

## Build

The slim app has no native code, so one APK installs on 32-bit (`armeabi-v7a`) and 64-bit
(`arm64-v8a`) ARM firmware alike. The `moviehubAbi` switch (`arm` by default, `x86_64` for emulator
builds) only matters if native code is added again. A chip model does not establish the firmware
app ABI. The pinned NDK (`sdkmanager 'ndk;27.2.12479018'`) is still named in the Gradle file.

```sh
gradle -p android-tv-launcher assembleDebug lintDebug
```

The debug APK is written to `android-tv-launcher/app/build/outputs/apk/debug/`. Without the signing
environment variables, release builds are unsigned. See [android-tv-launcher/UPDATES.md](android-tv-launcher/UPDATES.md)
for signed releases.

`versionCode` and `versionName` come from the `APK_VERSION_CODE` and `APK_VERSION_NAME`
environment variables (defaults `2` and `0.2` for local builds). Release workflows set them.

## Code style

Java sources are formatted with [prettier-plugin-java](https://github.com/jhipster/prettier-java)
using `.prettierrc.json` (4-space indent, 110 columns). Format before committing:

```sh
npm install --no-save prettier@3 prettier-plugin-java   # once; node_modules/ is git-ignored
npx prettier --write "android-tv-launcher/**/*.java"    # or --check to verify without changing
```

Formatting only changes whitespace. Do not hand-compress code onto long lines. That is how
`MainActivity` grew to a single 115 KB file before October 2026.

Conventions used in the code:

- Screens are built in Java, not XML layouts. Use the widget helpers in `TvActivity`.
- Background work goes through `activity.async(...)` so results from a screen the user has left
  are ignored.
- New screens go in the feature class for their area (see [ARCHITECTURE.md](ARCHITECTURE.md)). If
  a file grows past roughly 700 lines, split it by screen.
- Members other classes need are package-private. Keep everything else `private`.

## Running checks

See [TESTING.md](TESTING.md). The minimum before opening a pull request:

1. Core checks pass locally.
2. The debug build and lint pass.
3. Open a pull request and inspect actual CI jobs and test counts. Investigate device-test
   failures; compare against unchanged `main` before attributing them to an emulator.

## Branches and releases

- Work on a branch and open a pull request against `main`. CI runs on pull requests.
- Merging to `main` does **not** publish an update to TVs. Publishing is a separate, manual workflow
  (`publish-android-launcher.yml`) described in [android-tv-launcher/UPDATES.md](android-tv-launcher/UPDATES.md).
- Do not add version-specific release workflows. When the owner has authorised publishing and the
  workflows cannot be run by hand, change `.github/release-request.json` instead (see
  [UPDATES.md](android-tv-launcher/UPDATES.md)). Normal documentation updates do not publish an APK.
