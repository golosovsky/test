# Handoff: build the second redesign

For the agent who builds this. The owner has approved the design and wants it in the app. Nothing of it is built yet.

**Baseline, 2026-12-22:** version 0.15.0, app code as of 7fdd8e8; all 100 tests pass (`./gradlew testDebugUnitTest`, under 4 minutes).

## Read first, in this order

1. [../../CLAUDE.md](../../CLAUDE.md) and [../../STATE.md](../../STATE.md): setup, tests, the owner's rules.
2. [README.md](README.md): what to build and why. It wins over the prototype where they differ.
3. [pictures/](pictures/): all twelve screens. [project/Main.dc.html](project/Main.dc.html): exact sizes, colours, texts and behaviour; the
   other files there only open it on one screen. The owner can click through it on the
   [canvas](https://claude.ai/artifact/YW8voUxTRoW5Kwp3oWv9y1), which is private to them.

## What the owner cares about

- Fewest touches and fewest buttons. If you need a new button, look for a way without it first.
- The timeline strip, its sound curve and the zoom ring stay as they are: "perfect as is".
- Never slower: measure before and after. FFmpeg, Android and proven libraries before new code.
- It is their daily driver. Every APK you hand over must be fully usable, with all their saved sessions.

## What is there already

| Needed | Exists | To do |
|---|---|---|
| Strip, sound curve, ruler, zoom | `MainActivity.setUpStrip`, `AudioLane`, `RulerMarks`, `ZoomWheel` | keep; add trim grips for the picked clip |
| Clips | `Session.mark` (IN, then OUT) | the shutter calls it on press and on release |
| Photo | `MainActivity.snapshot()`, lossless PNG | move to a tap on the shutter |
| Result and layers | `Studio`, `StudioTimeline`, `StudioPlayer`, `MixSound` | one row by default, all rows with the layers button; drop the separate picture and sound trims |
| Export | `Export.exportJob`, `Studio.exportJob` (batches, less memory), `runExport` | use Studio's for more than one clip; it also closes the 1.4 GB thread in STATE.md |
| Compress | `Compress.PRESETS`, `Compress.args`, `compress()` | takes whole videos, so give it the export as input |
| Background work | `WorkService`, `beginWork` / `endWork` | one run over both stages |
| Saved edits | `Sessions`, `SavedSession` ([SESSIONS.md](../../SESSIONS.md)) | becomes Projects, below |
| Files made | `Library`, `showArtifacts` | becomes the Made in Crops grid |
| Haptics | `Haptics`, `Feel` | new feels for cut, lock, choice, saved, failed |
| Settings | `SettingsActivity` | the preset list, at most four on. Its `CHANGELOG` link points at an old branch |

## Projects: how to store them

Decision: keep one JSON file per project, written with `AtomicFile`, in the app's private `files/`. Not SQLite: there is one writer, small records and
nothing to query, the format exists and is tested, and one damaged file can't take the others with it. Installing an update over the app keeps `files/`.

What must change:

- **Save from the moment a video opens.** Today `sessionNow()` returns null until something is marked, and `keepSession()` deletes the session when
  its last clip goes. Both rules end. `SessionsTest.nothingMarkedIsNothingSaved` tests the old rule: rewrite it to the new one.
- **Remember the work.** Add an optional `jobs` list: when, which preset, a copy of the clips and rows as they were, and for each stage its state,
  its file and FFmpeg's error. A retry uses that copy, so it works even if the edit has moved on.
- **A job cut short** (app killed, phone off) is found at the next start and shown as interrupted, with Try Again.
- **Never lose one in silence.** `Sessions.list()` skips files it can't read. Keep the file and show it as unreadable.
- **Test the upgrade:** commit a session file as 0.15.0 writes it, including one with separately trimmed sound, and test that it opens unchanged.
  Only add optional fields; see "Extending it" in SESSIONS.md.
- **Reading many:** the list reads every file. Measure it with 500 projects.
- **Access to the videos:** each project needs its video's lasting read permission, and Android caps how many an app may hold. Look up the
  cap for this phone's version and decide what happens at it. A moved or deleted video must still show its project, and ask for the file.

Not covered: uninstalling the app or clearing its data removes the projects (`allowBackup` is false).

## Two stages: traps

- Save stage 1 to Downloads **before** stage 2 starts. `runExport` deletes its scratch folder at the end; stage 2 needs the file or its new address.
- Stage 2 needs a probe of the export, not of the source: other length, frame times and perhaps codec.
- `compress()` records the whole source as the origin. For stage 2, carry the export's origin over, or photos taken from the small file go
  back to the wrong frame.
- Presets that refuse HDR (`unavailable`): show them greyed, with their reason, not hidden.
- Progress is per stage and comes from FFmpeg, as today.

## Order of work

Each step ends with tests, measurements, STATE.md, and an APK the owner can use.

1. **Projects storage**, with today's interface. First, because it protects the owner's work during all the rest.
2. **Two stages and the preset list**, still with today's interface, if it stays small; otherwise with step 4.
3. **The one screen:** black, white and grey, Geist fonts (bundled: the app has no network permission), preview, strip, result row, shutter with
   lock, trim grips, undo. Clips no longer split.
4. **Save menu, stage card, Settings.**
5. **Projects and Made in Crops** sheets; then remove the six tabs and what only they used.
6. **Haptics**, tuned with the owner on the phone.

## How to know it is right

- Every touch count in README.md's table, as a UI test.
- Stage 2 failing, stage 1 failing, cancel in each, and the app killed in each: the right file exists, the card says so, Try Again works.
- No test here shows moving pictures or a vibration. Ask the owner to try holding to cut, the slide to lock and the haptics, and say plainly
  what you could not check.
- Measure how long the preview takes to start after pressing the shutter. If it lags, the design's main gesture feels broken.

## Choices made for the owner, to confirm when it comes up

- "Four at max" is read as Original plus four presets.
- The four on at first: Fast, Plays anywhere, Small, Smallest (`hevchw`, `h264q`, `hevc`, `hevc26`).
- Opening the same video again starts a new project; the old one stays in the list.

`node check.js project/Main.dc.html` runs the prototype's logic through every flow above (about 30 s). Test the app with the app's own tests.
