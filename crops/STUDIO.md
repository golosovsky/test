# Studio: plan

> **Planned, not built:** the second redesign keeps the picture and sound rules below but drops trimming a clip's sound apart from its
> picture: [design/2-second-redesign](design/2-second-redesign/README.md#layers-a-clip-is-one-thing).

Status: **all four steps are built (since 0.14.0)**: model, Select → Next, playable timeline, gestures, export. The 🎛 Studio tab turns the crops of one video into a new video on a multi-track timeline.

## What it does

**Step 1, Select.** The same editor as the Crops tab (same marks, same code). Every IN+OUT pair gets its own colour. **Next** takes the
picked clips in pick order, or all of them in the order they were made if none are picked.

**Step 2, Edit.** The preview shows the *new* video at the white line. Below it is the timeline:

- One row per crop: a video bar and an audio bar in the crop's colour (one lighter, one darker, the strip's Events curve inside the audio bar).
- Rows scroll vertically; the preview never shrinks, whether there are 2 crops or 20.
- The white line stays centred and runs from the ruler to the bottom, over every row. Dragging sideways scrubs, as today.
- Crops start back to back. Where videos overlap, the **top row** is seen. Audio is always mixed. Empty time is black and silent.

**Step 3, Export.** One new file in `Download/crops/studio`. Never overwrites, like every other artifact.

## Gestures

| Gesture | Result |
|---|---|
| Drag sideways / up and down | scrub / scroll the rows |
| Pinch, zoom ring | zoom |
| Tap a pair | select both bars |
| Long-press and drag | move the pair along the timeline; up or down moves it to another row, and higher rows cover lower ones |
| Double-tap | trim mode: the row grows, and each bar gets a left and a right handle |
| Discard / Apply, Back | leave trim mode |
| Tap a row's eye / speaker | hide its picture / mute its sound; nothing moves |

- Trimming shows the frame under the finger in the preview, and stops at the start and end of the source video.
- Moving stops when the pair's earliest edge, video or audio, reaches 0.
- Trimmed pictures land on frames, and moves and trims snap to the other crops' edges and to the white line, with a haptic tick. Without this, placing by finger
  would leave one-frame black slivers.
- The first crop sits at 0, so it would have no room to grow left. Trim mode allows it: when the finger lifts, the whole timeline shifts right.

## Model (`Studio.kt`, no Android)

`Block(id, video: IntRange, audioUs: LongRange, offsetUs)`, listed top row first. `offsetUs` is where the source's time 0 falls on the
timeline. Moving changes only the offset; trimming changes only the ranges. Picture and sound share one offset, so they **cannot** go out
of sync.

`flatten()` turns the blocks into a list of runs (this block's frames a..b, or black from t to t). Only the top video is visible, so
the picture is always one plain sequence of cuts: one video decoder for preview, no compositing. Preview and export both use this list.

Colours: start at purple and turn the hue by the golden angle (137.5°) each time, so neighbours always differ and it never runs out.

## Building blocks

| Need | Piece |
|---|---|
| Preview | ExoPlayer (already used): a playlist of `ClippingMediaSource` runs, each merged with its stretch of the timeline as sound (`MixSound`) |
| Audio mix | FFmpeg `adelay` + `amix=normalize=0` + `alimiter` into one file in the cache; the export uses the same graph. The playlist's own sound track only holds each sample's place on the timeline, and an `AudioProcessor` just before the speaker swaps it for the mix's sample there. So sound is exact across cuts, and a new mix (mute, unmute) needs no reload |
| Export picture | FFmpeg `setpts` to the exact timeline time + `interleave`; `color` for black |
| Rows | one view (`StudioTimeline`) that draws the rows on screen, `GestureDetector`, `OverScroller`; simpler than a RecyclerView with a shared sideways scroll |
| Sound curve, ruler, zoom ring, thumbnails, saving, dates | what Crops has |

Rejected:
- **Media3 `CompositionPlayer`**: made for this, but still `@ExperimentalApi` in 1.12.0-rc02, with reports against seeking and clip
  transitions (androidx/media #3482, #3452), and it runs a decoder per layer that nobody would see.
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
instead of 941 MB. Files are 15 to 20% bigger, because there are no B-frames; the phone's encoder made none before either. The limiter is only in the graph when sounds overlap.

**AAC:** FFmpeg 9.1's encoder in its default `cbr` mode hangs on some sounds at 384 kbps, so exports ask for `abr` (`Export.AUDIO_ENCODER`).

## Not known until it runs on the phone

- 0.12.0 froze for 1250 ms at one cut and 150 ms at another: the only decoder was flushed and caught up from the previous keyframe. 0.13.0 warms up
  a second decoder up to 10 s ahead (`experimentalSetEnableMediaCodecVideoRendererPrewarming`); with a pretend decoder the wait at the cut fell from
  147–207 ms to 15–22 ms. The `studio play:` log lines tell how it does on the phone. The owner confirms cuts are smooth.
- Whether the S25 FE opens 4 decoders and an encoder at once (`Studio.BATCH`; if not, the export falls back to software and the log says so; the `codec` log lines say `up to N at once`).
- Frame times while dragging with 20 rows (`FrameLog`).

## Order of work

Each step ends with tests, a commit and an APK.

1. **Done. Model:** `Studio.kt` with moves, trims, walls, snapping, flattening and colours.
2. **Done. Preview:** Studio tab, Select → Next, read-only timeline, playback. Settles the unknowns above first.
3. **Done. Gestures:** select, move, trim, Discard / Apply, vertical scrolling, sound curves.
4. **Done, to be tried on the phone. Export:** batches, audio mix, progress, dates and origin. Snapshots of a Studio video go back to the original, unless it has black in it.

## Tests

- **Model:** every wall, snap and overlap, plus random edits checked against a brute-force "which frame is on top at time t".
- **Gestures:** `UiTest` sends real touch events for each row of the gesture table, with 2 and 20 crops, and takes screenshots.
- **Export:** every output frame is identified against the source, with its time; black where it should be; audio compared with a
  mix computed in the test.
- **Preview = export:** the playlist and the FFmpeg command are checked against the same `flatten()` result.
- Not testable off the phone: the moving picture itself and MediaCodec, as today.
