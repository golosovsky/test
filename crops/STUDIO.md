# The result

What will be saved: the clips cut from the project's videos, in a row, or in layers placed by hand. In the code it is `Studio`, after the tab it lived in until 0.17.0.
The look and the reasons are in [design/2-second-redesign](design/2-second-redesign/README.md); this page is how it works inside, what was measured, and what was rejected.

## Rules

- A clip is one thing: its picture and sound move and are trimmed together.
- Every new clip joins at the end. As long as nothing was placed by hand (`edited` is false) clips lie back to back in their order, and reordering, trimming or removing one closes the gap.
- Placed by hand, in layers: each keeps its place, a new one lands on the top row at the end. Where pictures overlap, the **top row** is seen. Sound is always mixed. Empty time is black and silent.
- Projects of 0.17.0 and before may hold clips whose sound is longer or shorter than their picture. They keep it.

| Gesture | Result |
|---|---|
| Drag sideways | scrub the result; in layers, up and down scrolls the rows |
| Pinch, zoom ring | zoom, the strip along with it |
| Tap a clip | pick it: grips on the strip trim it, Save saves only it, the bin removes it |
| Hold a clip and drag, one row | the others make room: reorder |
| Hold a clip and drag, layers | move it along; up or down moves it to another row |
| Tap a row's eye / speaker | hide its picture / mute its sound; nothing moves |
| Hold a row's speaker and slide | how loud it is, 0 to 200%; let go without sliding and the bar stays open |
| Tap the empty row, in layers | add a song |
| Hold the song and drag | move it along, left past the start as well |
| Tap the song | pick it: grips on itself trim it, the bin removes it |

- Trimming shows the frame under the finger in the preview, moves by whole frames, and stops at the ends of the source video.
- Moves catch on the other clips' edges and the white line, with a haptic tick. Without this, placing by finger would leave one-frame black slivers.
- Moving stops when the clip's start reaches 0.

- **The song** (`Studio.Music`) is sound only and never makes the result longer: it is heard while there is picture. The strip can't show it, so its grips are on itself.
- **Nothing cut, but a song or another volume:** the whole video is then one block, number 0 (`Studio.base`), and saving copies the camera's picture (`-c:v copy`).
- **Volume** is one FFmpeg `volume` filter per sound, left out at 100%. The limiter runs only when sounds overlap or one is turned up, so a clip by itself stays as recorded. Save on a picked clip leaves the song out.

## Model (`Studio.kt`, no Android)

`Block(id, video: IntRange, audioUs: LongRange, offsetUs, …, file)`, listed top row first. `offsetUs` is where the source's time 0 falls on the
timeline. Moving changes only the offset; trimming changes only the ranges. Picture and sound share one offset, so they **cannot** go out
of sync.

