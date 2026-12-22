# State of Crops

For the next agent (or person): where things stand, and what to do next. Read this first, then follow the pointers. Facts live in the file
each pointer names; this page only says what is true **now**.

**Keep it true:** update it in the same commit as the work. Rewrite lines, don't append: history belongs in [CHANGELOG.md](CHANGELOG.md) and `git log`. Say how each claim is known. One screen, no more.

_Last updated: 2026-12-22, version 0.15.0, branch `claude/sharp-davinci-4y4aeo`._

## In short

- Crops is the owner's own Android video editor for one phone, meant to be their daily driver for quick edits. FFmpeg 9.1 and Android's players do the work; the app is glue.
- Tabs: Crops (mark and cut), Studio (put clips on a timeline, export one new video), Compress, Artifacts, Sessions (saved edits), Logs.
- Studio is the feature that matters most. It is complete end to end: select, arrange, trim, layer, mute or hide, export.

## Threads

| Status | What | Where |
|---|---|---|
| confirmed on the phone | Studio's cuts play smoothly (second decoder) | `StudioPlayer.kt` |
| tested here, **not yet on the phone** | Muting never touches the picture | `MixSound.kt`, `StudioUiTest` |
| tested here, **not yet on the phone** | Sessions: save as you go, restore | [SESSIONS.md](SESSIONS.md), `SessionsTest` |
| tested here, **not yet on the phone** | Studio export, and exporting while minimized | [STUDIO.md](STUDIO.md), `WorkService.kt` |
| concept, nothing built | A redesign of the whole interface. The owner chose the direction: the second one (shutter, result row, one Save), with clips never split into picture and sound, export and compress as two stages, and every project kept | [HANDOFF](design/2-second-redesign/HANDOFF.md) |
| not started | "Export N joined" in the Crops tab takes 1.4 GB for about 20 clips; Studio's batches would fix it | `Export.exportJob`, `Studio.exportJob` |

## Open questions, for a log from the phone

- Does Studio's export use the hardware encoder with 4 clips per batch, and how fast is it? Look for `export: trying` and `x real time`.
- How long after tapping the speaker does the sound change? Expected about half a second: the mix, then the speaker's buffer.

## Problems that came back, or could

- **Frames are not evenly spaced.** Switching cameras holds one for a second. Two bugs came from assuming otherwise: [QUIRKS](devices/galaxy-s25-fe/QUIRKS.md).
- **No test shows moving pictures.** Robolectric has no real decoder; freezes and flicker were only ever seen on the phone. Say so when reporting.
- **FFmpeg's AAC encoder can hang** in its default mode. Don't remove `-aac_rc abr`.

## Next move

Build the second redesign: [HANDOFF](design/2-second-redesign/HANDOFF.md) has the order of work. Also ask the owner for the 0.15.0 log after an export in Studio, then settle the open questions above.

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

Code is in `app/src/main/java/dev/crops/`. Without Android: `Export` (FFmpeg commands), `Timeline`, `Session` (marks), `Studio` (timeline model). With it: `MainActivity` (glue), `StudioTimeline` (the view), `StudioPlayer`, `Engine` (FFmpegKit, or desktop FFmpeg in tests).
