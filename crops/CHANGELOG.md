# Changelog

All notable changes to Crops. The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/) and versions follow [Semantic Versioning](https://semver.org/spec/v2.0.0.html). The app shows its version under ⚙ Settings › About, and logs it as the first line of every session.

Versions before 0.7.0 were numbered afterwards, one per APK that was published.

## [0.25.0] - 2026-12-23

### Added
- **Projects of several videos.** Pick as many as you like for a new project, or add them later with the plus. A row above the strip has a tab for each, in its own colour; tap one to go to it, and each stays where you left it. Clips are tints of their video's colour and are called A1, B2. The result, its preview and the saved file go across all of them; the row and the strip follow it. The first video gives the shape, others lie in black unless cropped, and each video has a crop of its own.
- With nothing cut, several videos are saved one after another. Tap one in the result to save only that.
- **Crops opens on your projects,** each with the date it was made, old ones too. *New Project* takes a name, or the date and time.
- **Everything about a video:** full path, exact size, length, when it was filmed, picture and sound. Tap the filled tab, or a video in the open project. *Use All of It* and *Remove* are there too.
- Several videos can be shared to Crops at once.

### Changed
- **Settings has its own button,** the gear at the top right. Undo is beside it.
- A tap on the name shows the open project, to rename it and see its videos, above the others.

### Fixed
- Cancelling a save in its very first moment could end as "failed".

## [0.24.0] - 2026-12-23

### Added
- **Crop the picture.** The button beside the time unfolds a frame with thirds: drag a corner, a side, or the middle. It catches on 9:16, 4:5, 1:1, 4:3 and 16:9. Tap the button again, or play, and the preview shows what will be saved. It holds for everything made of the video: clips, joined clips, the whole video, every preset, photos. Undo takes it back, and the project remembers it.

### Fixed
- The time could end in "…" when its field was measured on digits that sit closer together.

## [0.23.0] - 2026-12-23

### Changed
- **Cutting and compressing are one run and one file.** A preset after a cut is made straight from the camera's frames: better, 7–12% smaller and faster than compressing an export. It no longer saves the export too; Original makes that one.
- **The presets are new:** Everyday (looks the same, about 35% of the size), Light (about 24%), Archive (about 15%, very slow), and Cool, the phone's video chip, off at first. Small, Night and YouTube are gone. Any of them can be on. All keep 1080p.
- **The sound's line shows speech.** It is no longer scaled to the loudest moment, and very quiet clips count too. Louder background noises show more often as well.
- Save's menu says how long a preset will take, once it has run on this phone.

### Fixed
- A compressed file can't get bigger than the video: presets never use more bits than it has, and a video that is small already isn't offered a second loss.

## [0.22.1] - 2026-12-23

### Fixed
- **The strip went on past the end of the video,** by up to one tile, and could be dragged there: the time stood still, and it sprang back when let go. Its last picture is now only as wide as what was filmed, so the strip and the result end together, at every zoom.
- The sound's line stopped up to 0.3 s before the end. It now goes on for as long as there is sound.

## [0.22.0] - 2026-12-22

### Added
- **Music under the clips.** The stack button now opens a row for a song as well: tap *Add Sound* and pick a file from the phone (MP3, M4A, WAV, FLAC and more). It has the same curve as every clip, plays as long as there is picture, and never makes the result longer. Hold and drag it, left past the start to skip its intro; tapped, it has grips on itself, and the bin removes it. Folded away, a thin line of it stays. Crops keeps its own copy, so a project never loses its song.
- **Nothing has to be cut for that:** with a song under the whole video, Save keeps the camera's picture bit for bit and makes only the sound anew.
- **How loud each row is:** hold a speaker and slide. Clips, the whole video and the song, from silent to twice as loud; the bar folds away by itself. A tap still mutes.
- **Open**, beside Share in Made in Crops: look at a video or photo in another app, picked from Android's list.

### Fixed
- **A YouTube copy of an export came out bigger than the export** (18.8 MB from 18.2 MB on the phone) and a little worse: both have the same settings, YouTube's recommended ones. After a cut, Save now says that Original is YouTube-ready instead of offering it again.
- **A smaller file made from an export could miss frames** (4 of 521 on the phone, lost in the phone's own H.264 decoder). FFmpeg decodes H.264 itself now, and Crops counts the frames of every file before saving it; if any are missing, it makes the file again without the phone's decoder.
- Fast never asks for more bits than the video has, so a small video no longer grows.

## [0.21.3] - 2026-12-22

### Fixed
- **Crops played on when minimized,** and was heard. It now pauses when it leaves the screen, and waits where it was.
- **At the end of the video, play and pause flickered** and the last frame's sound repeated without end: Crops went back to the last frame, but the player was still set to play. It now stops there once; play then starts over.
- The result, changed after it had played to its end, could start playing by itself.
- The result, paused in the very moment one clip gives way to the next, showed the new clip's picture while the line and the frame number stayed at the old clip's end.

## [0.21.2] - 2026-12-22

### Changed
- **The log is far shorter and easy to search.** Every line of Crops' own begins with its topic (`pause:`, `play:`, `work:` …). FFmpeg's own words, 84% of a real log, are now whole lines and appear only while a file is made or when something fails; every other run is one line with its result, time and memory.
- A log too long for the clipboard now loses its middle, not its beginning, which says what phone it is.

### Fixed
- Thumbnails could stay away for as long as a video was open, if it was read before the screen was first laid out. Seen in tests only.

### Internal
- The whole test suite takes about 2 min 25 s instead of 8 min 11 s: files FFmpeg made before are used again while nothing they depend on changed. `tools/release.sh` tests, builds and publishes in one go.

## [0.21.1] - 2026-12-22

### Fixed
- **Pause stepped back** one or two frames. The player gives the screen frames up to 50 ms ahead of its clock, and Crops then went to the clock's frame. It now stays on the frame you see, and a clip made by holding the shutter ends on that frame too.
- **The result, paused,** stood one or two frames behind its own picture, so a photo from there was not quite what you saw.
- The result's preview could skip a clip's first frame, or show the frame after the one asked for: FFmpeg and ExoPlayer differ by a millionth of a second about when a frame begins. Exports were always right.
- Paused in the very moment of a cut, the result kept showing the old clip's last frame.

## [0.21.0] - 2026-12-22

### Added
- **The strip follows the result:** scrub or play the lower timeline and the upper one shows where in the video that moment is, with a jump at each cut. Touch the strip, or press the shutter, and you go on from that moment. It used to stand still.

### Fixed
- The frame number beside the time was sometimes cut off (`f…`, `f2…`).

### Tests
- Every file that a test of the screen or of saving makes is checked for its date: the moment that was filmed, in every date field of an MP4, in a photo's EXIF, and in Android's "date taken" (`Dates.kt`).

## [0.20.0] - 2026-12-22

The fifth step of the redesign, and the last one in code: the two sheets. The sixth, tuning the vibrations, needs the phone.

### Changed
- **Made in Crops** is a grid, newest first: photos, exports and smaller files together, each marked with its length and preset. Tap one to **Share** it or to **Open in Crops**. Videos and photos can now be shared from there.
- **Projects** has one row per video that says how it stands: *Today · 3 clips · 2 files saved*, *only looked at*, or *Small failed, export saved* with **Try Again** beside it.
- The log says at its start what the phone is and can do: chip, cores, memory, screen, vibrator, and every video codec with its limits.
- A choice going by in Save's menu and a failed file have a vibration of their own.

## [0.19.0] - 2026-12-22

The fourth step of the redesign: saving in one touch.

### Added
- **Save's menu:** press Save, slide up to a choice, let go. The original is nearest the thumb, then your presets, smaller and smaller; each says about how big the file will be, and ticks under the finger. A tap opens it too, to tap in.
- **The card:** a row for each file being made, with its own progress: next, percent, saved with its size, or failed. If only the smaller file fails it says that your export is saved, and **Try Again** makes just the smaller one. Share is there when all is done, and the card goes by itself after 6 seconds.
- **Settings › Save menu:** every preset in plain sight, with a round check and how much of the size is left. A fifth is refused.

### Fixed
- A cancel in the very first moment of a job was lost.

## [0.18.0] - 2026-12-22

The third step of the redesign: one screen. No tabs, no modes: the video, what was filmed, what will be saved, and a shutter.

### Added
- **The shutter.** Tap it for a photo, hold it for a clip. Slide up while holding to lock it, scrub to the end, and tap.
- **The result**, a row under the zoom ring: every clip joins it as you cut. Touch it to see and play what will be saved. Hold a clip and drag it to change the order.
- **Layers:** the stack button gives each clip a row of its own, to overlap, hide or mute, as Studio did.
- **Tap a clip** to pick it: grips on the strip trim it, Save saves only that one, and the bin removes it.
- **Undo**, for every edit.
- **Save** joins everything in the result; with nothing cut it is Compress. It stops the work while something is being made.

### Changed
- Black, white and grey, in the Geist typeface. The strip, its sound curve and the zoom ring are as they were.
- The file name opens the projects, and *Settings* and *Open Video…* with them. Hold it for the video's details. The button at the left holds everything Crops made.
- A clip is one thing: its picture and sound are moved and trimmed together. Projects with sound trimmed apart keep it and sound the same.
- Clips of older projects that weren't on Studio's timeline are now at the end of the result, so that none is lost.
- The log is in Settings.

### Removed
- The six tabs, IN and OUT, the clip chips and their multi-select, and the trim mode with Apply and Discard.

## [0.17.0] - 2026-12-22

The second step of the redesign: export and compress are two acts, never one.

### Added
- **Hold Export**, in Crops or in Studio, for *Original, then* one of your presets. The export is saved first; then a smaller file is made from it and saved as well.
- If the second part fails or is cancelled, the export is already saved, and **Try again** makes only the smaller file. It needs neither the project nor the original video for that.
- Settings › **Presets when saving:** which presets that menu offers, at most four. One that can't take the open video is greyed and says why.
- Export says **Cancel** while something is being made.

### Changed
- The presets have short names: Fast, Small, Smallest, Night, Plays anywhere, YouTube.
- Joining clips goes through Studio's exporter. 20 clips peak at 552 MB instead of 941 MB, and no number of clips got slower (measured on a computer).
- Clips that don't overlap keep their sound exactly as recorded: the limiter only works where sounds are added up.
- Work belongs to the app, not to its window: closing and reopening the window finds it as it is.

### Fixed
- **Cancel** is over at once. It used to wait until FFmpeg had finished the frames it was holding: 5 s for the small presets on a computer, more on the phone.
- An app killed while a finished video was being copied to Downloads could leave half a file there. It is now invisible until it is whole, and Android removes it if it never is.
- Cancelling a compression no longer stops the strip's thumbnails and Studio's sound along with it.

## [0.16.0] - 2026-12-22

The first step of the second redesign: nothing you do is lost while the rest is rebuilt. Sessions saved by 0.15.0 open as they were.

### Added
- **Try again:** an export or compression that failed, or was cut short because the app was closed or the phone went off, is listed under its project in Projects. A tap runs it again as it was asked for then, even if the edit has moved on. Crops says at its next start when something was cut short.
- A project remembers what was saved from it, and FFmpeg's error when something failed.
- **Undo** after removing a project, instead of a question before it.

### Changed
- **Sessions are now Projects:** every video is kept from the moment it is opened, whether or not anything is cut. Removing the last clip no longer removes the project.
- Opening the same video again starts a new project; the old one stays in the list.
- Crops stays below Android's limit on videos an app may keep reading, by giving up the ones not used for longest. Their projects stay and ask for the video.

### Fixed
- A saved file that can't be read was left out of the list without a word. It is now shown, and kept as it is.

## [0.15.0] - 2026-12-22

### Added
- **Sessions tab:** every edit saves itself as it is made and when the app is minimized: marks, clips, picks, Studio's timeline, white line and zoom. Tap one to go on with it, hold to remove it. When Android ends the app in the background, coming back to it restores the edit by itself. The format is in [SESSIONS.md](SESSIONS.md).
- [STATE.md](STATE.md): where the project stands, for the next agent. [devices/](devices/README.md): one folder per tested phone, with its quirks.
- The log says when a mark lands on a frame that stands still, when a session is saved or restored, and whether a Studio edit had to reload the picture.

### Changed
- The IN mark has the colour its clip will get, instead of red.

### Fixed
- **Studio's preview flickered when a sound was muted or switched on,** and could jump back up to a second. The picture is no longer reloaded for that: the new mix is swapped in just before the speaker. Edits that do change the picture keep the last one up instead of going black.
- The IN mark was as wide as a clip where the camera had been switched while filming: that frame lasts a second in the file.

## [0.14.0] - 2026-12-21

### Added
- **Studio: Export** makes one new video of the timeline, as previewed: top row's picture, all unmuted sounds mixed, black where nothing is. Saved in `Download/crops/studio` and listed in Artifacts. Editing can go on while it runs.
- **Exports and compression go on when the app is minimized** or the screen is off, with progress in a notification and another when done (Android asks for permission once).
- The log lists every shot of an export and how long each FFmpeg run took.

### Changed
- Studio's sound bars draw the same curve as the strip's audio lane: Events, or Loudness area if that is chosen in Settings.

### Fixed
- **An export could hang forever** on some sounds, in Crops too: FFmpeg 9.1's AAC encoder in its default mode never returned for 29 of 75 test mixes at 384 kbps. Exports now use its average-bitrate mode, which finished all 150.
- 0.13.0's fix for the freezes at cuts is confirmed on the phone.

## [0.13.0] - 2026-12-21

### Added
- **Studio: editing.** Tap a clip to select it. Hold it to move it along the timeline or to another row. Double-tap to trim: handles on both ends of its picture and of its sound, with Discard and Apply (Back discards). While trimming, the preview shows the original's frame at the handle. Clips and handles catch on other clips' edges, the start and the white line, with a click; a thud marks the end of the source. Holding near a side scrolls the timeline.
- **Studio: eye and speaker on every row** hide a clip's picture or mute its sound. Nothing moves when they are switched.
- Going back to Select and picking other clips keeps the edits already made.
- The log has a line for every Studio edit with the resulting cuts, how long the preview and the mix took, and how far ahead of each cut the next decoder started.

### Changed
- **Zoom is continuous**, on the strip and in Studio, by ring or pinch; it used to jump from level to level.
- **The ring is felt more:** more ridges, a crisper tick for each, full-strength clicks and thuds.
- **All buttons are on one line** and the preview is taller. Open 📂 and Settings ⚙ moved next to the file name.
- Copied logs that are too long lose Android's own lines first, not the app's.

### Fixed
- Studio's picture froze at cuts (up to 1.3 s on the phone): one decoder had to catch up from the previous keyframe after each cut. A second one now does that ahead of time (ExoPlayer's pre-warming). To be confirmed on the phone.
- The zoom ring could start more than a notch away from the actual zoom.

## [0.12.0] - 2026-12-21

### Added
- **Studio** 🎛, first part: a tab that puts the clips of the open video on a timeline of their own ([STUDIO.md](STUDIO.md)). Pick clips, tap **Next**, then scrub, zoom and play the new video. One row per clip, a video bar over an audio bar with its waveform; rows scroll vertically and follow the clip being shown; the white line runs through all of them. Moving, trimming and exporting come next.
- Every IN+OUT clip has its own colour, on the strip, on its chip and in Studio.
- The log says how smoothly Studio plays each cut (`studio play:` lines), and how many videos the phone's codecs can handle at once.

### Changed
- Selected clips on the strip keep their colour and get a white frame (they turned green); their chips still turn green.

## [0.11.1] - 2026-12-21

### Fixed
- **Filmed-at dates were up to one video length late.** Android's camera stamps `creation_time` when recording *stops*, so snapshots and one-clip exports of camera videos are now dated from stamp − duration (the 4.7 s test clip: 20:05:44.27, not 20:05:49). Other files are unchanged.
- Origin records now store when each clip was filmed, so snapshots of joins, compressed videos and exports of exports carry their own moment's date.
- Compress progress follows FFmpeg's frame count. FFmpeg 9.1's output time can step back when audio is re-encoded (YouTube 1080p: 4.7 s, then 2.6 s), which would have made the bar jump back.

### Added
- `tools/setup.sh`: one command for the whole toolchain (JDK 21, Android SDK, desktop FFmpeg 9.1 pinned by lock file, hyperfine/perf), so every machine and session tests against the phone's FFmpeg release. Gradle finds it and the reference clip without environment variables.
- [devices/galaxy-s25-fe/README.md](devices/galaxy-s25-fe/README.md) (then `DEVICE.md`): everything known about the S25 FE from its files and logs, for end-to-end testing.
- The three S25 FE reference clips (`testdata/`) and the signing key (`signing/crops-debug.keystore`) are in the repository: every machine runs the same tests and builds APKs that install as updates.
- Tests now run on FFmpeg 9.1 (was 6.1 on the build machine); the old audio-bitrate failure is gone.

## [0.11.0] - 2026-12-21

### Added
- **Artifacts** 🗃 (replaces the Viewing room): everything Crops made, in three sections: **Crops** (exports), **Compressed** and **Snapshots** (big thumbnails). Tapping a video makes it the video the **whole app** works on: strip, marks, Compress and snapshots, so you can compress an export or cut clips out of a compressed video.
- The bar at the top of every tab names the open video, with its full path.
- **Snapshot** 📷: the frame under the playhead as a lossless PNG in `Download/crops/snapshots` (full size, upright, 16-bit for 10-bit video), bit-identical to the decoded frame.
- **Dates:** a snapshot's EXIF date (and MediaStore's date taken) is when that moment was filmed: the video's creation time + the frame's time, to the millisecond, with the camera's UTC offset. An export of one clip is dated at its first frame; a join and a compressed video keep the original's date.
- **Origin:** exports and compressed videos record what they were made from (source, frame ranges) in their own MP4 comment tag. A snapshot of an artifact is taken from the original when it's still there and unchanged, else from the artifact.
- A **time ruler** on the strip, spaced for the zoom level (minutes down to a tick per frame), replaces the per-tile labels.

