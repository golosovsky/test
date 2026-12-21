# Changelog

All notable changes to Crops. The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/) and versions follow [Semantic Versioning](https://semver.org/spec/v2.0.0.html). The app shows its version under ⚙ Settings › About, and logs it as the first line of every session.

Versions before 0.7.0 were numbered afterwards, one per APK that was published.

## [0.9.0] - 2026-12-21

### Added
- The first setting: **⚙ Settings › Timeline › Audio lane**. Choose a **pencil line** (peak level, the default for now) or a **loudness area** (FFmpeg's EBU R128 loudness meter, filled underneath).

### Changed
- The audio lane is one smooth line or area instead of mirrored bars. It's pinned to the video's time, so it slides with the thumbnails without changing shape (the bars jiggled while the video played). It sits above the time labels.

## [0.8.0] - 2026-12-20

### Added
- **(i)** on the player: the full file path, size, and everything FFmpeg reports about the video on screen (container, duration, bitrate, codec and profile, resolution, frame rate, colour, rotation, audio format, container tags). The text is selectable, and Copy puts it on the clipboard.
- Audio waveform under the thumbnails, in its own darkened band. It follows every zoom level, from a minute per tile down to a single frame, and is scaled to the loudest moment in the file, so quiet phone recordings still show their shape.
- A haptic click when you set IN, and a firmer one when OUT closes a clip.

### Changed
- Setting IN or OUT while the video plays no longer reloads the thumbnails on screen, so nothing flickers.

## [0.7.0] - 2026-12-20

### Added
- Tabs: **Crops** 🌾 (the editor), **Viewing room** 🎦 and **Logs** 🪵.
- Viewing room: every export, newest first, with a frame, length, size and date. Tap to play it in the same player as the source video. Back on Crops, the source returns at the frame you left. A badge on the tab counts new exports.
- Logs: the live session log, "Save this session as a file", and every saved log. Tap a row to copy its contents (for pasting into an agent or chat).
- Zoom wheel in place of − / +: turn it like a lens's focus ring, one haptic detent per zoom level (1 min … single frame). Tapping a level turns to it. Pinch still works and turns the wheel along.
- Responsiveness in the log (AndroidX JankStats): frame count, janky frames, median / p95 / worst frame time for each scrub, wheel turn, playback, export and tab; time from launch to first frame.
- Version number and this changelog, shown in Settings › About.

### Changed
- Material 3 Expressive, always dark, with colours from the wallpaper (Android 12+). Wavy export progress bar.
- Selected clips are green, on their chips and on the strip; the strip also shows their pick numbers.
- Timecodes use fixed-width digits, so they don't jitter while scrubbing.
- The ⚙ screen is now Settings: Storage and About.

### Removed
- Tapping the status line no longer saves and shares the log (it fired on stray taps). Use the Logs tab.

## [0.6.0] - 2026-12-20

### Added
- ⚙ Storage screen: phone free space; Crops' app size, user data and cache (as in Android Settings); each private folder; Download/crops and its subfolders; thumbnails and previews in memory. Android's app info page links to it.

## [0.5.0] - 2026-12-20

### Added
- Timings for every step in the log, FFmpeg `-benchmark` on every run, Media3's player log outside scrubs.
- `tools/profile.py`: replays the app's FFmpeg commands with hyperfine and perf.

### Changed
- Software-decoded thumbnails about 9% faster (`-skip_loop_filter all`; thumbnails only).

## [0.4.0] - 2026-12-20

### Added
- Exact strip thumbnails: FFmpeg decodes only the stretch on screen and streams tiny frames into memory (nothing written to storage).
- Wheat 🌾 app icon.

### Fixed
- IN and clip marks start exactly at the playhead at every zoom level (they used to cover whole tiles).

## [0.3.0] - 2026-12-20

### Added
- Rich logging; tap the status line to save and share the log.

### Changed
- Exports are saved through MediaStore, so Android only ever creates new files: nothing is overwritten or deleted.

### Fixed
- Opening a video hung on "Reading video…": FFmpegKit's file handles are single-use, so each FFmpeg run now gets a fresh one.

## [0.2.0] - 2026-12-20

### Added
- Gallery-style scrub strip under a fixed playhead, zoom from a minute per tile down to single frames, frame-exact export, automated tests on a real camera clip.

## [0.1.1] - 2026-12-20

### Fixed
- Portrait videos keep their rotation as metadata instead of being re-rotated.

## [0.1.0] - 2026-12-20

### Added
- First APK: open a video, mark IN/OUT clips, select one or several (numbered in pick order), export with FFmpeg 9.1 to Download/crops using YouTube's 1080p settings.

[0.7.0]: https://github.com/golosovsky/test/compare/3f5ea46...claude/gifted-cerf-835qw4
[0.6.0]: https://github.com/golosovsky/test/commit/3f5ea46
[0.5.0]: https://github.com/golosovsky/test/commit/fc4b5f5
[0.4.0]: https://github.com/golosovsky/test/commit/79e961b
[0.3.0]: https://github.com/golosovsky/test/commit/3d8e126
[0.2.0]: https://github.com/golosovsky/test/commit/57b8594
[0.1.1]: https://github.com/golosovsky/test/commit/4e6bea7
[0.1.0]: https://github.com/golosovsky/test/commit/c1baf49
