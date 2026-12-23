# State of Crops

> **Crops has moved to [golosovsky/crops](https://github.com/golosovsky/crops)** (2026-12-23), with its whole history. Don't go on here: start a branch from `main` there, run `tools/setup.sh`, and read its `STATE.md`
> and `CLAUDE.md`. Commits made here since can be brought over: its `STATE.md` says how. This copy stays as a backup, at 0.25.0.

For the next agent (or person): where things stand, and what to do next. Read this first, then follow the pointers. Facts live in the file
each pointer names; this page only says what is true **now**.

**Keep it true:** update it in the same commit as the work. Rewrite lines, don't append: history belongs in [CHANGELOG.md](CHANGELOG.md) and `git log`. Say how each claim is known. One screen, no more.

_Last updated: 2026-12-23, version 0.25.0, branch `claude/optimistic-pascal-0v0uzu` (goes on from `claude/optimistic-darwin-6nk9iy`)._

## In short

- Crops is the owner's own Android video editor for one phone, meant to be their daily driver for quick edits. FFmpeg 9.1 and Android's players do the work; the app is glue.
- It opens on the projects. A project has one video or several, and one screen: the preview, with several a row of tabs, the strip (what was filmed), the result under it (what will be saved), and three controls: what was made, the shutter (tap: photo, hold: clip), Save. Projects and Made in Crops lie in sheets over it; Settings has a gear.
- The result is one row of clips; Layers puts them over each other. There are no modes and no tabs any more.

## Two agents at once (since 2026-12-23)

- `claude/optimistic-pascal-0v0uzu` (second agent) has the newest app, 0.25.0 (code 32), with everything of `claude/optimistic-darwin-6nk9iy` (first agent, 0.24.0). The first agent should merge it before going on. `main` has no Crops.
- Nothing is half done.
- Before publishing, fetch and merge the other branch. `versionCode` must be higher than on both, or the phone refuses the APK; for `Crops.apk` never merge by hand, build it anew with `tools/release.sh`.
- Both will touch `MainActivity.kt`, `STATE.md` and `CHANGELOG.md`: small commits, pushed often.
- A new topic in the log needs a line in the README's list, or `LogCopyTest` stops the release.

## Threads

| Status | What | Where |
|---|---|---|
| confirmed on the phone | Cuts play smoothly (second decoder) | `StudioPlayer.kt` |
| confirmed on the phone (0.20.0: the owner's recording, and their word that all of it works "perfectly well") | The one screen: shutter, trim grips on the strip, result row. **Only add to it; don't change how it works or looks unasked: [DESIGN.md](DESIGN.md)** | `Shutter.kt`, `ResultView.kt`, `UiTest`, `ResultUiTest` |
| tested here with a pretend decoder, **not yet on the phone** | Minimized, it pauses and waits where it was; at the end it stops once (0.21.3) | `MainActivity.onStop`, `PauseTest` |
| on the phone (0.21.2 log): the strip rests on the frame given to the screen. The result, and the owner's eye, still open | Pause rests on the frame on screen, on both timelines (0.21.1) | `MainActivity.rest`, `StudioPlayer.rest`, `Export.restingFrame`, `PauseTest` |
| tested here, **not yet on the phone** | The log: every line begins with its topic, FFmpeg speaks only when it matters (0.21.2). How long a real one is now is open | [README, Logs](README.md#logs), `tools/log.sh`, `LogCopyTest` |
| tested here, **not yet on the phone** | The strip follows the result, with a jump at each cut (0.21.0) | `MainActivity.followStrip`, `ResultUiTest` |
| tested here, on every saved file | Everything made is dated when it was filmed. An upload to Google Photos is untried | `Taken.kt`, `Dates.kt` |
| tested here, **not yet on the phone** | Muting never touches the picture | `MixSound.kt`, `ResultUiTest` |
| tested here, **not yet on the phone** | Projects: kept from the moment a video opens, failed or cut-short work tried again, a 0.15.0 file opens unchanged | [SESSIONS.md](SESSIONS.md), `SessionsTest` |
| tested here, **not yet on the phone** | Saving the result, and saving while minimized | [STUDIO.md](STUDIO.md), `WorkService.kt` |
| tested here, **not yet on the phone** | Save's menu in one touch, the card, the preset list, the two sheets | `SaveMenu.kt`, `JobCard.kt`, `Lists.kt`, `WorkTest`, `SaveUiTest` |
| measured and tested here, **not yet on the phone** | Cut and compress in one run, one file; new presets (0.23.0) | [README](README.md#compress-shrink-a-video-without-a-visible-loss), `Compress.kt`, `Work.kt`, `WorkTest` |
| scored here on real noise, **not yet on the owner's videos** | The sound's line shows speech (0.23.0) | [README](README.md#audio-lane-events-above-the-background), `Wave.kt` |
| tested here on real frames, **the moving preview not yet on the phone** | Crop the picture (0.24.0) | [README](README.md#crop-keep-a-part-of-the-picture), [design/4-crop](design/4-crop/README.md), `Crop.kt`, `CropView.kt`, `CropTest` |
| from the owner's recording; the fix is tested here, **not yet on the phone** | The strip ends where the video does (0.22.1) | `MainActivity.tileWidth`, `UiTest.theStripEndsWhereTheVideoDoes` |
| tested here, **not yet on the phone** | Music: a song from the phone under the clips or the whole video (0.22.0) | [STUDIO.md](STUDIO.md), [design/3-music](design/3-music/README.md), `MusicUiTest` |
| tested here, **not yet on the phone** | How loud each row is: hold its speaker (0.22.0) | `ResultView.unfold`, `MusicUiTest` |
| from the owner's log; the fix is tested here with a pretend decoder, **not yet on the phone** | No frames lost in a smaller file (0.22.0) | `Work.either`, [QUIRKS](devices/galaxy-s25-fe/QUIRKS.md) |
| tested here, **not yet on the phone** | Open, in Made in Crops: another app shows the file (0.22.0) | `MainActivity.openElsewhere` |
| **bug, reported from the phone, not looked into yet** | The progress bar disappears on play while saving | [todo/progress-bar-gone-on-play.md](todo/progress-bar-gone-on-play.md) |
| **put off by the owner** | A song from YouTube | [todo/youtube-import.md](todo/youtube-import.md) |
| **built, steps 1 to 5 of 6** | The approved redesign. Left: the haptics, tuned with the owner on the phone | [HANDOFF](design/2-second-redesign/HANDOFF.md) |
| tested here by finger and frame by frame, **not yet on the phone** | Projects of several videos, names and dates, the start screen, details, the gear (0.25.0) | [README](README.md#projects-of-several-videos), [design/5-projects](design/5-projects/README.md), `Tints.kt`, `FileTabs.kt`, `SeveralUiTest` |

## Open questions, for a log from the phone

- Does installing over 0.15.0 or later keep every saved session, and does an export cut short by Android come back with Try again? Only faked in tests.
- Does saving use the hardware encoder with 4 clips per batch, and how fast is it? Look for `work: trying` and `x real time`.
- How fast are Everyday, Light and Archive on the phone, and is Cool faster or cooler at all? Only estimated: Everyday about 3 times real time, Archive about 7 times slower than it. Look for `x real time`.
- Across a cut from one video to another: does the picture stand still, and for how long? Look for `studio play:`. And do batches of different shapes join when the phone's encoder made them? Look for `work: trying`, `frames came through`.
- How long after pressing the shutter does the video play? Look for `shutter: playing`. On a desktop 2 to 5 ms after the hold is recognised, but without a real decoder.
- How long after tapping the speaker does the sound change? Expected about half a second: the mix, then the speaker's buffer.

## Problems that came back, or could

- **Frames are not evenly spaced.** Switching cameras holds one for a second. Two bugs came from assuming otherwise: [QUIRKS](devices/galaxy-s25-fe/QUIRKS.md).
- **No test shows moving pictures.** Robolectric has no real decoder; freezes and flicker were only ever seen on the phone. Say so when reporting.
- **FFmpeg's AAC encoder can hang** in its default mode. Don't remove `-aac_rc abr`.

## Next move

0.25.0 waits for the owner's word: how a cut between two videos plays, above all from portrait to landscape; how switching feels; the colours on the real screen. In the preview a video of another shape fills the preview by itself; the saved file sets it in the first one's shape. From 0.24: does the cropped preview move and clip cleanly (the player's surface is moved by Android; no test shows it), is the frame easy to grab near the screen's edge, does speech show in the line, are the presets right. From 0.22: adding a song, how its row and the volume slide feel. Still open from 0.21.3: minimizing while playing on both timelines, the end of a video, and minimizing with the shutter held (untested; the clip should wait, locked).

Step 6 of the [HANDOFF](design/2-second-redesign/HANDOFF.md) needs the owner: how the shutter, the lock, the slide in Save's menu and each vibration feel (all in one table in `Haptics.kt`). Ask for a log after a save too, then settle the open questions above.

## Map

| To know | Read |
|---|---|
| What is put off, with all that is known about it | [todo/](todo/README.md) |
| How to set up, build, test, and the owner's rules | [CLAUDE.md](CLAUDE.md) |
| What each feature does, and what each test proves | [README.md](README.md) |
| The result: model, choices, measurements, what was rejected and why | [STUDIO.md](STUDIO.md) |
| The save format | [SESSIONS.md](SESSIONS.md) |
| The phone: facts, quirks, reference clips | [devices/](devices/README.md) |
| The design philosophy, before any change to the interface | [DESIGN.md](DESIGN.md) |
| Interface concepts, kept whole | [design/](design/README.md) |
| What changed in each version | [CHANGELOG.md](CHANGELOG.md) |

Code is in `app/src/main/java/dev/crops/`. Without Android: `Export` (FFmpeg commands), `Timeline` (the strip), `Studio` (the result), `Crop`, `Tints`. With it: `MainActivity` (glue), `Shutter`, `ResultView`, `SaveMenu`, `JobCard`, `FileTabs` (the videos), `Lists` (what the sheets and the start screen list), `StudioPlayer`, `Sessions` (projects), `Work` (export and compress, whichever window is open), `Engine` (FFmpegKit, or desktop FFmpeg in tests).
