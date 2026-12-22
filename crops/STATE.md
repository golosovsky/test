# State of Crops

For the next agent (or person): where things stand, and what to do next. Read this first, then follow the pointers. Facts live in the file
each pointer names; this page only says what is true **now**.

**Keep it true:** update it in the same commit as the work. Rewrite lines, don't append: history belongs in [CHANGELOG.md](CHANGELOG.md) and `git log`. Say how each claim is known. One screen, no more.

_Last updated: 2026-12-22, version 0.17.0, branch `claude/jolly-tesla-w0ezei`._

## In short

- Crops is the owner's own Android video editor for one phone, meant to be their daily driver for quick edits. FFmpeg 9.1 and Android's players do the work; the app is glue.
- Tabs: Crops (mark and cut), Studio (put clips on a timeline, export one new video), Compress, Artifacts, Projects (every video opened, and what was made of it), Logs.
- Studio is the feature that matters most. It is complete end to end: select, arrange, trim, layer, mute or hide, export.

## Threads

| Status | What | Where |
|---|---|---|
| confirmed on the phone | Studio's cuts play smoothly (second decoder) | `StudioPlayer.kt` |
| tested here, **not yet on the phone** | Muting never touches the picture | `MixSound.kt`, `StudioUiTest` |
| tested here, **not yet on the phone** | Projects: kept from the moment a video opens, failed or cut-short work tried again, a 0.15.0 file opens unchanged | [SESSIONS.md](SESSIONS.md), `SessionsTest` |
| tested here, **not yet on the phone** | Studio export, and exporting while minimized | [STUDIO.md](STUDIO.md), `WorkService.kt` |
| tested here, **not yet on the phone** | Export, then compress: two files, each saved on its own, Try again does only the rest; Cancel is over at once | `Work.kt`, `WorkTest` |
| **being built**: steps 1 and 2 of 6 (project storage, two stages) done | The approved redesign: shutter, result row, one Save, clips never split into picture and sound, export and compress as two stages, every project kept | [HANDOFF](design/2-second-redesign/HANDOFF.md) |

## Open questions, for a log from the phone

- Does installing 0.17.0 over 0.15.0 or 0.16.0 keep every saved session, and does an export cut short by Android come back with Try again? Only faked in tests.
- How long does the list take? Look for `projects: N, ... read in`.
- Does Studio's export use the hardware encoder with 4 clips per batch, and how fast is it? Look for `work: trying` and `x real time`. The Crops tab now uses the same exporter.
- Is Fast worth having after an export? It asks for 7 Mbit/s, the export for 8. Look for `work: compress SAVED` and its bytes.
- How long after tapping the speaker does the sound change? Expected about half a second: the mix, then the speaker's buffer.

## Problems that came back, or could

- **Frames are not evenly spaced.** Switching cameras holds one for a second. Two bugs came from assuming otherwise: [QUIRKS](devices/galaxy-s25-fe/QUIRKS.md).
- **No test shows moving pictures.** Robolectric has no real decoder; freezes and flicker were only ever seen on the phone. Say so when reporting.
- **FFmpeg's AAC encoder can hang** in its default mode. Don't remove `-aac_rc abr`.

## Next move

Step 3 of the [HANDOFF](design/2-second-redesign/HANDOFF.md): the one screen. Also ask the owner for the 0.17.0 log after an export in Studio, then settle the open questions above.

## Map

| To know | Read |
|---|---|
| How to set up, build, test, and the owner's rules | [CLAUDE.md](CLAUDE.md) |
| What each feature does, and what each test proves | [README.md](README.md) |
| Studio: model, choices, measurements, what was rejected and why | [STUDIO.md](STUDIO.md) |
| The save format | [SESSIONS.md](SESSIONS.md) |
| The phone: facts, quirks, reference clips | [devices/](devices/README.md) |
| Interface concepts, kept whole | [design/](design/README.md) |
| What changed in each version | [CHANGELOG.md](CHANGELOG.md) |

Code is in `app/src/main/java/dev/crops/`. Without Android: `Export` (FFmpeg commands), `Timeline`, `Session` (marks), `Studio` (timeline model). With it: `MainActivity` (glue), `Work` (export and compress, whichever window is open), `StudioTimeline` (the view), `StudioPlayer`, `Engine` (FFmpegKit, or desktop FFmpeg in tests).