### Changed
- The **zoom wheel** is a knurled ring right under the strip, without numbers: a faint tick per ridge, a click per zoom level, a thud and Android's stretch at either end; tap left or right of the centre mark to turn to that level.

### Fixed
- Exports had no creation time: FFmpeg's automatic metadata copy leaves it out. It's now always set.

## [0.10.1] - 2026-12-21

### Fixed
- The x265 presets (HEVC balanced, Low light, HEVC smaller) failed on the phone with "Invalid or incompatible profile set: main": the phone's x265 is built for 10-bit only. They now always encode HEVC Main 10 (same size and quality as 8-bit, measured on all three test clips).
- A new log, export or compressed file showed **0 B** until Android's media scanner caught up; the size now comes from the file itself. The same fix applies to Settings › Storage.

### Added
- The **Viewing room** has two sections: **Exports** (`Download/crops`) and **Compressed** (`Download/crops/compressed`). A finished compression puts a badge on its tab.

### Changed
- **HEVC hardware** comes first and is the recommended preset: the phone's x265 has no NEON code, so software HEVC runs about 4.4× slower than on a normal build, and the presets now say so.
- "Low light (HEVC 10-bit)" is now "Low light (HEVC)", since every HEVC software preset is 10-bit.

## [0.10.0] - 2026-12-21

