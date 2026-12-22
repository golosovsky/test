# Crops: notes for coding agents

Android video app (Kotlin, FFmpegKit = FFmpeg 9.1) for one phone, the owner's Galaxy S25 FE. Read
[STATE.md](STATE.md) first (where things stand, what's next, where everything is), then [README.md](README.md) (features,
tests, performance) and [devices/galaxy-s25-fe/](devices/galaxy-s25-fe/README.md) (the phone, its [quirks](devices/galaxy-s25-fe/QUIRKS.md),
FFmpeg build, camera files, reference clips) before changing anything.

## Every session starts with

```
crops/tools/setup.sh      # JDK 21, Android SDK 37.2, desktop FFmpeg 9.1 (pinned lock file), hyperfine/perf; checks testdata/
```

Then `cd crops && ./gradlew testDebugUnitTest` runs every test, FFmpeg ones included, against the same FFmpeg release
the phone runs, on the reference clips in `crops/testdata/` (committed; details in
devices/galaxy-s25-fe/README.md). APKs are signed
with `crops/signing/crops-debug.keystore`, so any machine's build installs over the phone's copy.

## Ground rules from the owner

- **Anything the owner sees or touches: read [DESIGN.md](DESIGN.md) first,** and go through its checklist before handing over. When the owner decides
  something new about the interface, write it there in the same commit.
- Performance first: measure every change the project's way (tests' timings, `tools/profile.py` with hyperfine and
  perf, the app's own log lines) and never ship something slower. It should feel native.
- Prefer FFmpeg, the Android SDK/Jetpack or battle-tested libraries to new code; new code is the last resort.
- No visible quality loss on a phone screen.
- Progress shown to the user comes from FFmpeg itself.
- Commit and push often, WIP included. Publish with `CROPS_FRESH=1 tools/release.sh "what is new"`: all tests and the build side by side,
  then `crops/Crops.apk` is replaced, committed and pushed, only if both are fine. Then give the owner the raw GitHub link to it on the branch.
- Keep [STATE.md](STATE.md) true in the same commit as the work, and write every surprise the phone springs into its QUIRKS.md.
- Bump `versionCode`/`versionName`, README's version line, CompressUiTest's version check and CHANGELOG.md for each APK.
