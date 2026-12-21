# Crops: notes for coding agents

Android video app (Kotlin, FFmpegKit = FFmpeg 9.1) for one phone, the owner's Galaxy S25 FE. Read
[README.md](README.md) (features, tests, performance) and [DEVICE.md](DEVICE.md) (the phone, its FFmpeg build, camera
files, reference clips) before changing anything.

## Every session starts with

```
crops/tools/setup.sh      # JDK 21, Android SDK 37.2, desktop FFmpeg 9.1 (pinned lock file), hyperfine/perf; checks testdata/
```

Then `cd crops && ./gradlew testDebugUnitTest` runs every test, FFmpeg ones included, against the same FFmpeg release
the phone runs, on the reference clips in `crops/testdata/` (committed; details in DEVICE.md). APKs are signed
with `crops/signing/crops-debug.keystore`, so any machine's build installs over the phone's copy.

## Ground rules from the owner

- Performance first: measure every change the project's way (tests' timings, `tools/profile.py` with hyperfine and
  perf, the app's own log lines) and never ship something slower. It should feel native.
- Prefer FFmpeg, the Android SDK/Jetpack or battle-tested libraries to new code; new code is the last resort.
- No visible quality loss on a phone screen.
- Progress shown to the user comes from FFmpeg itself.
- Commit and push often, WIP included. Rebuild `crops/Crops.apk` (`./gradlew assembleRelease`, copy
  `app/build/outputs/apk/release/app-release.apk`) and give the owner the raw GitHub link to it on the branch.
- Bump `versionCode`/`versionName`, README's version line, UiTest's version check and CHANGELOG.md for each APK.