### Added
- **Compress** 🗜 tab: shrink the whole open video on the phone with FFmpeg, no messenger in between. Six presets, most useful first: **HEVC balanced** (recommended), **HEVC hardware**, **Low light (HEVC 10-bit)**, **HEVC smaller**, **H.264 quick** and **YouTube 1080p (H.264)**. Each card shows what it does, its measured size and quality on test clips, pros and cons, and the exact FFmpeg flags (tap the card). The original is only read; results go to `Download/crops/compressed/<name>_compressed_<yyyyMMdd-HHmmss>_<preset>.mp4`, listed under the presets (tap to play).
- Progress while compressing is FFmpeg's own statistics line (frame, fps, position, size, bitrate, speed), plus Cancel.
- **Events** look for the audio lane, now the default: the local background noise becomes the ground, and only what rises above it (a laugh, a word, a clap) is drawn, scaled so the video's strongest moments fill the lane.

### Changed
- ffprobe also reads the colour transfer, so HDR video keeps 10-bit when compressed (8-bit presets say why they're unavailable).



### Added
- The first setting: **⚙ Settings › Timeline › Audio lane**. Choose a **loudness area** (FFmpeg's EBU R128 loudness meter, filled underneath; the default for now), **bars** (the mirrored peak-level look of 0.8.0) or a **pencil line** (peak level).

### Changed
- The audio lane is pinned to the video's time, so it slides with the thumbnails without changing shape (0.8.0's bars jiggled while the video played). It sits above the time labels.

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

[0.10.0]: https://github.com/golosovsky/test/compare/abbb4e8...claude/eager-tesla-mpkgnh
[0.9.0]: https://github.com/golosovsky/test/commit/abbb4e8
[0.7.0]: https://github.com/golosovsky/test/compare/3f5ea46...claude/gifted-cerf-835qw4
[0.6.0]: https://github.com/golosovsky/test/commit/3f5ea46
[0.5.0]: https://github.com/golosovsky/test/commit/fc4b5f5
[0.4.0]: https://github.com/golosovsky/test/commit/79e961b
[0.3.0]: https://github.com/golosovsky/test/commit/3d8e126
[0.2.0]: https://github.com/golosovsky/test/commit/57b8594
[0.1.1]: https://github.com/golosovsky/test/commit/4e6bea7
[0.1.0]: https://github.com/golosovsky/test/commit/c1baf49
