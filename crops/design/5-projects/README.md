# Projects of many videos

2026-12-23. **Built in 0.25.0, as drawn, after the owner's yes.** Clickable: [page](https://claude.ai/artifact/Fj3AMjSnp38gSKsNa4chLV) (private to the owner), or open
`index.html`, which holds everything it needs. `node check.js` runs its flows and checks its colours (a few seconds); `node check.js pictures` also takes the pictures anew.

## Asked for

Every edit is a project with a name and a date, old ones too. It holds one video or several, added at any time; one looks as it does now. A live selector of the video one is in. A colour
for each video, tints of it for its clips. Full path and details of every file within reach. Settings behind a gear of its own. Nothing slower. Videos only, for now.

## How it works

- **Opening Crops shows the projects,** each with the date it was made. *New Project* opens Android's picker, for one video or several. A name can be typed above it; left alone, it is the date and
  time. "Open with" and "Share" from Gallery go straight into a new project.
- **One video looks as today,** in today's colours. New are a plus at the left of the time, facing the crop button, and the gear at the top right; Undo moves beside the gear.
- **Several get a row above the strip:** a tab each, with a letter, a picture and its colour, and the plus at its end. The filled tab is the one on the strip. Tap another to switch; each keeps its place.
- **The row follows the result:** scrub or play that, and the filled tab and the strip change at each cut.
- **Tap the filled tab** for full path, size, length, date, picture and sound. There too: *Use All of It* (one whole clip) and *Remove* (its clips go along; Undo brings all back).
- **The name at the top** opens the open project, to rename it and see its files, with the other projects below.
- **Nothing cut:** the result is all videos, one after another, as one video is the whole of itself today. Tap one to save only that.
- Clips of several videos are called A1, B2: colour is never the only cue. One result, one song, one Save, one file.

| Job | Touches |
|---|---|
| New project of any number of videos | 1, and the picker (0, and the picker, today, but for one video only) |
| Go on with a project, from a fresh start | 1 (today the picker comes first) |
| Add videos | 1, and the picker |
| Switch to another video | 1 |
| Full path and details | 1 with several; hold the name with one, as today |
| Settings | 1 (2 today) |
| Join several whole videos | 1: Save |

## Colours

A video's colour is a fixed hue in OKLCH, a colour space in which lightness can change without the hue shifting. Its clips differ **only in lightness**, by the golden ratio, so they never run out and
neighbours always differ. Chroma is lowered until the colour exists on the screen, rather than cut off, which would bend the hue. A picked clip gets the white frame.

Eight hues, 45° apart, ordered so that neighbours in the row are far apart: blue, red, green, purple, orange, cyan, pink, olive. A ninth video starts over; its letter tells it apart.
Checked: 8 videos × 300 clips, plain, lighter and darkened: all 7200 lie nearest their own hue. The hue strays 8° at most, of the 22.5° there are.
A video keeps its colour when another is removed. The second video changes the colours of the clips cut before, once: from today's palette to tints.

## Tried with FFmpeg 9.1 on the desktop

Portrait and landscape clips of the phone, and one made 4K at 60 fps, in one result shown upright in the first video's shape (four shots of 1 s, the software encoder, two runs each):

| | Time | Frames |
|---|---|---|
| One video, as now | 2.2–2.3 s | 120 of 120 |
| Two videos of the same shape | 2.0 s | 120 of 120 |
| With landscape: turned, fitted, black around it | 1.9 s | 120 of 120 |
| With 4K at 60 fps | 3.1–3.2 s | 180 of 180 |

- **Videos like the first go through today's filters, unchanged.** Another shape gets `scale`, `transpose` and `pad` in the same single encode.
- Batches of different shapes and frame rates (30, 60, 30), joined by stream copy as now: 210 of 210 frames, identical to the batches, on time, no decoder warnings.
- Reading a video's index takes 33 ms per file on the reference clips. The first is read first, so it is on screen as early as now; the others follow behind.

**Not tried:** the phone. Whether its encoder's batches join as well as x264's across shapes and rates; how a cut between two files plays (the second decoder that made cuts smooth is made for it, but
between different sizes it may have to restart); switching videos on the strip.

## How to build it

| Need | Piece |
|---|---|
| Pick several | `OpenMultipleDocuments`; `SEND_MULTIPLE` for Share |
| Model | `Studio.Block` and `Clip` get a `file`, default 0; frame times come from that file. One file: the same numbers and FFmpeg commands as now, held by a test |
| Preview | `StudioPlayer`: a playlist item already is one source per run; it takes its run's file |
| Strip | probe, thumbnails, sound curve, position kept per file, so a switch reads nothing again. One 64 MB thumbnail cache for all |
| Export, mix | `Studio.exportJob`: an input per shot already; add the file, and the filters above where the shape differs |
| Crop | one per video, as they are framed differently. It catches on the result's shape, so filling the black takes one drag |
| Dates, origin | per shot, from its file; a photo is named and dated by the video it comes from |
| Project file | optional `title`, `created`, `files`, and `file` in clips and rows. Old projects: their date is in their id already (`20261222-091500-…`), and they keep the file name as their name. Several videos raise `crops_session` to 2: 0.24 would cut them from the wrong one, so it must leave them alone |

**Order,** each step with tests and measurements: 1. project file, model, export and mix, nothing to see; 2. start, names, dates, gear, details; 3. the row, adding, colours, preview; 4. the APK.

## Chosen for the owner, who agreed

- The result has the **first video's shape**; others lie in black unless cropped.
- An unnamed project is called by **date and time**, not the first file.
- A saved file of several videos is named after the project; of one, after the video, as now.

## Left out

- Pictures and more sounds as files of a project: the plus is where they would go.
- HDR and normal video in one project: the colours need converting, and whether the phone's FFmpeg can is not looked into. Until then a video that doesn't match would be refused, with the reason.
- One long strip of all videos: no selector needed, but the way from one to the next grows with their length.