`flatten()` turns the blocks into a list of runs (this block's frames a..b, or black from t to t). Only the top video is visible, so
the picture is always one plain sequence of cuts: one video decoder for preview, no compositing. Preview and export both use this list.

Colours: start at purple and turn the hue by the golden angle (137.5°) each time, so neighbours always differ and it never runs out.

Several videos: `file` says which one a block is of, and frame times come from that file's `Reel`. With nothing cut each whole video is a block (`wholes`), back to back, numbered 0, −1, −2 and so on. `exportJob` and `mixArgs` take each shot's own file as input; a shape other than the first's
goes through `Export.Fit` (crop, scale, turn, pad) before the same encode. Tried against the camera's own pictures: 75 of 75 frames of portrait, landscape and cropped shots right, within 25 µs, SSIM 0.975 to 0.982 (`SeveralTest`).
Clips of several videos have their video's colour (`Tints`).

## Building blocks

| Need | Piece |
|---|---|
| Preview | ExoPlayer (already used): a playlist of `ClippingMediaSource` runs, each merged with its stretch of the timeline as sound (`MixSound`) |
| Audio mix | FFmpeg `adelay` + `amix=normalize=0` + `alimiter` into one file in the cache; the export uses the same graph. The playlist's own sound track only holds each sample's place on the timeline, and an `AudioProcessor` just before the speaker swaps it for the mix's sample there. So sound is exact across cuts, and a new mix (mute, unmute) needs no reload |
| Export picture | FFmpeg `setpts` to the exact timeline time + `interleave`; `color` for black |
| Row and layers | one view (`ResultView`) that draws the rows on screen, `GestureDetector`, `OverScroller`; simpler than a RecyclerView with a shared sideways scroll |
| Sound curve, ruler, zoom ring, thumbnails, saving, dates | what Crops has |

Rejected:
- **Media3 `CompositionPlayer`**: made for this, but still `@ExperimentalApi` in 1.12.0-rc02, with reports against seeking and clip
  transitions (androidx/media #3482, #3452), and it runs a decoder per layer that nobody would see.
- **VLC (libVLC for Android)**, looked at after the pause bug: 3.7.8 and 4.0.0-eap29 tell an app only a time (`getTime`, `setTime`, both in ms), never which
  frame is on screen, and have no step by a frame. That is the very thing the fix needed, and ExoPlayer has it (`setVideoFrameMetadataListener`).
  Its native libraries are 55 MB for arm64 (24 MB packed; the whole app is 41 MB), with an FFmpeg of its own beside ours; no second decoder ready at a cut either, as far as the API shows.
- **FFmpeg `concat`** for the picture: drifts (below).
- **Timeline libraries**: a first search found whole editor apps, not a reusable view. The timeline view is the one real piece of new UI code.

## Measured so far (desktop, FFmpeg 9.1, the 142-frame reference clip)

| Question | Result |
|---|---|
| `interleave`: 4 crops with overlaps, gaps and unequal audio | 92 of 92 frames in place and correct, worst timing error 12 µs |
| Same edit through `concat` | up to 533 ms off |
| Audio mix | 5 crops 77 ms, 20 crops 192 ms (3 s each) |
| Limiter: three loud tones | +7.0 dB without, −0.45 dB with |
| ExoPlayer playlist (Robolectric) | seeks land on the exact ms in scrubbing mode; replacing the edited playlist takes 0.6 ms on the main thread |
| Filters in the phone's FFmpeg | all present in the APK's `libavfilter.so` |
| **One FFmpeg run with 1 / 5 / 20 video runs** | **0.32 / 0.62 / 1.39 GB of memory** |

The last row is why the export runs in batches of 4 shots (0.55 GB), joined by stream copy in a last run that also mixes the sound. Batches have no
B-frames and a 90 kHz clock, and the join list gives each one's exact length, so they meet on the exact tick: in seven test edits (5 to 20 clips,
overlaps, gaps, hidden clips, random edits) every frame was the right one, at most 5 µs from its place, and the sound was in sync with the preview's mix.

Since 0.17.0 joining clips in the Crops tab goes through the same batches. Against its old single run (best of two, 4 cores): 1 clip 1.95 s instead of 2.14 s, 8 clips 13.1 s instead of 14.7 s, 20 clips 33.9 s instead of 34.5 s and 552 MB
instead of 941 MB. Files are 15 to 20% bigger, because Original has no B-frames (the presets do, and join as exactly); the phone's encoder made none before either. The limiter is only in the graph when sounds overlap.

**AAC:** FFmpeg 9.1's encoder in its default `cbr` mode hangs on some sounds at 384 kbps, so exports ask for `abr` (`Export.AUDIO_ENCODER`).

## Not known until it runs on the phone

- 0.12.0 froze for 1250 ms at one cut and 150 ms at another: the only decoder was flushed and caught up from the previous keyframe. 0.13.0 warms up
  a second decoder up to 10 s ahead (`experimentalSetEnableMediaCodecVideoRendererPrewarming`); with a pretend decoder the wait at the cut fell from
  147–207 ms to 15–22 ms. The `studio play:` log lines tell how it does on the phone. The owner confirms cuts are smooth.
- Whether the S25 FE opens 4 decoders and an encoder at once (`Studio.BATCH`; if not, the export falls back to software and the log says so; the `codec` log lines say `up to N at once`).
- Frame times while dragging with 20 rows (`FrameLog`).

- How a cut between two videos plays, above all between shapes: the second decoder may have to start anew. Whether the phone's encoder makes batches of different shapes that join as x264's do.

## Tests

- **Model** (`StudioTest`): every wall, catch and overlap, undo, plus random edits checked against a brute-force "which frame is on top at time t".
- **By finger** (`ResultUiTest`): each row of the gesture table, with up to 20 clips, with screenshots.
- **Export** (`StudioExportTest`): every output frame is identified against the source, with its time; black where it should be; audio compared with a mix computed in the test.
- **Preview = export:** the playlist and the FFmpeg command are checked against the same `flatten()` result.
- Not testable off the phone: the moving picture itself and MediaCodec.
